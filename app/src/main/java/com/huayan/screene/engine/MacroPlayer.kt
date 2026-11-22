package com.huayan.screene.engine

import android.accessibilityservice.AccessibilityService
import com.huayan.screene.access.EyeAccessibilityService
import com.huayan.screene.access.InputExecutor
import com.huayan.screene.model.Macro
import com.huayan.screene.model.MacroStep
import com.huayan.screene.store.Logger

object MacroPlayer {
    @Volatile
    var playingName: String? = null
        private set

    private var cancel = false
    private var worker: Thread? = null
    private val lock = Any()

    fun isPlaying(): Boolean = playingName != null

    fun play(macro: Macro, dryRun: Boolean = false, source: String = "动作"): Boolean {
        synchronized(lock) {
            if (playingName != null) {
                Logger.log("$source：已有动作在播放，忽略「${macro.name}」")
                return false
            }
            if (macro.steps.isEmpty()) {
                Logger.log("$source：动作「${macro.name}」是空的")
                return false
            }
            cancel = false
            playingName = macro.name
        }
        Logger.log("$source：开始播放「${macro.name}」（${macro.steps.size} 步）${if (dryRun) "· 演练" else ""}")
        val thread = Thread({
            var executed = 0
            try {
                for (step in macro.steps) {
                    if (cancel) break
                    execute(step, dryRun)
                    executed++
                }
                Logger.log("$source：动作「${macro.name}」结束，执行 $executed/${macro.steps.size} 步")
            } catch (t: Throwable) {
                Logger.log("$source：动作中断：${t.message}")
            } finally {
                synchronized(lock) {
                    playingName = null
                    worker = null
                }
            }
        }, "screene-macro")
        synchronized(lock) { worker = thread }
        thread.start()
        return true
    }

    fun stop() {
        synchronized(lock) {
            cancel = true
            worker?.interrupt()
        }
        Logger.log("动作播放已请求停止")
    }

    private fun execute(step: MacroStep, dryRun: Boolean) {
        when (step.type) {
            MacroStep.TYPE_TAP -> {
                if (!dryRun) {
                    InputExecutor.runBlocking {
                        EyeAccessibilityService.instance?.tap(
                            (step.x1 * screenW()).toInt(),
                            (step.y1 * screenH()).toInt()
                        ) ?: false
                    }
                }
                sleep(180L)
            }
            MacroStep.TYPE_SWIPE -> {
                if (!dryRun) {
                    InputExecutor.runBlocking {
                        EyeAccessibilityService.instance?.swipe(
                            (step.x1 * screenW()).toInt(),
                            (step.y1 * screenH()).toInt(),
                            (step.x2 * screenW()).toInt(),
                            (step.y2 * screenH()).toInt(),
                            step.durationMs.coerceAtLeast(100)
                        ) ?: false
                    }
                }
                sleep((step.durationMs + 150).toLong())
            }
            MacroStep.TYPE_WAIT -> sleep(step.waitMs.coerceAtLeast(1).toLong())
            MacroStep.TYPE_BACK -> {
                if (!dryRun) {
                    InputExecutor.runBlocking {
                        EyeAccessibilityService.instance?.performGlobal(AccessibilityService.GLOBAL_ACTION_BACK) ?: false
                    }
                }
                sleep(300L)
            }
            MacroStep.TYPE_HOME -> {
                if (!dryRun) {
                    InputExecutor.runBlocking {
                        EyeAccessibilityService.instance?.performGlobal(AccessibilityService.GLOBAL_ACTION_HOME) ?: false
                    }
                }
                sleep(300L)
            }
        }
    }

    private fun screenW(): Float =
        EyeAccessibilityService.instance?.let { com.huayan.screene.util.ScreenUtil.screenSize(it).x.toFloat() } ?: 1080f

    private fun screenH(): Float =
        EyeAccessibilityService.instance?.let { com.huayan.screene.util.ScreenUtil.screenSize(it).y.toFloat() } ?: 2400f

    private fun sleep(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }
}
