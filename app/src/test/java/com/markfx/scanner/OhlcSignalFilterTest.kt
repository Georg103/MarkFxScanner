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
}
