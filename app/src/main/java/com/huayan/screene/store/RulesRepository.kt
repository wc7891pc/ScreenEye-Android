package com.huayan.screene.store

import android.content.Context
import com.huayan.screene.model.NormRect
import com.huayan.screene.model.Rule
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

object RulesRepository {
    private val rules = mutableListOf<Rule>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private var file: File? = null
    private val lock = Any()

    fun init(context: Context) {
        if (file != null) return
        file = File(context.applicationContext.filesDir, "rules.json")
        load()
    }

    fun all(): List<Rule> = synchronized(lock) { rules.toList() }

    fun get(id: String): Rule? = synchronized(lock) { rules.firstOrNull { it.id == id } }

    fun upsert(rule: Rule) {
        synchronized(lock) {
            val idx = rules.indexOfFirst { it.id == rule.id }
            if (idx >= 0) rules[idx] = rule else rules.add(rule)
            saveLocked()
        }
        notifyChanged()
    }

    fun delete(id: String) {
        synchronized(lock) {
            rules.removeAll { it.id == id }
            saveLocked()
        }
        notifyChanged()
    }

    fun setEnabled(id: String, enabled: Boolean) {
        synchronized(lock) {
            rules.firstOrNull { it.id == id }?.enabled = enabled
            saveLocked()
        }
        notifyChanged()
    }

    fun addListener(listener: () -> Unit) = listeners.add(listener)
    fun removeListener(listener: () -> Unit) = listeners.remove(listener)

    private fun notifyChanged() {
        listeners.forEach { it() }
    }

    private fun load() {
        val f = file ?: return
        if (!f.exists()) return
        try {
            val arr = JSONArray(f.readText())
            synchronized(lock) {
                rules.clear()
                for (i in 0 until arr.length()) {
                    parse(arr.getJSONObject(i))?.let { rules.add(it) }
                }
            }
        } catch (t: Throwable) {
            Logger.log("读取规则失败：${t.message}")
        }
    }

    private fun saveLocked() {
        val f = file ?: return
        try {
            val arr = JSONArray()
            rules.forEach { arr.put(toJson(it)) }
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(arr.toString(2))
            if (f.exists()) f.delete()
            tmp.renameTo(f)
        } catch (t: Throwable) {
            Logger.log("保存规则失败：${t.message}")
        }
    }

    fun toJson(r: Rule): JSONObject = JSONObject().apply {
        put("id", r.id)
        put("name", r.name)
        put("enabled", r.enabled)
        put("trigger", r.trigger)
        put("region", JSONArray().put(r.region.left).put(r.region.top).put(r.region.right).put(r.region.bottom))
        put("text", r.text)
        put("timerSeconds", r.timerSeconds.toDouble())
        put("templatePath", r.templatePath ?: JSONObject.NULL)
        put("action", r.action)
        put("pointX", r.pointX.toDouble())
        put("pointY", r.pointY.toDouble())
        put("pointPx", r.pointPx)
        put("pointPy", r.pointPy)
        put("hasPoint", r.hasPoint)
        put("macroId", r.macroId ?: JSONObject.NULL)
        put("cooldown", r.cooldown.toDouble())
        put("maxRuns", r.maxRuns)
    }

    private fun parse(o: JSONObject): Rule? {
        return try {
            val region = o.optJSONArray("region")
            Rule(
                id = o.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                name = o.optString("name", "未命名规则"),
                enabled = o.optBoolean("enabled", true),
                trigger = o.optString("trigger", Rule.TRIGGER_TEXT),
                region = if (region != null && region.length() >= 4) {
                    NormRect(
                        region.optDouble(0).toFloat(),
                        region.optDouble(1).toFloat(),
                        region.optDouble(2).toFloat(),
                        region.optDouble(3).toFloat(),
                    )
                } else NormRect.full(),
                text = o.optString("text", ""),
                timerSeconds = o.optDouble("timerSeconds", 3.0).toFloat(),
                templatePath = if (o.isNull("templatePath")) null else o.optString("templatePath"),
                action = o.optString("action", Rule.ACTION_TAP),
                pointX = o.optDouble("pointX", 0.5).toFloat(),
                pointY = o.optDouble("pointY", 0.5).toFloat(),
                pointPx = o.optInt("pointPx", -1),
                pointPy = o.optInt("pointPy", -1),
                hasPoint = o.optBoolean("hasPoint", false),
                macroId = if (o.isNull("macroId")) null else o.optString("macroId"),
                cooldown = o.optDouble("cooldown", 1.0).toFloat(),
                maxRuns = o.optInt("maxRuns", 0),
            )
        } catch (t: Throwable) {
            Logger.log("单条规则解析失败：${t.message}")
            null
        }
    }
}
