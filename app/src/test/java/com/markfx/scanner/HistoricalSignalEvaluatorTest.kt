package com.markfx.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class HistoricalSignalEvaluatorTest {
    private fun q(second: Long, price: Double) =
        HistoricalSignalEvaluator.Quote(second * 1_000L, price)

    @Test
    fun buyWinsWhenPriceRisesAfterThreeSeconds() {
        val result = HistoricalSignalEvaluator.evaluate(
            listOf(q(100, 1.1000), q(101, 1.1001), q(103, 1.1002)),
            100_000L, HistoricalSignalEvaluator.Direction.BUY
        )
        assertEquals(HistoricalSignalEvaluator.Outcome.WIN, result.outcome)
        assertEquals(1.1000, result.entryPrice!!, 0.0000001)
        assertEquals(1.1002, result.exitPrice!!, 0.0000001)
    }

    @Test
    fun sellWinsWhenPriceFallsAfterThreeSeconds() {
        val result = HistoricalSignalEvaluator.evaluate(
            listOf(q(200, 1.1000), q(203, 1.0998)),
            200_000L, HistoricalSignalEvaluator.Direction.SELL
        )
        assertEquals(HistoricalSignalEvaluator.Outcome.WIN, result.outcome)
    }

    @Test
    fun equalPricesAreDraw() {
        val result = HistoricalSignalEvaluator.evaluate(
            listOf(q(300, 1.1), q(303, 1.1)),
            300_000L, HistoricalSignalEvaluator.Direction.BUY
        )
        assertEquals(HistoricalSignalEvaluator.Outcome.DRAW, result.outcome)
    }

    @Test
    fun missingOrDistantExitQuoteIsUnverifiable() {
        val result = HistoricalSignalEvaluator.evaluate(
            listOf(q(400, 1.1), q(305, 1.1001)),
            400_000L, HistoricalSignalEvaluator.Direction.BUY
        )
        assertEquals(HistoricalSignalEvaluator.Outcome.UNVERIFIABLE, result.outcome)
        assertNull(result.exitPrice)
    }

    @Test
    fun invalidQuotesAreRejected() {
        val result = HistoricalSignalEvaluator.evaluate(
            listOf(q(500, 1.1), HistoricalSignalEvaluator.Quote(503_000L, Double.NaN)),
            500_000L, HistoricalSignalEvaluator.Direction.BUY
        )
        assertEquals(HistoricalSignalEvaluator.Outcome.UNVERIFIABLE, result.outcome)
        assertNull(result.entryPrice)
    }

    @Test
    fun exactEntryAndExitTimesAreReturned() {
        val result = HistoricalSignalEvaluator.evaluate(
            listOf(q(600, 1.1), q(603, 1.1001)),
            600_000L, HistoricalSignalEvaluator.Direction.BUY
        )
        assertNotNull(result.entryTimestampMillis)
        assertEquals(603_000L, result.exitTimestampMillis)
    }
}
