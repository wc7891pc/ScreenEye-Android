package com.huayan.screene.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import com.huayan.screene.R
import com.huayan.screene.engine.RuleEngine
import com.huayan.screene.store.Logger
import com.huayan.screene.ui.MainActivity
import com.huayan.screene.util.Prefs
import com.huayan.screene.util.ScreenUtil
import kotlin.math.roundToInt

class CaptureService : Service() {

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var displayListener: DisplayManager.DisplayListener? = null
    private var lastConversionAt = 0L
    private var lastW = 0
    private var lastH = 0
    private var lastRotation = -1
    private var running = false
    private var frameFailures = 0
    private var lastRecoverAt = 0L
    private var lastRealFrameAt = 0L
    private var stallWarned = false
    private var keepAliveStarted = false

    /** 系统不再推新帧时（画面完全静止），定期重发上一帧，让引擎的时间基准继续走。 */
    private val keepAlive = object : Runnable {
        override fun run() {
            if (!running) return
            val now = SystemClock.elapsedRealtime()
            if (lastRealFrameAt > 0L && now - lastRealFrameAt > 500L) {
                if (now - lastRealFrameAt <= 20000L) {
                    frameSource.republishLatest(now)
                } else if (!stallWarned) {
                    stallWarned = true
                    Logger.log("画面已 20 秒没有新内容，捕获可能失效；停止后重新开启屏幕捕获即可恢复")
                }
            }
            captureHandler?.postDelayed(this, 500L)
        }
    }

    val frameSource = FrameSource()
    lateinit var engine: RuleEngine
        private set

    override fun onCreate() {
        super.onCreate()
        engine = RuleEngine(this, frameSource)
        engine.onStall = { recoverCapture() }
        CaptureBus.service = this
        createChannel()
        Logger.log("屏幕捕获服务创建")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_ENGINE -> {
                if (engine.isRunning) engine.stop() else startEngine()
                updateNotification()
                return START_STICKY
            }
            ACTION_START -> {
                if (running) {
                    CaptureBus.clearPending()
                    return START_NOT_STICKY
                }
                val code = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                val data = intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
                if (data == null) {
                    Logger.log("启动捕获失败：没有屏幕授权数据")
                    CaptureBus.fail("没有拿到屏幕授权数据，请在弹窗里点「立即开始」")
                    stopSelf()
                    return START_NOT_STICKY
                }
                try {
                    startForegroundCompat("屏幕识别运行中")
                    startProjection(code, data)
                    updateNotification()
                } catch (t: Throwable) {
                    val reason = describe(t)
                    CaptureBus.fail(reason)
                    try {
                        stopSelf()
                    } catch (_: Throwable) {
                    }
                }
                return START_NOT_STICKY
            }
        }
        if (intent == null) {
            // 被系统重启时没有屏幕授权令牌，无法重建，直接退出避免前台服务超时崩溃
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        Logger.log("屏幕捕获服务停止")
        try {
            com.huayan.screene.access.FloatingPanelController.hideAll()
        } catch (_: Throwable) {
        }
        try {
            engine.stop()
        } catch (_: Throwable) {
        }
        stopProjection()
        CaptureBus.service = null
        super.onDestroy()
    }

    fun startEngine() {
        if (!running) {
            Logger.log("还不能开始：屏幕捕获未运行")
            return
        }
        engine.start()
        updateNotification()
    }

    fun stopEngine() {
        engine.stop()
        updateNotification()
    }

    private fun startProjection(resultCode: Int, data: Intent) {
        if (running) return
        try {
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = mpm.getMediaProjection(resultCode, data)
        } catch (t: Throwable) {
            CaptureBus.fail("获取屏幕授权失败：${describe(t)}")
            stopSelf()
            return
        }
        val proj = projection ?: run {
            CaptureBus.fail("系统没有返回屏幕捕获通道，请重新授权一次")
            stopSelf()
            return
        }
        projectionCallback = object : MediaProjection.Callback() {
            override fun onStop() {
                Logger.log("系统已收回屏幕捕获权限")
                stopSelf()
            }
        }
        proj.registerCallback(projectionCallback!!, Handler(mainLooper))

        captureThread = HandlerThread("screene-capture").also { it.start() }
        captureHandler = Handler(captureThread!!.looper)
        running = true

        try {
            createVirtualDisplay()
            startRotationWatch()
        } catch (t: Throwable) {
            CaptureBus.fail("创建屏幕捕获失败：${describe(t)}")
            stopSelf()
            return
        }
        updateNotification()
    }

