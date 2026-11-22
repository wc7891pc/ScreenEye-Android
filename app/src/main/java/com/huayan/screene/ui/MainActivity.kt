package com.huayan.screene.ui

import android.Manifest
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.tabs.TabLayout
import com.huayan.screene.R
import com.huayan.screene.access.EyeAccessibilityService
import com.huayan.screene.capture.CaptureBus
import com.huayan.screene.engine.MacroPlayer
import com.huayan.screene.model.Macro
import com.huayan.screene.model.Rule
import com.huayan.screene.store.Logger
import com.huayan.screene.store.MacrosRepository
import com.huayan.screene.store.RulesRepository
import com.huayan.screene.util.DraftBus
import com.huayan.screene.util.Prefs
import com.huayan.screene.util.ScreenUtil
import com.huayan.screene.util.UpdateInfo
import com.huayan.screene.util.Updater
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var tvAccState: TextView
    private lateinit var tvCapState: TextView
    private lateinit var tvRunState: TextView
    private lateinit var tvStatusHint: TextView
    private lateinit var btnAccess: Button
    private lateinit var btnCapture: Button
    private lateinit var btnRun: Button
    private lateinit var btnRunBig: Button
    private lateinit var btnRunDry: Button
    private lateinit var rulesContainer: LinearLayout
    private lateinit var tvRulesEmpty: TextView
    private lateinit var macrosContainer: LinearLayout
    private lateinit var tvMacrosEmpty: TextView
    private lateinit var tvLog: TextView
    private lateinit var svLog: ScrollView

    private lateinit var pageRules: View
    private lateinit var pageMacros: View
    private lateinit var pageSettings: View

    private lateinit var etScanMs: EditText
    private lateinit var spCapWidth: Spinner
    private lateinit var sbThreshold: SeekBar
    private lateinit var tvThreshold: TextView
    private lateinit var swMultiScale: MaterialSwitch
    private lateinit var swDryRun: MaterialSwitch
    private lateinit var etPickDelay: EditText

    private val handler = Handler(Looper.getMainLooper())
    private var dryStop: Runnable? = null
    private var dryRestore: Boolean = false
    private var shownError: String? = null
    private var updateCancelled: Boolean = false

    private val projectionLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            CaptureBus.start(this, result.resultCode, result.data!!)
            toast("正在启动捕获，等状态变成「捕获中」")
        } else {
            toast("没有授权屏幕捕获，无法识别和点击")
        }
    }

    private val notificationLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) toast("通知被拒绝，后台运行时更容易被系统清理；建议在设置里允许通知")
    }

    private val logListener: (String) -> Unit = {
        runOnUiThread { refreshLog() }
    }
    private val rulesListener: () -> Unit = {
        runOnUiThread { renderRules() }
    }
    private val macrosListener: () -> Unit = {
        runOnUiThread { renderMacros() }
    }

    private val refreshTask = object : Runnable {
        override fun run() {
            refreshStatus()
            handler.postDelayed(this, 600)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvAccState = findViewById(R.id.tvAccState)
        tvCapState = findViewById(R.id.tvCapState)
        tvRunState = findViewById(R.id.tvRunState)
        tvStatusHint = findViewById(R.id.tvStatusHint)
        btnAccess = findViewById(R.id.btnAccess)
        btnCapture = findViewById(R.id.btnCapture)
        btnRun = findViewById(R.id.btnRun)
        btnRunBig = findViewById(R.id.btnRunBig)
        btnRunDry = findViewById(R.id.btnRunDry)
        rulesContainer = findViewById(R.id.rulesContainer)
        tvRulesEmpty = findViewById(R.id.tvRulesEmpty)
        macrosContainer = findViewById(R.id.macrosContainer)
        tvMacrosEmpty = findViewById(R.id.tvMacrosEmpty)
        tvLog = findViewById(R.id.tvLog)
        svLog = findViewById(R.id.svLog)

        pageRules = findViewById(R.id.pageRules)
        pageMacros = findViewById(R.id.pageMacros)
        pageSettings = findViewById(R.id.pageSettings)

        etScanMs = findViewById(R.id.etScanMs)
        spCapWidth = findViewById(R.id.spCapWidth)
        sbThreshold = findViewById(R.id.sbThreshold)
        tvThreshold = findViewById(R.id.tvThreshold)
        swMultiScale = findViewById(R.id.swMultiScale)
        swDryRun = findViewById(R.id.swDryRun)
        etPickDelay = findViewById(R.id.etPickDelay)

        setupTabs()
        setupCaptureWidthSpinner()
        loadSettings()
        setupButtons()
        setupSettings()
        renderRules()
        renderMacros()
        refreshStatus()
        refreshLog()

        RulesRepository.addListener(rulesListener)
        MacrosRepository.addListener(macrosListener)
        Logger.addListener(logListener)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        findViewById<TextView>(R.id.tvAbout).text = aboutText()
        findViewById<TextView>(R.id.tvAppVersion).text = "当前版本 v${Updater.currentVersionName(this)}"
        handler.post(refreshTask)
        autoCheckUpdateIfDue()
    }

    override fun onResume() {
        super.onResume()
        CaptureBus.retryIfPending(this)
        refreshStatus()
        renderRules()
        renderMacros()
        refreshLog()
    }

    override fun onDestroy() {
        handler.removeCallbacks(refreshTask)
        dryStop?.let { handler.removeCallbacks(it) }
        cancelDryRestore()
        RulesRepository.removeListener(rulesListener)
        MacrosRepository.removeListener(macrosListener)
        Logger.removeListener(logListener)
        super.onDestroy()
    }

    private fun setupTabs() {
        val tabs = findViewById<TabLayout>(R.id.tabs)
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                pageRules.visibility = if (tab.position == 0) View.VISIBLE else View.GONE
                pageMacros.visibility = if (tab.position == 1) View.VISIBLE else View.GONE
                pageSettings.visibility = if (tab.position == 2) View.VISIBLE else View.GONE
                if (tab.position == 2) refreshLog()
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
    }

    private fun setupCaptureWidthSpinner() {
        val labels = listOf("720p（快，小字差一点）", "960p（推荐）", "1080p（清晰，稍慢）")
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spCapWidth.adapter = adapter
        val idx = when (Prefs.capWidth) {
            720 -> 0
            1080 -> 2
            else -> 1
        }
        spCapWidth.setSelection(idx, false)
    }

    private fun loadSettings() {
        etScanMs.setText(Prefs.scanMs.toString())
        etPickDelay.setText(Prefs.pickDelay.toString())
        sbThreshold.max = 49
        sbThreshold.progress = (Prefs.threshold - 50).coerceIn(0, 49)
        tvThreshold.text = "找图相似度 ${Prefs.threshold}%"
        swMultiScale.isChecked = Prefs.multiScale
        swDryRun.isChecked = Prefs.dryRun
    }

    private fun setupButtons() {
        btnAccess.setOnClickListener { openAccessibility() }
        btnCapture.setOnClickListener {
            if (CaptureBus.service != null) {
                AlertDialog.Builder(this)
                    .setTitle("停止屏幕捕获")
                    .setMessage("停止后规则不再识别和点击，录制动作也会停。确定停止？")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("停止") { _, _ ->
                        CaptureBus.stop(this)
                        toast("已请求停止捕获")
                    }
                    .show()
            } else {
                startCapture()
            }
        }
        btnRun.setOnClickListener { toggleEngine() }
        btnRunBig.setOnClickListener { toggleEngine() }
        btnRunDry.setOnClickListener { runDryOnce() }
        findViewById<Button>(R.id.btnNewRule).setOnClickListener {
            DraftBus.rule = null
            DraftBus.wantTemplate = false
            startActivity(Intent(this, RuleEditActivity::class.java))
        }
        findViewById<Button>(R.id.btnRecordMacro).setOnClickListener {
            if (CaptureBus.service == null) {
                toast("先开启屏幕捕获，才能拿到当前画面来录动作")
            } else {
                startActivity(Intent(this, MacroRecordActivity::class.java))
            }
        }
        findViewById<Button>(R.id.btnStopMacro).setOnClickListener { MacroPlayer.stop() }
    }

    private fun setupSettings() {
        sbThreshold.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                tvThreshold.text = "找图相似度 ${progress + 50}%"
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        findViewById<Button>(R.id.btnSaveSettings).setOnClickListener {
            val scan = etScanMs.text.toString().toIntOrNull() ?: Prefs.scanMs
            if (scan < 250 || scan > 3000) {
                toast("扫描间隔建议 250–3000 毫秒")
                return@setOnClickListener
            }
            val pick = etPickDelay.text.toString().toIntOrNull() ?: Prefs.pickDelay
            if (pick < 2 || pick > 20) {
                toast("框选等待建议 2–20 秒")
                return@setOnClickListener
            }
            Prefs.scanMs = scan
            Prefs.capWidth = when (spCapWidth.selectedItemPosition) {
                0 -> 720
                2 -> 1080
                else -> 960
            }
            Prefs.threshold = sbThreshold.progress + 50
            Prefs.multiScale = swMultiScale.isChecked
            Prefs.dryRun = swDryRun.isChecked
            Prefs.pickDelay = pick
            toast("设置已保存（截图清晰度下次开启捕获生效）")
        }
        findViewById<Button>(R.id.btnBattery).setOnClickListener { requestBatteryWhitelist() }
        findViewById<Button>(R.id.btnDisplay).setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_DISPLAY_SETTINGS))
                toast("把「休眠」设为 10 分钟或永不，挂机才稳")
            } catch (_: Throwable) {
                toast("打开显示设置失败，请手动到系统设置里调整休眠时间")
            }
        }
        findViewById<Button>(R.id.btnNotification).setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
                    openNotificationSettings()
                } else {
                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            } else {
                openNotificationSettings()
            }
        }
        findViewById<Button>(R.id.btnAdbHelp).setOnClickListener { showAdbHelp() }
        findViewById<Button>(R.id.btnClearLog).setOnClickListener {
            Logger.clear()
            refreshLog()
        }
        findViewById<Button>(R.id.btnCopyLog).setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("慧眼日志", Logger.snapshot()))
            toast("日志已复制")
        }
        findViewById<Button>(R.id.btnCheckUpdate).setOnClickListener { checkUpdate(silent = false) }
        findViewById<MaterialSwitch>(R.id.swAutoCheck).apply {
            isChecked = Prefs.updateAutoCheck
            setOnCheckedChangeListener { _, checked -> Prefs.updateAutoCheck = checked }
        }
    }

    // ---------------- 检查更新（v1.4） ----------------

    private fun autoCheckUpdateIfDue() {
        if (!Prefs.updateAutoCheck) return
        val now = System.currentTimeMillis()
        if (now - Prefs.updateLastCheck < 24L * 3600 * 1000) return
        handler.postDelayed({ if (!isFinishing) checkUpdate(silent = true) }, 2500)
    }

    private fun checkUpdate(silent: Boolean) {
        if (isFinishing) return
        val progress = if (silent) null else buildBusyDialog("正在查询新版本…", "来源：GitHub / Gitee Releases")
        Thread {
            var info: UpdateInfo? = null
            var err: String? = null
            try {
                info = Updater.check(this, Prefs.updateSource == "gitee")
            } catch (t: Throwable) {
                err = t.message ?: t.javaClass.simpleName
            }
            Prefs.updateLastCheck = System.currentTimeMillis()
            runOnUiThread {
                progress?.dismiss()
                when {
                    err != null -> if (!silent) toast("检查更新失败：$err")
                    info == null -> if (!silent) toast("已是最新版本 v${Updater.currentVersionName(this)}")
                    else -> showUpdateInfo(info)
                }
            }
        }.start()
    }

    private fun showUpdateInfo(info: UpdateInfo) {
        val notes = info.notes.trim().ifEmpty { "（该版本没有填写更新说明）" }
        val brief = if (notes.length > 1200) notes.take(1200) + "\n…（完整说明见发行页）" else notes
        val sizeText = if (info.sizeBytes > 0) String.format(Locale.US, "%.1f MB", info.sizeBytes / 1048576.0) else "未知大小"
        AlertDialog.Builder(this)
            .setTitle("发现新版本 v${info.versionName}（${info.source}）")
            .setMessage(
                "当前版本：v${Updater.currentVersionName(this)}\n" +
                    "安装包大小：$sizeText\n\n" +
                    brief
            )
            .setPositiveButton("下载并安装") { _, _ -> startDownload(info) }
            .setNeutralButton("去发行页") { _, _ -> openUrl(info.pageUrl) }
            .setNegativeButton("稍后", null)
            .show()
    }

    private fun startDownload(info: UpdateInfo) {
        if (!Updater.canInstall(this)) {
            toast("需要先允许「安装未知应用」，授权后回来再点一次")
            Updater.openInstallPermissionPage(this)
            return
        }
        updateCancelled = false
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
        }
        val label = TextView(this).apply {
            text = "正在准备下载…"
            textSize = 13f
            setPadding(0, 0, 0, dp(6))
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
            addView(label)
            addView(bar)
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle("下载 v${info.versionName}")
            .setView(box)
            .setNegativeButton("取消") { d, _ ->
                updateCancelled = true
                d.dismiss()
            }
            .setCancelable(false)
            .create()
        dlg.show()
        Thread {
            try {
                val apk = Updater.download(
                    this,
                    info,
                    onProgress = { done, total ->
                        val doneMb = String.format(Locale.US, "%.1f", done / 1048576.0)
                        runOnUiThread {
                            if (total > 0) {
                                val pct = ((done * 100) / total).toInt().coerceIn(0, 100)
                                val totalMb = String.format(Locale.US, "%.1f", total / 1048576.0)
                                bar.progress = pct
                                label.text = "已下载 $doneMb / $totalMb MB（$pct%）"
                            } else {
                                label.text = "已下载 $doneMb MB"
                            }
                        }
                    },
                    isCancelled = { updateCancelled }
                )
                runOnUiThread {
                    dlg.dismiss()
                    if (updateCancelled) {
                        toast("已取消下载")
                        return@runOnUiThread
                    }
                    toast("下载完成，正在打开系统安装器…")
                    if (!Updater.install(this, apk)) {
                        toast("请允许「安装未知应用」后重新下载安装")
                    }
                }
            } catch (t: Throwable) {
                runOnUiThread {
                    dlg.dismiss()
                    toast("下载失败：${t.message ?: t.javaClass.simpleName}")
                }
            }
        }.start()
    }

    private fun buildBusyDialog(title: String, subtitle: String): AlertDialog {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(6))
            addView(TextView(this@MainActivity).apply {
                text = subtitle
                textSize = 13f
                setPadding(0, 0, 0, dp(10))
            })
            addView(ProgressBar(this@MainActivity).apply { isIndeterminate = true })
        }
        return AlertDialog.Builder(this)
            .setTitle(title)
            .setView(box)
            .setCancelable(false)
            .create()
            .also { it.show() }
    }

    private fun openUrl(url: String) {
        if (url.isEmpty()) {
            toast("没有可打开的链接")
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (t: Throwable) {
            toast("打不开浏览器：${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun startCapture() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        try {
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projectionLauncher.launch(mpm.createScreenCaptureIntent())
        } catch (t: Throwable) {
            toast("启动屏幕捕获失败：${t.message}")
        }
    }

    private fun toggleEngine() {
        val service = CaptureBus.service
        if (service == null) {
            toast("先开启屏幕捕获（第 ② 步），再开始运行")
            return
        }
        if (service.engine.isRunning) {
            cancelDryRestore()
            service.stopEngine()
            toast("已停止规则")
            handler.postDelayed({ refreshStatus() }, 300)
            return
        }
        val enabled = RulesRepository.all().count { it.enabled }
        if (enabled == 0) {
            toast("还没有启用的规则，先新建并在列表里勾选")
            return
        }
        if (!EyeAccessibilityService.isEnabled(this)) {
            AlertDialog.Builder(this)
                .setTitle("还差无障碍服务")
                .setMessage("识别可以跑，但点不了。现在去开启「无障碍点击服务」？")
                .setNegativeButton("先不点") { _, _ -> startEngine(service) }
                .setPositiveButton("去开启") { _, _ -> openAccessibility() }
                .show()
            return
        }
        startEngine(service)
    }

    private fun cancelDryRestore() {
        val stop = dryStop ?: return
        handler.removeCallbacks(stop)
        dryStop = null
        Prefs.dryRun = dryRestore
        swDryRun.isChecked = Prefs.dryRun
    }

    private fun startEngine(service: com.huayan.screene.capture.CaptureService) {
        service.startEngine()
        handler.postDelayed({ refreshStatus() }, 300)
        toast("已开始运行 ${enabledRuleCount()} 条规则")
    }

    private fun runDryOnce() {
        val service = CaptureBus.service
        if (service == null) {
            toast("先开启屏幕捕获，才能演练")
            return
        }
        if (service.engine.isRunning) {
            cancelDryRestore()
            service.stopEngine()
            toast("已停止")
            return
        }
        dryRestore = Prefs.dryRun
        Prefs.dryRun = true
        swDryRun.isChecked = true
        service.startEngine()
        toast("演练 12 秒：只识别、不点击")
        val stop = Runnable {
            dryStop = null
            service.stopEngine()
            Prefs.dryRun = dryRestore
            swDryRun.isChecked = Prefs.dryRun
            toast("演练结束")
            refreshStatus()
        }
        dryStop = stop
        handler.postDelayed(stop, 12_000)
    }

    private fun enabledRuleCount(): Int = RulesRepository.all().count { it.enabled }

    private fun refreshStatus() {
        val accEnabled = EyeAccessibilityService.isEnabled(this)
        val accConnected = EyeAccessibilityService.instance != null
        when {
            accConnected -> {
                tvAccState.text = "已连接"
                tvAccState.setTextColor(getColor(R.color.success))
            }
            accEnabled -> {
                tvAccState.text = "已开启（等连接）"
                tvAccState.setTextColor(getColor(R.color.warning))
            }
            else -> {
                tvAccState.text = "未开启"
                tvAccState.setTextColor(getColor(R.color.warning))
            }
        }
        btnAccess.text = if (accEnabled) "系统设置" else "去开启"

        val capture = CaptureBus.service
        val capError = CaptureBus.lastError
        if (capture == null && capError != null && capError != shownError) {
            shownError = capError
            toast("屏幕捕获没起来：$capError")
        }
        if (capture == null && capError == null) shownError = null
        if (capture != null) {
            tvCapState.text = "捕获中"
            tvCapState.setTextColor(getColor(R.color.success))
            btnCapture.text = "停止"
        } else {
            tvCapState.text = "未开始"
            tvCapState.setTextColor(getColor(R.color.warning))
            btnCapture.text = "开启"
        }

        val engineRunning = capture?.engine?.isRunning == true
        if (engineRunning) {
            tvRunState.text = "运行中"
            tvRunState.setTextColor(getColor(R.color.success))
        } else {
            tvRunState.text = if (capture != null) "已停止" else "未运行"
            tvRunState.setTextColor(getColor(R.color.muted))
        }
        btnRun.text = if (engineRunning) "停止" else "开始"
        btnRunBig.text = if (engineRunning) "停止运行" else "开始运行"
        btnRunDry.text = if (engineRunning) "停止" else "演练 12 秒"

        tvStatusHint.text = when {
            !accEnabled -> "第 ① 步没完成：先去开启无障碍点击服务（只在手机本地，不联网）。"
            !accConnected -> "无障碍已勾选，回到本软件等两秒会自动连上。"
            capture == null && capError != null -> "第 ② 步失败：$capError。回到本软件界面再点一次「开启屏幕捕获」。"
            capture == null -> "第 ② 步没完成：点「开启屏幕捕获」，在系统弹窗里点「立即开始」。"
            capture.frameSource.latest == null -> "捕获服务已启动，正在等第一帧画面；超过 3 秒没变化就点「停止」再重开一次。"
            !engineRunning -> "第 ③ 步：勾选规则，点「开始运行」。建议先点「演练 12 秒」看识别对不对。"
            else -> "正在后台跑。要停就点「停止运行」或下拉通知栏点停止。"
        }
        refreshLog()
    }

    private fun renderRules() {
        val inflater = LayoutInflater.from(this)
        rulesContainer.removeAllViews()
        val rules = RulesRepository.all()
        tvRulesEmpty.visibility = if (rules.isEmpty()) View.VISIBLE else View.GONE
        val macroNames = MacrosRepository.all().associate { it.id to it.name }
        rules.forEach { rule ->
            val row = inflater.inflate(R.layout.item_rule, rulesContainer, false)
            val cb = row.findViewById<CheckBox>(R.id.cbEnabled)
            val name = row.findViewById<TextView>(R.id.tvName)
            val cond = row.findViewById<TextView>(R.id.tvCond)
            val state = row.findViewById<TextView>(R.id.tvState)
            val edit = row.findViewById<Button>(R.id.btnEdit)
            name.text = rule.name
            cond.text = "${rule.triggerLabel()} → ${rule.actionLabel(macroNames[rule.macroId])}"
            state.text = if (rule.enabled) "已启用 · 冷却 ${trim(rule.cooldown)} 秒" else "未启用"
            state.setTextColor(getColor(if (rule.enabled) R.color.success else R.color.muted))
            cb.isChecked = rule.enabled
            cb.setOnCheckedChangeListener { _, checked ->
                RulesRepository.setEnabled(rule.id, checked)
            }
            edit.setOnClickListener {
                DraftBus.rule = null
                DraftBus.wantTemplate = false
                startActivity(
                    Intent(this, RuleEditActivity::class.java)
                        .putExtra(RuleEditActivity.EXTRA_RULE_ID, rule.id)
                )
            }
            rulesContainer.addView(row)
        }
    }

    private fun renderMacros() {
        val inflater = LayoutInflater.from(this)
        macrosContainer.removeAllViews()
        val macros = MacrosRepository.all()
        tvMacrosEmpty.visibility = if (macros.isEmpty()) View.VISIBLE else View.GONE
        macros.forEach { macro ->
            val row = inflater.inflate(R.layout.item_macro, macrosContainer, false)
            row.findViewById<TextView>(R.id.tvName).text = macro.name
            row.findViewById<TextView>(R.id.tvMeta).text = macro.describe()
            row.findViewById<Button>(R.id.btnTest).setOnClickListener {
                AlertDialog.Builder(this)
                    .setTitle("测试动作")
                    .setMessage("会真的在当前屏幕上播放「${macro.name}」，请先切到目标界面。继续？")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("播放") { _, _ ->
                        val ok = MacroPlayer.play(macro, dryRun = false, source = "测试")
                        toast(if (ok) "开始播放「${macro.name}」" else "已有动作在播放")
                    }
                    .show()
            }
            row.findViewById<Button>(R.id.btnDelete).setOnClickListener {
                AlertDialog.Builder(this)
                    .setTitle("删除动作")
                    .setMessage("确定删除「${macro.name}」？引用它的规则会失效。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("删除") { _, _ -> MacrosRepository.delete(macro.id) }
                    .show()
            }
            macrosContainer.addView(row)
        }
    }

    private fun refreshLog() {
        if (!::tvLog.isInitialized) return
        val text = Logger.snapshot()
        if (text == tvLog.text?.toString()) return
        val atBottom = svLog.height > 0 &&
                svLog.scrollY + svLog.height >= tvLog.height - 8
        val oldY = svLog.scrollY
        tvLog.text = text
        svLog.post {
            if (atBottom) svLog.fullScroll(View.FOCUS_DOWN) else svLog.scrollTo(0, oldY)
        }
    }

    private fun openAccessibility() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            toast("在列表里找到「慧眼屏幕助手 · 点击服务」并打开")
        } catch (t: Throwable) {
            toast("打开无障碍设置失败：${t.message}")
        }
    }

    private fun openNotificationSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        } catch (_: Throwable) {
            toast("这台手机没有该设置页，请到系统设置里允许通知")
        }
    }

    private fun requestBatteryWhitelist() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            if (pm.isIgnoringBatteryOptimizations(packageName)) {
                toast("已经在电池白名单里，不用再设")
                return
            }
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                .setData(Uri.parse("package:$packageName"))
            startActivity(intent)
            toast("在弹窗里点「允许」，后台才不容易被杀")
        } catch (t: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                toast("在列表里找到本软件，设为「不优化」")
            } catch (_: Throwable) {
                toast("打开电池设置失败：${t.message}")
            }
        }
    }

    private fun showAdbHelp() {
        val commands = """
            连上电脑、手机打开 USB 调试后，可以这样快速授权：
            
            adb shell settings put secure enabled_accessibility_services com.huayan.screene/com.huayan.screene.access.EyeAccessibilityService
            adb shell settings put secure accessibility_enabled 1
            adb shell dumpsys deviceidle whitelist +com.huayan.screene
            
            说明：ADB 只是帮你省去手点设置，不是 root；点击本身仍由无障碍服务完成。部分品牌手机还会限制自启动，需要到「手机管家/自启动管理」里允许本软件。
        """.trimIndent()
        AlertDialog.Builder(this)
            .setTitle("ADB 快速授权")
            .setMessage(commands)
            .setNegativeButton("关闭", null)
            .setPositiveButton("复制命令") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("慧眼ADB", commands))
                toast("已复制，粘贴到电脑命令行执行")
            }
            .show()
    }

    private fun aboutText(): String {
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date())
        val version = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "1.3"
        } catch (t: Throwable) {
            "1.3"
        }
        return """
            慧眼屏幕助手 · 安卓版 v$version（$date）
            
            · 除「检查更新」会联网查询 GitHub / Gitee 的版本信息外，不联网、不上传屏幕。
            · 无 root：点击靠系统「无障碍服务」，取画面靠系统「屏幕捕获」授权。
            · 秒数规则只认数字后面带「秒」的倒计时，避免把血量、关卡号当秒数。
            · 没有多窗口/指定应用功能：规则作用于当前整块屏幕。
            · 录制动作是「在截图上点/划」来编排，不会真的操作目标应用；之后可和自动点击同时跑。
            · 屏幕捕获每次开机/停止后都要重新授权，这是安卓系统限制，不是软件问题。
            · 想长期挂机：关电池优化、允许通知、把屏幕休眠设长。
        """.trimIndent()
    }

    private fun trim(v: Float): String =
        if (v == v.toInt().toFloat()) v.toInt().toString() else v.toString()

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }
}
