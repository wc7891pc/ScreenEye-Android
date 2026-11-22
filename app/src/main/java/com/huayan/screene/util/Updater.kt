package com.huayan.screene.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * 检查更新 / 下载 / 安装。
 *
 * 版本信息来源：GitHub Releases（优先，无需令牌）与 Gitee Releases（国内更稳）。
 * 安装走 FileProvider + ACTION_VIEW，不会申请任何静默安装权限，最终由系统安装器确认。
 */
data class UpdateInfo(
    val versionName: String,
    val notes: String,
    val apkUrl: String,
    val pageUrl: String,
    val sizeBytes: Long,
    val source: String
)

object Updater {
    const val REPO_GITHUB = "wc7891pc/ScreenEye-Android"
    const val REPO_GITEE = "zhangjiahang7891/ScreenEye-Android"

    private const val UA = "ScreenEye-Android-Updater"
    private const val TIMEOUT = 15000

    fun currentVersionName(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0"
    } catch (t: Throwable) {
        "0"
    }

    /**
     * @return null 表示已是最新；抛出异常表示所有来源都查询失败。
     */
    fun check(ctx: Context, preferGitee: Boolean = false): UpdateInfo? {
        val current = currentVersionName(ctx)
        var anyOk = false
        var lastError: Throwable? = null

        val fetchers: List<Pair<String, () -> UpdateInfo?>> = if (preferGitee) {
            listOf("Gitee" to { fromGitee() }, "GitHub" to { fromGitHub() })
        } else {
            listOf("GitHub" to { fromGitHub() }, "Gitee" to { fromGitee() })
        }

        for ((_, fetch) in fetchers) {
            val info = try {
                fetch()
            } catch (t: Throwable) {
                lastError = t
                null
            } ?: continue
            anyOk = true
            if (isNewer(info.versionName, current)) return info
        }
        if (!anyOk) throw IOException(lastError?.message ?: "网络不可用")
        return null
    }

    /** 逐段比较版本号，"1.4" > "1.3"、"v1.4.2" > "1.4" */
    fun isNewer(candidate: String, current: String): Boolean {
        val a = parseVersion(candidate)
        val b = parseVersion(current)
        val n = maxOf(a.size, b.size)
        for (i in 0 until n) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun parseVersion(v: String): List<Int> {
        val cleaned = v.trim().removePrefix("v").removePrefix("V")
        val parts = ArrayList<Int>()
        for (seg in cleaned.split('.', '-', '_', ' ')) {
            if (seg.isEmpty()) continue
            val digits = seg.takeWhile { it.isDigit() }
            parts.add(digits.toIntOrNull() ?: 0)
        }
        return parts
    }

    // ---------------- 版本来源 ----------------

    private fun fromGitHub(): UpdateInfo? {
        val (code, body) = httpGet("https://api.github.com/repos/$REPO_GITHUB/releases/latest")
        if (code == 200) {
            val o = JSONObject(body)
            val tag = o.optString("tag_name", "")
            val apk = pickApk(o.optJSONArray("assets"))
            if (tag.isNotEmpty() && apk != null) {
                return UpdateInfo(
                    versionName = normalizeTag(tag),
                    notes = o.optString("body", ""),
                    apkUrl = apk.first,
                    pageUrl = o.optString("html_url", "https://github.com/$REPO_GITHUB/releases"),
                    sizeBytes = apk.second,
                    source = "GitHub"
                )
            }
        }
        // 限流（403/429）时退化为解析 releases/latest 的跳转与资源列表页
        val (_, finalUrl) = httpGetWithFinalUrl("https://github.com/$REPO_GITHUB/releases/latest")
        val tag = finalUrl.substringAfterLast("/").takeIf { it.startsWith("v") } ?: return null
        val (c2, assetsHtml) = httpGet("https://github.com/$REPO_GITHUB/releases/expanded_assets/$tag")
        if (c2 != 200) return null
        val href = Regex("href=\"(/[^\"]+\\.apk)\"").find(assetsHtml)?.groupValues?.get(1) ?: return null
        return UpdateInfo(
            versionName = normalizeTag(tag),
            notes = "",
            apkUrl = if (href.startsWith("http")) href else "https://github.com$href",
            pageUrl = "https://github.com/$REPO_GITHUB/releases/tag/$tag",
            sizeBytes = -1,
            source = "GitHub"
        )
    }

    private fun fromGitee(): UpdateInfo? {
        val (code, body) = httpGet("https://gitee.com/api/v5/repos/$REPO_GITEE/releases/latest")
        if (code != 200) return null
        val o = JSONObject(body)
        val tag = o.optString("tag_name", "")
        val apk = pickApk(o.optJSONArray("assets"))
        if (tag.isEmpty() || apk == null) return null
        return UpdateInfo(
            versionName = normalizeTag(tag),
            notes = o.optString("body", ""),
            apkUrl = apk.first,
            pageUrl = "https://gitee.com/$REPO_GITEE/releases/tag/$tag",
            sizeBytes = apk.second,
            source = "Gitee"
        )
    }

    private fun normalizeTag(tag: String): String = tag.trim().removePrefix("v").removePrefix("V")

    /** assets 数组里找第一个 .apk，返回 (下载地址, 字节数) */
    private fun pickApk(assets: org.json.JSONArray?): Pair<String, Long>? {
        if (assets == null) return null
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            if (!a.optString("name").endsWith(".apk", ignoreCase = true)) continue
            val url = a.optString("browser_download_url", "")
            if (url.isEmpty()) continue
            return url to a.optLong("size", -1L)
        }
        return null
    }

