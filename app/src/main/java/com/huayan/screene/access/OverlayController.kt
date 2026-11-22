package com.huayan.screene.access

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.huayan.screene.capture.Frame
import com.huayan.screene.model.NormRect
import com.huayan.screene.store.Logger
import com.huayan.screene.util.PickBus
import com.huayan.screene.util.PickResult
import com.huayan.screene.util.ScreenUtil

object OverlayController {
    private var service: AccessibilityService? = null
    private var root: View? = null
    private var chip: View? = null
    private var wm: WindowManager? = null

    fun attach(service: AccessibilityService) {
        this.service = service
        wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    }

    fun releaseAll() {
        removeRoot()
        removeChip()
        service = null
        wm = null
    }

    /** 选完区域/位置后挂一个可点的小条，用户点它即可回到规则编辑页（避开后台启动限制）。 */
    fun showReturnChip(context: Context, value: String, onClick: () -> Unit) {
        val w = wm ?: return
        removeChip()
        val ctx = context
        val bar = TextView(ctx).apply {
            text = value
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(0xFFE6F1FF.toInt())
            setPadding(
                ScreenUtil.dp(ctx, 18f), ScreenUtil.dp(ctx, 10f),
                ScreenUtil.dp(ctx, 18f), ScreenUtil.dp(ctx, 10f)
            )
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = ScreenUtil.dp(ctx, 24f).toFloat()
                setColor(0xFF0E1B2E.toInt())
                setStroke(ScreenUtil.dp(ctx, 1f), 0xFF22D3EE.toInt())
            }
            isClickable = true
            isFocusable = true
        }
        bar.setOnClickListener {
            // 先带着这层可见窗口去拉起界面，成功后再移除，避免后台启动被系统拦掉
            onClick()
            bar.postDelayed({
                if (chip === bar) {
                    removeChip()
                    com.huayan.screene.util.ReturnNotice.show(ctx)
                }
            }, 1300)
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            android.graphics.PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        params.y = ScreenUtil.dp(ctx, 110f)
        try {
            w.addView(bar, params)
            chip = bar
        } catch (t: Throwable) {
            Logger.log("返回提示条失败：${t.message}")
            onClick()
        }
    }

    fun dismissChip() {
        removeChip()
    }

    private fun removeChip() {
        val c = chip ?: return
        try {
            wm?.removeView(c)
        } catch (_: Throwable) {
        }
        chip = null
    }

    private fun removeRoot() {
        val r = root ?: return
        try {
            wm?.removeView(r)
        } catch (_: Throwable) {
        }
        root = null
    }

    private fun addFullScreen(view: View) {
        val w = wm ?: return
        if (root != null) removeRoot()
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                    or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            android.graphics.PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            params.setFitInsetsTypes(0)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        w.addView(view, params)
        root = view
    }

