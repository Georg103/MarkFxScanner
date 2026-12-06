package com.markfx.scanner

import android.graphics.Rect
import kotlin.math.abs

/**
 * Экспериментальное восстановление OHLC из пикселей экрана.
 * Значения возвращаются только при наличии тела, обеих теней и калиброванной шкалы.
 */
object OHLCRecognizer {
    data class Candle(
        val x: Int,
        val open: Double,
        val high: Double,
        val low: Double,
        val close: Double,
        val direction: String
    )

    data class Result(val candles: List<Candle>, val message: String, val rejected: Int)
    private data class Slice(val x: Int, val direction: Int, val top: Int, val bottom: Int)

    fun recognize(
        bytes: ByteArray, width: Int, height: Int, rowStride: Int, pixelStride: Int,
        excludedRect: Rect?, rawLevels: List<PriceScaleReader.PriceLevel>
    ): Result {
        if (width <= 0 || height <= 0 || pixelStride < 4 || rowStride < width * pixelStride ||
            bytes.size < (height - 1) * rowStride + (width - 1) * pixelStride + 3
        ) return Result(emptyList(), "кадр некорректен", 0)

        val levels = PriceScaleReader.validatedLevels(rawLevels)
        if (levels.size < 2) return Result(emptyList(), "шкала не откалибрована", 0)

        val left = (width * 0.01f).toInt()
        val right = (width * 0.88f).toInt()
        val top = (height * 0.18f).toInt()
        val bottom = (height * 0.74f).toInt()
        val slices = ArrayList<Slice>()

        for (x in left until right) {
            var best: Slice? = null
            var start = -1
            var direction = 0
            var previous = -2
            fun finish(end: Int) {
                if (start >= 0 && end >= start) {
                    val length = end - start + 1
                    if (length in 7..180 && (best == null || length > best!!.bottom - best!!.top + 1)) {
                        best = Slice(x, direction, start, end)
                    }
                }
            }
            for (y in top until bottom) {
                val masked = excludedRect != null && x >= excludedRect.left && x < excludedRect.right &&
                    y >= excludedRect.top && y < excludedRect.bottom
                val i = y * rowStride + x * pixelStride
                val r = bytes[i].toInt() and 255
                val g = bytes[i + 1].toInt() and 255
                val b = bytes[i + 2].toInt() and 255
                val d = if (masked) 0 else when {
                    g >= 100 && g - r >= 35 && g - b >= 20 -> 1
                    r >= 115 && r - g >= 38 && r - b >= 25 -> -1
                    else -> 0
                }
                if (d != 0 && d == direction && y == previous + 1) previous = y
                else {
                    finish(previous)
                    direction = d
                    start = if (d == 0) -1 else y
                    previous = y
                }
            }
            finish(previous)
            best?.let { slices.add(it) }
        }

        val bodies = mutableListOf<Slice>()
        var group = mutableListOf<Slice>()
        fun median(values: List<Int>) = values.sorted()[values.size / 2]
        fun finishGroup() {
            if (group.isEmpty()) return
            val span = group.last().x - group.first().x + 1
            val fill = group.size.toFloat() / span
            val h = median(group.map { it.bottom - it.top + 1 })
            if (span in 3..22 && fill >= 0.82f && h in 9..160) {
                bodies.add(Slice(median(group.map { it.x }), group.first().direction,
                    median(group.map { it.top }), median(group.map { it.bottom })))
            }
            group = mutableListOf()
        }
        for (slice in slices) {
            val p = group.lastOrNull()
            val joins = p != null && p.direction == slice.direction && slice.x - p.x in 1..3 &&
                abs(slice.top - p.top) <= 35 && abs(slice.bottom - p.bottom) <= 35
            if (!joins) finishGroup()
            group.add(slice)
        }
        finishGroup()

        var rejected = 0
        val candles = bodies.mapNotNull { body ->
            val x = body.x.coerceIn(left, right - 1)
            fun coloredAt(y: Int): Boolean {
                if (y !in top until bottom) return false
                if (excludedRect != null && x >= excludedRect.left && x < excludedRect.right &&
                    y >= excludedRect.top && y < excludedRect.bottom) return false
                val i = y * rowStride + x * pixelStride
                val r = bytes[i].toInt() and 255
                val g = bytes[i + 1].toInt() and 255
                val b = bytes[i + 2].toInt() and 255
                // Тень должна иметь тот же цвет, что и тело этой свечи.
                return if (body.direction > 0) {
                    g >= 100 && g - r >= 35 && g - b >= 20
                } else {
                    r >= 115 && r - g >= 38 && r - b >= 25
                }
            }
            fun wickEnd(from: Int, step: Int): Int? {
                var y = from
                var last = from - step
                var run = 0
                while (y in top until bottom && abs(y - from) <= 260) {
                    if (coloredAt(y)) { run++; last = y }
                    else if (run > 0) break
                    y += step
                }
                return if (run >= 2) last else null
            }
            val highY = wickEnd(body.top - 1, -1) ?: run { rejected++; return@mapNotNull null }
            val lowY = wickEnd(body.bottom + 1, 1) ?: run { rejected++; return@mapNotNull null }
            val openY = if (body.direction > 0) body.bottom else body.top
            val closeY = if (body.direction > 0) body.top else body.bottom
            val open = PriceScaleReader.priceAtY(openY.toFloat(), levels)
            val high = PriceScaleReader.priceAtY(highY.toFloat(), levels)
            val low = PriceScaleReader.priceAtY(lowY.toFloat(), levels)
            val close = PriceScaleReader.priceAtY(closeY.toFloat(), levels)
            if (open == null || high == null || low == null || close == null ||
                high < maxOf(open, close) || low > minOf(open, close) || high <= low ||
                (body.direction > 0 && close <= open) ||
                (body.direction < 0 && close >= open)
            ) {
                rejected++
                null
            } else Candle(x, open, high, low, close, if (body.direction > 0) "бычья" else "медвежья")
        }
        val message = when {
            candles.isNotEmpty() -> "экспериментально восстановлено OHLC: ${candles.size}; нужна сверка"
            rejected > 0 -> "тела найдены, но тени или цены не прошли проверку"
            else -> "свечи с подтверждёнными телами и тенями не найдены"
        }
        return Result(candles, message, rejected)
    }
}
