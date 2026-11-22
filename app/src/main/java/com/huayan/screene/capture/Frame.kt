package com.huayan.screene.capture

import android.graphics.Bitmap
import android.graphics.Rect

data class Frame(
    val bitmap: Bitmap,
    val screenW: Int,
    val screenH: Int,
    val rotation: Int,
    val at: Long,
    val scaleX: Float,
    val scaleY: Float,
) {
    fun crop(region: com.huayan.screene.model.NormRect): Bitmap? {
        val l = (region.left * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
        val t = (region.top * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
        val r = (region.right * bitmap.width).toInt().coerceIn(l + 1, bitmap.width)
        val b = (region.bottom * bitmap.height).toInt().coerceIn(t + 1, bitmap.height)
        return try {
            Bitmap.createBitmap(bitmap, l, t, r - l, b - t)
        } catch (t: Throwable) {
            null
        }
    }

    fun toScreenX(normX: Float): Float = normX * screenW
    fun toScreenY(normY: Float): Float = normY * screenH

    fun toScreenRect(region: com.huayan.screene.model.NormRect): Rect = Rect(
        (region.left * screenW).toInt(),
        (region.top * screenH).toInt(),
        (region.right * screenW).toInt(),
        (region.bottom * screenH).toInt(),
    )
}

class FrameSource {
    @Volatile
    var latest: Frame? = null
        private set

    fun publish(frame: Frame) {
        latest = frame
    }

    fun clear() {
        latest = null
    }
}
