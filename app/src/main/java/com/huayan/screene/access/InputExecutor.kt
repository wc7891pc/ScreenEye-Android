package com.huayan.screene.access

import com.huayan.screene.store.Logger
import com.huayan.screene.util.ScreenUtil
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 所有点击 / 滑动都排队走同一条输入线：
 * 规则点击和动作回放可以同时跑，但真正落到屏幕上的手势不会互相插队。
 */
object InputExecutor {
    private val exec = Executors.newSingleThreadExecutor { r ->
        Thread(r, "screene-input").apply { isDaemon = true }
    }

    fun tap(xNorm: Float, yNorm: Float) {
        exec.execute {
            val svc = EyeAccessibilityService.instance ?: run {
                Logger.log("点击失败：无障碍服务未连接")
                return@execute
            }
            val size = ScreenUtil.screenSize(svc)
            val x = (xNorm.coerceIn(0f, 1f) * size.x).toInt()
            val y = (yNorm.coerceIn(0f, 1f) * size.y).toInt()
            dispatchTap(svc, x, y)
        }
    }

    /** 用取点时记下的绝对像素，屏幕尺寸后来变了也不会点偏。 */
    fun tapPx(x: Int, y: Int) {
        exec.execute {
            val svc = EyeAccessibilityService.instance ?: run {
                Logger.log("点击失败：无障碍服务未连接")
                return@execute
            }
            dispatchTap(svc, x, y)
        }
    }

    private fun dispatchTap(svc: EyeAccessibilityService, x: Int, y: Int) {
        val size = ScreenUtil.screenSize(svc)
        val cx = x.coerceIn(0, (size.x - 1).coerceAtLeast(0))
        val cy = y.coerceIn(0, (size.y - 1).coerceAtLeast(0))
        if (!svc.tap(cx, cy)) {
            Logger.log("点击失败：系统拒绝手势 ($cx,$cy)，检查无障碍服务是否被系统限制")
        }
    }

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Int) {
        exec.execute {
            val svc = EyeAccessibilityService.instance ?: run {
                Logger.log("滑动失败：无障碍服务未连接")
                return@execute
            }
            val size = ScreenUtil.screenSize(svc)
            if (!svc.swipe(
                    (x1 * size.x).toInt(), (y1 * size.y).toInt(),
                    (x2 * size.x).toInt(), (y2 * size.y).toInt(),
                    durationMs
                )
            ) Logger.log("滑动失败：系统拒绝手势")
        }
    }

    fun global(action: Int) {
        exec.execute {
            val svc = EyeAccessibilityService.instance ?: run {
                Logger.log("按键失败：无障碍服务未连接")
                return@execute
            }
            svc.performGlobal(action)
        }
    }

    fun runBlocking(task: () -> Unit) {
        val future = exec.submit(task)
        try {
            future.get(15, TimeUnit.SECONDS)
        } catch (t: Throwable) {
            Logger.log("输入任务超时/失败：${t.message}")
        }
    }
}
