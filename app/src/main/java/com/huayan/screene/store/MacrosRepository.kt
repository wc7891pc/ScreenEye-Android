package com.huayan.screene.store

import android.content.Context
import com.huayan.screene.model.Macro
import com.huayan.screene.model.MacroStep
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

object MacrosRepository {
    private val macros = mutableListOf<Macro>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private var file: File? = null
    private val lock = Any()

    fun init(context: Context) {
        if (file != null) return
        file = File(context.applicationContext.filesDir, "macros.json")
        load()
    }

    fun all(): List<Macro> = synchronized(lock) { macros.toList() }

    fun get(id: String): Macro? = synchronized(lock) { macros.firstOrNull { it.id == id } }

    fun upsert(macro: Macro) {
        synchronized(lock) {
            val idx = macros.indexOfFirst { it.id == macro.id }
            if (idx >= 0) macros[idx] = macro else macros.add(macro)
            saveLocked()
        }
        listeners.forEach { it() }
    }

    fun delete(id: String) {
        synchronized(lock) {
            macros.removeAll { it.id == id }
            saveLocked()
        }
        listeners.forEach { it() }
    }

    fun addListener(listener: () -> Unit) = listeners.add(listener)
    fun removeListener(listener: () -> Unit) = listeners.remove(listener)

    private fun load() {
        val f = file ?: return
        if (!f.exists()) return
        try {
            val arr = JSONArray(f.readText())
            synchronized(lock) {
                macros.clear()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val steps = mutableListOf<MacroStep>()
                    val sa = o.optJSONArray("steps") ?: JSONArray()
                    for (j in 0 until sa.length()) {
                        val s = sa.getJSONObject(j)
                        steps.add(
                            MacroStep(
                                type = s.optString("type", MacroStep.TYPE_TAP),
                                x1 = s.optDouble("x1", 0.0).toFloat(),
                                y1 = s.optDouble("y1", 0.0).toFloat(),
                                x2 = s.optDouble("x2", 0.0).toFloat(),
                                y2 = s.optDouble("y2", 0.0).toFloat(),
                                durationMs = s.optInt("durationMs", 0),
                                waitMs = s.optInt("waitMs", 0),
                            )
                        )
                    }
                    macros.add(
                        Macro(
                            id = o.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                            name = o.optString("name", "未命名动作"),
                            steps = steps,
                            createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                        )
                    )
                }
            }
        } catch (t: Throwable) {
            Logger.log("读取动作失败：${t.message}")
        }
    }

    private fun saveLocked() {
        val f = file ?: return
        try {
            val arr = JSONArray()
            macros.forEach { m ->
                arr.put(JSONObject().apply {
                    put("id", m.id)
                    put("name", m.name)
                    put("createdAt", m.createdAt)
                    put("steps", JSONArray().apply {
                        m.steps.forEach { s ->
                            put(JSONObject().apply {
                                put("type", s.type)
                                put("x1", s.x1.toDouble())
                                put("y1", s.y1.toDouble())
                                put("x2", s.x2.toDouble())
                                put("y2", s.y2.toDouble())
                                put("durationMs", s.durationMs)
                                put("waitMs", s.waitMs)
                            })
                        }
                    })
                })
            }
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(arr.toString(2))
            if (f.exists()) f.delete()
            tmp.renameTo(f)
        } catch (t: Throwable) {
            Logger.log("保存动作失败：${t.message}")
        }
    }
}
