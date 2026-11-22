package com.huayan.screene.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object TimeUtil {
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.CHINA)
    fun now(): String = fmt.format(Date())
}
