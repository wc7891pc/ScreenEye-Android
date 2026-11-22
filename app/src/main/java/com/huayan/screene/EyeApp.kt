package com.huayan.screene

import android.app.Application
import com.huayan.screene.store.Logger
import com.huayan.screene.store.MacrosRepository
import com.huayan.screene.store.RulesRepository
import com.huayan.screene.util.Prefs
import org.opencv.android.OpenCVLoader

class EyeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Logger.init(this)
        com.huayan.screene.capture.CaptureBus.bind(this)
        Prefs.init(this)
        RulesRepository.init(this)
        MacrosRepository.init(this)
        try {
            val ok = OpenCVLoader.initLocal()
            Logger.log(if (ok) "OpenCV 已加载" else "OpenCV 加载失败：找图不可用")
        } catch (t: Throwable) {
            Logger.log("OpenCV 加载异常：${t.message}")
        }
    }
}
