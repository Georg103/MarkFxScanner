package com.markfx.scanner

/**
 * Display buffer rebuilt from the authoritative validated closed-candle history.
 * It contains only closes already accepted by ClosedCandleHistory.
 */
class CandleCloseHistory(private val capacity: Int = 200) {
    private val closes = ArrayDeque<Double>()
    private var lastBoundaryId: Long = -1L

    init {
        require(capacity >= 35) { "capacity must retain at least 35 closes" }
    }

    @Synchronized
    fun record(boundaryId: Long, candidateClose: Double): Boolean {
        if (boundaryId <= lastBoundaryId || !candidateClose.isFinite() || candidateClose <= 0.0) {
            return false
        }
        lastBoundaryId = boundaryId
        closes.addLast(candidateClose)
        while (closes.size > capacity) closes.removeFirst()
        return true
    }

    @Synchronized
    fun snapshot(): List<Double> = closes.toList()

    @Synchronized
    fun size(): Int = closes.size

    /** Rebuilds the display buffer from the authoritative validated candle history. */
    @Synchronized
    fun restore(entries: List<ClosedCandleHistory.Entry>) {
        closes.clear()
        lastBoundaryId = -1L
        entries.sortedBy { it.boundaryId }.takeLast(capacity).forEach { entry ->
            record(entry.boundaryId, entry.candle.close)
        }
    }

    @Synchronized
    fun lastBoundaryId(): Long = lastBoundaryId
}
