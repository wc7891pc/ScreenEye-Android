package com.huayan.screene.util

import org.junit.Assert.assertEquals
import org.junit.Test

class TimerParserTest {
    private fun check(text: String, value: Int?, why: String) {
        assertEquals("input=$text", value to why, TimerParser.parse(text))
    }

    @Test
    fun withSecondMarker() {
        check("30 秒", 30, TimerParser.OK)
        check("剩余时间 30 秒", 30, TimerParser.OK)
        check("1分30秒", 90, TimerParser.OK)
        check("2分10秒", 130, TimerParser.OK)
        check("1:30 秒", 90, TimerParser.OK)
        check("03:05秒", 185, TimerParser.OK)
        check("05 秒钟", 5, TimerParser.OK)
        check("12.5 秒", 12, TimerParser.OK)
        check("剩余 3 0 秒", 30, TimerParser.OK)
    }

    @Test
    fun withoutSecondMarker() {
        check("30", null, TimerParser.NO_MARKER)
        check("01:30", null, TimerParser.NO_MARKER)
        check("第3关", null, TimerParser.NO_MARKER)
        check("血量 88", null, TimerParser.NO_MARKER)
        check("准备开始", null, TimerParser.NO_NUMBER)
    }
}
