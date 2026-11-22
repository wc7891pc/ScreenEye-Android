package com.huayan.screene.util

import android.content.Context
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display
import android.view.Surface
import android.view.WindowManager

object ScreenUtil {
    /**
     * 用 DisplayManager 取默认屏幕尺寸。
     * 不能用 context.display / currentWindowMetrics：Service、无障碍服务这类非界面 Context
     * 在 Android 11 及以上会抛 UnsupportedOperationException，导致捕获服务启动即崩溃。
     */
    fun screenSize(context: Context): Point {
        val display = defaultDisplay(context)
        if (display != null) {
            val dm = DisplayMetrics()
            try {
                @Suppress("DEPRECATION")
                display.getRealMetrics(dm)
            } catch (_: Throwable) {
            }
            if (dm.widthPixels > 0 && dm.heightPixels > 0) {
                return Point(dm.widthPixels, dm.heightPixels)
            }
        }
        // 兜底：老系统或取不到 Display 时用 WindowManager
        return try {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            Point(dm.widthPixels, dm.heightPixels)
        } catch (_: Throwable) {
            Point(1080, 1920)
        }
    }

    fun rotation(context: Context): Int = try {
        defaultDisplay(context)?.rotation ?: Surface.ROTATION_0
    } catch (_: Throwable) {
        Surface.ROTATION_0
    }

    fun dp(context: Context, value: Float): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()

    private fun defaultDisplay(context: Context): Display? = try {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        dm.getDisplay(Display.DEFAULT_DISPLAY)
    } catch (_: Throwable) {
        null
    }
}
