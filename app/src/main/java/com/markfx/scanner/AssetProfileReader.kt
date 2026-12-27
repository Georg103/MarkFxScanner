package com.markfx.scanner

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/**
 * Best-effort OCR of the instrument label in the upper chart/header area.
 * Returns null when the screen does not expose a recognizable pair; callers
 * must keep the current profile rather than guessing from candle appearance.
 */
object AssetProfileReader {
    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private val knownCodes = setOf(
        "USD", "EUR", "GBP", "JPY", "CHF", "AUD", "CAD", "NZD",
        "BTC", "ETH", "LTC", "XRP", "BCH", "EOS", "ADA", "SOL",
        "DOT", "DOGE", "XAU", "XAG"
    )

    fun read(
        bytes: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int,
        onResult: (String?) -> Unit
    ) {
        if (width <= 0 || height <= 0 || pixelStride < 4 ||
            rowStride < width * pixelStride ||
            bytes.size < (height - 1) * rowStride + (width - 1) * pixelStride + 3
        ) {
            onResult(null)
            return
        }

        // Верхняя область графика: заголовок/селектор актива. Не читаем область
        // браузерной строки и не пытаемся выводить актив по самим свечам.
        val left = (width * 0.18f).toInt().coerceIn(0, width - 1)
        val right = (width * 0.82f).toInt().coerceIn(left + 1, width)
        val top = (height * 0.10f).toInt().coerceIn(0, height - 1)
        val bottom = (height * 0.34f).toInt().coerceIn(top + 1, height)
        val cropWidth = right - left
        val cropHeight = bottom - top
        if (cropWidth < 8 || cropHeight < 8) {
            onResult(null)
            return
        }

        val pixels = IntArray(cropWidth * cropHeight)
        for (y in 0 until cropHeight) {
            for (x in 0 until cropWidth) {
                val index = (top + y) * rowStride + (left + x) * pixelStride
                val red = bytes[index].toInt() and 0xff
                val green = bytes[index + 1].toInt() and 0xff
                val blue = bytes[index + 2].toInt() and 0xff
                pixels[y * cropWidth + x] =
                    (0xff shl 24) or (red shl 16) or (green shl 8) or blue
            }
        }

        val crop = Bitmap.createBitmap(cropWidth, cropHeight, Bitmap.Config.ARGB_8888)
        crop.setPixels(pixels, 0, cropWidth, 0, 0, cropWidth, cropHeight)
        val enlarged = Bitmap.createScaledBitmap(crop, cropWidth * 3, cropHeight * 3, true)
        crop.recycle()

        val task = try {
            recognizer.process(InputImage.fromBitmap(enlarged, 0))
        } catch (_: Exception) {
            enlarged.recycle()
            onResult(null)
            return
        }
        task.addOnCompleteListener { completed ->
            try {
                val pair = try {
                    if (completed.isSuccessful) {
                    completed.result.textBlocks.flatMap { it.lines }
                        .mapNotNull { parsePair(it.text) }
                        .distinct()
                        .singleOrNull()
                } else null
                    } else null
                } catch (_: Exception) {
                    null
                }
                onResult(pair)
            } finally {
                if (!enlarged.isRecycled) enlarged.recycle()
            }
        }
    }

    private fun parsePair(raw: String): String? {
        val text = raw.uppercase()
            .replace("О", "O")
            .replace("І", "I")
            .replace(" ", "")
            .replace("_", "/")
        val slashMatch = Regex("([A-Z]{3,5})/([A-Z]{3,5}?)(OTC)?$").find(text)
        val compactMatch = if (slashMatch == null) Regex("([A-Z]{3})([A-Z]{3})(OTC)?$").find(text) else null
        val match = slashMatch ?: compactMatch ?: return null
        val base = match.groupValues[1]
        val quote = match.groupValues[2]
        if (base !in knownCodes || quote !in knownCodes || base == quote) return null
        val otc = match.groupValues[3].isNotEmpty()
        return "$base/$quote" + if (otc) " OTC" else ""
    }
}
