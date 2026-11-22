package com.huayan.screene.util

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.huayan.screene.R
import com.huayan.screene.store.Logger
import com.huayan.screene.ui.RuleEditActivity

/** 取点/框选完成后，若自动回跳被系统拦住，用这条通知把界面叫回来。 */
object ReturnNotice {
    private const val CHANNEL = "screene_pick"
    private const val ID = 2201

    fun show(context: Context, text: String = "点这里回到规则编辑页继续保存") {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val ch = NotificationChannel(CHANNEL, "取点返回提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "取完点击位置后回到规则编辑页"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(ch)
            }
            val intent = Intent(context, RuleEditActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                        or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            )
            val pi = PendingIntent.getActivity(
                context, 2, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val n = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_eye)
                .setContentTitle("已选好位置")
                .setContentText(text)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            nm.notify(ID, n)
        } catch (t: Throwable) {
            Logger.log("回跳通知失败：${t.message}")
        }
    }

    fun cancel(context: Context) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(ID)
        } catch (_: Throwable) {
        }
    }
}
