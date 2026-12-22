package com.markfx.scanner

import kotlin.math.abs

/**
 * Диагностика геометрии свечи после числовой проверки OHLC.
 * Подозрительная форма даёт предупреждение, но не блокирует сигнал сама по себе:
 * длинные тени и аномальная волатильность могут быть настоящими движениями рынка.
 */
object CandleQualityAssessment {
    data class Result(
        val valid: Boolean,
        val warnings: List<String>
    ) {
        val summary: String
            get() = when {
                !valid -> "OHLC некорректен"
                warnings.isEmpty() -> "форма свечи без явных аномалий"
                else -> warnings.joinToString("; ")
            }
    }

    private fun baselineRange(ranges: List<Double>): Double? {
        val sorted = ranges.filter { it.isFinite() && it > 0.0 }.sorted()
        if (sorted.size < 8) return null
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 0) {
            (sorted[middle - 1] + sorted[middle]) / 2.0
        } else sorted[middle]
    }

    fun assess(
        candle: OHLCRecognizer.Candle,
        previousRanges: List<Double> = emptyList(),
        previousClose: Double? = null
    ): Result {
        val values = listOf(candle.open, candle.high, candle.low, candle.close)
        if (values.any { !it.isFinite() || it <= 0.0 }) return Result(false, listOf("нечисловая цена"))
        val direction = when (candle.direction) {
            "бычья" -> 1
            "медвежья" -> -1
            else -> 0
        }
        if (!OHLCRecognizer.isValidOhlc(
                candle.open, candle.high, candle.low, candle.close, direction
            )
        ) return Result(false, listOf("нарушены границы OHLC или направление"))

        val range = candle.high - candle.low
        val body = abs(candle.close - candle.open)
        if (!range.isFinite() || range <= 0.0 || body <= 0.0) {
            return Result(false, listOf("нулевой диапазон или тело"))
        }

        val warnings = mutableListOf<String>()
        // Сравниваем открытие с закрытием только непосредственно предыдущей свечи.
        // Большой разрыв может быть реальным рыночным гэпом, поэтому это лишь диагностика.
        if (previousClose != null && previousClose.isFinite() && previousClose > 0.0) {
            val typicalRange = baselineRange(previousRanges)
            val gap = abs(candle.open - previousClose)
            val threshold = maxOf(
                typicalRange?.times(2.5) ?: 0.0,
                abs(previousClose) * 0.00005
            )
            if (gap > threshold) warnings += "разрыв открытия относительно предыдущего закрытия"
        }
        val bodyShare = body / range
        if (bodyShare < 0.03) warnings += "очень маленькое тело"
        val upperWick = candle.high - maxOf(candle.open, candle.close)
        val lowerWick = minOf(candle.open, candle.close) - candle.low
        if (maxOf(upperWick, lowerWick) / body >= 12.0) {
            warnings += "тень намного больше тела"
        }

        val median = baselineRange(previousRanges)
        if (median != null) {
            if (range > median * 8.0) warnings += "диапазон резко больше недавней медианы"
            if (range < median * 0.08) warnings += "диапазон необычно мал относительно недавней медианы"
        }
        return Result(true, warnings)
    }
}
