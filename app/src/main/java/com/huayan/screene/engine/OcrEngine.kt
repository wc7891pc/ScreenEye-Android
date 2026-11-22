package com.huayan.screene.engine

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.util.concurrent.TimeUnit

data class OcrBlock(val text: String, val box: Rect)

data class OcrResult(val text: String, val blocks: List<OcrBlock>) {
    fun centerOfKeyword(keyword: String): Pair<Float, Float>? {
        val target = TextUtil.compact(keyword)
        if (target.isEmpty()) return null
        val hit = blocks.firstOrNull { TextUtil.compact(it.text).contains(target) } ?: return null
        return hit.box.centerX().toFloat() to hit.box.centerY().toFloat()
    }
}

object OcrEngine {
    private val recognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    fun recognize(bitmap: Bitmap): OcrResult {
        val prepared = prepare(bitmap)
        val image = try {
            InputImage.fromBitmap(prepared.bitmap, 0)
        } catch (t: Throwable) {
            if (prepared.bitmap !== bitmap) prepared.bitmap.recycle()
            return OcrResult("", emptyList())
        }
        return try {
            val result = Tasks.await(recognizer.process(image), 8, TimeUnit.SECONDS)
            val blocks = mutableListOf<OcrBlock>()
            val parts = mutableListOf<String>()
            for (b in result.textBlocks) {
                val box = b.boundingBox ?: continue
                val scaled = Rect(
                    (box.left / prepared.scale).toInt(),
                    (box.top / prepared.scale).toInt(),
                    (box.right / prepared.scale).toInt(),
                    (box.bottom / prepared.scale).toInt(),
                )
                blocks.add(OcrBlock(b.text, scaled))
                parts.add(b.text)
            }
            OcrResult(parts.joinToString(" "), blocks)
        } catch (t: Throwable) {
            OcrResult("", emptyList())
        } finally {
            if (prepared.bitmap !== bitmap) prepared.bitmap.recycle()
        }
    }

    private data class Prepared(val bitmap: Bitmap, val scale: Float)

    private fun prepare(src: Bitmap): Prepared {
        if (src.width >= 380 && src.height >= 110) return Prepared(src, 1f)
        val s = 2f
        return try {
            Prepared(Bitmap.createScaledBitmap(src, (src.width * s).toInt(), (src.height * s).toInt(), true), s)
        } catch (_: Throwable) {
            Prepared(src, 1f)
        }
    }
}
