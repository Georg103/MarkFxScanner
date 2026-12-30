package com.markfx.scanner

import kotlin.math.abs
import kotlin.math.max

/**
 * Soft evidence from closed OHLC candles around recently tested swing levels.
 * A level reaction never creates or blocks a BUY/SELL signal by itself.
 */
object LevelReactionAnalyzer {
    data class Assessment(
        val supportingFactors: List<String>,
        val opposingFactors: List<String>
    )

    private data class Level(val price: Double, val isResistance: Boolean, val touches: Int)

    fun analyze(
        entries: List<ClosedCandleHistory.Entry>,
        proposedDirection: TechnicalAnalysis.Signal
    ): Assessment {
        if (proposedDirection == TechnicalAnalysis.Signal.NONE || entries.size < 8) {
            return Assessment(emptyList(), emptyList())
        }
        val recent = entries.takeLast(24)
        if (recent.zipWithNext().any { (a, b) -> b.boundaryId != a.boundaryId + 1L }) {
            return Assessment(emptyList(), emptyList())
        }
        val candles = recent.map { it.candle }
        if (candles.any {
                !it.open.isFinite() || !it.high.isFinite() || !it.low.isFinite() ||
                    !it.close.isFinite() || it.high <= it.low ||
                    it.open !in it.low..it.high || it.close !in it.low..it.high
            }) return Assessment(emptyList(), emptyList())

        val ranges = candles.map { it.high - it.low }.sorted()
        val medianRange = ranges[ranges.size / 2]
        if (medianRange <= 0.0) return Assessment(emptyList(), emptyList())

        // Exclude the last two candles from pivot discovery to avoid treating the
        // current reaction candle as the level it is supposedly reacting to.
        val pivotBars = candles.dropLast(2)
        val candidates = mutableListOf<Level>()
        for (i in 2 until pivotBars.lastIndex - 1) {
            val bar = pivotBars[i]
            val neighbours = pivotBars.subList(i - 2, i + 3).filterIndexed { index, _ -> index != 2 }
            if (neighbours.isEmpty()) continue
            if (neighbours.all { bar.high >= it.high } && neighbours.any { bar.high > it.high }) {
                val touches = pivotBars.count { abs(it.high - bar.high) <= medianRange * 0.55 }
                candidates.add(Level(bar.high, true, touches))
            }
            if (neighbours.all { bar.low <= it.low } && neighbours.any { bar.low < it.low }) {
                val touches = pivotBars.count { abs(it.low - bar.low) <= medianRange * 0.55 }
                candidates.add(Level(bar.low, false, touches))
            }
        }
        if (candidates.isEmpty()) return Assessment(emptyList(), emptyList())

        val last = candles.last()
        val prior = candles[candles.lastIndex - 1]
        val close = last.close
        val support = mutableListOf<String>()
        val oppose = mutableListOf<String>()
        val tolerance = medianRange * 0.18
        val level = candidates
            .filter { abs(close - it.price) <= medianRange * 1.8 || 
                (it.isResistance && close > it.price && close - it.price <= medianRange * 1.8) ||
                (!it.isResistance && close < it.price && it.price - close <= medianRange * 1.8) }
            .minByOrNull { abs(close - it.price) } ?: return Assessment(emptyList(), emptyList())

        val candleRange = last.high - last.low
        if (candleRange <= 0.0) return Assessment(emptyList(), emptyList())
        val lowerWick = minOf(last.open, last.close) - last.low
        val upperWick = last.high - max(last.open, last.close)

        if (level.isResistance) {
            val broke = close > level.price + tolerance && prior.close <= level.price + tolerance
            val falseBreak = last.high > level.price + tolerance && close < level.price - tolerance
            val retestHeld = prior.close > level.price + tolerance &&
                last.low <= level.price + tolerance && close > level.price + tolerance
            val rejected = last.high >= level.price - tolerance &&
                close < level.price - tolerance && upperWick / candleRange >= 0.35
            when {
                falseBreak && proposedDirection == TechnicalAnalysis.Signal.DOWN ->
                    support.add("Уровень: ложный пробой сопротивления с возвратом под уровень")
                falseBreak && proposedDirection == TechnicalAnalysis.Signal.UP ->
                    oppose.add("Уровень: ложный пробой сопротивления предупреждает против BUY")
                retestHeld && proposedDirection == TechnicalAnalysis.Signal.UP ->
                    support.add("Уровень: сопротивление пробито и удержано при ретесте")
                broke && proposedDirection == TechnicalAnalysis.Signal.UP ->
                    support.add("Уровень: закрытие подтвердило пробой сопротивления")
                rejected && proposedDirection == TechnicalAnalysis.Signal.DOWN ->
                    support.add("Уровень: отбой от сопротивления с верхней тенью")
                rejected && proposedDirection == TechnicalAnalysis.Signal.UP ->
                    oppose.add("Уровень: сопротивление отклонило цену против BUY")
            }
        } else {
            val broke = close < level.price - tolerance && prior.close >= level.price - tolerance
            val falseBreak = last.low < level.price - tolerance && close > level.price + tolerance
            val retestHeld = prior.close < level.price - tolerance &&
                last.high >= level.price - tolerance && close < level.price - tolerance
            val rejected = last.low <= level.price + tolerance &&
                close > level.price + tolerance && lowerWick / candleRange >= 0.35
            when {
                falseBreak && proposedDirection == TechnicalAnalysis.Signal.UP ->
                    support.add("Уровень: ложный пробой поддержки с возвратом над уровень")
                falseBreak && proposedDirection == TechnicalAnalysis.Signal.DOWN ->
                    oppose.add("Уровень: ложный пробой поддержки предупреждает против SELL")
                retestHeld && proposedDirection == TechnicalAnalysis.Signal.DOWN ->
                    support.add("Уровень: поддержка пробита и удержана снизу при ретесте")
                broke && proposedDirection == TechnicalAnalysis.Signal.DOWN ->
                    support.add("Уровень: закрытие подтвердило пробой поддержки")
                rejected && proposedDirection == TechnicalAnalysis.Signal.UP ->
                    support.add("Уровень: отбой от поддержки с нижней тенью")
                rejected && proposedDirection == TechnicalAnalysis.Signal.DOWN ->
                    oppose.add("Уровень: поддержка отклонила цену против SELL")
            }
        }

        if (level.touches >= 3 && abs(close - level.price) <= medianRange * 0.8) {
            oppose.add("Уровень: предупреждение: область проверялась неоднократно; возможны пробой или резкая реакция")
        }
        return Assessment(support.distinct(), oppose.distinct())
    }
}
