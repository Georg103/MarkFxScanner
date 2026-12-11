package com.markfx.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarketRegimeAnalyzerTest {
    private fun history(closes: List<Double>, directions: List<Boolean>): List<ClosedCandleHistory.Entry> =
        closes.indices.map { i ->
            val up = directions[i]
            val open = if (up) closes[i] - 0.0004 else closes[i] + 0.0004
            val close = closes[i]
            val candle = OHLCRecognizer.Candle(
                i, open, maxOf(open, close) + 0.0001,
                minOf(open, close) - 0.0001, close,
                if (up) "бычья" else "медвежья"
            )
            ClosedCandleHistory.Entry(i.toLong() + 1L, candle, 3)
        }

    @Test fun identifiesPersistentUpwardMove() {
        val closes = (0 until 20).map { 1.1000 + it * 0.001 }
        val result = MarketRegimeAnalyzer.analyze(history(closes, List(20) { true }))
        assertEquals(MarketRegimeAnalyzer.Regime.TREND_UP, result.regime)
    }

    @Test fun identifiesPersistentDownwardMove() {
        val closes = (0 until 20).map { 1.1200 - it * 0.001 }
        val result = MarketRegimeAnalyzer.analyze(history(closes, List(20) { false }))
        assertEquals(MarketRegimeAnalyzer.Regime.TREND_DOWN, result.regime)
    }

    @Test fun identifiesAlternatingSidewaysMovement() {
        val closes = (0 until 20).map { 1.1000 + if (it % 2 == 0) 0.0001 else 0.0 }
        val dirs = List(20) { it % 2 == 0 }
        val result = MarketRegimeAnalyzer.analyze(history(closes, dirs))
        assertEquals(MarketRegimeAnalyzer.Regime.RANGE, result.regime)
    }

    @Test fun requiresTwentyValidatedCandles() {
        val closes = (0 until 10).map { 1.1000 + it * 0.001 }
        val result = MarketRegimeAnalyzer.analyze(history(closes, List(10) { true }))
        assertEquals(MarketRegimeAnalyzer.Regime.INSUFFICIENT, result.regime)
        assertTrue(result.explanation.contains("10/20"))
    }
}
