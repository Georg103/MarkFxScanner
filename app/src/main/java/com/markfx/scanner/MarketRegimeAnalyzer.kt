package com.markfx.scanner

import kotlin.math.abs

/** Conservative regime filter based only on validated closed OHLC candles. */
object MarketRegimeAnalyzer {
    enum class Regime { TREND_UP, TREND_DOWN, RANGE, TRANSITION, INSUFFICIENT }
    data class Assessment(
        val regime: Regime,
        val efficiency: Double?,
        val bullishRatio: Double?,
        val bearishRatio: Double?,
        val averageRangeRatio: Double?,
        val explanation: String
    )
    private const val WINDOW = 20

    fun analyze(entries: List<ClosedCandleHistory.Entry>): Assessment {
        val candles = entries.takeLast(WINDOW).map { it.candle }
        if (candles.size < WINDOW || candles.any { !valid(it) }) {
            return Assessment(Regime.INSUFFICIENT, null, null, null, null,
                "Недостаточно проверенных OHLC для определения режима рынка (${candles.size}/$WINDOW)")
        }
        val closes = candles.map { it.close }
        val netMove = abs(closes.last() - closes.first())
        val pathMove = closes.zipWithNext().sumOf { (a, b) -> abs(b - a) }.coerceAtLeast(1e-12)
        val efficiency = (netMove / pathMove).coerceIn(0.0, 1.0)
        val bullish = candles.count { it.close > it.open }.toDouble() / WINDOW
        val bearish = candles.count { it.close < it.open }.toDouble() / WINDOW
        val ranges = candles.map { it.high - it.low }
        // Median range is robust to a single abnormal candle in the 20-candle window.
        val sortedRanges = ranges.filter { it.isFinite() && it > 0.0 }.sorted()
        val middleRange = sortedRanges.size / 2
        val typicalRange = if (sortedRanges.isEmpty()) 1e-12 else if (sortedRanges.size % 2 == 0) {
            (sortedRanges[middleRange - 1] + sortedRanges[middleRange]) / 2.0
        } else sortedRanges[middleRange]
        val lastRangeRatio = ranges.last() / typicalRange.coerceAtLeast(1e-12)
        val direction = closes.last() - closes.first()
        // On very short candles, normal noise often produces efficiency below 0.20.
        // Confirm a range only when movement is extremely inefficient AND candle flow is balanced.
        val balancedCandleFlow = abs(bullish - bearish) <= 0.20
        val regime = when {
            efficiency <= 0.12 && balancedCandleFlow -> Regime.RANGE
            efficiency >= 0.38 && direction > 0.0 && bullish >= 0.50 -> Regime.TREND_UP
            efficiency >= 0.38 && direction < 0.0 && bearish >= 0.50 -> Regime.TREND_DOWN
            else -> Regime.TRANSITION
        }
        val label = when (regime) {
            Regime.TREND_UP -> "УСТОЙЧИВЫЙ ВОСХОДЯЩИЙ ТРЕНД"
            Regime.TREND_DOWN -> "УСТОЙЧИВЫЙ НИСХОДЯЩИЙ ТРЕНД"
            Regime.RANGE -> "БОКОВОЕ ДВИЖЕНИЕ"
            Regime.TRANSITION -> "ПЕРЕХОДНЫЙ РЕЖИМ"
            Regime.INSUFFICIENT -> "НЕДОСТАТОЧНО ДАННЫХ"
        }
        val note = if (lastRangeRatio >= 2.5) " • последняя свеча резко шире среднего диапазона" else ""
        return Assessment(regime, efficiency, bullish, bearish, lastRangeRatio,
            "$label • эффективность движения ${"%.2f".format(java.util.Locale.US, efficiency)}$note")
    }

    private fun valid(candle: OHLCRecognizer.Candle): Boolean {
        val direction = when (candle.direction) {
            "бычья" -> 1
            "медвежья" -> -1
            else -> 0
        }
        return candle.open.isFinite() && candle.high.isFinite() &&
            candle.low.isFinite() && candle.close.isFinite() &&
            OHLCRecognizer.isValidOhlc(candle.open, candle.high, candle.low, candle.close, direction)
    }
}
