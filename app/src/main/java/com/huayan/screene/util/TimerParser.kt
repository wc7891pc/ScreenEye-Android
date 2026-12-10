package com.huayan.screene.util

/**
 * 秒数严格解析：数字后面必须带「秒」或 S/s 才算数（v1.6 起支持 S 单位）。
 *
 * 与 PC 版 ScreenEye v2.0 的 parse_seconds_strict 同一口径：
 *  - 剩余 30 秒 / 30秒 / 30S / 30s -> 30
 *  - 12.5S / 12.5 秒               -> 12
 *  - 1分30秒 / 1分30S              -> 90
 *  - 1:30 秒 / 01:30s / 1:30S      -> 90
 *  - 3 0 秒（OCR 拆开）            -> 30
 *  - 30 / 01:30 / 第3关 / Speed 3  -> null, no_marker（有数字但没有单位）
 *  - 准备开始                      -> null, no_number（没数字）
 */
object TimerParser {
    const val OK = "ok"
    const val NO_MARKER = "no_marker"
    const val NO_NUMBER = "no_number"

    /** 秒单位：中文「秒」或英文字母 s / S。 */
    private const val UNIT = "[秒sS]"

    private val spaceBetweenDigits = Regex("(?<=\\d)\\s+(?=\\d)")
    private val hasDigit = Regex("\\d")
    private val hasUnit = Regex("\\d+\\s*${UNIT}")

    fun normalize(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            val code = ch.code
            when {
                code in 0xFF10..0xFF19 -> sb.append(('0'.code + code - 0xFF10).toChar())
                ch == '：' -> sb.append(':')          // 全角冒号
                ch == '．' -> sb.append('.')          // 全角句点
                ch == 'Ｓ' || ch == 'ｓ' -> sb.append('s')  // 全角Ｓ / ｓ
                else -> sb.append(ch)
            }
        }
        return sb.toString().replace(spaceBetweenDigits, "")
    }

    fun parse(raw: String): Pair<Int?, String> {
        val text = normalize(raw)
        if (!hasDigit.containsMatchIn(text)) return null to NO_NUMBER
        // 必须先出现「数字 + 单位」，否则一律不认。
        if (!hasUnit.containsMatchIn(text)) return null to NO_MARKER

        Regex("(\\d+)\\s*分\\s*(\\d+)\\s*${UNIT}").find(text)?.let { m ->
            return ((m.groupValues[1].toInt() * 60) + m.groupValues[2].toInt()) to OK
        }
        Regex("(\\d+)\\s*:\\s*(\\d{1,2})(?::(\\d{1,2}))?\\s*${UNIT}").find(text)?.let { m ->
            val h = m.groupValues[1].toInt()
            val mid = m.groupValues[2].toInt()
            val sec = m.groupValues[3].ifEmpty { "0" }.toInt()
            val value = if (m.groupValues[3].isEmpty()) h * 60 + mid else h * 3600 + mid * 60 + sec
            return value to OK
        }
        Regex("(\\d+(?:\\.\\d+)?)\\s*${UNIT}").find(text)?.let { m ->
            return m.groupValues[1].toDouble().toInt() to OK
        }
        return null to NO_MARKER
    }
}
