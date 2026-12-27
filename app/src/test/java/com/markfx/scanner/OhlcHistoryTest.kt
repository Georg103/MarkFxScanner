package com.markfx.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OhlcHistoryTest {
    private fun candle(
        x: Int = 100,
        open: Double = 1.1000,
        high: Double = 1.1200,
        low: Double = 1.0900,
        close: Double = 1.1100,
        direction: String = "бычья"
    ) = OHLCRecognizer.Candle(x, open, high, low, close, direction)

    @Test
    fun candidateBecomesStableOnlyAfterRequiredConsecutiveFrames() {
        val history = OhlcHistory(requiredStableFrames = 3)

        assertTrue(history.update(listOf(candle())).isEmpty())
        assertTrue(history.update(listOf(candle())).isEmpty())
        val stable = history.update(listOf(candle()))

        assertEquals(1, stable.size)
        assertEquals(3, stable.single().stableFrames)
    }

    @Test
    fun missingCandidateBreaksConsecutiveStability() {
        val history = OhlcHistory(requiredStableFrames = 3)
        history.update(listOf(candle()))
        history.update(listOf(candle()))

        assertTrue(history.update(emptyList()).isEmpty())
        assertTrue(history.update(listOf(candle())).isEmpty())
        assertTrue(history.update(listOf(candle())).isEmpty())
    }

    @Test
    fun changedOhlcOrDirectionStartsNewStabilityCount() {
        val history = OhlcHistory(requiredStableFrames = 2)
        history.update(listOf(candle()))

        assertTrue(history.update(listOf(candle(close = 1.1150))).isEmpty())
        assertTrue(history.update(listOf(candle(close = 1.1150, direction = "медвежья"))).isEmpty())
    }

    @Test
    fun smallHorizontalDriftCanStillMatchSameCandle() {
        val history = OhlcHistory(requiredStableFrames = 2, maxXDrift = 3)
        history.update(listOf(candle(x = 100)))

        val stable = history.update(listOf(candle(x = 103)))

        assertEquals(1, stable.size)
        assertEquals(103, stable.single().candle.x)
    }

    @Test
    fun duplicateSameXCandidatesDoNotOverwriteEachOther() {
        val history = OhlcHistory(requiredStableFrames = 2)

        assertTrue(history.update(listOf(candle(), candle(close = 1.1150))).isEmpty())
        val stable = history.update(listOf(candle(), candle(close = 1.1150)))

        assertEquals(1, stable.size)
        assertEquals(1.1100, stable.single().candle.close, 0.0000001)
    }

    @Test
    fun invalidOhlcNeverBecomesStable() {
        val history = OhlcHistory(requiredStableFrames = 2)
        val invalid = candle(high = 1.1050)

        assertTrue(history.update(listOf(invalid)).isEmpty())
        assertTrue(history.update(listOf(invalid)).isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidConfiguration() {
        OhlcHistory(requiredStableFrames = 0)
    }

    @Test
    fun minorPriceScaleJitterDoesNotResetSameVisibleCandleStability() {
        val history = OhlcHistory(requiredStableFrames = 3)
        history.update(listOf(candle()))
        history.update(listOf(candle(
            open = 1.100005, high = 1.120005, low = 1.090005, close = 1.110005
        )))

        val stable = history.update(listOf(candle(
            open = 1.100004, high = 1.120004, low = 1.090004, close = 1.110004
        )))

        assertEquals(1, stable.size)
        assertEquals(3, stable.single().stableFrames)
    }

    @Test
    fun materialPriceChangeStillRestartsStability() {
        val history = OhlcHistory(requiredStableFrames = 2)
        history.update(listOf(candle()))
        assertTrue(history.update(listOf(candle(
            open = 1.10002, high = 1.12002, low = 1.09002, close = 1.11002
        ))).isEmpty())
    }

}