    fun pickRegion(svc: AccessibilityService, frame: Frame?, onDone: (PickResult) -> Unit) {
        if (root != null) {
            onDone(PickResult.Cancel)
            return
        }
        removeChip()
        val size = ScreenUtil.screenSize(svc)
        val ctx = svc
        val container = FrameLayout(ctx)
        container.setBackgroundColor(Color.TRANSPARENT)

        val text = instruction(ctx, "拖动框出识别区域，松手后点「确定」\n框得越小，识别越快越准")
        val regionView = RegionView(ctx, size.x, size.y)
        container.addView(regionView, FrameLayout.LayoutParams(-1, -1))

        val topParams = FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        topParams.topMargin = ScreenUtil.dp(ctx, 54f)
        container.addView(text, topParams)

        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(ScreenUtil.dp(ctx, 10f), ScreenUtil.dp(ctx, 10f), ScreenUtil.dp(ctx, 10f), ScreenUtil.dp(ctx, 10f))
        }
        val barParams = FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM)
        barParams.bottomMargin = ScreenUtil.dp(ctx, 36f)
        container.addView(bar, barParams)

        val btnCancel = pill(ctx, "取消", 0xFF1F2A3D.toInt(), 0xFFE6F1FF.toInt())
        val btnReset = pill(ctx, "重选", 0xFF1F2A3D.toInt(), 0xFFE6F1FF.toInt())
        val btnOk = pill(ctx, "确定", 0xFF22D3EE.toInt(), 0xFF001018.toInt())
        btnOk.isEnabled = false
        btnOk.alpha = 0.5f

        btnCancel.setOnClickListener {
            removeRoot()
            onDone(PickResult.Cancel)
        }
        btnReset.setOnClickListener {
            regionView.reset()
            btnOk.isEnabled = false
            btnOk.alpha = 0.5f
            text.text = "拖动框出识别区域，松手后点「确定」\n框得越小，识别越快越准"
        }
        btnOk.setOnClickListener {
            val rect = regionView.screenRect() ?: return@setOnClickListener
            removeRoot()
            onDone(PickResult.Region(rect, frame?.bitmap))
        }
        regionView.onChanged = { local ->
            if (local != null && local.width() > 8 && local.height() > 8) {
                btnOk.isEnabled = true
                btnOk.alpha = 1f
                text.text = "已框选 ${local.width().toInt()} × ${local.height().toInt()}\n松手后可重拖，或点「确定」"
            }
        }

        bar.addView(btnCancel, weightParams(ctx, 0.9f, 44))
        bar.addView(btnReset, weightParams(ctx, 0.9f, 44))
        bar.addView(btnOk, weightParams(ctx, 1.2f, 44))

        addFullScreen(container)
        Logger.log("框选遮罩已显示")
    }

    fun pickPoint(svc: AccessibilityService, onDone: (PickResult) -> Unit) {
        if (root != null) {
            onDone(PickResult.Cancel)
            return
        }
        removeChip()
        val size = ScreenUtil.screenSize(svc)
        val ctx = svc
        val container = FrameLayout(ctx)
        val pointView = PointView(ctx, size.x, size.y)
        container.addView(pointView, FrameLayout.LayoutParams(-1, -1))

        val text = instruction(ctx, "在目标界面点一下要点击的位置\n然后点「确定」")
        val topParams = FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        topParams.topMargin = ScreenUtil.dp(ctx, 54f)
        container.addView(text, topParams)

        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(ScreenUtil.dp(ctx, 10f), ScreenUtil.dp(ctx, 10f), ScreenUtil.dp(ctx, 10f), ScreenUtil.dp(ctx, 10f))
        }
        val barParams = FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM)
        barParams.bottomMargin = ScreenUtil.dp(ctx, 36f)
        container.addView(bar, barParams)

        val btnCancel = pill(ctx, "取消", 0xFF1F2A3D.toInt(), 0xFFE6F1FF.toInt())
        val btnOk = pill(ctx, "确定", 0xFF22D3EE.toInt(), 0xFF001018.toInt())
        btnOk.isEnabled = false
        btnOk.alpha = 0.5f

        btnCancel.setOnClickListener {
            removeRoot()
            onDone(PickResult.Cancel)
        }
        btnOk.setOnClickListener {
            val p = pointView.screenPoint() ?: return@setOnClickListener
            val px = pointView.screenPointPx()
            removeRoot()
            onDone(PickResult.Point(p.first, p.second, px?.first ?: -1, px?.second ?: -1))
        }
        pointView.onChanged = { p ->
            if (p != null) {
                btnOk.isEnabled = true
                btnOk.alpha = 1f
                text.text = "已选 (${p.first.toInt()}, ${p.second.toInt()})\n点「确定」就用这个位置"
            }
        }

        bar.addView(btnCancel, weightParams(ctx, 1f, 44))
        bar.addView(btnOk, weightParams(ctx, 1f, 44))
        addFullScreen(container)
        Logger.log("取点遮罩已显示")
    }

    private fun weightParams(ctx: Context, weight: Float, heightDp: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, ScreenUtil.dp(ctx, heightDp.toFloat()), weight).apply {
            marginStart = ScreenUtil.dp(ctx, 5f)
            marginEnd = ScreenUtil.dp(ctx, 5f)
        }

    private fun instruction(ctx: Context, value: String): TextView = TextView(ctx).apply {
        text = value
        setTextColor(0xFFE6F1FF.toInt())
        textSize = 13f
        gravity = Gravity.CENTER
        setPadding(ScreenUtil.dp(ctx, 16f), ScreenUtil.dp(ctx, 10f), ScreenUtil.dp(ctx, 16f), ScreenUtil.dp(ctx, 10f))
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = ScreenUtil.dp(ctx, 12f).toFloat()
            setColor(0xE6121B2E.toInt())
            setStroke(ScreenUtil.dp(ctx, 1f), 0xFF24324A.toInt())
        }
    }

    private fun pill(ctx: Context, value: String, bg: Int, fg: Int): TextView = TextView(ctx).apply {
        text = value
        textSize = 14f
        gravity = Gravity.CENTER
        setTextColor(fg)
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = ScreenUtil.dp(ctx, 12f).toFloat()
            setColor(bg)
        }
        isClickable = true
    }
}

