package com.markfx.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CandleCloseSnapshotSelectorTest {
    private fun snapshot(
        frame: Int = 100,
        timeframe: String = "S10",
        candle: OHLCRecognizer.Candle? = OHLCRecognizer.Candle(
            90, 1.1000, 1.1020, 1.0990, 1.1010, "бычья"
        )
    ) = CandleCloseSnapshotSelector.Snapshot(
        candle = candle,
        stableFrames = 4,
        frame = frame,
        priceScaleValidated = true,
        scaleFrame = 95,
        timeframe = timeframe
    )

    @Test fun selectsFreshSnapshotCapturedBeforeRollover() {
        val selected = CandleCloseSnapshotSelector.select(snapshot(frame = 100), 106, "S10")
        assertEquals(100, selected?.frame)
    }

    @Test fun rejectsSnapshotFromNewTimeframe() {
        assertNull(CandleCloseSnapshotSelector.select(snapshot(timeframe = "M1"), 106, "S10"))
    }

    @Test fun rejectsSnapshotOlderThanAllowedWindow() {
        assertNull(CandleCloseSnapshotSelector.select(snapshot(frame = 80), 100, "S10", 18))
    }

    @Test fun rejectsSnapshotFromFutureFrame() {
        assertNull(CandleCloseSnapshotSelector.select(snapshot(frame = 107), 106, "S10"))
    }

    @Test fun rejectsMissingCandidateInsteadOfUsingNewCandleFallback() {
        assertNull(CandleCloseSnapshotSelector.select(null, 106, "S10"))
        assertNull(CandleCloseSnapshotSelector.select(snapshot(candle = null), 106, "S10"))
    }
}
