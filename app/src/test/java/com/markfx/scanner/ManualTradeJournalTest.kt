package com.markfx.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ManualTradeJournalTest {
    private fun entry(
        id: Long,
        direction: SignalJournal.Direction,
        outcome: ManualTradeJournal.Outcome
    ) = ManualTradeJournal.Entry(id, id * 1_000L, direction, outcome)

    @Test
    fun summarizesBuyAndSellSeparately() {
        val entries = listOf(
            entry(1, SignalJournal.Direction.BUY, ManualTradeJournal.Outcome.WIN),
            entry(2, SignalJournal.Direction.BUY, ManualTradeJournal.Outcome.LOSS),
            entry(3, SignalJournal.Direction.SELL, ManualTradeJournal.Outcome.WIN)
        )

        assertEquals(0.5, ManualTradeJournal.summarize(entries, SignalJournal.Direction.BUY).winRate!!, 0.0001)
        assertEquals(1.0, ManualTradeJournal.summarize(entries, SignalJournal.Direction.SELL).winRate!!, 0.0001)
    }

    @Test
    fun drawDoesNotReduceWinRate() {
        val entries = listOf(
            entry(1, SignalJournal.Direction.BUY, ManualTradeJournal.Outcome.WIN),
            entry(2, SignalJournal.Direction.BUY, ManualTradeJournal.Outcome.DRAW)
        )
        val stats = ManualTradeJournal.summarize(entries, SignalJournal.Direction.BUY)

        assertEquals(2, stats.total)
        assertEquals(1, stats.decisiveTotal)
        assertEquals(1.0, stats.winRate!!, 0.0001)
    }

    @Test
    fun allDrawsHaveNoDecisiveWinRate() {
        val entries = listOf(entry(1, SignalJournal.Direction.SELL, ManualTradeJournal.Outcome.DRAW))
        assertNull(ManualTradeJournal.summarize(entries).winRate)
    }

    @Test
    fun appendRejectsDuplicateSignalAndPreservesHistory() {
        val first = entry(1, SignalJournal.Direction.BUY, ManualTradeJournal.Outcome.WIN)
        val second = entry(2, SignalJournal.Direction.SELL, ManualTradeJournal.Outcome.LOSS)
        val result = ManualTradeJournal.append(listOf(first), second)

        assertEquals(listOf(first, second), result)
        assertEquals(listOf(first), ManualTradeJournal.append(result, first))
    }
}
