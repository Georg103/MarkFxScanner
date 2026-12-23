package com.markfx.scanner

import org.junit.Assert.assertTrue
import org.junit.Test

class ChartPatternAnalyzerTest {
    private fun entry(id: Long, open: Double, high: Double, low: Double, close: Double) =
        ClosedCandleHistory.Entry(
            id,
            OHLCRecognizer.Candle(id.toInt(), open, high, low, close,
                if (close >= open) "бычья" else "медвежья"),
            3
        )

    @Test fun ignoresDiscontinuousHistory() {
        val entries = (1L..15L).map { id ->
            val p = 100.0 + id * 0.1
            entry(if (id == 15L) 16L else id, p, p + 0.3, p - 0.3, p + 0.05)
        }
        assertTrue(ChartPatternAnalyzer.analyze(entries).isEmpty())
    }

    @Test fun ignoresFlatNonPatternSequence() {
        val entries = (1L..20L).map { id ->
            entry(id, 100.0, 100.2, 99.8, 100.0)
        }
        assertTrue(ChartPatternAnalyzer.analyze(entries).isEmpty())
    }

    @Test fun rejectsInvalidOhlc() {
        val entries = (1L..15L).map { id ->
            entry(id, 100.0, 99.0, 98.0, 100.5)
        }
        assertTrue(ChartPatternAnalyzer.analyze(entries).isEmpty())
    }
}
