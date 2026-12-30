package com.markfx.scanner

import org.junit.Assert.assertTrue
import org.junit.Test

class LevelReactionAnalyzerTest {
    private fun entry(id: Long, open: Double, high: Double, low: Double, close: Double) =
        ClosedCandleHistory.Entry(
            id,
            OHLCRecognizer.Candle(id.toInt(), open, high, low, close,
                if (close >= open) "бычья" else "медвежья"),
            3
        )

    @Test fun falseBreakBelowSupportSupportsBuy() {
        val entries = listOf(
            entry(1, 11.0, 11.5, 10.8, 11.2),
            entry(2, 11.2, 11.4, 10.7, 11.0),
            entry(3, 11.0, 11.2, 10.4, 10.8),
            entry(4, 10.8, 11.0, 10.0, 10.5),
            entry(5, 10.5, 11.1, 10.3, 10.9),
            entry(6, 10.9, 11.3, 10.6, 11.0),
            entry(7, 11.0, 11.4, 10.7, 11.1),
            entry(8, 11.1, 11.5, 10.4, 10.6),
            entry(9, 10.6, 11.0, 9.5, 10.7)
        )
        val result = LevelReactionAnalyzer.analyze(entries, TechnicalAnalysis.Signal.UP)
        assertTrue(result.supportingFactors.any { it.contains("ложный пробой поддержки") })
    }

    @Test fun rejectsDiscontinuousHistory() {
        val entries = (1L..9L).map { id ->
            val p = 10.0 + id * 0.1
            entry(if (id == 9L) 11L else id, p, p + 0.3, p - 0.3, p + 0.05)
        }
        val result = LevelReactionAnalyzer.analyze(entries, TechnicalAnalysis.Signal.UP)
        assertTrue(result.supportingFactors.isEmpty())
        assertTrue(result.opposingFactors.isEmpty())
    }

    @Test fun noDirectionProducesNoEvidence() {
        val entries = (1L..9L).map { id ->
            val p = 10.0 + id * 0.1
            entry(id, p, p + 0.3, p - 0.3, p + 0.05)
        }
        val result = LevelReactionAnalyzer.analyze(entries, TechnicalAnalysis.Signal.NONE)
        assertTrue(result.supportingFactors.isEmpty())
        assertTrue(result.opposingFactors.isEmpty())
    }
}
