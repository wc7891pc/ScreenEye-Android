package com.huayan.screene.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.huayan.screene.R
import com.huayan.screene.access.EyeAccessibilityService
import com.huayan.screene.access.InputExecutor
import com.huayan.screene.capture.CaptureBus
import com.huayan.screene.capture.Frame
import com.huayan.screene.model.Macro
import com.huayan.screene.model.NormRect
import com.huayan.screene.model.Rule
import com.huayan.screene.store.Logger
import com.huayan.screene.store.MacrosRepository
import com.huayan.screene.store.RulesRepository
import com.huayan.screene.util.DraftBus
import com.huayan.screene.util.PickBus
import com.huayan.screene.util.PickResult
import com.huayan.screene.util.Prefs
import com.huayan.screene.util.ReturnNotice
import com.huayan.screene.util.ScreenUtil
import java.io.File
import java.io.FileOutputStream

class RuleEditActivity : AppCompatActivity() {

    private lateinit var etName: EditText
    private lateinit var etText: EditText
    private lateinit var etTimer: EditText
    private lateinit var etCooldown: EditText
    private lateinit var etMax: EditText
    private lateinit var spTrigger: Spinner
    private lateinit var spAction: Spinner
    private lateinit var spMacro: Spinner
    private lateinit var tvRegion: TextView
    private lateinit var tvPoint: TextView
    private lateinit var tvTest: TextView
    private lateinit var tvTemplateState: TextView
    private lateinit var tvMacroHint: TextView
    private lateinit var ivTemplate: ImageView
    private lateinit var groupText: View
    private lateinit var groupTimer: View
    private lateinit var groupTemplate: View
    private lateinit var groupPoint: View
    private lateinit var groupMacro: View

    private var rule: Rule = Rule()
    private var editing = false
    private var overlayPrompted = false

    private val triggerLabels = listOf("文字出现", "秒数停住", "图案出现")
    private val triggerCodes = listOf(Rule.TRIGGER_TEXT, Rule.TRIGGER_TIMER, Rule.TRIGGER_TEMPLATE)

