package com.markfx.scanner

import org.junit.Assert.assertEquals
import org.junit.Test

class SignalJournalTest {
    private fun entry(id: Long, direction: SignalJournal.Direction = SignalJournal.Direction.NONE) =
        SignalJournal.Entry(id, id * 1_000L, direction, "test reason")

    @Test
    fun recordsOneEntryPerCandleBoundary() {
        val first = entry(1)
        val duplicate = entry(1, SignalJournal.Direction.BUY)
        val result = SignalJournal.append(listOf(first), duplicate)
        assertEquals(1, result.size)
        assertEquals(SignalJournal.Direction.NONE, result.single().direction)
    }

    @Test
    fun keepsOnlyNewestEntriesWithinCapacity() {
        val result = (1L..4L).fold(emptyList<SignalJournal.Entry>()) { acc, id ->
            SignalJournal.append(acc, entry(id), maxEntries = 2)
        }
        assertEquals(listOf(3L, 4L), result.map { it.boundaryId })
    }

    @Test
    fun summarizesOnlyRecordedEvents() {
        val entries = listOf(
            entry(1, SignalJournal.Direction.NONE),
            entry(2, SignalJournal.Direction.BUY),
            entry(3, SignalJournal.Direction.SELL),
            entry(4, SignalJournal.Direction.NONE)
        )
        assertEquals(
            SignalJournal.Summary(total = 4, buys = 1, sells = 1, noSignals = 2),
            SignalJournal.summarize(entries)
        )
    }

    @Test
    fun keepsSignalTimeFeatureSnapshot() {
        val features = List(MarketFeatureExtractor.FEATURE_COUNT) { it.toFloat() }
        val saved = SignalJournal.append(emptyList(), entry(7, SignalJournal.Direction.BUY).copy(features = features))
        assertEquals(features, saved.single().features)
    }

    @Test
    fun invalidBoundaryOrTimestampIsIgnored() {
        assertEquals(emptyList<SignalJournal.Entry>(), SignalJournal.append(emptyList(), entry(0)))
        val invalidTime = SignalJournal.Entry(1, 0, SignalJournal.Direction.NONE, "bad")
        assertEquals(emptyList<SignalJournal.Entry>(), SignalJournal.append(emptyList(), invalidTime))
    }
}
