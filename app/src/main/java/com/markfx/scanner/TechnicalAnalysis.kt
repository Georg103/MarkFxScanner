package com.markfx.scanner

/**
 * Расчёт индикаторов по последовательности цен закрытия свечей.
 *
 * Важно: этот класс не распознаёт свечи на изображении экрана.
 * Для реального сигнала ему ещё нужно передать корректные цены закрытия,
 * полученные модулем распознавания графика.
 */
object TechnicalAnalysis {
    enum class Signal { UP, DOWN, NONE }

    data class Result(
        val rsi14: Double?,
        val ema9: Double?,
        val ema21: Double?,
        val macd: Double?,
        val macdSignal: Double?,
        val macdHistogram: Double?,
        val signal: Signal,
        val explanation: String
    )

    fun analyze(closes: List<Double>): Result {
        if (closes.size < 35 || closes.any { !it.isFinite() }) {
            return Result(null, null, null, null, null, null, Signal.NONE,
                "Недостаточно данных свечей: нужно не менее 35 закрытий")
        }

        // Каждая EMA рассчитывается один раз на всей истории.
        // Ранее MACD пересчитывал EMA на каждом префиксе списка (O(n²)).
        val ema9Series = emaSeries(closes, 9)
        val ema21Series = emaSeries(closes, 21)
        val ema12Series = emaSeries(closes, 12)
        val ema26Series = emaSeries(closes, 26)
        val macdLine = closes.indices.map { i -> ema12Series[i] - ema26Series[i] }
        val macdSignalSeries = emaSeries(macdLine, 9)
        val last = closes.lastIndex

        val rsi = rsiWilder(closes, 14)
        val ema9 = ema9Series[last]
        val ema21 = ema21Series[last]
        val macd = macdLine[last]
        val macdSignal = macdSignalSeries[last]
        val histogram = macd - macdSignal

        // Нейтральный боковик не должен получать голоса из-за погрешности
        // вычислений или RSI ровно около 50.
        val priceRange = (closes.maxOrNull() ?: closes.last()) -
            (closes.minOrNull() ?: closes.last())
        val flatTolerance = maxOf(kotlin.math.abs(closes.last()) * 1e-10, 1e-12)
        val isFlatMarket = priceRange <= flatTolerance

        // Не требуем совпадения всех трёх индикаторов: каждый даёт один голос.
        // RSI 48..52 — нейтральная зона, не подтверждающая ни одно направление.
        val bullishVotes = if (isFlatMarket) 0 else listOf(
            ema9 > ema21,
            macd > macdSignal,
            rsi != null && rsi > 52.0 && rsi <= 70.0
        ).count { it }
        val bearishVotes = if (isFlatMarket) 0 else listOf(
            ema9 < ema21,
            macd < macdSignal,
            rsi != null && rsi >= 30.0 && rsi < 48.0
        ).count { it }

        val signal = when {
            bullishVotes >= 2 && bullishVotes > bearishVotes -> Signal.UP
            bearishVotes >= 2 && bearishVotes > bullishVotes -> Signal.DOWN
            else -> Signal.NONE
        }
        val explanation = when (signal) {
            Signal.UP -> "${if (bullishVotes == 3) "СИЛЬНЫЙ" else "ОБЫЧНЫЙ"} BUY: совпали $bullishVotes из 3 факторов (EMA, MACD, RSI)"
            Signal.DOWN -> "${if (bearishVotes == 3) "СИЛЬНЫЙ" else "ОБЫЧНЫЙ"} SELL: совпали $bearishVotes из 3 факторов (EMA, MACD, RSI)"
            Signal.NONE -> if (isFlatMarket) "Боковой рынок: заметного движения цены нет, сигнал пропущен" else "Недостаточно согласованных факторов: BUY $bullishVotes/3, SELL $bearishVotes/3; нужно минимум 2"
        }

        return Result(rsi, ema9, ema21, macd, macdSignal, histogram, signal, explanation)
    }

    private fun emaSeries(values: List<Double>, period: Int): List<Double> {
        if (values.isEmpty()) return emptyList()
        val alpha = 2.0 / (period + 1.0)
        val result = ArrayList<Double>(values.size)
        var current = values.first()
        result.add(current)
        for (i in 1 until values.size) {
            current = values[i] * alpha + current * (1.0 - alpha)
            result.add(current)
        }
        return result
    }

    private fun rsiWilder(values: List<Double>, period: Int): Double? {
        if (values.size <= period) return null
        var gain = 0.0
        var loss = 0.0
        for (i in 1..period) {
            val change = values[i] - values[i - 1]
            if (change > 0) gain += change else loss -= change
        }
        var averageGain = gain / period
        var averageLoss = loss / period
        for (i in period + 1 until values.size) {
            val change = values[i] - values[i - 1]
            val currentGain = if (change > 0) change else 0.0
            val currentLoss = if (change < 0) -change else 0.0
            averageGain = (averageGain * (period - 1) + currentGain) / period
            averageLoss = (averageLoss * (period - 1) + currentLoss) / period
        }
        if (averageLoss == 0.0) return if (averageGain == 0.0) 50.0 else 100.0
        val relativeStrength = averageGain / averageLoss
        return 100.0 - (100.0 / (1.0 + relativeStrength))
    }
}
