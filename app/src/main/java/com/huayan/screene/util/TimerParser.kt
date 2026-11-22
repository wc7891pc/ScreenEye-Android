package com.huayan.screene.util

/**
 * 秒数严格解析：数字后面必须带「秒」字才算数。
 *
 * 与 PC 版 ScreenEye v1.8 的 parse_seconds_strict 同一口径：
 *  - 剩余 30 秒 / 30秒       -> 30
 *  - 1分30秒                 -> 90
 *  - 1:30 秒 / 01:30秒       -> 90
 *  - 12.5 秒                 -> 12
 *  - 30 / 01:30 / 第3关      -> null, no_marker（有数字但没有「秒」）
 *  - 准备开始                -> null, no_number（没数字）
 */
object TimerParser {
    const val OK = "ok"
    const val NO_MARKER = "no_marker"
    const val NO_NUMBER = "no_number"

    private val spaceBetweenDigits = Regex("(?<=\\d)\\s+(?=\\d)")

    fun normalize(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            val code = ch.code
            when {
                code in 0xFF10..0xFF19 -> sb.append(('0'.code + code - 0xFF10).toChar())
                ch == '：' -> sb.append(':')
                ch == '．' -> sb.append('.')
                else -> sb.append(ch)
            }
        }
        return sb.toString().replace(spaceBetweenDigits, "")
    }

    fun parse(raw: String): Pair<Int?, String> {
        val text = normalize(raw)
        if (!text.contains(Regex("\\d"))) return null to NO_NUMBER
        // 必须先出现「数字 + 秒」，否则一律不认。
        if (!text.contains(Regex("\\d+\\s*秒"))) return null to NO_MARKER

        Regex("(\\d+)\\s*分\\s*(\\d+)\\s*秒").find(text)?.let { m ->
            return ((m.groupValues[1].toInt() * 60) + m.groupValues[2].toInt()) to OK
        }
        Regex("(\\d+)\\s*:\\s*(\\d{1,2})(?::(\\d{1,2}))?\\s*秒").find(text)?.let { m ->
            val h = m.groupValues[1].toInt()
            val mid = m.groupValues[2].toInt()
            val sec = m.groupValues[3].ifEmpty { "0" }.toInt()
            val value = if (m.groupValues[3].isEmpty()) h * 60 + mid else h * 3600 + mid * 60 + sec
            return value to OK
        }
        Regex("(\\d+(?:\\.\\d+)?)\\s*秒").find(text)?.let { m ->
            return m.groupValues[1].toDouble().toInt() to OK
        }
        return null to NO_MARKER
    }
}
