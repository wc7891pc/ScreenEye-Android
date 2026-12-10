package com.huayan.screene.model

data class NormRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val isFull: Boolean
        get() = left <= 0.001f && top <= 0.001f && right >= 0.999f && bottom >= 0.999f

    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)

    fun clamped(): NormRect = NormRect(
        left.coerceIn(0f, 1f),
        top.coerceIn(0f, 1f),
        right.coerceIn(0f, 1f),
        bottom.coerceIn(0f, 1f),
    )

    fun describe(w: Int = 0, h: Int = 0): String {
        if (isFull) return "全屏"
        return if (w > 0 && h > 0) {
            "区域 ${(left * w).toInt()},${(top * h).toInt()} → ${(right * w).toInt()},${(bottom * h).toInt()}"
        } else {
            "区域 ${(left * 100).toInt()}%,${(top * 100).toInt()} → ${(right * 100).toInt()}%,${(bottom * 100).toInt()}"
        }
    }

    companion object {
        fun full() = NormRect(0f, 0f, 1f, 1f)
    }
}

data class Rule(
    var id: String = java.util.UUID.randomUUID().toString(),
    var name: String = "",
    var enabled: Boolean = true,
    var trigger: String = TRIGGER_TEXT,
    var region: NormRect = NormRect.full(),
    var text: String = "",
    var timerSeconds: Float = 3f,
    var templatePath: String? = null,
    var action: String = ACTION_TAP,
    var pointX: Float = 0.5f,
    var pointY: Float = 0.5f,
    var pointPx: Int = -1,
    var pointPy: Int = -1,
    var hasPoint: Boolean = false,
    var macroId: String? = null,
    var cooldown: Float = 1f,
    var maxRuns: Int = 0,
) {
    fun triggerLabel(): String = when (trigger) {
        TRIGGER_TEXT -> "文字「$text」"
        TRIGGER_TIMER -> "秒数停住 ${timerSeconds} 秒（须带「秒」或 S）"
        TRIGGER_TEMPLATE -> "图案"
        else -> trigger
    }

    fun actionLabel(macroName: String? = null): String = when (action) {
        ACTION_TAP -> if (hasPoint) "点击指定位置" else "点击指定位置（未取点）"
        ACTION_MATCH -> "点击识别到的目标"
        ACTION_MACRO -> "播放动作「${macroName ?: "未选"}」"
        ACTION_BACK -> "按返回键"
        ACTION_HOME -> "回主屏"
        else -> action
    }

    companion object {
        const val TRIGGER_TEXT = "text"
        const val TRIGGER_TIMER = "timer"
        const val TRIGGER_TEMPLATE = "template"

        const val ACTION_TAP = "tap"
        const val ACTION_MATCH = "match"
        const val ACTION_MACRO = "macro"
        const val ACTION_BACK = "back"
        const val ACTION_HOME = "home"
    }
}
