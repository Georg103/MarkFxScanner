package com.markfx.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionMovementAnalyzerTest {
    private fun entries(
        directions: List<Int>,
        ranges: List<Double> = List(8) { 1.0 }
    ): List<ClosedCandleHistory.Entry> {
        var price = 100.0
        return directions.mapIndexed { index, direction ->
            val range = ranges[index]
            val body = range * 0.65
            val open = price
            val close = if (direction > 0) open + body else open - body
            val low = minOf(open, close) - (range - body) / 2.0
            val high = maxOf(open, close) + (range - body) / 2.0
            price = close
            val candle = OHLCRecognizer.Candle(
                x = index,
                open = open,
                high = high,
                low = low,
                close = close,
                direction = if (direction > 0) "бычья" else "медвежья"
            )
            ClosedCandleHistory.Entry(index.toLong(), candle, 3)
        }
    }

    private fun session(vararg active: MarketSessionAnalyzer.Session) =
        MarketSessionAnalyzer.Assessment("UTC", "12:00", active.toSet(), active.size > 1, "test session")

    @Test
    fun londonExpansionAlignedWithSignalAddsCandleSupport() {
        val movement = SessionMovementAnalyzer.analyze(
            entries(List(8) { 1 }, List(5) { 1.0 } + List(3) { 1.5 }),
            TechnicalAnalysis.Signal.UP,
            session(MarketSessionAnalyzer.Session.LONDON)
        )
        assertTrue(movement.supportingFactors.any { it.contains("Свечное движение в сессию") })
        assertTrue(movement.opposingFactors.isEmpty())
    }

    @Test
    fun londonExpansionAgainstSignalAddsOpposition() {
        val movement = SessionMovementAnalyzer.analyze(
            entries(List(8) { -1 }, List(5) { 1.0 } + List(3) { 1.5 }),
            TechnicalAnalysis.Signal.UP,
            session(MarketSessionAnalyzer.Session.NEW_YORK)
        )
        assertTrue(movement.opposingFactors.any { it.contains("направлен против сигнала") })
    }

    @Test
    fun asiaRequiresEfficientDirectionalMovement() {
        val movement = SessionMovementAnalyzer.analyze(
            entries(List(8) { 1 }),
            TechnicalAnalysis.Signal.UP,
            session(MarketSessionAnalyzer.Session.ASIA)
        )
        assertTrue(movement.supportingFactors.any { it.contains("азиатский импульс") })
    }

    @Test
    fun noSessionOrNoDirectionCannotCreateEvidence() {
        val candles = entries(List(8) { 1 })
        val noSession = SessionMovementAnalyzer.analyze(candles, TechnicalAnalysis.Signal.UP, session())
        val noDirection = SessionMovementAnalyzer.analyze(candles, TechnicalAnalysis.Signal.NONE,
            session(MarketSessionAnalyzer.Session.LONDON))
        assertTrue(noSession.supportingFactors.isEmpty())
        assertTrue(noSession.opposingFactors.isEmpty())
        assertTrue(noDirection.supportingFactors.isEmpty())
        assertTrue(noDirection.opposingFactors.isEmpty())
    }

    @Test
    fun gapsPreventSessionMovementAssessment() {
        val candles = entries(List(8) { 1 }).mapIndexed { index, entry ->
            if (index == 4) entry.copy(boundaryId = 20L) else entry
        }
        val movement = SessionMovementAnalyzer.analyze(
            candles, TechnicalAnalysis.Signal.UP, session(MarketSessionAnalyzer.Session.LONDON)
        )
        assertFalse(movement.supportingFactors.any { it.contains("Свечное движение в сессию") })
        assertTrue(movement.opposingFactors.any { it.contains("последовательных OHLC") })
    }
}
