package com.markfx.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
    fun manualOutcomeKeepsTheFeaturesFromItsSignal() {
        val features = List(MarketFeatureExtractor.FEATURE_COUNT) { (it * 0.1f) }
        val trade = entry(9, SignalJournal.Direction.SELL, ManualTradeJournal.Outcome.WIN).copy(features = features)
        assertEquals(features, ManualTradeJournal.append(emptyList(), trade).single().features)
    }

    @Test
    fun unrecordedSignalsAreNewestFirstAndExcludeAlreadyTaggedSignals() {
        val signals = listOf(
            SignalJournal.Entry(1, 1_000L, SignalJournal.Direction.BUY, "first", emptyList()),
            SignalJournal.Entry(2, 2_000L, SignalJournal.Direction.NONE, "none", emptyList()),
            SignalJournal.Entry(3, 3_000L, SignalJournal.Direction.SELL, "third", emptyList()),
            SignalJournal.Entry(4, 4_000L, SignalJournal.Direction.BUY, "fourth", emptyList())
        )
        val tagged = listOf(entry(3, SignalJournal.Direction.SELL, ManualTradeJournal.Outcome.WIN))

        val available = ManualTradeJournal.unrecordedSignals(signals, tagged)

        assertEquals(listOf(4L, 1L), available.map { it.boundaryId })
    }

    @Test
    fun appendRejectsDuplicateSignalAndPreservesHistory() {
        val first = entry(1, SignalJournal.Direction.BUY, ManualTradeJournal.Outcome.WIN)
        val second = entry(2, SignalJournal.Direction.SELL, ManualTradeJournal.Outcome.LOSS)
        val result = ManualTradeJournal.append(listOf(first), second)

        assertEquals(listOf(first, second), result)
        assertEquals(result, ManualTradeJournal.append(result, first))
    }

    @Test
    fun featureSplitUsesMedianAndKeepsOnlyCompleteSnapshots() {
        fun tagged(id: Long, volatility: Float, outcome: ManualTradeJournal.Outcome) =
            entry(id, SignalJournal.Direction.BUY, outcome).copy(
                features = List(MarketFeatureExtractor.FEATURE_COUNT) { index ->
                    if (index == 8) volatility else 0f
                }
            )
        val rows = listOf(
            tagged(1, 0.1f, ManualTradeJournal.Outcome.WIN),
            tagged(2, 0.2f, ManualTradeJournal.Outcome.LOSS),
            tagged(3, 0.3f, ManualTradeJournal.Outcome.WIN),
            entry(4, SignalJournal.Direction.SELL, ManualTradeJournal.Outcome.LOSS)
        )
        val split = ManualTradeJournal.splitByFeature(rows, 8, "волатильность")
        assertEquals(0.2f, split.threshold!!)
        assertEquals(1, split.lowerOrEqual.wins)
        assertEquals(1, split.lowerOrEqual.losses)
        assertEquals(1, split.above.wins)
        assertEquals(0, split.above.losses)
    }

    @Test
    fun featureSplitWithoutSnapshotsIsEmpty() {
        val split = ManualTradeJournal.splitByFeature(
            listOf(entry(1, SignalJournal.Direction.BUY, ManualTradeJournal.Outcome.WIN)),
            9,
            "тренд"
        )
        assertNull(split.threshold)
        assertEquals(0, split.lowerOrEqual.total)
        assertEquals(0, split.above.total)
    }

    @Test
    fun featureSplitCanIsolateBuyAndSell() {
        fun tagged(id: Long, direction: SignalJournal.Direction, volatility: Float, outcome: ManualTradeJournal.Outcome) =
            entry(id, direction, outcome).copy(
                features = List(MarketFeatureExtractor.FEATURE_COUNT) { index ->
                    if (index == 8) volatility else 0f
                }
            )
        val rows = listOf(
            tagged(1, SignalJournal.Direction.BUY, 0.1f, ManualTradeJournal.Outcome.WIN),
            tagged(2, SignalJournal.Direction.BUY, 0.2f, ManualTradeJournal.Outcome.LOSS),
            tagged(3, SignalJournal.Direction.SELL, 0.9f, ManualTradeJournal.Outcome.LOSS),
            tagged(4, SignalJournal.Direction.SELL, 1.0f, ManualTradeJournal.Outcome.WIN)
        )

        val buy = ManualTradeJournal.splitByFeature(rows, 8, "волатильность", SignalJournal.Direction.BUY)
        val sell = ManualTradeJournal.splitByFeature(rows, 8, "волатильность", SignalJournal.Direction.SELL)

        assertEquals(0.15f, buy.threshold!!, 0.0001f)
        assertEquals(0.95f, sell.threshold!!, 0.0001f)
        assertEquals(1, buy.lowerOrEqual.wins)
        assertEquals(1, buy.above.losses)
        assertEquals(1, sell.lowerOrEqual.losses)
        assertEquals(1, sell.above.wins)
    }


    @Test
    fun featureSplitNeedsFiveDecisiveOutcomesInEachGroupForComparison() {
        val split = ManualTradeJournal.FeatureSplit(
            "volatility", 1f,
            ManualTradeJournal.Stats(4, 1, 2),
            ManualTradeJournal.Stats(3, 2, 0)
        )
        assertTrue(ManualTradeJournal.hasComparableSplitSample(split))
        val tooSmall = split.copy(above = ManualTradeJournal.Stats(3, 1, 4))
        assertFalse(ManualTradeJournal.hasComparableSplitSample(tooSmall))
    }

}
