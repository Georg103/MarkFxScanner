package com.markfx.scanner

import org.junit.Assert.assertTrue
import org.junit.Test

class CandleQualityAssessmentTest {
    @Test
    fun evenSizedBaselineUsesAverageOfMiddleRanges() {
        val ranges = listOf(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 100.0)
        val candle = OHLCRecognizer.Candle(
            x = 1, open = 100.0, high = 120.0, low = 80.0,
            close = 119.0, direction = "бычья"
        )
        val result = CandleQualityAssessment.assess(candle, ranges)
        assertTrue(result.warnings.contains("диапазон резко больше недавней медианы"))
    }

    @Test
    fun invalidHistoricalRangesDoNotDistortMedian() {
        val ranges = listOf(Double.NaN, -10.0, 1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 100.0)
        val candle = OHLCRecognizer.Candle(
            x = 1, open = 100.0, high = 120.0, low = 80.0,
            close = 119.0, direction = "бычья"
        )
        val result = CandleQualityAssessment.assess(candle, ranges)
        assertTrue(result.warnings.contains("диапазон резко больше недавней медианы"))
    }
}