    // ---------------- 下载 ----------------

    /**
     * 下载到 cacheDir/updates/，返回本地 APK。
     * @param onProgress 回调（已下载字节, 总字节；total 未知时为 -1）
     */
    fun download(
        ctx: Context,
        info: UpdateInfo,
        onProgress: (Long, Long) -> Unit,
        isCancelled: () -> Boolean
    ): File {
        val dir = File(ctx.cacheDir, "updates")
        if (!dir.exists()) dir.mkdirs()
        dir.listFiles()?.forEach { runCatching { it.delete() } }
        val target = File(dir, "ScreenEye-Android-${info.versionName}.apk")

        val conn = openConnection(info.apkUrl, 30000)
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("下载失败：HTTP $code")
            val total = conn.contentLengthLong
            var done = 0L
            conn.inputStream.use { input ->
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (isCancelled()) throw IOException("已取消下载")
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        done += n
                        onProgress(done, total)
                    }
                }
            }
            if (target.length() <= 0L) throw IOException("下载内容为空")
            if (total > 0 && target.length() < total) throw IOException("下载不完整（${target.length()}/$total）")
        } finally {
            conn.disconnect()
        }
        return target
    }

    // ---------------- 安装 ----------------

    fun canInstall(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.packageManager.canRequestPackageInstalls() else true

    /** 跳到「安装未知应用」开关页，用户勾选本应用即可 */
    fun openInstallPermissionPage(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            ctx.startActivity(intent)
        } catch (t: Throwable) {
            runCatching {
                ctx.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    /**
     * 拉起系统安装器。返回 false 表示缺少「安装未知应用」权限，已跳到设置页。
     */
    fun install(ctx: Context, apk: File): Boolean {
        if (!canInstall(ctx)) {
            openInstallPermissionPage(ctx)
            return false
        }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(intent)
        return true
    }

    // ---------------- HTTP 基础 ----------------

    private fun openConnection(url: String, timeout: Int = TIMEOUT): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = timeout
        conn.readTimeout = timeout
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", UA)
        conn.setRequestProperty("Accept", "application/json, text/html;q=0.9")
        return conn
    }

    private fun httpGet(url: String): Pair<Int, String> {
        val conn = openConnection(url)
        return try {
            val code = conn.responseCode
            val body = if (code in 200..299) conn.inputStream.bufferedReader().use { it.readText() } else ""
            code to body
        } finally {
            conn.disconnect()
        }
    }

    private fun httpGetWithFinalUrl(url: String): Pair<Int, String> {
        val conn = openConnection(url)
        return try {
            if (conn.responseCode !in 200..299) return conn.responseCode to ""
            conn.inputStream.use { it.readBytes() }
            conn.responseCode to conn.url.toString()
        } finally {
            conn.disconnect()
        }
    }
}