    private fun createVirtualDisplay() {
        val screen = ScreenUtil.screenSize(this)
        val capTarget = Prefs.capWidth
        val capW = if (screen.x > capTarget) capTarget else screen.x
        val scale = capW / screen.x.toFloat()
        val capH = (screen.y * scale).roundToInt().coerceAtLeast(1)
        lastW = capW
        lastH = capH
        lastRotation = ScreenUtil.rotation(this)

        val oldReader = reader
        val oldVd = virtualDisplay
        virtualDisplay = null
        reader = null
        try {
            oldVd?.release()
        } catch (_: Throwable) {
        }
        try {
            oldReader?.close()
        } catch (_: Throwable) {
        }

        val ir = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 2)
        ir.setOnImageAvailableListener({ r ->
            val image = try {
                r.acquireLatestImage()
            } catch (t: Throwable) {
                noteFrameFailure("取帧失败：${describe(t)}")
                null
            } ?: return@setOnImageAvailableListener
            val now = SystemClock.elapsedRealtime()
            if (now - lastConversionAt < 180L) {
                closeQuietly(image)
                return@setOnImageAvailableListener
            }
            lastConversionAt = now
            try {
                val bmp = imageToBitmap(image, capW, capH)
                if (bmp != null) {
                    lastRealFrameAt = now
                    stallWarned = false
                    frameFailures = 0
                    frameSource.publish(
                        Frame(
                            bitmap = bmp,
                            screenW = screen.x,
                            screenH = screen.y,
                            rotation = lastRotation,
                            at = SystemClock.elapsedRealtime(),
                            scaleX = screen.x / capW.toFloat(),
                            scaleY = screen.y / capH.toFloat(),
                        )
                    )
                } else {
                    noteFrameFailure("这一帧转换不出画面")
                }
            } catch (t: Throwable) {
                noteFrameFailure("画面转换失败：${t.message}")
            } finally {
                // 有些机型这里会抛「buffer 已关闭」，一旦抛出去整条采集线程就没了，
                // 表现就是「识别到一次之后再也不识别」，所以这里必须兜住。
                closeQuietly(image)
            }
        }, captureHandler)

