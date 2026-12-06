package com.markfx.scanner

/** Detects an S10 countdown rollover; this heuristic does not certify a market candle close. */
class CandleBoundaryTracker {
    data class Observation(val boundaryDetected: Boolean, val stableReads: Int)
    private var previousSeconds: Int? = null
    private var stableReads = 0

    @Synchronized
    fun observe(seconds: Int?): Observation {
        if (seconds == null || seconds !in 0..10) {
            stableReads = 0
            return Observation(false, stableReads)
        }
        val previous = previousSeconds
        val boundary = previous != null && seconds > previous && previous <= 1 && seconds >= 8 && stableReads >= 2
        stableReads = if (previous == seconds || (previous != null && (previous == seconds + 1 || previous == seconds - 1))) stableReads + 1 else 1
        previousSeconds = seconds
        return Observation(boundary, stableReads)
    }

    @Synchronized
    fun reset() {
        previousSeconds = null
        stableReads = 0
    }
}
