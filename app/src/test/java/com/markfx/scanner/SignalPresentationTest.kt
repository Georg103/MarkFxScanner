package com.markfx.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalPresentationTest {
    private fun report(actionable: Boolean, headline: String) =
        SignalExplanation.Report(headline, listOf("EMA подтверждает"), emptyList(), actionable)

    @Test
    fun unvalidatedPixelHistoryAlwaysShowsNoSignal() {
        val state = SignalPresentation.create(
            report(true, "BUY: test"), false, 4L, 120, 120
        )
        assertEquals(SignalPresentation.Direction.NONE, state.direction)
        assertEquals("НЕТ СИГНАЛА", state.headline)
        assertTrue(state.explanation.contains("подтверждённой истории"))
    }

    @Test
    fun validatedFreshBuyCanBePresented() {
        val state = SignalPresentation.create(
            report(true, "BUY: test"), true, 4L, 120, 125
        )
        assertEquals(SignalPresentation.Direction.BUY, state.direction)
        assertTrue(state.headline.startsWith("BUY:"))
    }

    @Test
    fun staleDataIsSuppressed() {
        val state = SignalPresentation.create(
            report(true, "SELL: test"), true, 4L, 10, 200
        )
        assertEquals(SignalPresentation.Direction.NONE, state.direction)
        assertTrue(state.explanation.contains("устарели"))
    }

    @Test
    fun repeatedDirectionInSameBoundaryIsNotNew() {
        val first = SignalPresentation.create(report(true, "BUY: first"), true, 8L, 30, 30)
        val repeated = SignalPresentation.create(report(true, "BUY: repeated"), true, 8L, 31, 31)
        val nextCandle = SignalPresentation.create(report(true, "BUY: next"), true, 9L, 32, 32)
        assertFalse(SignalPresentation.isNewActionable(first, repeated))
        assertTrue(SignalPresentation.isNewActionable(first, nextCandle))
    }

    @Test
    fun signalExpiresAfterShortEntryWindow() {
        val fresh = SignalPresentation.create(
            report(true, "BUY: test"), true, 4L, 100, 148, maxAgeFrames = 48
        )
        val expired = SignalPresentation.create(
            report(true, "BUY: test"), true, 4L, 100, 149, maxAgeFrames = 48
        )
        assertEquals(SignalPresentation.Direction.BUY, fresh.direction)
        assertEquals(SignalPresentation.Direction.NONE, expired.direction)
        assertTrue(expired.explanation.contains("устарели"))
    }

    @Test
    fun expiryUsesMonotonicTimeInsteadOfVariableCaptureFrameRate() {
        val fresh = SignalPresentation.create(
            report(true, "BUY: test"), true, 4L, 100, 500,
            sourceElapsedRealtimeMs = 10_000L,
            currentElapsedRealtimeMs = 12_000L
        )
        val expired = SignalPresentation.create(
            report(true, "BUY: test"), true, 4L, 100, 101,
            sourceElapsedRealtimeMs = 10_000L,
            currentElapsedRealtimeMs = 12_001L
        )
        assertEquals(SignalPresentation.Direction.BUY, fresh.direction)
        assertEquals(SignalPresentation.Direction.NONE, expired.direction)
        assertEquals(10_000L, expired.sourceElapsedRealtimeMs)
    }

    @Test
    fun monotonicClockMovingBackwardsMakesSignalStale() {
        val state = SignalPresentation.create(
            report(true, "SELL: test"), true, 4L, 100, 100,
            sourceElapsedRealtimeMs = 10_000L,
            currentElapsedRealtimeMs = 9_999L
        )
        assertEquals(SignalPresentation.Direction.NONE, state.direction)
    }

    @Test
    fun rejectedCloseReportCannotKeepAnOldBuyActionable() {
        val rejected = report(false, "НЕТ СИГНАЛА — последнее закрытие не подтверждено")
        val state = SignalPresentation.create(
            rejected, true, 9L, 300, 300
        )
        assertEquals(SignalPresentation.Direction.NONE, state.direction)
        assertEquals("НЕТ СИГНАЛА", state.headline)
        assertTrue(state.explanation.contains("последнее закрытие не подтверждено"))
    }

    @Test
    fun noSignalIsNeverActionableEvent() {
        val state = SignalPresentation.create(report(false, "НЕТ СИГНАЛА"), true, 1L, 5, 5)
        assertFalse(SignalPresentation.isNewActionable(null, state))
    }
}
