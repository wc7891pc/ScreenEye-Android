package com.huayan.screene.store

import android.content.Context
import com.huayan.screene.util.TimeUtil
import java.util.concurrent.CopyOnWriteArrayList

object Logger {
    private val lines = ArrayDeque<String>()
    private val listeners = CopyOnWriteArrayList<(String) -> Unit>()
    private var file: java.io.File? = null
    private val lock = Any()

    fun init(context: Context) {
        val dir = context.applicationContext.filesDir
        file = java.io.File(dir, "screeneye.log")
        synchronized(lock) {
            if (lines.isEmpty()) {
                lines.addLast("${TimeUtil.now()} 慧眼屏幕助手启动")
            }
        }
    }

    fun log(message: String) {
        val line = "${TimeUtil.now()} $message"
        synchronized(lock) {
            lines.addLast(line)
            while (lines.size > 400) lines.removeFirst()
            try {
                val f = file
                if (f != null) {
                    if (f.length() > 512 * 1024) f.writeText("")
                    f.appendText(line + "\n")
                }
            } catch (_: Throwable) {
                // 日志落盘失败不影响主流程
            }
        }
        listeners.forEach { it(line) }
    }

    fun snapshot(): String = synchronized(lock) { lines.joinToString("\n") }

    fun clear() {
        synchronized(lock) { lines.clear() }
    }

    fun addListener(listener: (String) -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: (String) -> Unit) {
        listeners.remove(listener)
    }
}
