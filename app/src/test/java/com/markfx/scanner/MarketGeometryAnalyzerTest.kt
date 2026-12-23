package com.markfx.scanner

import org.junit.Assert.assertTrue
import org.junit.Test

class MarketGeometryAnalyzerTest {
    private fun entry(
        id: Long,
        open: Double,
        high: Double,
        low: Double,
        close: Double
    ) = ClosedCandleHistory.Entry(
        id,
        OHLCRecognizer.Candle(
            id.toInt(), open, high, low, close,
            if (close >= open) "бычья" else "медвежья"
        ),
        3
    )

    @Test
    fun rejectsHistoryAcrossCaptureGap() {
        val rows = (1L..20L).map { id ->
            val price = 100.0 + id * 0.2
            entry(if (id == 20L) 21L else id, price, price + 0.3, price - 0.3, price + 0.1)
        }
        assertTrue(MarketGeometryAnalyzer.analyze(rows).isEmpty())
    }

    @Test
    fun rejectsInvalidOhlc() {
        val rows = (1L..20L).map { id -> entry(id, 100.0, 99.0, 98.0, 100.5) }
        assertTrue(MarketGeometryAnalyzer.analyze(rows).isEmpty())
    }

    @Test
    fun flatSequenceDoesNotInventPatternsOrLevels() {
        val rows = (1L..20L).map { id -> entry(id, 100.0, 100.2, 99.8, 100.0) }
        assertTrue(MarketGeometryAnalyzer.analyze(rows).isEmpty())
    }

    @Test
    fun confirmsBullishFlagOnlyAfterCloseBreaksPriorRange() {
        val rows = mutableListOf<ClosedCandleHistory.Entry>()
        for (i in 0 until 5) {
            val open = 100.0 + i * 1.2
            rows.add(entry((i + 1).toLong(), open, open + 1.2, open - 0.2, open + 1.0))
        }
        val consolidation = listOf(
            105.0 to 105.5, 105.2 to 105.7, 105.1 to 105.6,
            105.25 to 105.75, 105.2 to 105.7, 105.3 to 105.8
        )
        consolidation.forEachIndexed { index, pair ->
            rows.add(entry((index + 6).toLong(), pair.first + 0.1, pair.second, pair.first, pair.first + 0.2))
        }
        // The breakout candle must have the next unique boundary id (12).
        rows.add(entry(12L, 105.9, 106.8, 105.7, 106.5))

        val findings = MarketGeometryAnalyzer.analyze(rows)
        println("FLAG_REGRESSION_DIAGNOSTIC=$findings")
        assertTrue("Expected confirmed bullish flag, findings=$findings", findings.any { it.bias == MarketGeometryAnalyzer.Bias.UP && it.name.contains("Флаг") })
    }

    @Test
    fun confirmsBearishFlagOnlyAfterCloseBreaksPriorRange() {
        val rows = mutableListOf<ClosedCandleHistory.Entry>()
        for (i in 0 until 5) {
            val open = 110.0 - i * 1.2
            rows.add(entry((i + 1).toLong(), open, open + 0.2, open - 1.2, open - 1.0))
        }
        val consolidation = listOf(
            104.5 to 105.0, 104.7 to 105.2, 104.6 to 105.1,
            104.75 to 105.25, 104.7 to 105.2, 104.8 to 105.3
        )
        consolidation.forEachIndexed { index, pair ->
            rows.add(entry((index + 6).toLong(), pair.first + 0.1, pair.second, pair.first, pair.first + 0.2))
        }
        rows.add(entry(12L, 104.4, 104.7, 102.8, 103.0))

        val findings = MarketGeometryAnalyzer.analyze(rows)
        assertTrue("Expected confirmed bearish flag, findings=$findings",
            findings.any { it.bias == MarketGeometryAnalyzer.Bias.DOWN && it.name.contains("Флаг") })
    }

    @Test
    fun detectsFibonacciRetracementNearThirtyEightPercent() {
        val rows = (1L..20L).map { id ->
            when (id) {
                2L -> entry(id, 100.2, 101.0, 100.0, 100.5)
                11L -> entry(id, 109.2, 110.0, 109.0, 109.7)
                20L -> entry(id, 106.0, 106.5, 105.5, 106.18)
                else -> entry(id, 102.0, 102.5, 101.5, 102.2)
            }
        }
        assertTrue(MarketGeometryAnalyzer.analyze(rows).any { it.name.contains("38,2%") })
    }
}
