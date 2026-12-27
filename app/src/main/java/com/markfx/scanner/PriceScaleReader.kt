package com.markfx.scanner

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/** OCR ценовой шкалы. Распознанные подписи остаются кандидатами до проверки геометрии. */
object PriceScaleReader {
    data class PriceLevel(val price: Double, val y: Float, val label: String, val x: Float)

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
        // Ценовые подписи расположены у правого края самого графика,
        // непосредственно слева от вертикальной шкалы настроения/сделки.
        // На актуальном портретном макете Pocket Option подписи цены находятся
        // левее правой шкалы сделок, примерно в диапазоне X=64–72%.
        // Старый диапазон 69–76% обрезал начало цифр на узких экранах POCO.
        val left = (width * 0.64f).toInt().coerceIn(0, width - 1)
        val right = (width * 0.72f).toInt().coerceIn(left + 1, width)
        val top = (height * 0.18f).toInt().coerceIn(0, height - 1)
        val bottom = (height * 0.78f).toInt().coerceIn(top + 1, height)
        val cropWidth = right - left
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

        val task = try {
            recognizer.process(InputImage.fromBitmap(enlarged, 0))
        } catch (_: Exception) {
            enlarged.recycle()
            onResult(emptyList(), "ошибка запуска OCR ценовой шкалы")
            return
        }
        task.addOnCompleteListener { completed ->
            try {
                val parsed = try {
                    if (completed.isSuccessful) {
                    completed.result.textBlocks.flatMap { it.lines }.mapNotNull { line ->
                        val match = Regex("\\d+[.,]\\d{3,}").find(line.text)
                            ?: return@mapNotNull null
                        val normalized = match.value.replace(',', '.')
                        val price = normalized.toDoubleOrNull() ?: return@mapNotNull null
                        val box = line.boundingBox ?: return@mapNotNull null
                        val y = top + box.centerY() / scale.toFloat()
                        if (hasBlueMarker(pixels, cropWidth, cropHeight, box, scale)) return@mapNotNull null
                        PriceLevel(price, y, match.value, left + box.centerX() / scale.toFloat())
                    }.distinctBy { it.label to it.y.toInt() }.sortedBy { it.y }.take(12)
                } else emptyList()

                val description = if (levels.isEmpty()) {
                    if (completed.isSuccessful) "подписи цены не распознаны"
                    else "ошибка чтения ценовой шкалы"
                } else {
                    levels.joinToString(" | ") { "${it.label} (X=${it.x.toInt()}, Y=${it.y.toInt()})" }
                }
                    } else emptyList()
                } catch (_: Exception) {
                    emptyList()
                }
                val levels = parsed
                val description = if (levels.isEmpty()) "ошибка или пустой результат OCR ценовой шкалы" else
                    levels.joinToString(" | ") { "${it.label} (X=${it.x.toInt()}, Y=${it.y.toInt()})" }
                onResult(levels, description)
            } finally {
                if (!enlarged.isRecycled) enlarged.recycle()
            }
        }
    }

    private fun hasBlueMarker(
        pixels: IntArray,
        width: Int,
        height: Int,
        enlargedBox: android.graphics.Rect,
        scale: Int
    ): Boolean {
        val centerY = enlargedBox.centerY() / scale
        val startX = (width * 0.70f).toInt()
        val endX = width - 1
        val fromY = (centerY - 5).coerceAtLeast(0)
        val toY = (centerY + 5).coerceAtMost(height - 1)
        var bluePixels = 0
        var sampled = 0
        for (y in fromY..toY) {
            for (x in startX..endX) {
                val color = pixels[y * width + x]
                val r = (color shr 16) and 0xff
                val g = (color shr 8) and 0xff
                val b = color and 0xff
                sampled++
                if (b >= 105 && b - r >= 28 && b - g >= 12) bluePixels++
            }
        }
        return sampled > 0 && bluePixels.toFloat() / sampled >= 0.10f
    }

    /**
     * Оставляет только последовательные отметки, согласованные с обычной вертикальной
     * ценовой шкалой: ниже на экране цена должна быть меньше. Не делает выводов,
     * если OCR перепутал цифры или захватил посторонний текст.
     */
    fun validatedLevels(levels: List<PriceLevel>): List<PriceLevel> {
        val ordered = levels.sortedBy { it.y }
        if (ordered.size < 2) return emptyList()
        val result = mutableListOf<PriceLevel>()
        for (level in ordered) {
            val previous = result.lastOrNull()
            if (previous == null || (level.y > previous.y && level.price < previous.price)) {
                result.add(level)
            }
        }
        return result.takeIf { it.size >= 2 } ?: emptyList()
    }


    /**
     * Диагностика равномерности шкалы. OCR может дать монотонные цены,
     * но ошибиться в одной цифре; такой интервал часто резко меняет наклон.
     * Результат только предупреждает — не отключает интерполяцию автоматически.
     */
    fun spacingDiagnostic(levels: List<PriceLevel>): String {
        val ordered = validatedLevels(levels)
        if (ordered.size < 3) return "недостаточно отметок для проверки шага шкалы"
        val slopes = ordered.zipWithNext().mapNotNull { (a, b) ->
            val pixelDelta = b.y - a.y
            val priceDelta = a.price - b.price
            if (pixelDelta > 0f && priceDelta > 0.0 &&
                pixelDelta.isFinite() && priceDelta.isFinite()
            ) priceDelta / pixelDelta else null
        }
        if (slopes.size < 2) return "недостаточно интервалов для проверки шага шкалы"
        val sorted = slopes.sorted()
        val median = sorted[sorted.size / 2]
        if (!median.isFinite() || median <= 0.0) return "шаг шкалы не удалось проверить"
        val outliers = slopes.count { it > median * 4.0 || it < median * 0.25 }
        return if (outliers == 0) {
            "шаг ценовой шкалы выглядит согласованным"
        } else {
            "подозрительных интервалов шкалы: $outliers из ${slopes.size} (возможна ошибка OCR)"
        }
    }

    /** Переводит Y-пиксель в цену только внутри проверенного интервала шкалы. */
    fun priceAtY(y: Float, levels: List<PriceLevel>): Double? {
        val ordered = validatedLevels(levels)
        if (ordered.size < 2) return null
        val pair = ordered.zipWithNext().firstOrNull { (a, b) ->
            y >= a.y && y <= b.y && b.y > a.y && b.price < a.price
        } ?: return null
        val (topLevel, bottomLevel) = pair
        // A monotonic OCR scale can still contain a misread digit. Compare this
        // interval's price-per-pixel slope with the median of the full scale.
        // Do not interpolate through a single extreme interval: that would turn
        // one OCR typo into plausible-looking but false OHLC prices.
        val slopes = ordered.zipWithNext().map { (a, b) ->
            (a.price - b.price) / (b.y - a.y)
        }.filter { it.isFinite() && it > 0.0 }.sorted()
        if (slopes.isEmpty()) return null
        val middle = slopes.size / 2
        val medianSlope = if (slopes.size % 2 == 0) {
            (slopes[middle - 1] + slopes[middle]) / 2.0
        } else slopes[middle]
        val localSlope = (topLevel.price - bottomLevel.price) /
            (bottomLevel.y - topLevel.y)
        if (!medianSlope.isFinite() || medianSlope <= 0.0 ||
            localSlope < medianSlope * 0.25 || localSlope > medianSlope * 4.0
        ) return null
        val fraction = (y - topLevel.y) / (bottomLevel.y - topLevel.y)
        return topLevel.price + (bottomLevel.price - topLevel.price) * fraction
    }
}
