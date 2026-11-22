package com.huayan.screene.capture

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.ContextCompat
import com.huayan.screene.R
import com.huayan.screene.store.Logger
import com.huayan.screene.ui.MainActivity

object CaptureBus {
    private const val RETRY_CHANNEL = "screene_retry"
    private const val RETRY_NOTICE_ID = 2102
    private const val MAX_ATTEMPTS = 3

    @Volatile
    var service: CaptureService? = null
        internal set

    /** 最近一次启动失败的原因，供界面直接展示，不再让用户干等。 */
    @Volatile
    var lastError: String? = null
        private set

    private var appContext: Context? = null
        private var pending: Pending? = null
    private var noticeShown = false

    private class Pending(val resultCode: Int, val data: Intent, var attempts: Int = 0)

    /** 在 Application 里绑定进程级 Context，用于失败时发提示通知。 */
    fun bind(context: Context) {
        appContext = context.applicationContext
    }

    fun fail(reason: String) {
        lastError = reason
        Logger.log("屏幕捕获启动失败：$reason")
    }

    fun clearError() {
        lastError = null
    }

    /** 记下这次授权，并在当前可见状态下尝试启动录屏服务。 */
    fun start(context: Context, resultCode: Int, data: Intent) {
        pending = Pending(resultCode, Intent(data))
        noticeShown = false
        clearError()
        attempt(context)
    }

    /** 回到软件界面后，如果上次没启动成功就自动重试（此时是前台，系统允许）。 */
    fun retryIfPending(context: Context) {
        if (service != null) {
            clearPending()
            return
        }
        val p = pending ?: return
        if (p.attempts >= MAX_ATTEMPTS) return
        attempt(context)
    }

    private fun attempt(context: Context) {
        val p = pending ?: return
        p.attempts++
        val intent = Intent(context, CaptureService::class.java).apply {
            action = CaptureService.ACTION_START
            putExtra(CaptureService.EXTRA_RESULT_CODE, p.resultCode)
            putExtra(CaptureService.EXTRA_RESULT_DATA, p.data)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(context, intent)
            } else {
                context.startService(intent)
            }
            Logger.log("请求启动屏幕捕获（第 ${p.attempts} 次）")
        } catch (t: Throwable) {
            fail(if (t is IllegalStateException) {
                "系统不允许在后台启动录屏服务，回到软件界面会自动再试一次"
            } else {
                "无法启动录屏服务：${t.message}"
            })
            postRetryNotice()
        }
    }

    /** 启动成功后清掉待重试状态和提示通知。 */
    fun clearPending() {
        pending = null
        if (noticeShown) {
            try {
                val nm = appContext?.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                nm?.cancel(RETRY_NOTICE_ID)
            } catch (_: Throwable) {
            }
        }
        noticeShown = false
    }

    private fun postRetryNotice() {
        val ctx = appContext ?: return
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(
                    NotificationChannel(RETRY_CHANNEL, "屏幕捕获启动", NotificationManager.IMPORTANCE_HIGH).apply {
                        description = "授权后启动失败时提醒回到软件重试"
                    }
                )
            }
            val open = PendingIntent.getActivity(
                ctx, 11,
                Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val n = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                android.app.Notification.Builder(ctx, RETRY_CHANNEL)
            } else {
                @Suppress("DEPRECATION")
                android.app.Notification.Builder(ctx)
            }
            val built = n
                .setContentTitle("慧眼屏幕助手")
                .setContentText("授权已完成但录屏没启动，点这里回到软件自动重试")
                .setSmallIcon(R.drawable.ic_stat_eye)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            nm.notify(RETRY_NOTICE_ID, built)
            noticeShown = true
            Logger.log("已发出「回到软件重试」通知")
        } catch (t: Throwable) {
            Logger.log("提示通知失败：${t.message}")
        }
    }

    fun stop(context: Context) {
        val intent = Intent(context, CaptureService::class.java).setAction(CaptureService.ACTION_STOP)
        context.startService(intent)
    }

    fun isRunning(): Boolean = service != null
}
