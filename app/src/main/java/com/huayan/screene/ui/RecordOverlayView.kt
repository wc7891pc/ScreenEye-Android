package com.huayan.screene.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.huayan.screene.model.MacroStep

class RecordOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val imageRect = RectF()
    private var bitmapW = 1
    private var bitmapH = 1

    private val tapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF22D3EE.toInt()
        style = Paint.Style.FILL
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF0A1120.toInt()
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF22D3EE.toInt()
        style = Paint.Style.STROKE
        strokeWidth = dp(3f)
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF0A1120.toInt()
        textSize = dp(11f)
        textAlign = Paint.Align.CENTER
    }

    private var startX = 0f
    private var startY = 0f
    private var downAt = 0L
    private var tracking = false

    private val steps = mutableListOf<MacroStep>()

    var onStep: ((MacroStep) -> Unit)? = null

    fun setImageRect(rect: RectF, width: Int, height: Int) {
        imageRect.set(rect)
        bitmapW = width.coerceAtLeast(1)
        bitmapH = height.coerceAtLeast(1)
        invalidate()
    }

    fun setSteps(list: List<MacroStep>) {
        steps.clear()
        steps.addAll(list)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (imageRect.width() <= 0f) return
        var index = 0
        for (s in steps) {
            index++
            when (s.type) {
                MacroStep.TYPE_TAP -> {
                    val x = imageRect.left + s.x1 * imageRect.width()
                    val y = imageRect.top + s.y1 * imageRect.height()
                    canvas.drawCircle(x, y, dp(13f), tapPaint)
                    canvas.drawCircle(x, y, dp(13f), ringPaint)
                    canvas.drawText(index.toString(), x, y + dp(4f), textPaint)
                }
                MacroStep.TYPE_SWIPE -> {
                    val x1 = imageRect.left + s.x1 * imageRect.width()
                    val y1 = imageRect.top + s.y1 * imageRect.height()
                    val x2 = imageRect.left + s.x2 * imageRect.width()
                    val y2 = imageRect.top + s.y2 * imageRect.height()
                    canvas.drawLine(x1, y1, x2, y2, linePaint)
                    canvas.drawCircle(x1, y1, dp(7f), tapPaint)
                    canvas.drawCircle(x2, y2, dp(9f), tapPaint)
                }
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (imageRect.width() <= 0f) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.x
                startY = event.y
                downAt = System.currentTimeMillis()
                tracking = inImage(startX, startY)
                return tracking
            }
            MotionEvent.ACTION_UP -> {
                if (!tracking) return false
                tracking = false
                val duration = (System.currentTimeMillis() - downAt).toInt().coerceAtLeast(40)
                val dx = event.x - startX
                val dy = event.y - startY
                val distance = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
                val a = toNorm(startX, startY) ?: return true
                val b = toNorm(event.x, event.y) ?: return true
                if (distance < dp(18f) && duration < 420) {
                    onStep?.invoke(MacroStep(type = MacroStep.TYPE_TAP, x1 = a.first, y1 = a.second))
                } else if (distance >= dp(18f)) {
                    onStep?.invoke(
                        MacroStep(
                            type = MacroStep.TYPE_SWIPE,
                            x1 = a.first, y1 = a.second,
                            x2 = b.first, y2 = b.second,
                            durationMs = duration.coerceIn(120, 2500)
                        )
                    )
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                tracking = false
                return true
            }
        }
        return tracking
    }

    private fun inImage(x: Float, y: Float): Boolean =
        imageRect.contains(x, y)

    private fun toNorm(x: Float, y: Float): Pair<Float, Float>? {
        if (!inImage(x, y)) return null
        val nx = ((x - imageRect.left) / imageRect.width()).coerceIn(0f, 1f)
        val ny = ((y - imageRect.top) / imageRect.height()).coerceIn(0f, 1f)
        return nx to ny
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density
}
