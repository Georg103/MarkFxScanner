package com.markfx.scanner

/**
 * Selects the last stable OHLC candidate captured before a timer rollover.
 * A snapshot taken at the opening of the next candle is deliberately not a fallback:
 * that would risk recording the new, still-forming candle as the previous close.
 */
object CandleCloseSnapshotSelector {
    data class Snapshot(
        val candle: OHLCRecognizer.Candle?,
        val stableFrames: Int,
        val frame: Int,
        val priceScaleValidated: Boolean,
        val scaleFrame: Int,
        val timeframe: String
    )

    fun select(
        pending: Snapshot?,
        boundaryFrame: Int,
        timeframe: String,
        maxAgeFrames: Int = 18
    ): Snapshot? {
        require(maxAgeFrames >= 0)
        val candidate = pending ?: return null
        if (candidate.candle == null) return null
        if (!candidate.timeframe.equals(timeframe, ignoreCase = true)) return null
        if (candidate.frame < 0 || candidate.frame > boundaryFrame) return null
        if (boundaryFrame - candidate.frame > maxAgeFrames) return null
        return candidate
    }
}
