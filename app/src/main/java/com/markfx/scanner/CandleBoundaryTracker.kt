package com.markfx.scanner

/**
 * Detects rollover from sparse OCR samples: near-final seconds to opening seconds (8..10).
 * This is still a UI-timer heuristic, not proof of a market candle close.
 */
class CandleBoundaryTracker {
    data class Observation(val boundaryDetected: Boolean, val stableReads: Int)

    private var previousSeconds: Int? = null
    private var previousPeriodSeconds: Int? = null
    private var stableReads = 0
    private var reachedFinalSeconds = false
    private var missedReads = 0

    @Synchronized
    fun observe(seconds: Int?, periodSeconds: Int = 10): Observation {
        if (periodSeconds <= 0) {
            resetSequence()
            return Observation(false, stableReads)
        }
        // A countdown from a different timeframe must start a fresh sequence.
        // Otherwise 00:01 on S10 followed by 01:00 on M1 can look like rollover.
        if (previousPeriodSeconds != null && previousPeriodSeconds != periodSeconds) {
            resetSequence()
            previousPeriodSeconds = periodSeconds
            if (seconds == null) return Observation(false, stableReads)
            if (seconds !in 0..periodSeconds) return Observation(false, stableReads)
            previousSeconds = seconds
            stableReads = 1
            reachedFinalSeconds = seconds <= 3
            return Observation(false, stableReads)
        }
        previousPeriodSeconds = periodSeconds

        if (seconds == null) {
            // Sparse OCR can miss more than one sample while the live price marker
            // crosses the timer. At a 6-frame sampling interval, tolerate two
            // misses (~0.5 s at 24 fps); reset only after a third consecutive miss.
            // If OCR disappears while the last visible value is 4 or less, the
            // timer may cross zero during the gap. A direct 4 -> 10 jump without
            // a missed read remains rejected as an OCR glitch.
            if (previousSeconds != null && previousSeconds!! <= 4) reachedFinalSeconds = true
            missedReads++
            if (missedReads <= 2) return Observation(false, stableReads)
            resetSequence()
            return Observation(false, stableReads)
        }
        if (seconds !in 0..periodSeconds) {
            resetSequence()
            return Observation(false, stableReads)
        }
        missedReads = 0

        val previous = previousSeconds
        val validCountdownStep = previous == null ||
            seconds == previous ||
            (seconds < previous && previous - seconds <= 3)
        val boundary = previous != null && reachedFinalSeconds && previous <= 4 &&
            seconds >= periodSeconds - 2 && stableReads >= 2

        if (boundary) {
            // Start a fresh cycle; never let stability from the old cycle leak forward.
            previousSeconds = seconds
            stableReads = 1
            reachedFinalSeconds = false
            missedReads = 0
            return Observation(true, stableReads)
        }

        if (!validCountdownStep) {
            // An upward jump that did not follow an observed zero is an OCR glitch,
            // not evidence that a new candle has started.
            stableReads = 1
            reachedFinalSeconds = false
        } else {
            stableReads = if (previous == null) 1 else stableReads + 1
        }

        if (seconds <= 3) reachedFinalSeconds = true
        previousSeconds = seconds
        return Observation(false, stableReads)
    }

    @Synchronized
    fun reset() {
        resetSequence()
        previousSeconds = null
    }

    private fun resetSequence() {
        stableReads = 0
        reachedFinalSeconds = false
        missedReads = 0
        previousSeconds = null
        previousPeriodSeconds = null
    }
}
