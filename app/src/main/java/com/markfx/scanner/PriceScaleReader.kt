package com.markfx.scanner

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/** OCR of enlarged price-axis crop. Results are candidates, never trusted prices by themselves. */
object PriceScaleReader {
    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    fun read(
        bytes: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int,
        onResult: (String) -> Unit
    ) {
        if (width <= 0 || height <= 0 || pixelStride < 4 || rowStride < width * pixelStride) {
            onResult("некорректный кадр для OCR")
            return
        }
        val requiredBytes = (height - 1L) * rowStride + (width - 1L) * pixelStride + 3L
        if (requiredBytes > bytes.size) {
            onResult("неполный кадр для OCR")
            return
        }
        val left = (width * 0.88f).toInt().coerceIn(0, width - 1)
        val top = (height * 0.18f).toInt().coerceIn(0, height - 1)
        val bottom = (height * 0.74f).toInt().coerceIn(top + 1, height)
        val cropWidth = width - left
        val cropHeight = bottom - top
        if (cropWidth < 8 || cropHeight < 8) {
            onResult("область ценовой шкалы слишком мала")
            return
        }

        val pixels = IntArray(cropWidth * cropHeight)
        for (y in 0 until cropHeight) {
            for (x in 0 until cropWidth) {
                val index = (top + y) * rowStride + (left + x) * pixelStride
                if (index + 2 >= bytes.size) continue
                val r = bytes[index].toInt() and 0xff
                val g = bytes[index + 1].toInt() and 0xff
                val b = bytes[index + 2].toInt() and 0xff
                pixels[y * cropWidth + x] = (0xff shl 24) or (r shl 16) or (g shl 8) or b
            }
        }

        val crop = Bitmap.createBitmap(cropWidth, cropHeight, Bitmap.Config.ARGB_8888)
        crop.setPixels(pixels, 0, cropWidth, 0, 0, cropWidth, cropHeight)
        val enlarged = Bitmap.createScaledBitmap(crop, cropWidth * 3, cropHeight * 3, true)
        crop.recycle()

        recognizer.process(InputImage.fromBitmap(enlarged, 0))
            .addOnSuccessListener { result ->
                val candidates = result.textBlocks.flatMap { it.lines }
                    .map { it.text.trim() }
                    .filter { it.matches(Regex(".*\\d[.,]\\d{3,}.*")) }
                    .take(6)
                onResult(if (candidates.isEmpty()) "подписи цены не распознаны" else candidates.joinToString(" | "))
                enlarged.recycle()
            }
            .addOnFailureListener {
                enlarged.recycle()
                onResult("ошибка чтения ценовой шкалы")
            }
    }
}
