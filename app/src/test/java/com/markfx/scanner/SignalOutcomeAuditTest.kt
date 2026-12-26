package com.markfx.scanner

import org.junit.Assert.*
import org.junit.Test

class SignalOutcomeAuditTest {
    @Test fun buyWinIsResolvedByNextConsecutiveClose() {
        val audit = SignalOutcomeAudit()
        assertTrue(audit.recordSignal(SignalOutcomeAudit.Pending(10, 1000, SignalOutcomeAudit.Direction.BUY, 1.1000, "test")))
        val result = audit.resolveAtClose(11, 11000, 1.1010)
        assertEquals(SignalOutcomeAudit.Outcome.WIN, result?.outcome)
        assertEquals(1, audit.stats(SignalOutcomeAudit.Direction.BUY).wins)
    }

    @Test fun sellLossIsCountedSeparately() {
        val audit = SignalOutcomeAudit()
        audit.recordSignal(SignalOutcomeAudit.Pending(20, 2000, SignalOutcomeAudit.Direction.SELL, 1.2000, "test"))
        val result = audit.resolveAtClose(21, 12000, 1.2010)
        assertEquals(SignalOutcomeAudit.Outcome.LOSS, result?.outcome)
        assertEquals(1, audit.stats(SignalOutcomeAudit.Direction.SELL).losses)
    }

    @Test fun skippedBoundaryIsNotFalselyLabelled() {
        val audit = SignalOutcomeAudit()
        audit.recordSignal(SignalOutcomeAudit.Pending(30, 3000, SignalOutcomeAudit.Direction.BUY, 1.0, "test"))
        assertNull(audit.resolveAtClose(32, 23000, 1.1))
        assertEquals(0, audit.stats().total)
        assertNull(audit.pendingSnapshot())
    }

    @Test fun equalPriceIsDrawAndExcludedFromWinRateDenominator() {
        val audit = SignalOutcomeAudit()
        audit.recordSignal(SignalOutcomeAudit.Pending(40, 4000, SignalOutcomeAudit.Direction.BUY, 1.0, "test"))
        audit.resolveAtClose(41, 14000, 1.0)
        val stats = audit.stats()
        assertEquals(1, stats.draws)
        assertNull(stats.winRate)
    }

    @Test fun duplicateOrOlderPendingSignalCannotReplaceCurrentOne() {
        val audit = SignalOutcomeAudit()
        val first = SignalOutcomeAudit.Pending(50, 5000, SignalOutcomeAudit.Direction.BUY, 1.0, "first")
        assertTrue(audit.recordSignal(first))
        assertFalse(audit.recordSignal(first.copy(direction = SignalOutcomeAudit.Direction.SELL)))
        assertFalse(audit.recordSignal(first.copy(boundaryId = 49)))
        assertEquals(SignalOutcomeAudit.Direction.BUY, audit.pendingSnapshot()?.direction)
    }

    @Test fun restoreRejectsOutcomeThatDoesNotMatchPrices() {
        val audit = SignalOutcomeAudit()
        val invalid = SignalOutcomeAudit.Entry(
            1, 100, SignalOutcomeAudit.Direction.BUY, 1.0,
            2, 200, 1.1, SignalOutcomeAudit.Outcome.LOSS, "inconsistent"
        )
        audit.restore(listOf(invalid), null)
        assertEquals(0, audit.stats().total)
    }

    @Test fun restoreKeepsValidResultsAndPendingSignal() {
        val audit = SignalOutcomeAudit()
        val entry = SignalOutcomeAudit.Entry(
            1, 100, SignalOutcomeAudit.Direction.BUY, 1.0,
            2, 200, 1.1, SignalOutcomeAudit.Outcome.WIN, "test"
        )
        val pending = SignalOutcomeAudit.Pending(2, 200, SignalOutcomeAudit.Direction.SELL, 1.1, "next")
        audit.restore(listOf(entry), pending)
        assertEquals(1, audit.stats().wins)
        assertEquals(SignalOutcomeAudit.Direction.SELL, audit.pendingSnapshot()?.direction)
    }

    @Test fun restoreDeduplicatesRepeatedResolvedSignals() {
        val audit = SignalOutcomeAudit()
        val first = SignalOutcomeAudit.Entry(
            5, 500, SignalOutcomeAudit.Direction.BUY, 1.0,
            6, 600, 1.1, SignalOutcomeAudit.Outcome.WIN, "first"
        )
        val duplicate = first.copy(
            timestampMillis = 510,
            exitTimestampMillis = 610,
            reason = "duplicate"
        )
        audit.restore(listOf(first, duplicate), null)
        assertEquals(1, audit.stats().total)
        assertEquals(1, audit.stats().wins)
        assertEquals("duplicate", audit.snapshot().single().reason)
    }

    @Test fun restoreRejectsPendingSignalOlderThanLastResolvedAudit() {
        val audit = SignalOutcomeAudit()
        val entry = SignalOutcomeAudit.Entry(
            5, 500, SignalOutcomeAudit.Direction.BUY, 1.0,
            6, 600, 1.1, SignalOutcomeAudit.Outcome.WIN, "resolved"
        )
        val stalePending = SignalOutcomeAudit.Pending(
            6, 590, SignalOutcomeAudit.Direction.SELL, 1.1, "stale"
        )
        audit.restore(listOf(entry), stalePending)
        assertNull(audit.pendingSnapshot())
    }
}