        virtualDisplay = projection?.createVirtualDisplay(
            "ScreenEyeCapture",
            capW, capH,
            resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            ir.surface, null, null
        )
        reader = ir
        if (virtualDisplay == null) {
            CaptureBus.fail("系统拒绝创建虚拟屏幕，请确认授权时选的是「整个屏幕」")
            stopSelf()
        } else {
            CaptureBus.clearError()
            CaptureBus.clearPending()
            lastRealFrameAt = SystemClock.elapsedRealtime()
            stallWarned = false
            frameFailures = 0
            if (!keepAliveStarted) {
                keepAliveStarted = true
                captureHandler?.postDelayed(keepAlive, 600L)
            }
            com.huayan.screene.access.EyeAccessibilityService.instance?.let {
                com.huayan.screene.access.FloatingPanelController.show()
            }
            Logger.log("捕获已启动：${capW}×${capH}（屏幕 ${screen.x}×${screen.y}）")
        }
    }

    private fun closeQuietly(image: Image) {
        try {
            image.close()
        } catch (_: Throwable) {
        }
    }

    /** 连续多帧转不出画面时重建一次虚拟屏幕，避免采集悄悄死掉。 */
    private fun noteFrameFailure(reason: String) {
        frameFailures++
        if (frameFailures == 1 || frameFailures % 5 == 0) {
            Logger.log("$reason（连续 $frameFailures 次）")
        }
        if (frameFailures >= 8) {
            frameFailures = 0
            recoverCapture()
        }
    }

    fun recoverCapture() {
        if (!running) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastRecoverAt < 3000L) return
        lastRecoverAt = now
        captureHandler?.post {
            if (!running) return@post
            Logger.log("画面出不来，正在重建屏幕捕获")
            try {
                createVirtualDisplay()
            } catch (t: Throwable) {
                Logger.log("重建捕获失败：${describe(t)}")
            }
        }
    }

    private fun imageToBitmap(image: Image, width: Int, height: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val hb = image.hardwareBuffer
                if (hb != null) {
                    val hw = Bitmap.wrapHardwareBuffer(hb, null)
                    if (hw != null) {
                        val copy = try {
                            hw.copy(Bitmap.Config.ARGB_8888, false)
                        } catch (_: Throwable) {
                            null
                        } finally {
                            try {
                                hw.recycle()
                            } catch (_: Throwable) {
                            }
                        }
                        // 注意：不要在这里 hb.close()。HardwareBuffer 归这一帧的 Image 所有，
                        // 提前关掉会让后续帧读不出来，旧版本「识别一次就不动了」就是这么来的。
                        if (copy != null) return copy
                    }
                }
            } catch (_: Throwable) {
                // 回落到 copyPixels
            }
        }
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * width
        val paddedW = width + rowPadding / pixelStride
        val bmp = Bitmap.createBitmap(paddedW, height, Bitmap.Config.ARGB_8888)
        buffer.rewind()
        bmp.copyPixelsFromBuffer(buffer)
        if (paddedW == width) return bmp
        val trimmed = try {
            Bitmap.createBitmap(bmp, 0, 0, width, height)
        } catch (_: Throwable) {
            null
        }
        try {
            bmp.recycle()
        } catch (_: Throwable) {
        }
        return trimmed
    }

    private fun startRotationWatch() {
        val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        displayListener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                if (displayId != android.view.Display.DEFAULT_DISPLAY) return
                val rotation = ScreenUtil.rotation(this@CaptureService)
                val screen = ScreenUtil.screenSize(this@CaptureService)
                val capW = if (screen.x > Prefs.capWidth) Prefs.capWidth else screen.x
                if (rotation != lastRotation || capW != lastW) {
                    Logger.log("屏幕方向/尺寸变化，重建捕获")
                    createVirtualDisplay()
                }
            }
        }
        dm.registerDisplayListener(displayListener, Handler(mainLooper))
    }

    private fun describe(t: Throwable): String {
        val name = t.javaClass.simpleName
        val msg = t.message?.take(120)
        return if (msg.isNullOrBlank()) name else "$name：$msg"
    }

    private fun stopProjection() {
        running = false
        keepAliveStarted = false
        try {
            captureHandler?.removeCallbacksAndMessages(null)
        } catch (_: Throwable) {
        }
        try {
            displayListener?.let {
                val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
                dm.unregisterDisplayListener(it)
            }
        } catch (_: Throwable) {
        }
        displayListener = null
        try {
            virtualDisplay?.release()
        } catch (_: Throwable) {
        }
        virtualDisplay = null
        try {
            reader?.close()
        } catch (_: Throwable) {
        }
        reader = null
        try {
            projectionCallback?.let { projection?.unregisterCallback(it) }
            projection?.stop()
        } catch (_: Throwable) {
        }
        projectionCallback = null
        projection = null
        frameSource.clear()
        try {
            captureThread?.quitSafely()
        } catch (_: Throwable) {
        }
        captureThread = null
        captureHandler = null
    }

    private fun createChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(CHANNEL_ID, "屏幕识别", NotificationManager.IMPORTANCE_LOW).apply {
            description = "慧眼运行时的常驻通知"
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)
    }

    private fun startForegroundCompat(text: String) {
        val notification = buildNotification(text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun updateNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val text = if (engine.isRunning) "规则运行中 · 点通知可停止" else "已捕获屏幕 · 规则未运行"
        nm.notify(NOTIF_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val toggle = PendingIntent.getService(
            this, 1,
            Intent(this, CaptureService::class.java).setAction(ACTION_TOGGLE_ENGINE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 2,
            Intent(this, CaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("慧眼屏幕助手")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_stat_eye)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, if (engine.isRunning) "暂停规则" else "开始规则", toggle).build())
            .addAction(Notification.Action.Builder(null, "停止捕获", stop).build())
            .build()
    }

    companion object {
        const val ACTION_START = "com.huayan.screene.START_CAPTURE"
        const val ACTION_STOP = "com.huayan.screene.STOP_CAPTURE"
        const val ACTION_TOGGLE_ENGINE = "com.huayan.screene.TOGGLE_ENGINE"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "screene_capture"
        private const val NOTIF_ID = 2101
    }
}
