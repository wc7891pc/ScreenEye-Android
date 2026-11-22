package com.huayan.screene.access

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.huayan.screene.capture.CaptureBus
import com.huayan.screene.model.Macro
import com.huayan.screene.model.MacroStep
import com.huayan.screene.store.Logger
import com.huayan.screene.store.MacrosRepository
import com.huayan.screene.store.RulesRepository
import com.huayan.screene.ui.RecordOverlayView
import com.huayan.screene.util.ScreenUtil
import kotlin.math.abs
import kotlin.math.min

/**
 * 授权屏幕捕获后出现在屏幕上的悬浮控制条：
 * 开始/停止规则、勾选要运行的规则、录制动作、完成录制。
 * 全部用无障碍悬浮层，不需要额外申请「显示在其他应用上层」权限。
 */
object FloatingPanelController {

    private const val BG = 0xF20E1B2E.toInt()
    private const val BORDER = 0xFF1F2A3D.toInt()
    private const val ACCENT = 0xFF22D3EE.toInt()
    private const val TEXT = 0xFFE6F1FF.toInt()
    private const val MUTED = 0xFF8FA3BF.toInt()
    private const val DARK = 0xFF001018.toInt()

    private var svc: AccessibilityService? = null
    private var wm: WindowManager? = null
    private val handler = Handler(Looper.getMainLooper())

    private var bubble: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var panel: View? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var panelHeader: View? = null
    private var recorder: View? = null
    private var recordBar: View? = null
    private var recordBarParams: WindowManager.LayoutParams? = null
    private var logWindow: View? = null
    private var logParams: WindowManager.LayoutParams? = null
    private var logText: TextView? = null
    private var logScroll: ScrollView? = null
    private var logTicking = false
    private var logHeader: View? = null

    private var rulesBox: LinearLayout? = null
    private var statusText: TextView? = null
    private var runButton: TextView? = null
    private var recordButton: TextView? = null
    private var barCount: TextView? = null
    private var overlay: RecordOverlayView? = null
    private var shot: Bitmap? = null

    private val steps = mutableListOf<MacroStep>()
    private var rulesSignature = ""
    private var ticking = false

    private val ticker = object : Runnable {
        override fun run() {
            refreshPanelState()
            if (ticking) handler.postDelayed(this, 800)
        }
    }

    private val logTicker = object : Runnable {
        override fun run() {
            refreshLogWindow()
            if (logTicking) handler.postDelayed(this, 800)
        }
    }

    fun attach(service: AccessibilityService) {
        svc = service
        wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        if (CaptureBus.service != null) show()
    }

