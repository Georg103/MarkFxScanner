package com.markfx.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CandleBoundaryTrackerTest {
    @Test fun detectsRolloverOnlyAfterStableCountdownNearZero() {
        val tracker = CandleBoundaryTracker()
        assertFalse(tracker.observe(2).boundaryDetected)
        assertFalse(tracker.observe(1).boundaryDetected)
        assertFalse(tracker.observe(0).boundaryDetected)
        val rollover = tracker.observe(10)
        assertTrue(rollover.boundaryDetected)
        assertEquals(1, rollover.stableReads)
    }

    @Test fun ordinaryCountdownDoesNotLookLikeNewCandle() {
        val tracker = CandleBoundaryTracker()
        listOf(10, 9, 8, 7, 6, 5, 4, 3, 2, 1, 0).forEach { assertFalse(tracker.observe(it).boundaryDetected) }
    }

    @Test fun oneMissedOcrSampleDoesNotLoseRollover() {
        val tracker = CandleBoundaryTracker()
        tracker.observe(2); tracker.observe(1); tracker.observe(null)
        assertTrue(tracker.observe(10).boundaryDetected)
    }

    @Test fun twoMissedOcrSamplesDoNotLoseRollover() {
        val tracker = CandleBoundaryTracker()
        tracker.observe(2); tracker.observe(1); tracker.observe(0)
        tracker.observe(null); tracker.observe(null)
        assertTrue(tracker.observe(10).boundaryDetected)
    }

    @Test fun threeConsecutiveMissedOcrSamplesResetCountdown() {
        val tracker = CandleBoundaryTracker()
        tracker.observe(1); tracker.observe(1)
        tracker.observe(null); tracker.observe(null)
        assertEquals(0, tracker.observe(null).stableReads)
        assertFalse(tracker.observe(10).boundaryDetected)
    }

    @Test fun nearFinalCountdownCanRollOverWhenZeroWasNotCaptured() {
        val tracker = CandleBoundaryTracker()
        tracker.observe(5); tracker.observe(4); tracker.observe(3)
        assertTrue(tracker.observe(10).boundaryDetected)
    }

    @Test fun missedOcrReadsAfterFourSecondsDoNotLoseRollover() {
        val tracker = CandleBoundaryTracker()
        tracker.observe(5)
        tracker.observe(4)
        tracker.observe(null)
        tracker.observe(null)

        assertTrue(tracker.observe(10).boundaryDetected)
    }

    @Test fun directJumpFromFourToOpeningIsStillRejected() {
        val tracker = CandleBoundaryTracker()
        tracker.observe(5)
        tracker.observe(4)

        assertFalse(tracker.observe(10).boundaryDetected)
    }

    @Test fun changingTimeframeDoesNotLookLikeCandleRollover() {
        val tracker = CandleBoundaryTracker()
        tracker.observe(2, 10)
        tracker.observe(1, 10)

        val changedPeriod = tracker.observe(60, 60)

        assertFalse(changedPeriod.boundaryDetected)
        assertEquals(1, changedPeriod.stableReads)
        assertFalse(tracker.observe(59, 60).boundaryDetected)
    }

    @Test fun resetStartsFreshObservationSequence() {
        val tracker = CandleBoundaryTracker()
        tracker.observe(1); tracker.observe(1); tracker.reset()
        assertEquals(1, tracker.observe(10).stableReads)
        assertFalse(tracker.observe(9).boundaryDetected)
    }

    @Test fun upwardOcrJumpBeforeFinalSecondsIsRejected() {
        val tracker = CandleBoundaryTracker()
        tracker.observe(6)
        tracker.observe(5)
        tracker.observe(4)
        assertFalse(tracker.observe(10).boundaryDetected)
    }

    @Test fun sparseOcrCanDetectRolloverWhenZeroWasSkipped() {
        val tracker = CandleBoundaryTracker()
        tracker.observe(2)
        tracker.observe(1)
        val rollover = tracker.observe(10)
        assertTrue(rollover.boundaryDetected)
        assertEquals(1, rollover.stableReads)
    }

    @Test fun rolloverRequiresFinalSecondsAndStartsANewStabilitySequence() {
        val tracker = CandleBoundaryTracker()
        tracker.observe(2)
        tracker.observe(1)
        tracker.observe(0)
        val rollover = tracker.observe(10)
        assertTrue(rollover.boundaryDetected)
        assertEquals(1, rollover.stableReads)
        assertFalse(tracker.observe(10).boundaryDetected)
        assertFalse(tracker.observe(9).boundaryDetected)
    }

    @Test fun oneMissingReadingAfterZeroStillAllowsRollover() {
        val tracker = CandleBoundaryTracker()
        tracker.observe(1)
        tracker.observe(0)
        tracker.observe(null)
        assertTrue(tracker.observe(10).boundaryDetected)
    }

    @Test fun detectsMinuteChartRolloverUsingMinuteCountdown() {
        val tracker = CandleBoundaryTracker()
        assertFalse(tracker.observe(3, 60).boundaryDetected)
        assertFalse(tracker.observe(2, 60).boundaryDetected)
        assertFalse(tracker.observe(1, 60).boundaryDetected)
        val rollover = tracker.observe(60, 60)
        assertTrue(rollover.boundaryDetected)
    }
}
