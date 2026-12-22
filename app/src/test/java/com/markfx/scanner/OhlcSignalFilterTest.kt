package com.markfx.scanner

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OhlcSignalFilterTest {
    private fun entry(id: Long, open: Double, high: Double, low: Double, close: Double): ClosedCandleHistory.Entry {
        val direction = when {
            close > open -> "бычья"
            close < open -> "медвежья"
            else -> "нейтральная"
        }
        return ClosedCandleHistory.Entry(id, OHLCRecognizer.Candle(id.toInt(), open, high, low, close, direction), 3)
    }

    @Test
    fun strongUpperWickBlocksBuy() {
        val candles = (1L..4L).map { entry(it, 1.0, 1.001, 0.999, 1.0002) } +
            entry(5, 1.0002, 1.003, 1.0001, 1.0003)
        val result = OhlcSignalFilter.assess(candles, TechnicalAnalysis.Signal.UP)
        assertTrue(result.blocked)
    }

    @Test
    fun strongLowerWickBlocksSell() {
        val candles = (1L..4L).map { entry(it, 1.0002, 1.001, 0.999, 1.0) } +
            entry(5, 1.0003, 1.0004, 0.997, 1.0002)
        val result = OhlcSignalFilter.assess(candles, TechnicalAnalysis.Signal.DOWN)
        assertTrue(result.blocked)
    }

    @Test
    fun insufficientOhlcDoesNotInventBlock() {
        val result = OhlcSignalFilter.assess(
            (1L..3L).map { entry(it, 1.0, 1.001, 0.999, 1.0002) },
            TechnicalAnalysis.Signal.UP
        )
        assertFalse(result.blocked)
    }

    @Test
    fun ordinaryCandlesDoNotBlockDirection() {
        val candles = (1L..5L).map { entry(it, 1.0, 1.001, 0.999, 1.0004) }
        val result = OhlcSignalFilter.assess(candles, TechnicalAnalysis.Signal.UP)
        assertFalse(result.blocked)
        assertTrue(result.supportingFactors.isNotEmpty())
    }

    @Test
    fun stretchedThreeCandleImpulseUsesPreImpulseBaseline() {
        val candles = listOf(
            entry(1, 1.0000, 1.0002, 0.9998, 1.0001),
            entry(2, 1.0001, 1.0003, 0.9999, 1.0002),
            entry(3, 1.0002, 1.00065, 1.00015, 1.00054),
            entry(4, 1.00054, 1.00099, 1.00049, 1.00088),
            entry(5, 1.00088, 1.00133, 1.00083, 1.00122)
        )
        val result = OhlcSignalFilter.assess(candles, TechnicalAnalysis.Signal.UP)
        assertTrue(result.blocked)
        assertTrue(result.explanation.contains("прошли сильный импульс"))
    }

    @Test
    fun oldOversizedRangeDoesNotHideRecentImpulse() {
        val baseline = (1L..7L).map { id ->
            if (id == 1L) entry(id, 1.0, 1.02, 1.0, 1.0001)
            else entry(id, 1.0, 1.0002, 0.9998, 1.0001)
        }
        val impulse = (8L..10L).map { id ->
            entry(id, 1.0, 1.0005, 0.9999, 1.0004)
        }
        val result = OhlcSignalFilter.assess(baseline + impulse, TechnicalAnalysis.Signal.UP)
        assertTrue("median baseline should detect the stretched impulse", result.blocked)
        assertTrue(result.explanation.contains("прошли сильный импульс"))
    }

    @Test
    fun impulseFollowedByOppositeCandleWarnsAboutPullbackWithoutBlocking() {
        val candles = listOf(
            entry(1, 1.0000, 1.0003, 0.9999, 1.0002),
            entry(2, 1.0002, 1.0006, 1.0001, 1.0005),
            entry(3, 1.0005, 1.0012, 1.0004, 1.0011),
            entry(4, 1.0008, 1.0010, 1.0007, 1.0009),
            entry(5, 1.0008, 1.0009, 1.0002, 1.0003)
        )
        val result = OhlcSignalFilter.assess(candles, TechnicalAnalysis.Signal.UP)
        assertFalse(result.blocked)
        assertTrue(result.opposingFactors.any { it.contains("откат") || it.contains("ослаб") })
    }

    @Test
    fun twoOppositeCandlesAfterImpulseWarnAboutPossibleReversal() {
        val candles = listOf(
            entry(1, 1.0000, 1.0003, 0.9999, 1.0002),
            entry(2, 1.0002, 1.0006, 1.0001, 1.0005),
            entry(3, 1.0005, 1.0012, 1.0004, 1.0011),
            entry(4, 1.0009, 1.0010, 1.0004, 1.0005),
            entry(5, 1.0005, 1.0006, 0.9999, 1.0000)
        )
        val result = OhlcSignalFilter.assess(candles, TechnicalAnalysis.Signal.UP)
        assertFalse(result.blocked)
        assertTrue(result.opposingFactors.any { it.contains("разворот") || it.contains("смены направления") })
    }

}
