package com.huayan.screene.engine

import android.graphics.Bitmap
import com.huayan.screene.capture.Frame
import com.huayan.screene.model.NormRect
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

data class MatchResult(val score: Double, val normX: Float, val normY: Float)

object TemplateMatcher {
    fun match(
        frame: Frame,
        region: NormRect,
        template: Bitmap,
        threshold: Double,
        multiScale: Boolean,
    ): MatchResult? {
        if (template.width < 3 || template.height < 3) return null
        val crop = frame.crop(region) ?: return null
        val src = Mat()
        val gray = Mat()
        val tpl = Mat()
        val tplGray = Mat()
        try {
            Utils.bitmapToMat(crop, src)
            Imgproc.cvtColor(src, gray, Imgproc.COLOR_RGBA2GRAY)
            Utils.bitmapToMat(template, tpl)
            Imgproc.cvtColor(tpl, tplGray, Imgproc.COLOR_RGBA2GRAY)

            val scales = if (multiScale) listOf(1.0, 0.9, 1.08) else listOf(1.0)
            var best: MatchResult? = null
            for (scale in scales) {
                val scaled = Mat()
                try {
                    val w = (tplGray.cols() * scale).toInt()
                    val h = (tplGray.rows() * scale).toInt()
                    if (w < 3 || h < 3) continue
                    if (w >= gray.cols() || h >= gray.rows()) continue
                    Imgproc.resize(tplGray, scaled, Size(w.toDouble(), h.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
                    val result = Mat()
                    try {
                        Imgproc.matchTemplate(gray, scaled, result, Imgproc.TM_CCOEFF_NORMED)
                        val mm = Core.minMaxLoc(result)
                        if (mm.maxVal >= threshold) {
                            val cx = mm.maxLoc.x + w / 2.0
                            val cy = mm.maxLoc.y + h / 2.0
                            val nx = region.left + (cx / gray.cols()) * region.width
                            val ny = region.top + (cy / gray.rows()) * region.height
                            val candidate = MatchResult(mm.maxVal, nx.toFloat(), ny.toFloat())
                            if (best == null || candidate.score > best.score) best = candidate
                        }
                    } finally {
                        result.release()
                    }
                } finally {
                    scaled.release()
                }
            }
            return best
        } catch (t: Throwable) {
            return null
        } finally {
            src.release()
            gray.release()
            tpl.release()
            tplGray.release()
            if (crop !== frame.bitmap) crop.recycle()
        }
    }
}
