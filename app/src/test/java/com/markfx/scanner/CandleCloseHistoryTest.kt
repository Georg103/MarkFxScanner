package com.markfx.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CandleCloseHistoryTest {

    @Test
    fun recordsOnlyOneFinitePositiveClosePerIncreasingBoundary() {
        val history = CandleCloseHistory()

        assertTrue(history.record(1L, 1.08001))
        assertFalse(history.record(1L, 1.08002))
        assertFalse(history.record(0L, 1.08003))
        assertFalse(history.record(2L, Double.NaN))
        assertFalse(history.record(2L, 0.0))
        assertTrue(history.record(2L, 1.08004))

        assertEquals(listOf(1.08001, 1.08004), history.snapshot())
    }

    @Test
    fun keepsOnlyNewestValuesWithinCapacity() {
        val history = CandleCloseHistory(capacity = 35)

        for (boundary in 1L..40L) {
            assertTrue(history.record(boundary, 1.0 + boundary / 100000.0))
        }

        assertEquals(35, history.size())
        assertEquals(1.00006, history.snapshot().first(), 0.0000001)
        assertEquals(1.00040, history.snapshot().last(), 0.0000001)
    }

    @Test
    fun restoresTheDisplayBufferFromValidatedHistory() {
        val entries = (1L..42L).map { boundary ->
            ClosedCandleHistory.Entry(
                boundaryId = boundary,
                candle = OHLCRecognizer.Candle(
                    x = boundary.toInt(),
                    open = 1.0,
                    high = 1.01,
                    low = 0.99,
                    close = 1.0 + boundary / 100000.0,
                    direction = "бычья"
                ),
                stableFrames = 3
            )
        }
        val buffer = CandleCloseHistory(capacity = 200)

        buffer.restore(entries)

        assertEquals(42, buffer.size())
        assertEquals(entries.last().candle.close, buffer.snapshot().last(), 0.0000001)
        assertFalse(buffer.record(42L, 1.5))
        assertTrue(buffer.record(43L, 1.5))
    }
}