private class RegionView(
    context: Context,
    private val screenW: Int,
    private val screenH: Int,
) : View(context) {
    private val dim = Paint().apply { color = 0xA6000000.toInt() }
    private val border = Paint().apply {
        color = 0xFF22D3EE.toInt()
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
    }
    private val fill = Paint().apply { color = 0x3322D3EE }
    private var startX = 0f
    private var startY = 0f
    private var curX = 0f
    private var curY = 0f
    private var dragging = false
    private var rect: RectF? = null
    var onChanged: ((RectF?) -> Unit)? = null

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val r = rect
        if (r == null) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dim)
            return
        }
        canvas.drawRect(0f, 0f, width.toFloat(), r.top, dim)
        canvas.drawRect(0f, r.bottom, width.toFloat(), height.toFloat(), dim)
        canvas.drawRect(0f, r.top, r.left, r.bottom, dim)
        canvas.drawRect(r.right, r.top, width.toFloat(), r.bottom, dim)
        canvas.drawRect(r, fill)
        canvas.drawRect(r, border)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.x
                startY = event.y
                curX = startX
                curY = startY
                dragging = true
                rect = null
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging) {
                    curX = event.x
                    curY = event.y
                    rect = normalizedRect()
                    onChanged?.invoke(rect)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    dragging = false
                    rect = normalizedRect()
                    onChanged?.invoke(rect)
                    invalidate()
                }
                return true
            }
        }
        return true
    }

    private fun normalizedRect(): RectF? {
        val l = minOf(startX, curX)
        val t = minOf(startY, curY)
        val r = maxOf(startX, curX)
        val b = maxOf(startY, curY)
        if (r - l < 12 || b - t < 12) return null
        return RectF(l, t, r, b)
    }

    fun reset() {
        rect = null
        dragging = false
        invalidate()
        onChanged?.invoke(null)
    }

    fun screenRect(): NormRect? {
        val local = rect ?: return null
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        val l = (loc[0] + local.left) / screenW.toFloat()
        val t = (loc[1] + local.top) / screenH.toFloat()
        val r = (loc[0] + local.right) / screenW.toFloat()
        val b = (loc[1] + local.bottom) / screenH.toFloat()
        return NormRect(
            l.coerceIn(0f, 1f), t.coerceIn(0f, 1f),
            r.coerceIn(0f, 1f), b.coerceIn(0f, 1f)
        )
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density
}

private class PointView(
    context: Context,
    private val screenW: Int,
    private val screenH: Int,
) : View(context) {
    private val dim = Paint().apply { color = 0x66000000 }
    private val cross = Paint().apply {
        color = 0xFF22D3EE.toInt()
        strokeWidth = dp(2f)
        style = Paint.Style.STROKE
    }
    private val dot = Paint().apply { color = 0xFF22D3EE.toInt() }
    private var px = -1f
    private var py = -1f
    var onChanged: ((Pair<Float, Float>?) -> Unit)? = null

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dim)
        if (px >= 0 && py >= 0) {
            val r = dp(26f)
            canvas.drawCircle(px, py, r, cross)
            canvas.drawCircle(px, py, dp(4f), dot)
            canvas.drawLine(px - r * 1.7f, py, px + r * 1.7f, py, cross)
            canvas.drawLine(px, py - r * 1.7f, px, py + r * 1.7f, cross)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                px = event.x
                py = event.y
                invalidate()
                onChanged?.invoke(screenPoint())
                return true
            }
            MotionEvent.ACTION_UP -> {
                px = event.x
                py = event.y
                invalidate()
                onChanged?.invoke(screenPoint())
                return true
            }
        }
        return true
    }

    fun screenPoint(): Pair<Float, Float>? {
        if (px < 0 || py < 0) return null
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        val sx = (loc[0] + px) / screenW.toFloat()
        val sy = (loc[1] + py) / screenH.toFloat()
        return sx.coerceIn(0f, 1f) to sy.coerceIn(0f, 1f)
    }

    /** 取点当时的屏幕绝对像素，点击时直接用，避免屏幕尺寸变化导致偏移。 */
    fun screenPointPx(): Pair<Int, Int>? {
        if (px < 0 || py < 0) return null
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        val sx = (loc[0] + px).coerceIn(0f, screenW - 1f)
        val sy = (loc[1] + py).coerceIn(0f, screenH - 1f)
        return sx.toInt() to sy.toInt()
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density
}
