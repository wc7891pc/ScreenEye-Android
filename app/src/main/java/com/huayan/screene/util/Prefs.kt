package com.huayan.screene.util

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private const val FILE = "screene_settings"
    private lateinit var sp: SharedPreferences

    const val DEFAULT_SCAN_MS = 700
    const val DEFAULT_CAP_WIDTH = 960
    const val DEFAULT_THRESHOLD = 85   // 0..100
    const val DEFAULT_PICK_DELAY = 5

    fun init(context: Context) {
        sp = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    }

    private fun p(): SharedPreferences {
        if (!::sp.isInitialized) throw IllegalStateException("Prefs 未初始化")
        return sp
    }

    var scanMs: Int
        get() = p().getInt("scanMs", DEFAULT_SCAN_MS).coerceIn(250, 3000)
        set(value) = p().edit().putInt("scanMs", value.coerceIn(250, 3000)).apply()

    var capWidth: Int
        get() = p().getInt("capWidth", DEFAULT_CAP_WIDTH)
        set(value) = p().edit().putInt("capWidth", value).apply()

    var threshold: Int
        get() = p().getInt("threshold", DEFAULT_THRESHOLD).coerceIn(50, 99)
        set(value) = p().edit().putInt("threshold", value.coerceIn(50, 99)).apply()

    var multiScale: Boolean
        get() = p().getBoolean("multiScale", true)
        set(value) = p().edit().putBoolean("multiScale", value).apply()

    var dryRun: Boolean
        get() = p().getBoolean("dryRun", false)
        set(value) = p().edit().putBoolean("dryRun", value).apply()

    var pickDelay: Int
        get() = p().getInt("pickDelay", DEFAULT_PICK_DELAY).coerceIn(2, 20)
        set(value) = p().edit().putInt("pickDelay", value.coerceIn(2, 20)).apply()

    var volumeStop: Boolean
        get() = p().getBoolean("volumeStop", false)
        set(value) = p().edit().putBoolean("volumeStop", value).apply()

    // ---- 检查更新 ----
    /** auto / github / gitee */
    var updateSource: String
        get() = p().getString("updateSource", "auto") ?: "auto"
        set(value) = p().edit().putString("updateSource", value).apply()

    var updateAutoCheck: Boolean
        get() = p().getBoolean("updateAutoCheck", true)
        set(value) = p().edit().putBoolean("updateAutoCheck", value).apply()

    var updateLastCheck: Long
        get() = p().getLong("updateLastCheck", 0L)
        set(value) = p().edit().putLong("updateLastCheck", value).apply()
}
