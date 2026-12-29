package com.markfx.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClosedCandleHistoryTest {
    private fun bullish() = OHLCRecognizer.Candle(
        x = 100, open = 1.1000, high = 1.1020, low = 1.0990,
        close = 1.1010, direction = "бычья"
    )

    @Test
    fun acceptsOnlyStableOhlcAtValidatedTimerBoundaries() {
        val history = ClosedCandleHistory()
        assertFalse(history.record(1, bullish(), 2, true))
        assertEquals("недостаточная стабильность: 2/3 кадров", history.lastRecordDecision())
        assertFalse(history.record(2, bullish(), 3, false))
        assertEquals("ценовая шкала не подтверждена или устарела", history.lastRecordDecision())
        assertFalse(history.record(3, null, 3, true))
        assertEquals("OHLC-кандидат не распознан", history.lastRecordDecision())
        assertTrue(history.record(4, bullish(), 3, true))
        assertEquals("принято: OHLC прошёл все проверки", history.lastRecordDecision())
        assertFalse(history.record(4, bullish(), 3, true))
        assertEquals("повторная или устаревшая граница таймера", history.lastRecordDecision())
        assertEquals(listOf(1.1010), history.closes())
    }

    @Test
    fun retriesSameBoundaryAfterMissingOrUnstableRecognition() {
        val history = ClosedCandleHistory()
        assertFalse(history.record(1L, null, 3, true))
        assertFalse(history.record(1L, bullish(), 2, true))
        assertTrue(history.record(1L, bullish(), 3, true))
        assertEquals(1, history.size())
        assertFalse(history.record(1L, bullish(), 3, true))
    }

    @Test
    fun retriesSameBoundaryAfterMalformedOhlcIsCorrected() {
        val history = ClosedCandleHistory()
        assertFalse(history.record(1L, bullish().copy(high = 1.1005), 3, true))
        assertTrue(history.record(1L, bullish(), 3, true))
        assertEquals(1, history.size())
    }

    @Test
    fun rejectsInvalidOhlcAndUnknownDirection() {
        val history = ClosedCandleHistory()
        assertFalse(history.record(1, bullish().copy(high = 1.1005), 3, true))
        assertFalse(history.record(2, bullish().copy(direction = "неизвестно"), 3, true))
        assertEquals(0, history.size())
    }

    @Test
    fun analysisUsesOnlyContinuousTailAfterMissedBoundary() {
        val history = ClosedCandleHistory()
        assertTrue(history.record(1L, bullish(), 3, true))
        assertTrue(history.record(2L, bullish().copy(close = 1.1012, high = 1.1020), 3, true))
        assertTrue(history.record(4L, bullish().copy(close = 1.1014, high = 1.1020), 3, true))
        assertTrue(history.record(5L, bullish().copy(close = 1.1016, high = 1.1020), 3, true))

        assertEquals(4, history.snapshot().size)
        assertEquals(listOf(4L, 5L), history.analysisSnapshot().map { it.boundaryId })
        assertEquals(listOf(1.1014, 1.1016), history.closes())
    }

    @Test
    fun continuousHistoryRemainsAvailableForAnalysis() {
        val history = ClosedCandleHistory()
        for (boundary in 1L..40L) {
            assertTrue(history.record(boundary, bullish(), 3, true))
        }
        assertEquals(40, history.analysisSnapshot().size)
    }

    @Test
    fun qualityWarningsDoNotRejectUnusualButValidCandles() {
        val history = ClosedCandleHistory()
        for (boundary in 1L..10L) {
            assertTrue(history.record(boundary, bullish(), 3, true))
        }
        val longWick = bullish().copy(high = 1.1400)
        assertTrue(history.record(11L, longWick, 3, true))
        assertTrue(history.lastQualitySummary().contains("диапазон резко больше"))
        assertEquals(11, history.size())
    }

    @Test
    fun rejectsMalformedCandleThroughQualityAssessment() {
        val result = CandleQualityAssessment.assess(bullish().copy(low = 1.1010))
        assertFalse(result.valid)
    }


    @Test
    fun ordinaryAdjacentOpenDoesNotCreateGapWarning() {
        val history = ClosedCandleHistory()
        assertTrue(history.record(1L, bullish(), 3, true))
        val next = bullish().copy(open = 1.1010, high = 1.1030, low = 1.1000, close = 1.1020)
        assertTrue(history.record(2L, next, 3, true))
        assertFalse(history.lastQualitySummary().contains("разрыв открытия"))
    }

    @Test
    fun largeAdjacentOpenGapWarnsButDoesNotRejectCandle() {
        val history = ClosedCandleHistory()
        for (boundary in 1L..10L) {
            assertTrue(history.record(boundary, bullish(), 3, true))
        }
        val gapCandle = bullish().copy(
            open = 1.1200, high = 1.1220, low = 1.1190, close = 1.1210
        )
        assertTrue(history.record(11L, gapCandle, 3, true))
        assertTrue(history.lastQualitySummary().contains("разрыв открытия"))
        assertEquals(11, history.size())
    }

    @Test
    fun doesNotComparePricesAcrossMissingBoundary() {
        val history = ClosedCandleHistory()
        assertTrue(history.record(1L, bullish(), 3, true))
        val distant = bullish().copy(
            open = 1.1200, high = 1.1220, low = 1.1190, close = 1.1210
        )
        assertTrue(history.record(3L, distant, 3, true))
        assertFalse(history.lastQualitySummary().contains("разрыв открытия"))
    }

    @Test
    fun keepsNewestClosesWithinCapacity() {
        val history = ClosedCandleHistory(capacity = 35)
        for (boundary in 1L..40L) {
            val candle = bullish().copy(
                open = 1.0 + boundary / 100000.0,
                high = 1.003 + boundary / 100000.0,
                low = 0.999 + boundary / 100000.0,
                close = 1.002 + boundary / 100000.0
            )
            assertTrue(history.record(boundary, candle, 3, true))
        }
        assertEquals(35, history.size())
        assertEquals(1.00206, history.closes().first(), 0.0000001)
        assertEquals(1.00240, history.closes().last(), 0.0000001)
    }

    @Test
    fun restoresValidatedHistoryAndContinuesWithNextBoundary() {
        val original = ClosedCandleHistory()
        for (boundary in 1L..36L) {
            val candle = bullish().copy(
                open = 1.0 + boundary / 100000.0,
                high = 1.003 + boundary / 100000.0,
                low = 0.999 + boundary / 100000.0,
                close = 1.002 + boundary / 100000.0
            )
            assertTrue(original.record(boundary, candle, 3, true))
        }

        val restored = ClosedCandleHistory()
        restored.restore(original.snapshot())

        assertEquals(36, restored.size())
        assertEquals(36L, restored.lastBoundaryId())
        assertTrue(restored.record(37L, bullish(), 3, true))
        assertEquals(37, restored.size())
        assertFalse(restored.record(37L, bullish(), 3, true))
    }
}
