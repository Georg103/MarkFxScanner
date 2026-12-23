package com.markfx.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarketScenarioAnalyzerTest {
    private fun entry(id: Long, open: Double, high: Double, low: Double, close: Double): ClosedCandleHistory.Entry {
        val direction = when {
            close > open -> "бычья"
            close < open -> "медвежья"
            else -> "нейтральная"
        }
        return ClosedCandleHistory.Entry(id,
            OHLCRecognizer.Candle(id.toInt(), open, high, low, close, direction), 3)
    }

    @Test
    fun insufficientHistoryDoesNotInventScenario() {
        val result = MarketScenarioAnalyzer.analyze(
            (1L..5L).map { entry(it, 1.0, 1.001, 0.999, 1.0005) },
            TechnicalAnalysis.Signal.UP
        )
        assertEquals(MarketScenarioAnalyzer.Scenario.UNCLEAR, result.scenario)
        assertEquals(null, result.evidenceScore)
    }

    @Test
    fun clearUpwardFlowCanBeClassifiedAsContinuation() {
        val candles = (1L..8L).map { id ->
            val open = 1.0 + (id - 1) * 0.0002
            entry(id, open, open + 0.00025, open - 0.00002, open + 0.0002)
        }
        val result = MarketScenarioAnalyzer.analyze(candles, TechnicalAnalysis.Signal.UP)
        assertEquals(MarketScenarioAnalyzer.Scenario.CONTINUATION, result.scenario)
        assertTrue(result.evidenceScore != null)
    }

    @Test
    fun impulseWithSmallCounterMoveIsPullback() {
        val candles = listOf(
            entry(1, 1.0000, 1.0002, 0.9999, 1.0001),
            entry(2, 1.0001, 1.0003, 1.0000, 1.0002),
            entry(3, 1.0002, 1.0006, 1.0001, 1.0005),
            entry(4, 1.0005, 1.0010, 1.0004, 1.0009),
            entry(5, 1.0009, 1.0014, 1.0008, 1.0013),
            entry(6, 1.0013, 1.0014, 1.0010, 1.0011),
            entry(7, 1.0011, 1.0012, 1.0009, 1.0010),
            entry(8, 1.0010, 1.0012, 1.0009, 1.0011)
        )
        val result = MarketScenarioAnalyzer.analyze(candles, TechnicalAnalysis.Signal.UP)
        assertEquals(MarketScenarioAnalyzer.Scenario.PULLBACK, result.scenario)
    }

    @Test
    fun structureBreakAgainstDirectionIsReversalRisk() {
        val candles = listOf(
            entry(1, 1.0000, 1.0002, 0.9999, 1.0001),
            entry(2, 1.0001, 1.0003, 1.0000, 1.0002),
            entry(3, 1.0002, 1.0006, 1.0001, 1.0005),
            entry(4, 1.0005, 1.0010, 1.0004, 1.0009),
            entry(5, 1.0009, 1.0014, 1.0008, 1.0013),
            entry(6, 1.0013, 1.0014, 1.0008, 1.0009),
            entry(7, 1.0009, 1.0010, 1.0004, 1.0005),
            entry(8, 1.0005, 1.0006, 0.9998, 0.9999)
        )
        val result = MarketScenarioAnalyzer.analyze(candles, TechnicalAnalysis.Signal.UP)
        assertEquals(MarketScenarioAnalyzer.Scenario.REVERSAL_RISK, result.scenario)
    }

    @Test
    fun threeBullishCandlesWithoutPriorImpulseAreNotCalledContinuation() {
        val candles = listOf(
            entry(1, 1.0000, 1.0002, 0.9998, 1.0000),
            entry(2, 1.0000, 1.0002, 0.9998, 1.0000),
            entry(3, 1.0000, 1.0002, 0.9998, 1.0000),
            entry(4, 1.0000, 1.0002, 0.9998, 1.0000),
            entry(5, 1.0000, 1.0002, 0.9998, 1.0000),
            entry(6, 1.0000, 1.0005, 0.9999, 1.0004),
            entry(7, 1.0004, 1.0009, 1.0003, 1.0008),
            entry(8, 1.0008, 1.0013, 1.0007, 1.0012)
        )
        val result = MarketScenarioAnalyzer.analyze(candles, TechnicalAnalysis.Signal.UP)
        assertEquals(MarketScenarioAnalyzer.Scenario.UNCLEAR, result.scenario)
    }

    @Test
    fun discontinuousRecentCandlesCannotFormAValidScenario() {
        val candles = (1L..8L).map { id ->
            val open = 1.0 + (id - 1) * 0.0002
            entry(if (id == 5L) 50L else id, open, open + 0.00025, open - 0.00002, open + 0.0002)
        }
        val result = MarketScenarioAnalyzer.analyze(candles, TechnicalAnalysis.Signal.UP)
        assertEquals(MarketScenarioAnalyzer.Scenario.UNCLEAR, result.scenario)
        assertTrue(result.opposingFactors.any { it.contains("разрыв") })
    }

    @Test
    fun noDirectionReturnsUnclear() {
        val result = MarketScenarioAnalyzer.analyze(emptyList(), TechnicalAnalysis.Signal.NONE)
        assertEquals(MarketScenarioAnalyzer.Scenario.UNCLEAR, result.scenario)
    }
}
