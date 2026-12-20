package com.markfx.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarketTrainingDatasetTest {
    private val features = List(MarketFeatureExtractor.FEATURE_COUNT) { it.toFloat() }

    @Test
    fun labelsPreviousSnapshotFromNextConsecutiveClose() {
        val dataset = MarketTrainingDataset()
        val first = dataset.observeAcceptedClose("EUR/USD — S10", 10, 1000, 1.1000, features)
        assertTrue(first.createdPending)
        assertEquals(0, dataset.size())

        val second = dataset.observeAcceptedClose("EUR/USD — S10", 11, 2000, 1.1010, features)
        assertTrue(second.resolved)
        assertTrue(second.createdPending)
        assertEquals(MarketTrainingDataset.Outcome.UP, dataset.snapshot().single().outcome)
        assertEquals(1.1000, dataset.snapshot().single().referenceClose, 0.0000001)
    }

    @Test
    fun labelsDownAndFlatOutcomes() {
        val dataset = MarketTrainingDataset()
        dataset.observeAcceptedClose("A — S10", 1, 1000, 1.0, features)
        dataset.observeAcceptedClose("A — S10", 2, 2000, 0.9, features)
        dataset.observeAcceptedClose("A — S10", 3, 3000, 0.9, features)
        assertEquals(MarketTrainingDataset.Outcome.DOWN, dataset.snapshot()[0].outcome)
        assertEquals(MarketTrainingDataset.Outcome.FLAT, dataset.snapshot()[1].outcome)
    }

    @Test
    fun boundaryGapDiscardsUnlabelledPendingSample() {
        val dataset = MarketTrainingDataset()
        dataset.observeAcceptedClose("A — S10", 1, 1000, 1.0, features)
        val update = dataset.observeAcceptedClose("A — S10", 3, 3000, 1.1, features)
        assertTrue(update.discardedPending)
        assertFalse(update.resolved)
        assertEquals(0, dataset.size())
    }

    @Test
    fun nonIncreasingTimestampDiscardsPreviousPendingSample() {
        val dataset = MarketTrainingDataset()
        dataset.observeAcceptedClose("A — S10", 1, 2000, 1.0, features)
        val update = dataset.observeAcceptedClose("A — S10", 2, 1500, 1.1, features)
        assertTrue(update.discardedPending)
        assertFalse(update.resolved)
        assertEquals(0, dataset.size())
    }

    @Test
    fun profileChangeDiscardsUnlabelledPendingSample() {
        val dataset = MarketTrainingDataset()
        dataset.observeAcceptedClose("A — S10", 1, 1000, 1.0, features)
        val update = dataset.observeAcceptedClose("B — S10", 2, 2000, 1.1, features)
        assertTrue(update.discardedPending)
        assertEquals(0, dataset.size())
    }

    @Test
    fun invalidOrMissingFeatureVectorDoesNotCreatePendingSample() {
        val dataset = MarketTrainingDataset()
        val update = dataset.observeAcceptedClose("A — S10", 1, 1000, 1.0, emptyList())
        assertFalse(update.createdPending)
        assertNull(dataset.pendingSnapshot())
    }

    @Test
    fun restoreKeepsOnlyValidTrainingRows() {
        val dataset = MarketTrainingDataset()
        dataset.restore(
            listOf(
                MarketTrainingDataset.Entry("A", 1, 1000, 1.0, 1.1, features, MarketTrainingDataset.Outcome.UP),
                MarketTrainingDataset.Entry("A", 2, 2000, 1.1, 1.0, listOf(1f), MarketTrainingDataset.Outcome.DOWN)
            ),
            null
        )
        assertEquals(1, dataset.size())
    }
}
