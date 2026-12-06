package com.markfx.scanner

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/**
 * Reads the S10 countdown shown beside the live candle on the chart.
 * The crop is deliberately narrow to avoid the price scale and trade controls.
 */
object CandleTimerReader {
    data class Reading(val seconds: Int, val label: String)

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    fun read(
        bytes: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int,
        onResult: (Reading?) -> Unit
    ) {
        if (width <= 0 || height <= 0 || pixelStride < 4 ||
            rowStride < width * pixelStride) {
            onResult(null)
            return
        }

        // Relative to the screenshot layout: S10 / mm:ss is beside the live
        // price line, to the left of the right-hand price scale.
        val left = (width * 0.66f).toInt().coerceIn(0, width - 1)
        val right = (width * 0.79f).toInt().coerceIn(left + 1, width)
        val top = (height * 0.415f).toInt().coerceIn(0, height - 1)
        val bottom = (height * 0.465f).toInt().coerceIn(top + 1, height)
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
                if (index + 2 >= bytes.size) continue
                val r = bytes[index].toInt() and 0xff
                val g = bytes[index + 1].toInt() and 0xff
                val b = bytes[index + 2].toInt() and 0xff
                pixels[y * cropWidth + x] = (0xff shl 24) or (r shl 16) or (g shl 8) or b
            }
        }

        val crop = Bitmap.createBitmap(cropWidth, cropHeight, Bitmap.Config.ARGB_8888)
        crop.setPixels(pixels, 0, cropWidth, 0, 0, cropWidth, cropHeight)
        val enlarged = Bitmap.createScaledBitmap(crop, cropWidth * 4, cropHeight * 4, true)
        crop.recycle()

        recognizer.process(InputImage.fromBitmap(enlarged, 0))
            .addOnSuccessListener { result ->
                // Require the chart's S10 marker as well as a mm:ss value.
                val allText = result.text.uppercase()
                val hasTenSecondMarker = Regex("\\bS\\s*10\\b").containsMatchIn(allText)
                val time = Regex("\\b(\\d{1,2}):(\\d{2})\\b")
                    .find(allText)
                val reading = if (hasTenSecondMarker && time != null) {
                    val minutes = time.groupValues[1].toIntOrNull()
                    val seconds = time.groupValues[2].toIntOrNull()
                    if (minutes != null && seconds != null && seconds < 60 &&
                        minutes == 0 && seconds <= 10) {
                        Reading(minutes * 60 + seconds, time.value)
                    } else null
                } else null
                enlarged.recycle()
                onResult(reading)
            }
            .addOnFailureListener {
                enlarged.recycle()
                onResult(null)
            }
    }
}
