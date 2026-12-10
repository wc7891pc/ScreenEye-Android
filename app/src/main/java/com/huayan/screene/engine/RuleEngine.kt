package com.huayan.screene.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.accessibilityservice.AccessibilityService
import com.huayan.screene.access.EyeAccessibilityService
import com.huayan.screene.access.InputExecutor
import com.huayan.screene.capture.Frame
import com.huayan.screene.capture.FrameSource
import com.huayan.screene.model.Macro
import com.huayan.screene.model.Rule
import com.huayan.screene.store.Logger
import com.huayan.screene.store.MacrosRepository
import com.huayan.screene.store.RulesRepository
import com.huayan.screene.util.PickBus
import com.huayan.screene.util.Prefs
import com.huayan.screene.util.TimerParser
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class RuleEngine(
    private val context: Context,
    private val frames: FrameSource,
) {
    @Volatile
    var isRunning: Boolean = false
        private set

    /** 采集长时间出不来画面时，交给 CaptureService 去重建虚拟屏幕。 */
    @Volatile
    var onStall: (() -> Unit)? = null

    private var thread: Thread? = null
    private var actions: ExecutorService? = null
    private val runtime = HashMap<String, RuntimeState>()
    private val templateCache = HashMap<String, Bitmap>()
    private val ocrCache = HashMap<String, OcrResult>()
    private var ocrFrameAt = -1L
    private var pickSince = 0L
    private var lastStaleWarn = 0L

    fun start() {
        if (isRunning) return
        runtime.clear()
        ocrCache.clear()
        ocrFrameAt = -1L
        pickSince = 0L
        lastStaleWarn = 0L
        isRunning = true
        actions = Executors.newSingleThreadExecutor { r -> Thread(r, "screene-actions").apply { isDaemon = true } }
        val t = Thread({ loop() }, "screene-engine")
        thread = t
        t.start()
        Logger.log("规则引擎开始：每 ${Prefs.scanMs} 毫秒扫描一次${if (Prefs.dryRun) " · 演练模式" else ""}")
    }

    fun stop() {
        if (!isRunning) return
        isRunning = false
        thread?.interrupt()
        thread = null
        actions?.shutdownNow()
        actions = null
        Logger.log("规则引擎已停止")
    }

    private fun loop() {
        while (isRunning) {
            val started = SystemClock.elapsedRealtime()
            try {
                tick()
            } catch (t: Throwable) {
                Logger.log("扫描异常：${t.message}")
            }
            val cost = SystemClock.elapsedRealtime() - started
            val wait = (Prefs.scanMs - cost).coerceAtLeast(80L)
            try {
                Thread.sleep(wait)
            } catch (_: InterruptedException) {
                break
            }
        }
    }

    private fun tick() {
        val frame = frames.latest ?: return
        val now = SystemClock.elapsedRealtime()
        if (PickBus.active) {
            // 取点 / 框选没走完就切走了的话，别让整条规则线一直被它挡住
            if (pickSince == 0L) pickSince = now
            if (now - pickSince < PICK_TIMEOUT_MS) return
            PickBus.reset()
            pickSince = 0L
            Logger.log("取点/框选超时，已自动恢复规则运行")
        } else {
            pickSince = 0L
        }

        val age = now - frame.at
        if (age > FRAME_MAX_AGE_MS) {
            if (now - lastStaleWarn > 8000L) {
                lastStaleWarn = now
                Logger.log("画面已 ${age / 1000} 秒没有更新，规则先等新画面")
            }
            if (age > FRAME_RECOVER_MS) onStall?.invoke()
            return
        }

        val rules = RulesRepository.all()
        val ids = rules.map { it.id }.toSet()
        runtime.keys.toList().filter { it !in ids }.forEach { runtime.remove(it) }

        for (rule in rules) {
            if (!rule.enabled) continue
            val st = runtime.getOrPut(rule.id) { RuntimeState() }
            if (st.signature != signature(rule)) {
                st.resetTimer()
                st.signature = signature(rule)
            }
            if (rule.maxRuns > 0 && st.count >= rule.maxRuns) continue
            val cooldownMs = (rule.cooldown.coerceAtLeast(0f) * 1000).toLong()
            if (SystemClock.elapsedRealtime() - st.lastFire < cooldownMs) continue
            try {
                processRule(rule, st, frame)
            } catch (t: Throwable) {
                Logger.log("规则「${rule.name}」处理失败：${t.message}")
            }
        }
    }

    /** 同一帧里相同区域只做一次 OCR，多条规则共用结果。 */
    private fun ocrOf(frame: Frame, region: com.huayan.screene.model.NormRect, crop: Bitmap): OcrResult {
        if (ocrFrameAt != frame.at) {
            ocrCache.clear()
            ocrFrameAt = frame.at
        }
        val key = "${region.left},${region.top},${region.right},${region.bottom}"
        return ocrCache.getOrPut(key) { OcrEngine.recognize(crop) }
    }

    private fun processRule(rule: Rule, st: RuntimeState, frame: Frame) {
        val region = rule.region
        val crop = frame.crop(region) ?: run {
            st.noteFrameSkip(rule)
            return
        }
        try {
            when (rule.trigger) {
                Rule.TRIGGER_TEXT -> {
                    val target = TextUtil.compact(rule.text)
                    if (target.isEmpty()) return
                    val ocr = ocrOf(frame, region, crop)
                    if (TextUtil.compact(ocr.text).contains(target)) {
                        val center = ocr.centerOfKeyword(rule.text)?.let { (cx, cy) ->
                            normFromCrop(cx, cy, crop, region)
                        }
                        fire(rule, st, "文字命中「${rule.text}」", center)
                    }
                }
                Rule.TRIGGER_TIMER -> {
                    val ocr = ocrOf(frame, region, crop)
                    val (value, why) = TimerParser.parse(ocr.text)
                    val now = SystemClock.elapsedRealtime()
                    if (value == null) {
                        st.timerMisses++
                        if (st.timerMisses >= 2) st.resetTimer()
                        if (why == TimerParser.NO_MARKER && now - st.lastMarkerWarn > 8000L) {
                            st.lastMarkerWarn = now
                            val shown = ocr.text.trim().take(28).ifBlank { "（没读到字）" }
                            Logger.log("规则「${rule.name}」：读到「$shown」里有数字，但数字后面没有「秒」或 S，不按秒数触发")
                        }
                        return
                    }
                    st.timerMisses = 0
                    if (st.timerValue == null || value != st.timerValue) {
                        st.timerValue = value
                        st.timerSince = now
                        return
                    }
                    if (now - st.timerSince >= (rule.timerSeconds.coerceAtLeast(0.2f) * 1000)) {
                        // 触发之后把计时重新归零：同一个数字一直停着不动，过一个周期也该能再触发，
                        // 不能像旧版那样一次之后就永久哑掉。
                        st.timerSince = now
                        fire(rule, st, "秒数停在 $value 超过 ${rule.timerSeconds} 秒", null)
                    }
                }
                Rule.TRIGGER_TEMPLATE -> {
                    val path = rule.templatePath ?: run {
                        st.noteWarn(rule, "还没有图案")
                        return
                    }
                    val template = loadTemplate(path) ?: run {
                        st.noteWarn(rule, "图案文件不见了")
                        return
                    }
                    val threshold = Prefs.threshold / 100.0
                    val match = TemplateMatcher.match(frame, region, template, threshold, Prefs.multiScale)
                    if (match != null) {
                        fire(rule, st, "图案命中（相似度 ${"%.2f".format(match.score)}）",
                            match.normX to match.normY)
                    }
                }
            }
        } finally {
            if (crop !== frame.bitmap) crop.recycle()
        }
    }

    /**
     * @return true 表示这一下真的执行了（或演练模式下算作命中）。
     * 只有执行成功才累加次数、记冷却，避免「命中过一次之后就一直静默」。
     */
    private fun fire(rule: Rule, st: RuntimeState, reason: String, matchCenter: Pair<Float, Float>?): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (Prefs.dryRun) {
            st.count++
            st.lastFire = now
            Logger.log("规则「${rule.name}」：$reason → 演练模式，不点击")
            return true
        }
        val desc: String? = when (rule.action) {
            Rule.ACTION_TAP -> {
                if (!rule.hasPoint) null
                else if (rule.pointPx >= 0 && rule.pointPy >= 0) "点击 (${rule.pointPx}, ${rule.pointPy})"
                else "点击 (${(rule.pointX * 100).toInt()}%, ${(rule.pointY * 100).toInt()}%)"
            }
            Rule.ACTION_MATCH -> {
                val c = matchCenter ?: if (rule.hasPoint) rule.pointX to rule.pointY else null
                if (c == null) null
                else if (!rule.hasPoint && rule.pointPx >= 0) "点击目标中心 (${rule.pointPx}, ${rule.pointPy})"
                else "点击目标中心 (${(c.first * 100).toInt()}%, ${(c.second * 100).toInt()}%)"
            }
            Rule.ACTION_MACRO -> {
                val macro = rule.macroId?.let { MacrosRepository.get(it) }
                if (macro == null) null else "播放动作「${macro.name}」"
            }
            Rule.ACTION_BACK -> "按返回键"
            Rule.ACTION_HOME -> "回主屏"
            else -> rule.action
        }
        if (desc == null) {
            val hint = when (rule.action) {
                Rule.ACTION_TAP -> "还没取点击位置"
                Rule.ACTION_MATCH -> "没有可点的目标中心"
                Rule.ACTION_MACRO -> "没有选动作"
                else -> "这个动作现在跑不了"
            }
            st.noteWarn(rule, "$reason，但$hint")
            return false
        }

        st.count++
        st.lastFire = now
        Logger.log("规则「${rule.name}」：$reason → $desc")

        val exec = actions ?: return true
        when (rule.action) {
            Rule.ACTION_TAP -> {
                exec.execute {
                    if (rule.pointPx >= 0 && rule.pointPy >= 0) InputExecutor.tapPx(rule.pointPx, rule.pointPy)
                    else InputExecutor.tap(rule.pointX, rule.pointY)
                }
            }
            Rule.ACTION_MATCH -> {
                val c = matchCenter
                exec.execute {
                    if (c != null) InputExecutor.tap(c.first, c.second)
                    else if (rule.pointPx >= 0 && rule.pointPy >= 0) InputExecutor.tapPx(rule.pointPx, rule.pointPy)
                    else InputExecutor.tap(rule.pointX, rule.pointY)
                }
            }
            Rule.ACTION_MACRO -> {
                val macro: Macro = rule.macroId?.let { MacrosRepository.get(it) } ?: return true
                exec.execute { MacroPlayer.play(macro, dryRun = false, source = "规则「${rule.name}」") }
            }
            Rule.ACTION_BACK -> exec.execute {
                InputExecutor.runBlocking {
                    EyeAccessibilityService.instance?.performGlobal(AccessibilityService.GLOBAL_ACTION_BACK) ?: false
                }
            }
            Rule.ACTION_HOME -> exec.execute {
                InputExecutor.runBlocking {
                    EyeAccessibilityService.instance?.performGlobal(AccessibilityService.GLOBAL_ACTION_HOME) ?: false
                }
            }
        }
        return true
    }

    fun recognizeOnce(rule: Rule): String {
        val frame = frames.latest ?: return "屏幕捕获没有运行，先点「开启屏幕捕获」"
        val region = rule.region
        val crop = frame.crop(region) ?: return "区域太小，框大一点"
        try {
            return when (rule.trigger) {
                Rule.TRIGGER_TEXT -> {
                    if (rule.text.isBlank()) return "先填要出现的文字"
                    val ocr = OcrEngine.recognize(crop)
                    val hit = TextUtil.compact(ocr.text).contains(TextUtil.compact(rule.text))
                    "读到「${ocr.text.trim().take(80)}」\n${if (hit) "✓ 能命中「${rule.text}」" else "✗ 没找到「${rule.text}」"}"
                }
                Rule.TRIGGER_TIMER -> {
                    val ocr = OcrEngine.recognize(crop)
                    val (value, why) = TimerParser.parse(ocr.text)
                    val shown = ocr.text.trim().take(60).ifBlank { "（空）" }
                    when {
                        value != null -> "读到「$shown」\n✓ 识别为 $value 秒"
                        why == TimerParser.NO_MARKER ->
                            "读到「$shown」\n✗ 有数字但没有「秒」或 S，不会触发。把区域拉大，把单位也框进来"
                        else -> "读到「$shown」\n✗ 没读到数字"
                    }
                }
                Rule.TRIGGER_TEMPLATE -> {
                    val path = rule.templatePath ?: return "先截取图案"
                    val template = loadTemplate(path) ?: return "图案文件不见了，重新截一次"
                    val m = TemplateMatcher.match(frame, region, template, Prefs.threshold / 100.0, Prefs.multiScale)
                    if (m == null) "相似度没到 ${Prefs.threshold}%，可以框小一点或重新截图案" else "✓ 命中，相似度 ${"%.2f".format(m.score)}"
                }
                else -> "未知触发"
            }
        } finally {
            if (crop !== frame.bitmap) crop.recycle()
        }
    }

    private fun loadTemplate(path: String): Bitmap? {
        templateCache[path]?.let { if (!it.isRecycled) return it }
        val bmp = try {
            BitmapFactory.decodeFile(File(path).absolutePath)
        } catch (_: Throwable) {
            null
        }
        if (bmp != null) templateCache[path] = bmp
        return bmp
    }

    private fun normFromCrop(x: Float, y: Float, crop: Bitmap, region: com.huayan.screene.model.NormRect): Pair<Float, Float> {
        val nx = region.left + (x / crop.width) * region.width
        val ny = region.top + (y / crop.height) * region.height
        return nx.coerceIn(0f, 1f) to ny.coerceIn(0f, 1f)
    }

    private fun signature(rule: Rule): String =
        "${rule.trigger}|${rule.region}|${rule.text}|${rule.timerSeconds}|${rule.templatePath}"

    private class RuntimeState {
        var count = 0
        var lastFire = 0L
        var timerValue: Int? = null
        var timerSince = 0L
        var timerMisses = 0
        var signature = ""
        var lastMarkerWarn = 0L
        var lastSkipWarn = 0L
        var frameSkips = 0

        fun resetTimer() {
            timerValue = null
            timerSince = 0L
            timerMisses = 0
        }

        /** 同一个问题 8 秒内只提示一次，别把日志刷满。 */
        fun noteWarn(rule: Rule, message: String) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastSkipWarn < 8000L) return
            lastSkipWarn = now
            Logger.log("规则「${rule.name}」：$message")
        }

        fun noteFrameSkip(rule: Rule) {
            frameSkips++
            if (frameSkips % 20 == 1) noteWarn(rule, "这一帧取不出识别区域，可能是画面还没出或区域太小")
        }
    }

    companion object {
        /** 画面超过这个时间没更新就先不判，避免拿旧画面乱点。 */
        private const val FRAME_MAX_AGE_MS = 8000L

        /** 更久还没画面就请采集端重建虚拟屏幕。 */
        private const val FRAME_RECOVER_MS = 12000L

        /** 取点 / 框选卡住的兜底时间。 */
        private const val PICK_TIMEOUT_MS = 180_000L
    }
}