    fun show() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { show() }
            return
        }
        val service = svc ?: return
        if (bubble != null) return
        try {
            addBubble(service)
        } catch (t: Throwable) {
            Logger.log("悬浮面板显示失败：${t.message}")
        }
    }

    fun hideAll() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { hideAll() }
            return
        }
        removePanel()
        removeRecorder()
        removeLog()
        removeView(bubble, bubbleParams)
        bubble = null
        bubbleParams = null
        ticking = false
        handler.removeCallbacks(ticker)
    }

    // ---------------- 收起状态的小圆球 ----------------

    private fun addBubble(ctx: Context) {
        val dot = TextView(ctx).apply {
            text = "慧眼"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(DARK)
            background = rounded(ACCENT, 26f, ctx, null)
            isClickable = true
        }
        val size = ScreenUtil.dp(ctx, 56f)
        val params = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = ScreenUtil.dp(ctx, 12f)
            y = ScreenUtil.dp(ctx, 150f)
        }
        makeDraggable(dot, params) { openPanel() }
        wm?.addView(dot, params)
        bubble = dot
        bubbleParams = params
    }

    private fun openPanel() {
        val ctx = svc ?: return
        if (panel != null) return
        removeView(bubble, bubbleParams)
        bubble = null
        bubbleParams = null
        try {
            val view = buildPanel(ctx)
            val params = WindowManager.LayoutParams(
                ScreenUtil.dp(ctx, 280f),
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = ScreenUtil.dp(ctx, 10f)
                y = ScreenUtil.dp(ctx, 90f)
            }
            wm?.addView(view, params)
            panel = view
            panelParams = params
            panelHeader?.let { makeDraggable(it, params, null) }
            startTicking()
        } catch (t: Throwable) {
            Logger.log("打开悬浮面板失败：${t.message}")
            show()
        }
    }

    private fun buildPanel(ctx: Context): View {
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 12f), dp(ctx, 10f), dp(ctx, 12f), dp(ctx, 12f))
            background = rounded(BG, 14f, ctx, BORDER)
        }

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(ctx).apply {
            text = "慧眼控制"
            textSize = 14f
            setTextColor(ACCENT)
            setTypeface(null, android.graphics.Typeface.BOLD)
        }
        header.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val collapse = TextView(ctx).apply {
            text = "收起"
            textSize = 12f
            setTextColor(MUTED)
            setPadding(dp(ctx, 8f), dp(ctx, 4f), 0, dp(ctx, 4f))
            isClickable = true
            setOnClickListener { closePanel() }
        }
        header.addView(collapse)
        card.addView(header)
        panelHeader = title

        statusText = TextView(ctx).apply {
            text = "正在读取状态…"
            textSize = 11f
            setTextColor(MUTED)
            setPadding(0, dp(ctx, 6f), 0, dp(ctx, 6f))
        }
        card.addView(statusText)

        card.addView(label(ctx, "要运行的规则（可多选）"))
        val scroll = ScrollView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 150f))
            isFillViewport = false
        }
        rulesBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(rulesBox)
        card.addView(scroll)

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(ctx, 8f), 0, 0)
        }
        runButton = pill(ctx, "开始运行", ACCENT, DARK).apply {
            setOnClickListener { toggleRun() }
        }
        recordButton = pill(ctx, "录制动作", BORDER, TEXT).apply {
            setOnClickListener { beginRecording() }
        }
        val logButton = pill(ctx, "日志", BORDER, TEXT).apply {
            setOnClickListener { openLog() }
        }
        row.addView(runButton, LinearLayout.LayoutParams(0, dp(ctx, 40f), 1.15f).apply { rightMargin = dp(ctx, 6f) })
        row.addView(recordButton, LinearLayout.LayoutParams(0, dp(ctx, 40f), 1f).apply { rightMargin = dp(ctx, 6f) })
        row.addView(logButton, LinearLayout.LayoutParams(0, dp(ctx, 40f), 0.72f))
        card.addView(row)

        rebuildRuleRows(ctx, force = true)
        refreshPanelState()
        return card
    }

    private fun closePanel() {
        removePanel()
        show()
    }

    private fun removePanel() {
        removeView(panel, panelParams)
        panel = null
        panelParams = null
        rulesBox = null
        panelHeader = null
        statusText = null
        runButton = null
        recordButton = null
        ticking = false
        handler.removeCallbacks(ticker)
    }

    private fun startTicking() {
        if (ticking) return
        ticking = true
        handler.post(ticker)
    }

    private fun refreshPanelState() {
        val status = statusText ?: return
        val ctx = svc ?: return
        val capture = CaptureBus.service
        val running = capture?.engine?.isRunning == true
        val enabled = RulesRepository.all().count { it.enabled }
        status.text = when {
            capture == null -> "屏幕捕获未运行"
            running -> "捕获中 · 规则运行中 · 已选 $enabled 条"
            else -> "捕获中 · 规则已停止 · 已选 $enabled 条"
        }
        runButton?.text = if (running) "停止运行" else "开始运行"
        runButton?.background = if (running) rounded(0xFFB23A48.toInt(), 10f, ctx, null)
        else rounded(ACCENT, 10f, ctx, null)
        rebuildRuleRows(ctx, force = false)
    }

    private fun rebuildRuleRows(ctx: Context, force: Boolean) {
        val box = rulesBox ?: return
        val rules = RulesRepository.all()
        val sig = rules.joinToString("|") { "${it.id}:${it.enabled}:${it.name}:${it.trigger}" }
        if (!force && sig == rulesSignature) return
        rulesSignature = sig
        box.removeAllViews()
        if (rules.isEmpty()) {
            box.addView(label(ctx, "还没有规则，去 App 里新建一条"))
            return
        }
        for (r in rules) {
            val cb = CheckBox(ctx).apply {
                text = "${r.name.ifBlank { "未命名规则" }}  ·  ${triggerLabel(r.trigger)}"
                textSize = 12f
                setTextColor(TEXT)
                isChecked = r.enabled
                setPadding(0, 0, 0, 0)
            }
            cb.setOnCheckedChangeListener { _, checked ->
                RulesRepository.setEnabled(r.id, checked)
            }
            box.addView(cb)
        }
    }

    private fun triggerLabel(trigger: String): String = when (trigger) {
        "timer" -> "秒数"
        "template" -> "图案"
        else -> "文字"
    }

    private fun toggleRun() {
        val capture = CaptureBus.service ?: run {
            toast("屏幕捕获还没起来，先回 App 开启")
            return
        }
        if (capture.engine.isRunning) {
            capture.stopEngine()
            toast("已停止规则")
        } else {
            if (RulesRepository.all().none { it.enabled }) {
                toast("先在上面勾选至少一条规则")
                return
            }
            if (EyeAccessibilityService.instance == null) {
                toast("无障碍服务没连上，无法点击")
                return
            }
            capture.startEngine()
            toast("已开始运行")
        }
        refreshPanelState()
    }

    // ---------------- 日志窗口 ----------------

    private fun openLog() {
        val ctx = svc ?: return
        if (logWindow != null) return
        removePanel()
        try {
            val win = buildLogWindow(ctx)
            val params = WindowManager.LayoutParams(
                dp(ctx, 300f),
                dp(ctx, 320f),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = dp(ctx, 10f)
                y = dp(ctx, 80f)
            }
            wm?.addView(win, params)
            logWindow = win
            logParams = params
            logHeader?.let { makeDraggable(it, params, null) }
            refreshLogWindow()
            logTicking = true
            handler.post(logTicker)
        } catch (t: Throwable) {
            Logger.log("打开日志窗口失败：${t.message}")
            show()
        }
    }

    private fun buildLogWindow(ctx: Context): View {
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 12f), dp(ctx, 10f), dp(ctx, 12f), dp(ctx, 12f))
            background = rounded(BG, 14f, ctx, BORDER)
        }

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(ctx).apply {
            text = "运行日志"
            textSize = 14f
            setTextColor(ACCENT)
            setTypeface(null, android.graphics.Typeface.BOLD)
        }
        header.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val clear = TextView(ctx).apply {
            text = "清空"
            textSize = 12f
            setTextColor(MUTED)
            setPadding(dp(ctx, 8f), dp(ctx, 4f), dp(ctx, 8f), dp(ctx, 4f))
            isClickable = true
            setOnClickListener {
                Logger.clear()
                logText?.text = "（日志已清空）"
            }
        }
        val close = TextView(ctx).apply {
            text = "关闭"
            textSize = 12f
            setTextColor(MUTED)
            setPadding(dp(ctx, 8f), dp(ctx, 4f), 0, dp(ctx, 4f))
            isClickable = true
            setOnClickListener { closeLog() }
        }
        header.addView(clear)
        header.addView(close)
        card.addView(header)

        val scroll = ScrollView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            setPadding(0, dp(ctx, 6f), 0, 0)
            isFillViewport = false
        }
        val body = TextView(ctx).apply {
            text = Logger.snapshot().ifBlank { "（还没有日志）" }
            textSize = 10.5f
            setTextColor(MUTED)
            typeface = android.graphics.Typeface.MONOSPACE
            setPadding(0, dp(ctx, 4f), 0, dp(ctx, 4f))
        }
        scroll.addView(body, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT
        ))
        card.addView(scroll)

        logText = body
        logScroll = scroll
        logHeader = title
        card.post {
            scroll.fullScroll(View.FOCUS_DOWN)
        }
        return card
    }

    private fun refreshLogWindow() {
        val tv = logText ?: return
        val sv = logScroll ?: return
        val text = Logger.snapshot().ifBlank { "（还没有日志）" }
        if (text == tv.text?.toString()) return
        val atBottom = sv.height > 0 && sv.scrollY + sv.height >= tv.height - 8
        val oldY = sv.scrollY
        tv.text = text
        sv.post {
            if (atBottom) sv.fullScroll(View.FOCUS_DOWN) else sv.scrollTo(0, oldY)
        }
    }

    private fun closeLog() {
        removeLog()
        show()
    }

    private fun removeLog() {
        logTicking = false
        handler.removeCallbacks(logTicker)
        removeView(logWindow, logParams)
        logWindow = null
        logParams = null
        logHeader = null
        logText = null
        logScroll = null
    }

    // ---------------- 录制动作 ----------------

    private fun beginRecording() {
        val ctx = svc ?: return
        if (CaptureBus.service == null) {
            toast("先开启屏幕捕获，再来录动作")
            return
        }
        removePanel()
        removeLog()
        removeView(bubble, bubbleParams)
        bubble = null
        steps.clear()
        handler.postDelayed({
            val latest = CaptureBus.service?.frameSource?.latest
            val copy = try {
                latest?.bitmap?.copy(Bitmap.Config.ARGB_8888, false)
            } catch (_: Throwable) {
                null
            }
            if (copy == null) {
                toast("没拿到画面，稍后再试一次")
                show()
                return@postDelayed
            }
            try {
                showRecorder(ctx, copy)
            } catch (t: Throwable) {
                Logger.log("录制悬浮层失败：${t.message}")
                toast("录制层打不开：${t.message}")
                show()
            }
        }, 350L)
    }

    private fun showRecorder(ctx: Context, bitmap: Bitmap) {
        shot?.recycle()
        shot = bitmap

        val root = FrameLayout(ctx).apply { setBackgroundColor(Color.BLACK) }
        val image = ImageView(ctx).apply {
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        root.addView(image, FrameLayout.LayoutParams(-1, -1))
        val view = RecordOverlayView(ctx)
        root.addView(view, FrameLayout.LayoutParams(-1, -1))
        overlay = view
        view.onStep = { step ->
            if (steps.size >= 60) {
                toast("一步最多 60 个动作")
            } else {
                steps.add(step)
                view.setSteps(steps)
                updateBarCount()
            }
        }
        root.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            val vw = (r - l).toFloat()
            val vh = (b - t).toFloat()
            if (vw <= 0f || vh <= 0f) return@addOnLayoutChangeListener
            val scale = min(vw / bitmap.width, vh / bitmap.height)
            val dw = bitmap.width * scale
            val dh = bitmap.height * scale
            val left = (vw - dw) / 2f
            val top = (vh - dh) / 2f
            view.setImageRect(RectF(left, top, left + dw, top + dh), bitmap.width, bitmap.height)
            view.setSteps(steps)
        }

        val params = WindowManager.LayoutParams(
            -1, -1,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                    or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.OPAQUE
        ).apply { gravity = Gravity.TOP or Gravity.START }
        wm?.addView(root, params)
        recorder = root

        showRecordBar(ctx)
    }

    private fun showRecordBar(ctx: Context) {
        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 10f), dp(ctx, 8f), dp(ctx, 10f), dp(ctx, 10f))
            background = rounded(BG, 14f, ctx, BORDER)
        }
        barCount = TextView(ctx).apply {
            text = "已记录 0 步 · 在截图上点一下或划一下"
            textSize = 11f
            setTextColor(MUTED)
        }
        bar.addView(barCount)

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(ctx, 6f), 0, 0)
        }
        fun small(text: String, bg: Int, fg: Int, action: () -> Unit): TextView =
            pill(ctx, text, bg, fg, 36).apply { setOnClickListener { action() } }

        row.addView(small("撤销", BORDER, TEXT) { undoStep() }, weight(ctx, 1f, 36))
        row.addView(small("＋等1秒", BORDER, TEXT) { addWait() }, weight(ctx, 1f, 36))
        row.addView(small("完成录制", ACCENT, DARK) { finishRecording() }, weight(ctx, 1.2f, 36))
        row.addView(small("取消", BORDER, MUTED) { cancelRecording() }, weight(ctx, 0.8f, 36))
        bar.addView(row)

        val params = WindowManager.LayoutParams(
            ScreenUtil.dp(ctx, 320f),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = ScreenUtil.dp(ctx, 28f)
        }
        wm?.addView(bar, params)
        recordBar = bar
        recordBarParams = params
    }

    private fun undoStep() {
        if (steps.isEmpty()) {
            toast("还没有可撤销的步骤")
            return
        }
        steps.removeAt(steps.size - 1)
        overlay?.setSteps(steps)
        updateBarCount()
    }

    private fun addWait() {
        if (steps.size >= 60) {
            toast("一步最多 60 个动作")
            return
        }
        steps.add(MacroStep(type = MacroStep.TYPE_WAIT, waitMs = 1000))
        overlay?.setSteps(steps)
        updateBarCount()
    }

    private fun updateBarCount() {
        barCount?.text = "已记录 ${steps.size} 步 · ${steps.lastOrNull()?.describe() ?: "在截图上点一下或划一下"}"
    }

    private fun finishRecording() {
        if (steps.isEmpty()) {
            toast("还没记录动作，先在截图上点一下")
            return
        }
        val name = "悬浮录制 ${MacrosRepository.all().size + 1}"
        val macro = Macro(name = name, steps = steps.toMutableList())
        MacrosRepository.upsert(macro)
        Logger.log("动作「$name」已保存，${steps.size} 步（来自悬浮面板）")
        toast("已保存「$name」，共 ${steps.size} 步")
        closeRecorder()
        show()
    }

    private fun cancelRecording() {
        toast("已取消本次录制")
        closeRecorder()
        show()
    }

    private fun closeRecorder() {
        removeView(recordBar, recordBarParams)
        recordBar = null
        recordBarParams = null
        removeView(recorder, null)
        recorder = null
        barCount = null
        overlay = null
        steps.clear()
        shot?.recycle()
        shot = null
    }

    private fun removeRecorder() {
        closeRecorder()
    }

    // ---------------- 基础工具 ----------------

    private fun toast(message: String) {
        val ctx = svc ?: return
        try {
            Toast.makeText(ctx, message, Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
        }
    }

    private fun removeView(view: View?, params: WindowManager.LayoutParams?) {
        if (view == null) return
        try {
            wm?.removeView(view)
        } catch (_: Throwable) {
        }
    }

    private fun dp(ctx: Context, value: Float): Int = ScreenUtil.dp(ctx, value)

    private fun label(ctx: Context, text: String): TextView = TextView(ctx).apply {
        this.text = text
        textSize = 11f
        setTextColor(MUTED)
        setPadding(0, dp(ctx, 6f), 0, dp(ctx, 4f))
    }

    private fun weight(ctx: Context, ratio: Float, heightDp: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, ScreenUtil.dp(ctx, heightDp.toFloat()), ratio).apply {
            rightMargin = ScreenUtil.dp(ctx, 5f)
        }

    private fun pill(ctx: Context, text: String, bg: Int, fg: Int, heightDp: Int = 40): TextView =
        TextView(ctx).apply {
            this.text = text
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(fg)
            background = rounded(bg, 10f, ctx, if (bg == BORDER) BORDER else null)
            isClickable = true
        }

    private fun rounded(fill: Int, radius: Float, ctx: Context, stroke: Int?): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(ctx, radius).toFloat()
            setColor(fill)
            if (stroke != null) setStroke(ScreenUtil.dp(ctx, 1f), stroke)
        }

    /** 按住拖动窗口，松手时位移很小则视为点击。 */
    private fun makeDraggable(view: View, params: WindowManager.LayoutParams, onTap: (() -> Unit)?) {
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        view.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - downX).toInt()
                    val dy = (e.rawY - downY).toInt()
                    if (abs(dx) > dp(view.context, 6f) || abs(dy) > dp(view.context, 6f)) moved = true
                    if (moved) {
                        params.x = startX + dx
                        params.y = startY + dy
                        try {
                            wm?.updateViewLayout(v, params)
                        } catch (_: Throwable) {
                        }
                    }
                    moved
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        v.performClick()
                        onTap?.invoke()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> true
                else -> true
            }
        }
    }
}