    private var actionCodes: List<String> = emptyList()
    private var macroIds: List<String?> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_rule_edit)

        etName = findViewById(R.id.etName)
        etText = findViewById(R.id.etText)
        etTimer = findViewById(R.id.etTimer)
        etCooldown = findViewById(R.id.etCooldown)
        etMax = findViewById(R.id.etMax)
        spTrigger = findViewById(R.id.spTrigger)
        spAction = findViewById(R.id.spAction)
        spMacro = findViewById(R.id.spMacro)
        tvRegion = findViewById(R.id.tvRegion)
        tvPoint = findViewById(R.id.tvPoint)
        tvTest = findViewById(R.id.tvTestResult)
        tvTemplateState = findViewById(R.id.tvTemplateState)
        tvMacroHint = findViewById(R.id.tvMacroHint)
        ivTemplate = findViewById(R.id.ivTemplate)
        groupText = findViewById(R.id.groupText)
        groupTimer = findViewById(R.id.groupTimer)
        groupTemplate = findViewById(R.id.groupTemplate)
        groupPoint = findViewById(R.id.groupPoint)
        groupMacro = findViewById(R.id.groupMacro)

        val incomingId = intent.getStringExtra(EXTRA_RULE_ID)
        val draft = DraftBus.rule
        rule = when {
            draft != null && (incomingId == null || draft.id == incomingId) -> draft
            incomingId != null -> RulesRepository.get(incomingId)?.copy() ?: Rule()
            else -> Rule()
        }
        editing = incomingId != null

        findViewById<Button>(R.id.btnDelete).visibility = if (editing) View.VISIBLE else View.GONE

        setupTriggerSpinner()
        setupMacroSpinner()
        populate()
        setupListeners()
        updateVisibility()

        rule.templatePath?.let { showTemplatePreview(it) }
    }

    private fun setupTriggerSpinner() {
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, triggerLabels)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spTrigger.adapter = adapter
        val idx = triggerCodes.indexOf(rule.trigger).let { if (it < 0) 0 else it }
        spTrigger.setSelection(idx, false)
    }

    private fun setupMacroSpinner() {
        val macros: List<Macro> = MacrosRepository.all()
        macroIds = listOf(null) + macros.map { it.id }
        val labels = mutableListOf("（不播放动作）")
        labels.addAll(macros.map { it.name })
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spMacro.adapter = adapter
        val idx = macroIds.indexOf(rule.macroId).let { if (it < 0) 0 else it }
        spMacro.setSelection(idx, false)
        tvMacroHint.text = if (macros.isEmpty()) "没有动作时，先去「动作」页录一个。" else "动作可以在「动作」页里试放、删除。"
    }

    private fun populate() {
        etName.setText(rule.name)
        etText.setText(rule.text)
        etTimer.setText(formatNum(rule.timerSeconds))
        etCooldown.setText(formatNum(rule.cooldown))
        etMax.setText(rule.maxRuns.toString())
        updateRegionText()
        updatePointText()

        val size = ScreenUtil.screenSize(this)
        tvRegion.text = rule.region.describe(size.x, size.y)
        val point = if (rule.hasPoint) {
            "点击位置 ${(rule.pointX * size.x).toInt()}, ${(rule.pointY * size.y).toInt()}"
        } else {
            "还没取点击位置"
        }
        tvPoint.text = point
    }

    private fun setupListeners() {
        spTrigger.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                rule.trigger = triggerCodes.getOrElse(position) { Rule.TRIGGER_TEXT }
                rebuildActionSpinner()
                updateVisibility()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        spAction.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val code = actionCodes.getOrNull(position) ?: Rule.ACTION_TAP
                if (rule.action != code) rule.action = code
                updateActionRows()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        spMacro.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                rule.macroId = macroIds.getOrNull(position)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        findViewById<Button>(R.id.btnPickRegion).setOnClickListener { startRegionPick(false) }
        findViewById<Button>(R.id.btnCaptureTemplate).setOnClickListener { startRegionPick(true) }
        findViewById<Button>(R.id.btnPickPoint).setOnClickListener { startPointPick() }
        findViewById<Button>(R.id.btnTestTap).setOnClickListener { testTap() }
        findViewById<Button>(R.id.btnSave).setOnClickListener { save() }
        findViewById<Button>(R.id.btnCancel).setOnClickListener {
            DraftBus.rule = null
            finish()
        }
        findViewById<Button>(R.id.btnDelete).setOnClickListener { confirmDelete() }
        findViewById<Button>(R.id.btnTest).setOnClickListener { testRecognition() }

        rebuildActionSpinner()
    }

    private fun rebuildActionSpinner() {
        val entries = when (rule.trigger) {
            Rule.TRIGGER_TIMER -> listOf(
                "点击指定位置" to Rule.ACTION_TAP,
                "播放动作" to Rule.ACTION_MACRO,
                "按返回键" to Rule.ACTION_BACK,
                "回主屏" to Rule.ACTION_HOME
            )
            Rule.TRIGGER_TEMPLATE -> listOf(
                "点击指定位置" to Rule.ACTION_TAP,
                "点在图案中心" to Rule.ACTION_MATCH,
                "播放动作" to Rule.ACTION_MACRO,
                "按返回键" to Rule.ACTION_BACK,
                "回主屏" to Rule.ACTION_HOME
            )
            else -> listOf(
                "点击指定位置" to Rule.ACTION_TAP,
                "点在文字中心" to Rule.ACTION_MATCH,
                "播放动作" to Rule.ACTION_MACRO,
                "按返回键" to Rule.ACTION_BACK,
                "回主屏" to Rule.ACTION_HOME
            )
        }
        val labelsList = entries.map { it.first }
        actionCodes = entries.map { it.second }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labelsList)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)

        val pos = actionCodes.indexOf(rule.action).let { if (it < 0) 0 else it }
        if (rule.action !in actionCodes) rule.action = Rule.ACTION_TAP
        spAction.adapter = adapter
        spAction.setSelection(pos, false)
        updateActionRows()
    }

    private fun updateVisibility() {
        groupText.visibility = if (rule.trigger == Rule.TRIGGER_TEXT) View.VISIBLE else View.GONE
        groupTimer.visibility = if (rule.trigger == Rule.TRIGGER_TIMER) View.VISIBLE else View.GONE
        groupTemplate.visibility = if (rule.trigger == Rule.TRIGGER_TEMPLATE) View.VISIBLE else View.GONE
        updateActionRows()
    }

    private fun updateActionRows() {
        groupPoint.visibility = if (rule.action == Rule.ACTION_TAP || rule.action == Rule.ACTION_MATCH) View.VISIBLE else View.GONE
        groupMacro.visibility = if (rule.action == Rule.ACTION_MACRO) View.VISIBLE else View.GONE
        findViewById<Button>(R.id.btnPickPoint).visibility =
            if (rule.action == Rule.ACTION_TAP) View.VISIBLE else View.GONE
        findViewById<Button>(R.id.btnTestTap).visibility =
            if (rule.action == Rule.ACTION_TAP || rule.action == Rule.ACTION_MATCH) View.VISIBLE else View.GONE
    }

    private fun startRegionPick(wantTemplate: Boolean) {
        if (!EyeAccessibilityService.isEnabled(this)) {
            toast("先开启「无障碍点击服务」，再到目标界面框选")
            return
        }
        val svc = EyeAccessibilityService.instance
        if (svc == null) {
            toast("无障碍服务刚开启，等 2 秒再点一次")
            return
        }
        if (!Settings.canDrawOverlays(this) && !overlayPrompted) {
            overlayPrompted = true
            AlertDialog.Builder(this)
                .setTitle("建议开启「显示在其他应用上层」")
                .setMessage("框选完成后要靠这个权限自动回到编辑页。不开启也能用，但可能停在目标应用，需要自己切回来。")
                .setNegativeButton("先用着") { _, _ -> doStartRegionPick(svc, wantTemplate) }
                .setPositiveButton("去开启") { _, _ ->
                    try {
                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                    } catch (_: Throwable) {
                    }
                }
                .show()
            return
        }
        doStartRegionPick(svc, wantTemplate)
    }

    private fun doStartRegionPick(svc: EyeAccessibilityService, wantTemplate: Boolean) {
        saveDraft(wantTemplate)
        PickBus.begin(this, Intent(this, RuleEditActivity::class.java))
        svc.startRegionPick(Prefs.pickDelay) { ok ->
            if (!ok) runOnUiThread {
                PickBus.reset()
                toast("没能开始框选，请在系统设置里确认无障碍服务已开启")
            }
        }
        toast("${Prefs.pickDelay} 秒后开始框选，请现在切到目标界面")
        moveTaskToBack(true)
    }

    private fun startPointPick() {
        if (!EyeAccessibilityService.isEnabled(this)) {
            toast("先开启「无障碍点击服务」，再到目标界面取点")
            return
        }
        val svc = EyeAccessibilityService.instance
        if (svc == null) {
            toast("无障碍服务刚开启，等 2 秒再点一次")
            return
        }
        if (!Settings.canDrawOverlays(this) && !overlayPrompted) {
            overlayPrompted = true
            AlertDialog.Builder(this)
                .setTitle("建议开启「显示在其他应用上层」")
                .setMessage("取完点要靠这个权限自动回到编辑页。不开启也能用，但可能停在目标应用，需要自己切回来。")
                .setNegativeButton("先用着") { _, _ -> doStartPointPick(svc) }
                .setPositiveButton("去开启") { _, _ ->
                    try {
                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                    } catch (_: Throwable) {
                    }
                }
                .show()
            return
        }
        doStartPointPick(svc)
    }

    private fun doStartPointPick(svc: EyeAccessibilityService) {
        saveDraft(false)
        PickBus.begin(this, Intent(this, RuleEditActivity::class.java))
        svc.startPointPick(Prefs.pickDelay) { ok ->
            if (!ok) runOnUiThread {
                PickBus.reset()
                toast("没能开始取点，请在系统设置里确认无障碍服务已开启")
            }
        }
        toast("${Prefs.pickDelay} 秒后开始取点，请现在切到目标界面")
        moveTaskToBack(true)
    }

    private fun handlePendingPick() {
        com.huayan.screene.access.OverlayController.dismissChip()
        ReturnNotice.cancel(this)
        val result = PickBus.consume() ?: return
        PickBus.returnIntent = null
        when (result) {
            is PickResult.Region -> {
                rule.region = result.rect
                updateRegionText()
                toast("已框选区域")
                if (DraftBus.wantTemplate || rule.trigger == Rule.TRIGGER_TEMPLATE) {
                    val frame = result.frame
                    if (frame == null) {
                        toast("没拿到框选时的画面，先开启屏幕捕获再框一次")
                    } else {
                        val path = saveTemplate(frame, result.rect)
                        if (path != null) {
                            rule.templatePath = path
                            showTemplatePreview(path)
                            toast("图案已截取")
                        } else {
                            toast("图案截取失败，区域再框大一点")
                        }
                    }
                }
            }
            is PickResult.Point -> {
                rule.pointX = result.x
                rule.pointY = result.y
                rule.pointPx = result.px
                rule.pointPy = result.py
                rule.hasPoint = true
                updatePointText()
                toast("已记录点击位置")
            }
            PickResult.Cancel -> toast("已取消取点/框选")
        }
        saveDraft(false)
    }

    private fun saveTemplate(source: Bitmap, rect: NormRect): String? {
        val crop = try {
            val bmp = source
            val l = (rect.left * bmp.width).toInt().coerceIn(0, bmp.width - 1)
            val t = (rect.top * bmp.height).toInt().coerceIn(0, bmp.height - 1)
            val r = (rect.right * bmp.width).toInt().coerceIn(l + 1, bmp.width)
            val b = (rect.bottom * bmp.height).toInt().coerceIn(t + 1, bmp.height)
            Bitmap.createBitmap(bmp, l, t, r - l, b - t)
        } catch (t: Throwable) {
            null
        } ?: return null
        return try {
            val dir = File(filesDir, "templates").apply { mkdirs() }
            val f = File(dir, "tpl_${System.currentTimeMillis()}.png")
            FileOutputStream(f).use { out ->
                if (!crop.compress(Bitmap.CompressFormat.PNG, 100, out)) return null
            }
            f.absolutePath
        } catch (t: Throwable) {
            Logger.log("保存图案失败：${t.message}")
            null
        } finally {
            if (crop !== source) crop.recycle()
        }
    }

    private fun showTemplatePreview(path: String) {
        val bmp = try {
            BitmapFactory.decodeFile(path)
        } catch (_: Throwable) {
            null
        }
        if (bmp == null) {
            ivTemplate.setImageDrawable(null)
            tvTemplateState.text = "图案文件读不出来，重新截一次"
            return
        }
        ivTemplate.setImageBitmap(bmp)
        tvTemplateState.text = "已截取图案 ${bmp.width}×${bmp.height}"
    }

    private fun updateRegionText() {
        val size = ScreenUtil.screenSize(this)
        tvRegion.text = rule.region.describe(size.x, size.y)
    }

    private fun updatePointText() {
        val size = ScreenUtil.screenSize(this)
        tvPoint.text = if (rule.hasPoint) {
            if (rule.pointPx >= 0 && rule.pointPy >= 0) "点击位置 ${rule.pointPx}, ${rule.pointPy}"
            else "点击位置 ${(rule.pointX * size.x).toInt()}, ${(rule.pointY * size.y).toInt()}"
        } else {
            "还没取点击位置"
        }
    }

    /** 用已保存的位置立刻发一次点击，用来确认无障碍手势确实能打到屏幕上。 */
    private fun testTap() {
        if (!rule.hasPoint) {
            toast("先点「取点击位置」，在目标界面选一个位置")
            return
        }
        saveDraft(false)
        val hasPx = rule.pointPx >= 0 && rule.pointPy >= 0
        val label = if (hasPx) "${rule.pointPx}, ${rule.pointPy}"
        else "${(rule.pointX * 100).toInt()}%, ${(rule.pointY * 100).toInt()}%"
        toast("3 秒后点击 $label，请马上切到目标界面")
        Logger.log("准备测试点击：$label")
        Handler(Looper.getMainLooper()).postDelayed({
            if (hasPx) InputExecutor.tapPx(rule.pointPx, rule.pointPy)
            else InputExecutor.tap(rule.pointX, rule.pointY)
            Logger.log("测试点击已发送：$label")
        }, 3000)
        moveTaskToBack(true)
    }

    private fun saveDraft(wantTemplate: Boolean) {
        rule.name = etName.text.toString().trim()
        rule.text = etText.text.toString().trim()
        rule.timerSeconds = etTimer.text.toString().toFloatOrNull() ?: rule.timerSeconds
        rule.cooldown = etCooldown.text.toString().toFloatOrNull() ?: 1f
        rule.maxRuns = etMax.text.toString().toIntOrNull() ?: 0
        DraftBus.rule = rule
        DraftBus.wantTemplate = wantTemplate
    }

    private fun collectAndValidate(): String? {
        saveDraft(false)
        if (rule.name.isBlank()) {
            rule.name = when (rule.trigger) {
                Rule.TRIGGER_TEXT -> "看到「${rule.text.ifBlank { "文字" }}」就动手"
                Rule.TRIGGER_TIMER -> "秒数停住就点"
                else -> "图案出现就点"
            }
            etName.setText(rule.name)
        }
        when (rule.trigger) {
            Rule.TRIGGER_TEXT -> if (rule.text.isBlank()) return "先填要出现的文字"
            Rule.TRIGGER_TIMER -> {
                if (rule.timerSeconds <= 0f) return "秒数不动时长要大于 0"
                if (rule.region.isFull) return "秒数规则要先框选区域，只框数字和后面的「秒」"
            }
            Rule.TRIGGER_TEMPLATE -> {
                if (rule.templatePath == null) return "先框选图案区域，它会自动截取图案"
                if (rule.region.isFull) return "图案规则要先框出图案区域"
            }
        }
        when (rule.action) {
            Rule.ACTION_TAP -> if (!rule.hasPoint) return "还没有取点击位置，点「取点击位置」去目标界面点一下"
            Rule.ACTION_MACRO -> if (rule.macroId == null) return "去「动作」页录一个动作，再回来选上"
        }
        if (rule.cooldown < 0f) rule.cooldown = 0f
        if (rule.maxRuns < 0) rule.maxRuns = 0
        return null
    }

    private fun save() {
        val error = collectAndValidate()
        if (error != null) {
            toast(error)
            return
        }
        RulesRepository.upsert(rule)
        DraftBus.rule = null
        Logger.log("规则「${rule.name}」已保存")
        toast("已保存「${rule.name}」")
        finish()
    }

    private fun confirmDelete() {
        AlertDialog.Builder(this)
            .setTitle("删除规则")
            .setMessage("确定删除「${rule.name}」？")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                RulesRepository.delete(rule.id)
                DraftBus.rule = null
                finish()
            }
            .show()
    }

    private fun testRecognition() {
        saveDraft(false)
        val svc = CaptureBus.service
        if (svc == null) {
            tvTest.text = "屏幕捕获没运行，先回主界面点「开启屏幕捕获」"
            return
        }
        tvTest.text = "识别中…"
        Thread {
            val msg = try {
                svc.engine.recognizeOnce(rule)
            } catch (t: Throwable) {
                "识别出错：${t.message}"
            }
            runOnUiThread { tvTest.text = msg }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        handlePendingPick()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handlePendingPick()
    }

    private fun formatNum(v: Float): String =
        if (v == v.toInt().toFloat()) v.toInt().toString() else v.toString()

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    companion object {
        const val EXTRA_RULE_ID = "rule_id"
    }
}
