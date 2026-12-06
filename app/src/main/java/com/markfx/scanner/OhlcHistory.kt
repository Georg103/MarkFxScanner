package com.markfx.scanner

import kotlin.math.abs

/**
 * Межкадровая проверка кандидатов OHLC.
 * Стабильность на нескольких кадрах НЕ доказывает закрытие свечи, поэтому
 * результат хранится отдельно от истории закрытий для индикаторов.
 */
class OhlcHistory(
    private val requiredStableFrames: Int = 3,
    private val maxEntries: Int = 200
) {
    data class StableCandidate(
        val candle: OHLCRecognizer.Candle,
        val stableFrames: Int
    )

    private data class Tracked(
        val candle: OHLCRecognizer.Candle,
        val stableFrames: Int
    )

    private val tracked = linkedMapOf<Int, Tracked>()

    @Synchronized
    fun update(candidates: List<OHLCRecognizer.Candle>): List<StableCandidate> {
        val next = linkedMapOf<Int, Tracked>()
        for (candle in candidates) {
            val previous = tracked[candle.x]
            val stable = if (previous != null && sameCandle(previous.candle, candle)) {
                previous.stableFrames + 1
            } else {
                1
            }
            next[candle.x] = Tracked(candle, stable)
        }
        tracked.clear()
        next.entries.toList().takeLast(maxEntries).forEach { (x, value) -> tracked[x] = value }
        return tracked.values.toList()
            .filter { it.stableFrames >= requiredStableFrames }
            .map { StableCandidate(it.candle, it.stableFrames) }
    }

    @Synchronized
    fun reset() {
        tracked.clear()
    }

    private fun sameCandle(a: OHLCRecognizer.Candle, b: OHLCRecognizer.Candle): Boolean {
        if (a.direction != b.direction) return false
        val scale = maxOf(abs(a.open), abs(a.high), abs(a.low), abs(a.close), 1.0)
        val tolerance = scale * 0.000002
        return abs(a.open - b.open) <= tolerance &&
            abs(a.high - b.high) <= tolerance &&
            abs(a.low - b.low) <= tolerance &&
            abs(a.close - b.close) <= tolerance
    }
}
