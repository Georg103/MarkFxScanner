package com.markfx.scanner

/**
 * Detects rollover from sparse OCR samples: final seconds (0..2) to opening seconds (8..10).
 * This is still a UI-timer heuristic, not proof of a market candle close.
 */
class CandleBoundaryTracker {
    data class Observation(val boundaryDetected: Boolean, val stableReads: Int)

    private var previousSeconds: Int? = null
    private var stableReads = 0
    private var reachedFinalSeconds = false
    private var missedReads = 0

    @Synchronized
    fun observe(seconds: Int?, periodSeconds: Int = 10): Observation {
        if (seconds == null) {
            // One missed OCR sample is common when the live price marker moves.
            // Keep the last countdown state briefly instead of disarming a rollover.
            missedReads++
            if (missedReads <= 1) return Observation(false, stableReads)
            resetSequence()
            return Observation(false, stableReads)
        }
        if (periodSeconds <= 0 || seconds !in 0..periodSeconds) {
            resetSequence()
            return Observation(false, stableReads)
        }
        missedReads = 0

        val previous = previousSeconds
        val validCountdownStep = previous == null ||
            seconds == previous ||
            (seconds < previous && previous - seconds <= 3)
        val boundary = previous != null && previous <= 3 && seconds >= periodSeconds - 2 &&
            stableReads >= 2 && (reachedFinalSeconds || previous <= 3)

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

        if (seconds <= 2) reachedFinalSeconds = true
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
    }
}
