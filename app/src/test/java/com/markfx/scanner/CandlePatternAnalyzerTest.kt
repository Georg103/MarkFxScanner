package com.markfx.scanner

import org.junit.Assert.assertTrue
import org.junit.Test

class CandlePatternAnalyzerTest {
    private fun entry(id: Long, open: Double, high: Double, low: Double, close: Double): ClosedCandleHistory.Entry {
        val direction = when { close > open -> "бычья"; close < open -> "медвежья"; else -> "нейтральная" }
        return ClosedCandleHistory.Entry(id, OHLCRecognizer.Candle(id.toInt(), open, high, low, close, direction), 3)
    }

    @Test fun bullishEngulfingIsDetected() {
        val patterns = CandlePatternAnalyzer.analyze(listOf(
            entry(1, 10.0, 10.1, 9.0, 9.2), entry(2, 9.1, 10.3, 9.0, 10.0)))
        assertTrue(patterns.any { it.name == "Бычье поглощение" && it.bias == CandlePatternAnalyzer.Bias.UP })
    }

    @Test fun hammerIsDetected() {
        val patterns = CandlePatternAnalyzer.analyze(listOf(
            entry(1, 10.0, 10.2, 9.8, 10.1), entry(2, 10.0, 10.15, 8.8, 10.1)))
        assertTrue(patterns.any { it.name == "Молот" })
    }

    @Test fun dojiIsNeutral() {
        val patterns = CandlePatternAnalyzer.analyze(listOf(
            entry(1, 10.0, 10.2, 9.8, 10.0), entry(2, 10.0, 10.5, 9.5, 10.01)))
        assertTrue(patterns.any { it.name == "Доджи" && it.bias == CandlePatternAnalyzer.Bias.NEUTRAL })
    }

    @Test fun gapsDoNotCreatePatternsAcrossMissingCandles() {
        val patterns = CandlePatternAnalyzer.analyze(listOf(
            entry(1, 10.0, 10.1, 9.0, 9.2), entry(3, 9.1, 10.3, 9.0, 10.0)))
        assertTrue(patterns.isEmpty())
    }
}
