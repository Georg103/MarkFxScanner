package com.markfx.scanner

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.math.abs

/**
 * Searches the chart's central-right live-candle area for the S10 label and its
 * nearby countdown. The vertical position is not fixed: it follows the live
 * price line as the chart moves.
 */
object CandleTimerReader {
    data class Reading(val seconds: Int, val label: String, val timeframe: String, val periodSeconds: Int)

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
            rowStride < width * pixelStride ||
            bytes.size < (height - 1) * rowStride + (width - 1) * pixelStride + 3
        ) {
            onResult(null)
            return
        }

        // Search a broad chart strip. Unlike the earlier implementation, this
        // does not assume the timer stays at one fixed Y coordinate.
        val left = (width * 0.48f).toInt().coerceIn(0, width - 1)
        val right = (width * 0.72f).toInt().coerceIn(left + 1, width)
        val top = (height * 0.18f).toInt().coerceIn(0, height - 1)
        val bottom = (height * 0.90f).toInt().coerceIn(top + 1, height)
        val cropWidth = right - left
        val cropHeight = bottom - top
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
        val scale = 3
        val enlarged = Bitmap.createScaledBitmap(crop, cropWidth * scale, cropHeight * scale, true)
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
                val best = try {
                    if (completed.isSuccessful) {
                    val lines = completed.result.textBlocks.flatMap { it.lines }
                    val markerLines = lines.mapNotNull { line ->
                        val normalized = line.text.replace(" ", "").uppercase()
                        val match = Regex("\\b(S10|S5|M1|M5)\\b").find(normalized)
                            ?: return@mapNotNull null
                        val period = when (match.groupValues[1]) {
                            "S5" -> 5
                            "S10" -> 10
                            "M1" -> 60
                            "M5" -> 300
                            else -> return@mapNotNull null
                        }
                        Triple(line, match.groupValues[1], period)
                    }
                    val timeRegex = Regex("\\b(\\d{1,2}):(\\d{2})\\b")
                    var reading: Reading? = null
                    for ((marker, timeframe, periodSeconds) in markerLines) {
                        val markerBox = marker.boundingBox ?: continue
                        val nearby = lines.mapNotNull { line ->
                            val box = line.boundingBox ?: return@mapNotNull null
                            val match = timeRegex.find(line.text) ?: return@mapNotNull null
                            val verticalDistance = abs(box.centerY() - markerBox.centerY())
                            val horizontalDistance = when {
                                box.right < markerBox.left -> markerBox.left - box.right
                                markerBox.right < box.left -> box.left - markerBox.right
                                else -> 0
                            }
                            if (verticalDistance > 210 || horizontalDistance > 240) return@mapNotNull null
                            val minutes = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
                            val seconds = match.groupValues[2].toIntOrNull() ?: return@mapNotNull null
                            if (seconds !in 0..59) return@mapNotNull null
                            val totalSeconds = minutes * 60 + seconds
                            if (totalSeconds !in 0..periodSeconds) return@mapNotNull null
                            Triple(verticalDistance, totalSeconds, match.value)
                        }.minByOrNull { it.first }
                        if (nearby != null) {
                            reading = Reading(nearby.second, nearby.third, timeframe, periodSeconds)
                            break
                        }
                    }
                    reading
                } else null
                    } else null
                } catch (_: Exception) {
                    null
                }
                onResult(best)
            } finally {
                if (!enlarged.isRecycled) enlarged.recycle()
            }
        }
    }
}
