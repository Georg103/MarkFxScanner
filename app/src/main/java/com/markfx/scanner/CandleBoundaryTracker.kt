package com.markfx.scanner

/**
 * Detects a timer rollover only after observing the countdown reach zero.
 * This is still a UI-timer heuristic, not proof of a market candle close.
 */
class CandleBoundaryTracker {
    data class Observation(val boundaryDetected: Boolean, val stableReads: Int)

    private var previousSeconds: Int? = null
    private var stableReads = 0
    private var reachedZero = false

    @Synchronized
    fun observe(seconds: Int?): Observation {
        if (seconds == null || seconds !in 0..10) {
            resetSequence()
            return Observation(false, stableReads)
        }

        val previous = previousSeconds
        val validCountdownStep = previous == null ||
            seconds == previous ||
            seconds == previous - 1
        val boundary = previous == 0 && seconds >= 8 &&
            reachedZero && stableReads >= 2

        if (boundary) {
            // Start a fresh cycle; never let stability from the old cycle leak forward.
            previousSeconds = seconds
            stableReads = 1
            reachedZero = false
            return Observation(true, stableReads)
        }

        if (!validCountdownStep) {
            // An upward jump that did not follow an observed zero is an OCR glitch,
            // not evidence that a new candle has started.
            stableReads = 1
            reachedZero = false
        } else {
            stableReads = if (previous == null) 1 else stableReads + 1
        }

        if (seconds == 0) reachedZero = true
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
        reachedZero = false
        previousSeconds = null
    }
}
