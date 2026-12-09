package com.huayan.screene.capture

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock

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

    /** 同一张图换个时间戳再发一次，用于画面完全静止时维持引擎的时间基准。 */
    fun reTime(at: Long): Frame = Frame(bitmap, screenW, screenH, rotation, at, scaleX, scaleY)
}

class FrameSource {
    @Volatile
    var latest: Frame? = null
        private set

    /** 最近一次真正出帧的时刻，用于判断画面是否还在更新。 */
    @Volatile
    var lastPublishAt: Long = 0L
        private set

    private val lock = Any()

    /** 已经被替换下来的位图，等引擎不再可能用到之后再释放，避免边识别边回收。 */
    private val retired = ArrayList<Pair<Bitmap, Long>>()

    fun publish(frame: Frame) {
        synchronized(lock) {
            val old = latest
            latest = frame
            lastPublishAt = frame.at
            if (old != null && old.bitmap !== frame.bitmap) {
                retired.add(old.bitmap to frame.at)
            }
            trimLocked(frame.at)
        }
    }

    /**
     * 画面完全静止时系统不再推新帧，这里把上一帧按当前时刻重发，
     * 让引擎继续按「秒数停住」这类规则判断，而不是一直等一帧新的。
     */
    fun republishLatest(at: Long): Boolean = synchronized(lock) {
        val f = latest ?: return false
        latest = f.reTime(at)
        lastPublishAt = at
        trimLocked(at)
        true
    }

    /** 释放换下来的旧帧位图，控制内存占用（同时给引擎留一点余量，别边识别边回收）。 */
    private fun trimLocked(now: Long) {
        while (retired.isNotEmpty()) {
            val (bmp, at) = retired.first()
            val tooOld = now - at >= RETIRE_GRACE_MS
            if (!tooOld && retired.size <= MAX_RETIRED) break
            retired.removeAt(0)
            try {
                if (!bmp.isRecycled) bmp.recycle()
            } catch (_: Throwable) {
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            latest = null
            lastPublishAt = 0L
            retired.forEach { (bmp, _) ->
                try {
                    if (!bmp.isRecycled) bmp.recycle()
                } catch (_: Throwable) {
                }
            }
            retired.clear()
        }
    }

    fun now(): Long = SystemClock.elapsedRealtime()

    private companion object {
        /** 旧帧至少保留这么久，避免引擎刚好在用就被回收。 */
        const val RETIRE_GRACE_MS = 1200L

        /** 最多留几帧旧图，防止低端机内存吃紧。 */
        const val MAX_RETIRED = 6
    }
}