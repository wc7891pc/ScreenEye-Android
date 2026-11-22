package com.huayan.screene.access

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import com.huayan.screene.store.Logger
import com.huayan.screene.util.PickBus
import com.huayan.screene.util.PickResult
import com.huayan.screene.util.ScreenUtil
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class EyeAccessibilityService : AccessibilityService() {

    private val main = Handler(Looper.getMainLooper())

    private val isConnected: Boolean
        get() = instance === this

    override fun onServiceConnected() {
        instance = this
        Logger.log("无障碍点击服务已连接")
        OverlayController.attach(this)
        FloatingPanelController.attach(this)
        updateVolumeKeySetting()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        FloatingPanelController.hideAll()
        OverlayController.releaseAll()
        PickBus.reset()
        instance = null
        Logger.log("无障碍点击服务已断开")
        super.onDestroy()
    }

    fun tap(x: Int, y: Int): Boolean {
        if (!isConnected) return false
        if (dispatchAndWait(tapGesture(x, y), 2500)) return true
        Logger.log("点击未完成，250 毫秒后重试一次 ($x,$y)")
        try {
            Thread.sleep(250)
        } catch (_: Throwable) {
        }
        return dispatchAndWait(tapGesture(x, y), 2500)
    }

    private fun tapGesture(x: Int, y: Int): GestureDescription {
        val path = Path().apply {
            moveTo(x.toFloat(), y.toFloat())
            lineTo((x + 1).toFloat(), y.toFloat())
        }
        return GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 70))
            .build()
    }

    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Boolean {
        val path = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            lineTo(x2.toFloat(), y2.toFloat())
        }
        val duration = durationMs.coerceIn(80, 5000).toLong()
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, duration))
            .build()
        return dispatchAndWait(gesture, duration + 1500)
    }

    fun performGlobal(action: Int): Boolean {
        return try {
            performGlobalAction(action)
        } catch (t: Throwable) {
            Logger.log("全局按键失败：${t.message}")
            false
        }
    }

    private fun dispatchAndWait(gesture: GestureDescription, timeoutMs: Long): Boolean {
        if (!isConnected) return false
        val latch = CountDownLatch(1)
        val ok = AtomicBoolean(false)
        main.post {
            try {
                val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        ok.set(true)
                        latch.countDown()
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        latch.countDown()
                    }
                }, null)
                if (!dispatched) latch.countDown()
            } catch (t: Throwable) {
                Logger.log("手势分发异常：${t.message}")
                latch.countDown()
            }
        }
        return try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS) && ok.get()
        } catch (e: InterruptedException) {
            false
        }
    }

    /** 进入框选：先等 delay 秒，用户切到目标界面，再盖一层全屏选区。 */
    fun startRegionPick(delaySec: Int, onDone: (Boolean) -> Unit) {
        if (!canPick()) {
            onDone(false)
            return
        }
        Logger.log("${delaySec} 秒后开始框选，请切到目标界面")
        main.postDelayed({
            if (!isConnected) {
                onDone(false)
                return@postDelayed
            }
            val frame = com.huayan.screene.capture.CaptureBus.service?.frameSource?.latest
            OverlayController.pickRegion(this, frame) { chooseRegion ->
                PickBus.deliver(chooseRegion)
                onDone(true)
                if (chooseRegion != PickResult.Cancel) {
                    com.huayan.screene.util.ReturnNotice.show(this)
                    OverlayController.showReturnChip(this, "已选好 ✓ 点这里回到规则编辑") {
                        PickBus.reopen(this)
                    }
                }
            }
        }, delaySec * 1000L)
    }

    fun startPointPick(delaySec: Int, onDone: (Boolean) -> Unit) {
        if (!canPick()) {
            onDone(false)
            return
        }
        Logger.log("${delaySec} 秒后开始取点击位置，请切到目标界面")
        main.postDelayed({
            if (!isConnected) {
                onDone(false)
                return@postDelayed
            }
            OverlayController.pickPoint(this) { result ->
                PickBus.deliver(result)
                onDone(true)
                if (result != PickResult.Cancel) {
                    com.huayan.screene.util.ReturnNotice.show(this)
                    OverlayController.showReturnChip(this, "已选好 ✓ 点这里回到规则编辑") {
                        PickBus.reopen(this)
                    }
                }
            }
        }, delaySec * 1000L)
    }

    private fun canPick(): Boolean {
        val size = ScreenUtil.screenSize(this)
        if (size.x <= 0 || size.y <= 0) return false
        return isConnected
    }

    private fun updateVolumeKeySetting() {
        // 预留：某些机型可用音量键停止；当前版本只保留服务连接，不影响系统音量。
    }

    companion object {
        @Volatile
        var instance: EyeAccessibilityService? = null
            private set

        private const val ENABLED_SERVICES = "enabled_accessibility_services"
        private const val ACCESSIBILITY_ENABLED = "accessibility_enabled"

        fun componentName(context: Context): String =
            ComponentName(context.packageName, EyeAccessibilityService::class.java.name).flattenToString()

        fun isEnabled(context: Context): Boolean {
            if (instance != null) return true
            return try {
                val cr = context.contentResolver
                val enabled = Settings.Secure.getInt(cr, ACCESSIBILITY_ENABLED, 0) == 1
                val list = Settings.Secure.getString(cr, ENABLED_SERVICES) ?: ""
                enabled && list.split(':').any { it.equals(componentName(context), ignoreCase = true) }
            } catch (_: Throwable) {
                false
            }
        }
    }
}
