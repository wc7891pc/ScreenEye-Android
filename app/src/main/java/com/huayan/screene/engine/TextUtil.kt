package com.huayan.screene.engine

object TextUtil {
    fun normalize(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            val code = ch.code
            when {
                code in 0xFF10..0xFF19 -> sb.append(('0'.code + code - 0xFF10).toChar())
                code in 0xFF21..0xFF3A -> sb.append(('A'.code + code - 0xFF21).toChar())
                code in 0xFF41..0xFF5A -> sb.append(('a'.code + code - 0xFF41).toChar())
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    /** 去掉所有空白，OCR 把「确定」拆成两个框时也能命中。 */
    fun compact(text: String): String = normalize(text).replace(Regex("\\s+"), "").lowercase()
}
