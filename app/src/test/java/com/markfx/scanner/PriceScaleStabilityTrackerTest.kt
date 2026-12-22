package com.markfx.scanner

import org.junit.Assert.assertTrue
import org.junit.Test

class PriceScaleStabilityTrackerTest {
    private fun levels(vararg prices: Double) = prices.mapIndexed { index, price ->
        PriceScaleReader.PriceLevel(price, index * 100f, price.toString(), 10f)
    }

    @Test
    fun repeatedPriceLabelsAreReportedAsStable() {
        val tracker = PriceScaleStabilityTracker()
        tracker.add(levels(1.1200, 1.1100, 1.1000))
        tracker.add(levels(1.1200, 1.1100, 1.1000))
        assertTrue(tracker.diagnostic().contains("повторяется"))
    }

    @Test
    fun changedPriceLabelsAreReportedButNotBlocked() {
        val tracker = PriceScaleStabilityTracker()
        tracker.add(levels(1.1200, 1.1100, 1.1000))
        tracker.add(levels(1.1300, 1.1200, 1.1100))
        assertTrue(tracker.diagnostic().contains("меняется"))
        assertTrue(PriceScaleReader.validatedLevels(levels(1.1300, 1.1200, 1.1100)).size == 3)
    }

    @Test
    fun resetClearsPreviousReads() {
        val tracker = PriceScaleStabilityTracker()
        tracker.add(levels(1.1200, 1.1100))
        tracker.add(levels(1.1200, 1.1100))
        tracker.reset()
        assertTrue(tracker.diagnostic().contains("ожидание"))
    }
}
