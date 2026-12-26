package com.markfx.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CandleLifecycleGuardTest {
    private fun candidate(
        timeframe: String = "S10",
        sourceFrame: Int = 100,
        scaleFrame: Int = 90,
        stableFrames: Int = 4,
        validated: Boolean = true,
        candle: OHLCRecognizer.Candle? = OHLCRecognizer.Candle(
            100, 1.1000, 1.1020, 1.0990, 1.1010, "бычья"
        )
    ) = CandleLifecycleGuard.Candidate(
        candle, stableFrames, sourceFrame, scaleFrame, validated, timeframe
    )

    @Test fun acceptsFreshCandidateForMatchingTimerAndScale() {
        val guard = CandleLifecycleGuard()
        val result = guard.validate(1, "S10", 10, candidate(), 105)
        assertTrue(result.accepted)
    }

    @Test fun rejectsDuplicateBoundary() {
        val guard = CandleLifecycleGuard()
        assertTrue(guard.validate(1, "S10", 10, candidate(), 105).accepted)
        assertTrue(guard.markAccepted(1))
        val duplicate = guard.validate(1, "S10", 10, candidate(), 105)
        assertFalse(duplicate.accepted)
        assertEquals("повторный/старый boundaryId", duplicate.reason)
    }

    @Test fun rejectsTimeframeMismatch() {
        val result = CandleLifecycleGuard().validate(1, "M1", 60, candidate(), 105)
        assertFalse(result.accepted)
        assertEquals("кандидат получен для другого таймфрейма", result.reason)
    }

    @Test fun rejectsTimerPeriodMismatch() {
        val result = CandleLifecycleGuard().validate(1, "S10", 60, candidate(), 105)
        assertFalse(result.accepted)
    }

    @Test fun rejectsStaleCandidateAndStaleScale() {
        val guard = CandleLifecycleGuard()
        assertFalse(guard.validate(1, "S10", 10, candidate(sourceFrame = 70), 100).accepted)
        assertFalse(guard.validate(2, "S10", 10, candidate(scaleFrame = 20), 105).accepted)
    }

    @Test fun rejectsMissingUnstableOrUncalibratedCandidate() {
        val guard = CandleLifecycleGuard()
        assertFalse(guard.validate(1, "S10", 10, candidate(candle = null), 105).accepted)
        assertFalse(guard.validate(2, "S10", 10, candidate(stableFrames = 2), 105).accepted)
        assertFalse(guard.validate(3, "S10", 10, candidate(validated = false), 105).accepted)
    }

    @Test fun retriesSameBoundaryAfterMissingOrUnstableCandidate() {
        val guard = CandleLifecycleGuard()
        assertFalse(guard.validate(7, "S10", 10, candidate(candle = null), 105).accepted)
        assertFalse(guard.validate(7, "S10", 10, candidate(stableFrames = 2), 105).accepted)
        assertTrue(guard.validate(7, "S10", 10, candidate(), 105).accepted)
        assertTrue(guard.markAccepted(7))
        assertFalse(guard.validate(7, "S10", 10, candidate(), 105).accepted)
    }

    @Test fun allowsRetryWhenDownstreamQualityCheckRejectsCandidate() {
        val guard = CandleLifecycleGuard()
        assertTrue(guard.validate(11, "S10", 10, candidate(), 105).accepted)
        // No markAccepted call: authoritative history rejected the candle.
        assertTrue(guard.validate(11, "S10", 10, candidate(), 106).accepted)
        assertTrue(guard.markAccepted(11))
        assertFalse(guard.validate(11, "S10", 10, candidate(), 106).accepted)
    }

    @Test fun retriesSameBoundaryAfterInvalidOhlcIsCorrected() {
        val guard = CandleLifecycleGuard()
        val invalid = OHLCRecognizer.Candle(
            100, 1.1000, 1.1005, 1.0990, 1.1010, "бычья"
        )
        assertFalse(guard.validate(9, "S10", 10, candidate(candle = invalid), 105).accepted)
        assertTrue(guard.validate(9, "S10", 10, candidate(), 105).accepted)
    }

    @Test fun rejectsInvalidOhlcAndUnknownTimeframe() {
        val invalid = OHLCRecognizer.Candle(
            100, 1.1000, 1.1005, 1.0990, 1.1010, "бычья"
        )
        assertFalse(CandleLifecycleGuard().validate(
            1, "S10", 10, candidate(candle = invalid), 105
        ).accepted)
        assertFalse(CandleLifecycleGuard().validate(
            1, "H1", 3600, candidate(timeframe = "H1"), 105
        ).accepted)
    }

    @Test fun resetAllowsNewProfileBoundarySequence() {
        val guard = CandleLifecycleGuard()
        assertTrue(guard.validate(1, "S10", 10, candidate(), 105).accepted)
        assertTrue(guard.markAccepted(1))
        guard.reset()
        assertTrue(guard.validate(1, "S10", 10, candidate(), 105).accepted)
    }
}
