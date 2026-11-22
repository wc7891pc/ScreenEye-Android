package com.huayan.screene.ui

import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.RectF
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.huayan.screene.R
import com.huayan.screene.access.EyeAccessibilityService
import com.huayan.screene.access.OverlayController
import com.huayan.screene.capture.CaptureBus
import com.huayan.screene.model.Macro
import com.huayan.screene.model.MacroStep
import com.huayan.screene.store.Logger
import com.huayan.screene.store.MacrosRepository
import com.huayan.screene.util.MacroDraft
import com.huayan.screene.util.PickBus
import com.huayan.screene.util.Prefs
import android.content.Intent
import kotlin.math.min

class MacroRecordActivity : AppCompatActivity() {

    private lateinit var ivShot: ImageView
    private lateinit var tvStepCount: TextView
    private lateinit var overlay: RecordOverlayView
    private var bitmap: Bitmap? = null
    private val steps = mutableListOf<MacroStep>()
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_macro_record)
        ivShot = findViewById(R.id.ivShot)
        overlay = findViewById(R.id.overlay)
        tvStepCount = findViewById(R.id.tvStepCount)

        overlay.onStep = { step ->
            if (steps.size >= 60) {
                Toast.makeText(this, "一步最多 60 个动作", Toast.LENGTH_SHORT).show()
            } else {
                steps.add(step)
                overlay.setSteps(steps)
                updateCount()
            }
        }

        findViewById<Button>(R.id.btnCancel).setOnClickListener { finish() }
        findViewById<Button>(R.id.btnUndo).setOnClickListener {
            if (steps.isNotEmpty()) {
                steps.removeAt(steps.size - 1)
                overlay.setSteps(steps)
                updateCount()
            } else {
                Toast.makeText(this, "还没有可撤销的步骤", Toast.LENGTH_SHORT).show()
            }
        }
        findViewById<Button>(R.id.btnWait).setOnClickListener {
            steps.add(MacroStep(type = MacroStep.TYPE_WAIT, waitMs = 1000))
            overlay.setSteps(steps)
            updateCount()
        }
        findViewById<Button>(R.id.btnSave).setOnClickListener { askNameAndSave() }

        val shot = MacroDraft.shot
        if (shot != null) {
            MacroDraft.shot = null
            loadShot(shot)
        } else {
            startTargetCapture()
        }
    }

    /** 先让用户切到目标应用，延时后从捕获流里取一张整屏图，再拉回本页描点。 */
    private fun startTargetCapture() {
        if (CaptureBus.service == null) {
            Toast.makeText(this, "先回主界面点「开启屏幕捕获」，再来录动作", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        val delay = Prefs.pickDelay.coerceIn(3, 15)
        Toast.makeText(this, "现在切到要操作的界面，${delay} 秒后自动截屏", Toast.LENGTH_LONG).show()
        moveTaskToBack(true)
        handler.postDelayed({
            val latest = CaptureBus.service?.frameSource?.latest
            val copy = try {
                latest?.bitmap?.copy(Bitmap.Config.ARGB_8888, false)
            } catch (_: Throwable) {
                null
            }
            if (copy == null) {
                Logger.log("录制截屏失败：没有可用画面")
                return@postDelayed
            }
            MacroDraft.shot = copy
            val back = Intent(this, MacroRecordActivity::class.java)
            val svc = EyeAccessibilityService.instance
            if (svc != null) {
                OverlayController.showReturnChip(svc, "画面已截好 ✓ 点这里录制动作") {
                    PickBus.reopenWith(svc, back)
                }
            } else {
                PickBus.reopenWith(this, back)
            }
        }, delay * 1000L)
    }

    private fun loadShot(shot: Bitmap) {
        bitmap?.recycle()
        bitmap = shot
        ivShot.setImageBitmap(shot)
        steps.clear()
        overlay.setSteps(steps)
        updateCount()
        ivShot.post { refreshImageRect() }
    }

    override fun onResume() {
        super.onResume()
        val shot = MacroDraft.shot
        if (shot != null && shot !== bitmap) {
            MacroDraft.shot = null
            loadShot(shot)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refreshImageRect()
    }

    private fun refreshImageRect() {
        val b = bitmap ?: return
        val vw = ivShot.width
        val vh = ivShot.height
        if (vw <= 0 || vh <= 0) return
        val scale = min(vw / b.width.toFloat(), vh / b.height.toFloat())
        val dw = b.width * scale
        val dh = b.height * scale
        val left = (vw - dw) / 2f
        val top = (vh - dh) / 2f
        overlay.setImageRect(RectF(left, top, left + dw, top + dh), b.width, b.height)
        overlay.setSteps(steps)
    }

    private fun updateCount() {
        val last = steps.lastOrNull()?.describe() ?: "还没记录"
        tvStepCount.text = "已记录 ${steps.size} 步 · 最近：$last"
    }

    private fun askNameAndSave() {
        if (steps.isEmpty()) {
            Toast.makeText(this, "先在这张截图上点一下或划一下", Toast.LENGTH_SHORT).show()
            return
        }
        val input = EditText(this).apply {
            setText("动作 ${MacrosRepository.all().size + 1}")
            setSelectAllOnFocus(true)
            setTextColor(0xFFE6F1FF.toInt())
        }
        AlertDialog.Builder(this)
            .setTitle("给动作起个名字")
            .setView(input)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存") { _, _ ->
                val name = input.text.toString().trim().ifBlank { "动作 ${MacrosRepository.all().size + 1}" }
                val macro = Macro(name = name, steps = steps.toMutableList())
                MacrosRepository.upsert(macro)
                Logger.log("动作「$name」已保存，${steps.size} 步")
                Toast.makeText(this, "已保存「$name」", Toast.LENGTH_SHORT).show()
                finish()
            }
            .show()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        bitmap?.recycle()
        bitmap = null
    }
}
