package com.huayan.screene.model

data class MacroStep(
    var type: String = TYPE_TAP,
    var x1: Float = 0f,
    var y1: Float = 0f,
    var x2: Float = 0f,
    var y2: Float = 0f,
    var durationMs: Int = 0,
    var waitMs: Int = 0,
) {
    fun describe(): String = when (type) {
        TYPE_TAP -> "点 (${(x1 * 100).toInt()}%, ${(y1 * 100).toInt()}%)"
        TYPE_SWIPE -> "划 (${(x1 * 100).toInt()}%,${(y1 * 100).toInt()}%) → (${(x2 * 100).toInt()}%,${(y2 * 100).toInt()}%) ${durationMs}ms"
        TYPE_WAIT -> "等待 ${waitMs}ms"
        TYPE_BACK -> "返回键"
        TYPE_HOME -> "回主屏"
        else -> type
    }

    companion object {
        const val TYPE_TAP = "tap"
        const val TYPE_SWIPE = "swipe"
        const val TYPE_WAIT = "wait"
        const val TYPE_BACK = "back"
        const val TYPE_HOME = "home"
    }
}

data class Macro(
    var id: String = java.util.UUID.randomUUID().toString(),
    var name: String = "",
    var steps: MutableList<MacroStep> = mutableListOf(),
    var createdAt: Long = System.currentTimeMillis(),
) {
    fun describe(): String {
        val taps = steps.count { it.type == MacroStep.TYPE_TAP }
        val swipes = steps.count { it.type == MacroStep.TYPE_SWIPE }
        val waits = steps.count { it.type == MacroStep.TYPE_WAIT }
        val ms = steps.sumOf { it.durationMs + it.waitMs }
        return "${steps.size} 步 · 点 $taps · 划 $swipes · 等 $waits · 约 ${"%.1f".format(ms / 1000f)} 秒"
    }
}
