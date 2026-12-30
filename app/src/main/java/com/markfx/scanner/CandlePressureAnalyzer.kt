package com.markfx.scanner

import kotlin.math.abs

/**
 * Reads the anatomy of validated, closed OHLC candles.
 * Evidence is deliberately soft: this analyzer never creates or blocks a signal.
 */
object CandlePressureAnalyzer {
    data class Assessment(
        val supportingFactors: List<String>,
        val opposingFactors: List<String>
    )

    private data class Bar(
        val open: Double,
        val high: Double,
        val low: Double,
        val close: Double
    ) {
        val range: Double get() = high - low
        val body: Double get() = abs(close - open)
        val bodyRatio: Double get() = if (range > 0.0) body / range else 0.0
        val upperWick: Double get() = high - maxOf(open, close)
        val lowerWick: Double get() = minOf(open, close) - low
        val closeLocation: Double get() = (close - low) / range
        val direction: Int get() = when {
            close > open -> 1
            close < open -> -1
            else -> 0
        }
    }

    fun analyze(
        entries: List<ClosedCandleHistory.Entry>,
        direction: TechnicalAnalysis.Signal
    ): Assessment {
        if (direction == TechnicalAnalysis.Signal.NONE || entries.size < 3) {
            return Assessment(emptyList(), emptyList())
        }
        val recent = entries.takeLast(3)
        if (recent.zipWithNext().any { (a, b) -> b.boundaryId != a.boundaryId + 1L }) {
            return Assessment(emptyList(), emptyList())
        }
        val bars = recent.map { entry ->
            entry.candle.let { Bar(it.open, it.high, it.low, it.close) }
        }
        if (bars.any { bar ->
                !bar.open.isFinite() || !bar.high.isFinite() ||
                    !bar.low.isFinite() || !bar.close.isFinite() ||
                    bar.range <= 0.0 || bar.high < maxOf(bar.open, bar.close) ||
                    bar.low > minOf(bar.open, bar.close)
            }) return Assessment(emptyList(), emptyList())

        val support = mutableListOf<String>()
        val oppose = mutableListOf<String>()
        val last = bars.last()
        val up = direction == TechnicalAnalysis.Signal.UP
        val aligned = bars.count { if (up) it.direction > 0 else it.direction < 0 }
        val netMove = bars.last().close - bars.first().open
        val netAligned = if (up) netMove > 0.0 else netMove < 0.0
        val closeStrong = if (up) last.closeLocation >= 0.78 else last.closeLocation <= 0.22
        val oppositeCloseStrong = if (up) last.closeLocation <= 0.22 else last.closeLocation >= 0.78
        val opposingWickRatio = if (up) last.upperWick / last.range else last.lowerWick / last.range
        val supportiveWickRatio = if (up) last.lowerWick / last.range else last.upperWick / last.range

        if (last.bodyRatio >= 0.62 && closeStrong) {
            support.add("Свечное давление: сильное тело последней свечи и закрытие у " + (if (up) "максимума" else "минимума") + ": импульс подтверждён")
        } else if (last.bodyRatio >= 0.62 && oppositeCloseStrong) {
            oppose.add("Свечное давление: сильная свеча закрылась у противоположного края диапазона: давление против сигнала")
        }

        if (opposingWickRatio >= 0.45 && last.bodyRatio <= 0.45) {
            oppose.add("Свечное давление: длинная " + (if (up) "верхняя" else "нижняя") + " тень показывает отвержение цены против сигнала")
        }
        if (supportiveWickRatio >= 0.45 && last.bodyRatio <= 0.45 && closeStrong) {
            support.add("Свечное давление: тень и закрытие показывают отвержение цены в сторону сигнала")
        }

        if (aligned >= 2 && netAligned && closeStrong) {
            support.add("Свечное давление: не менее двух из трёх закрытых свечей поддерживают направление, движение сохраняется")
        } else if (aligned == 0 && !netAligned && oppositeCloseStrong) {
            oppose.add("Свечное давление: три последние свечи не поддерживают направление, закрытие подтверждает встречное давление")
        }

        if (last.bodyRatio <= 0.18) {
            oppose.add("Свечное давление: малое тело последней свечи: импульс ослаблен, возможна пауза")
        }
        return Assessment(support.distinct(), oppose.distinct())
    }
}
