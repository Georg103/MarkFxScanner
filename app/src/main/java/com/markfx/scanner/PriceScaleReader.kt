package com.markfx.scanner

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/** OCR ценовой шкалы. Распознанные подписи остаются кандидатами до проверки геометрии. */
object PriceScaleReader {
    data class PriceLevel(val price: Double, val y: Float, val label: String)

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    fun read(
        bytes: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int,
        onResult: (List<PriceLevel>, String) -> Unit
    ) {
        if (width <= 0 || height <= 0 || pixelStride < 4 || rowStride < width * pixelStride) {
            onResult(emptyList(), "некорректный кадр для OCR")
            return
        }
        val requiredBytes = (height - 1L) * rowStride + (width - 1L) * pixelStride + 3L
        if (requiredBytes > bytes.size) {
            onResult(emptyList(), "неполный кадр для OCR")
            return
        }
        val left = (width * 0.88f).toInt().coerceIn(0, width - 1)
        val top = (height * 0.18f).toInt().coerceIn(0, height - 1)
        val bottom = (height * 0.74f).toInt().coerceIn(top + 1, height)
        val cropWidth = width - left
        val cropHeight = bottom - top
        if (cropWidth < 8 || cropHeight < 8) {
            onResult(emptyList(), "область ценовой шкалы слишком мала")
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
        val scale = 3
        val enlarged = Bitmap.createScaledBitmap(crop, cropWidth * scale, cropHeight * scale, true)
        crop.recycle()

        recognizer.process(InputImage.fromBitmap(enlarged, 0))
            .addOnSuccessListener { result ->
                val levels = result.textBlocks.flatMap { it.lines }.mapNotNull { line ->
                    val match = Regex("\\d+[.,]\\d{3,}").find(line.text) ?: return@mapNotNull null
                    val normalized = match.value.replace(',', '.')
                    val price = normalized.toDoubleOrNull() ?: return@mapNotNull null
                    val box = line.boundingBox ?: return@mapNotNull null
                    PriceLevel(price, top + box.centerY() / scale.toFloat(), match.value)
                }.distinctBy { it.label to it.y.toInt() }.sortedBy { it.y }.take(12)

                val description = if (levels.isEmpty()) {
                    "подписи цены не распознаны"
                } else {
                    levels.joinToString(" | ") { "${it.label} (Y=${it.y.toInt()})" }
                }
                onResult(levels, description)
                enlarged.recycle()
            }
            .addOnFailureListener {
                enlarged.recycle()
                onResult(emptyList(), "ошибка чтения ценовой шкалы")
            }
    }

    /** Переводит Y-пиксель в цену только между двумя распознанными отметками шкалы. */
    fun priceAtY(y: Float, levels: List<PriceLevel>): Double? {
        if (levels.size < 2) return null
        val ordered = levels.sortedBy { it.y }
        val upper = ordered.zipWithNext().firstOrNull { (a, b) ->
            y >= a.y && y <= b.y && b.y > a.y
        } ?: return null
        val (topLevel, bottomLevel) = upper
        val fraction = (y - topLevel.y) / (bottomLevel.y - topLevel.y)
        return topLevel.price + (bottomLevel.price - topLevel.price) * fraction
    }
}
