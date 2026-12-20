package com.markfx.scanner

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualOutcomeModelTest {
    @Test
    fun waitsForEnoughManuallyLabelledResults() {
        val result = ManualOutcomeModel.evaluate(emptyList(), emptyList(), SignalJournal.Direction.NONE)
        assertFalse(result.ready)
        assertTrue(result.status.contains("минимум"))
    }

    @Test
    fun balancedValidationDoesNotCompareAgainstRawMajorityRate() {
        val entries = (1L..100L).map { id ->
            val win = id % 10L != 0L
            val features = MutableList(MarketFeatureExtractor.FEATURE_COUNT) { 0f }
            features[0] = if (win) 1f else -1f
            ManualTradeJournal.Entry(
                signalBoundaryId = id,
                timestampMillis = id * 1_000L,
                direction = SignalJournal.Direction.BUY,
                outcome = if (win) ManualTradeJournal.Outcome.WIN else ManualTradeJournal.Outcome.LOSS,
                features = features
            )
        }
        val current = MutableList(MarketFeatureExtractor.FEATURE_COUNT) { 0f }.also { it[0] = 1f }
        val result = ManualOutcomeModel.evaluate(entries, current, SignalJournal.Direction.BUY)
        assertTrue(result.ready)
        assertTrue(result.balancedAccuracy!! >= 0.52)
    }

    @Test
    fun chronologicalHoldoutUsesSignalOrderNotWhenUserMarkedTheResult() {
        val entries = (1L..100L).map { id ->
            val win = id % 2L == 0L
            val features = MutableList(MarketFeatureExtractor.FEATURE_COUNT) { 0f }
            val relation = if (id <= 80L) 1f else -1f
            features[0] = if (win) relation else -relation
            ManualTradeJournal.Entry(
                signalBoundaryId = id,
                timestampMillis = (101L - id) * 1_000L,
                direction = SignalJournal.Direction.BUY,
                outcome = if (win) ManualTradeJournal.Outcome.WIN else ManualTradeJournal.Outcome.LOSS,
                features = features
            )
        }
        val current = MutableList(MarketFeatureExtractor.FEATURE_COUNT) { 0f }.also { it[0] = 1f }
        val result = ManualOutcomeModel.evaluate(entries, current, SignalJournal.Direction.BUY)
        assertFalse(result.ready)
        assertTrue(result.balancedAccuracy != null && result.balancedAccuracy!! < 0.52)
    }

    @Test
    fun validatesChronologicallySeparatedManualOutcomes() {
        val entries = (1L..100L).map { id ->
            val win = id % 2L == 0L
            val features = MutableList(MarketFeatureExtractor.FEATURE_COUNT) { 0f }
            features[0] = if (win) 1f else -1f
            ManualTradeJournal.Entry(
                signalBoundaryId = id,
                timestampMillis = id * 1_000L,
                direction = if (id % 3L == 0L) SignalJournal.Direction.SELL else SignalJournal.Direction.BUY,
                outcome = if (win) ManualTradeJournal.Outcome.WIN else ManualTradeJournal.Outcome.LOSS,
                features = features
            )
        }
        val current = MutableList(MarketFeatureExtractor.FEATURE_COUNT) { 0f }.also { it[0] = 1f }
        val result = ManualOutcomeModel.evaluate(entries, current, SignalJournal.Direction.BUY)
        assertTrue(result.sampleCount >= 60)
        assertTrue(result.validationCount >= 20)
        assertTrue(result.status.contains("исключено 10"))
        assertTrue(result.balancedAccuracy != null)
        assertTrue(result.ready)
        assertTrue(result.probabilityWin != null)
    }
}
