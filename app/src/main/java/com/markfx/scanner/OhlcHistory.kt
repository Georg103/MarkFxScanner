package com.markfx.scanner

import kotlin.math.abs

/**
 * Межкадровая проверка кандидатов OHLC.
 * Сопоставляет свечу с ближайшей позицией предыдущего кадра, поскольку
 * при прокрутке графика её X может немного смещаться.
 * Стабильность на нескольких кадрах НЕ доказывает закрытие свечи.
 */
class OhlcHistory(
    private val requiredStableFrames: Int = 3,
    private val maxEntries: Int = 200,
    private val maxXDrift: Int = 3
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

    init {
        require(requiredStableFrames >= 1) { "requiredStableFrames must be positive" }
        require(maxEntries >= 1) { "maxEntries must be positive" }
        require(maxXDrift >= 0) { "maxXDrift cannot be negative" }
    }

    @Synchronized
    fun update(candidates: List<OHLCRecognizer.Candle>): List<StableCandidate> {
        val previous = tracked.values.toList()
        val usedPrevious = mutableSetOf<Int>()
        val next = linkedMapOf<Int, Tracked>()

        for (candle in candidates.sortedBy { it.x }) {
            // Повторно проверяем числовые инварианты на границе истории:
            // некорректный кандидат не должен накапливать межкадровую стабильность.
            val direction = when (candle.direction) {
                "бычья" -> 1
                "медвежья" -> -1
                else -> 0
            }
            if (!OHLCRecognizer.isValidOhlc(
                    candle.open, candle.high, candle.low, candle.close, direction
                )
            ) continue

            // Несколько сегментов одного кадра могут описать один и тот же объект.
            // Не позволяем повторному X перезаписать уже учтённого кандидата.
            if (candle.x in next) continue
            val match = previous.indices
                .asSequence()
                .filter { it !in usedPrevious }
                .filter { abs(previous[it].candle.x - candle.x) <= maxXDrift }
                .filter { sameCandle(previous[it].candle, candle) }
                .minByOrNull { abs(previous[it].candle.x - candle.x) }

            val stable = if (match != null) {
                usedPrevious.add(match)
                previous[match].stableFrames + 1
            } else {
                1
            }
            next[candle.x] = Tracked(candle, stable)
        }

        tracked.clear()
        next.entries.toList().takeLast(maxEntries).forEach { (x, value) ->
            tracked[x] = value
        }

        return tracked.values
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
        // Screen-to-price interpolation can move by roughly one pixel between frames.
        // A 2-ppm threshold was narrower than that on common FX chart scales and
        // repeatedly reset the 3-frame stability counter for the same visible candle.
        // Keep matching local to the same X neighbourhood, but tolerate about 1 pip
        // on EUR/USD-like quotes; larger changes still restart stability.
        val tolerance = scale * 0.00001
        return abs(a.open - b.open) <= tolerance &&
            abs(a.high - b.high) <= tolerance &&
            abs(a.low - b.low) <= tolerance &&
            abs(a.close - b.close) <= tolerance
    }
}
