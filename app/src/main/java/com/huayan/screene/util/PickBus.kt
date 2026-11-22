package com.huayan.screene.util

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import com.huayan.screene.model.NormRect
import com.huayan.screene.model.Rule

sealed class PickResult {
    data class Region(val rect: NormRect, val frame: Bitmap?) : PickResult()
    data class Point(val x: Float, val y: Float, val px: Int = -1, val py: Int = -1) : PickResult()
    object Cancel : PickResult()
}

object PickBus {
    @Volatile var active: Boolean = false
    var pending: PickResult? = null

    var returnIntent: Intent? = null
    var launchFrom: Context? = null

    fun begin(context: Context, intent: Intent) {
        active = true
        launchFrom = context
        returnIntent = intent
    }

    /** 只登记结果，不直接拉界面（Android 10+ 后台启动会被拦），由悬浮条点击后调用 [reopen]。 */
    fun deliver(result: PickResult) {
        active = false
        pending = result
    }

    fun reopen(context: Context) {
        val intent = returnIntent ?: Intent(context, com.huayan.screene.ui.RuleEditActivity::class.java)
        reopenWith(context, intent)
    }

    fun reopenWith(context: Context, intent: Intent) {
        intent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK
                    or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    or Intent.FLAG_ACTIVITY_SINGLE_TOP
        )
        try {
            context.startActivity(intent)
            com.huayan.screene.store.Logger.log("正在回到规则编辑页")
        } catch (t: Throwable) {
            com.huayan.screene.store.Logger.log("回到软件失败：${t.message}（可在通知栏点「已选好位置」返回）")
        }
    }

    fun consume(): PickResult? {
        val r = pending
        pending = null
        return r
    }

    fun reset() {
        active = false
        pending = null
        returnIntent = null
        launchFrom = null
    }
}

object DraftBus {
    var rule: Rule? = null
    var wantTemplate: Boolean = false
}

/** 录制动作时，从目标应用延时截下的整屏画面。 */
object MacroDraft {
    var shot: Bitmap? = null
}
