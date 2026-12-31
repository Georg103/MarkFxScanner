package com.markfx.scanner

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarketAiModelTest {
    private fun entry(id: Long, up: Boolean): MarketTrainingDataset.Entry {
        val features = MutableList(MarketFeatureExtractor.FEATURE_COUNT) { 0f }
        features[0] = if (up) 1f else -1f
        features[1] = if (up) 0.8f else -0.8f
        features[2] = if (up) 0.6f else -0.6f
        return MarketTrainingDataset.Entry(
            profile = "EUR/USD — S10",
            boundaryId = id,
            timestampMillis = id * 10_000L,
            referenceClose = 1.0,
            outcomeClose = if (up) 1.001 else 0.999,
            features = features,
            outcome = if (up) MarketTrainingDataset.Outcome.UP else MarketTrainingDataset.Outcome.DOWN
        )
    }

    @Test
    fun modelRequiresEnoughExamples() {
        val result = MarketAiModel.evaluateAndPredict(
            (1L..20L).map { entry(it, it % 2L == 0L) },
            List(MarketFeatureExtractor.FEATURE_COUNT) { 0f }
        )
        assertFalse(result.ready)
        assertNotNull(result.status)
    }

    @Test
    fun separableChronologicalDataPassesHoldoutAndProducesProbabilities() {
        val rows = (1L..160L).map { entry(it, it % 2L == 0L) }
        val result = MarketAiModel.evaluateAndPredict(
            rows,
            List(MarketFeatureExtractor.FEATURE_COUNT) { index ->
                when (index) {
                    0 -> 1f
                    1 -> 0.8f
                    2 -> 0.6f
                    else -> 0f
                }
            }
        )
        assertTrue(result.ready)
        assertNotNull(result.probabilityUp)
        assertNotNull(result.probabilityDown)
        assertTrue(result.validationBalancedAccuracy!! >= 0.52)
        assertTrue(result.validationSamples >= 20)
    }

    @Test
    fun balancedValidationDoesNotCompareAgainstRawMajorityRate() {
        val rows = (1L..160L).map { id -> entry(id, id % 10L != 0L) }
        val result = MarketAiModel.evaluateAndPredict(
            rows,
            List(MarketFeatureExtractor.FEATURE_COUNT) { index -> if (index < 3) 1f else 0f }
        )
        assertTrue(result.ready)
        assertTrue(result.validationBalancedAccuracy!! >= 0.52)
    }

    @Test
    fun modelWaitsUntilThereAreEnoughRowsForNonOverlappingValidationWindows() {
        val rows = (1L..119L).map { entry(it, it % 2L == 0L) }
        val result = MarketAiModel.evaluateAndPredict(
            rows,
            List(MarketFeatureExtractor.FEATURE_COUNT) { 0f }
        )
        assertFalse(result.ready)
        assertTrue(result.status.contains("119/120"))
    }

    @Test
    fun validationEmbargoCoversTheFullFeatureWindow() {
        val rows = (1L..160L).map { entry(it, it % 2L == 0L) }
        val result = MarketAiModel.evaluateAndPredict(
            rows,
            List(MarketFeatureExtractor.FEATURE_COUNT) { 0f }
        )
        assertTrue(result.ready)
        assertTrue(result.status.contains("исключено 34"))
    }

    @Test
    fun constantFeaturesDoNotClaimModelQuality() {
        val rows = (1L..160L).map { id ->
            val original = entry(id, id % 2L == 0L)
            original.copy(features = List(MarketFeatureExtractor.FEATURE_COUNT) { 0f })
        }
        val result = MarketAiModel.evaluateAndPredict(
            rows,
            List(MarketFeatureExtractor.FEATURE_COUNT) { 0f }
        )
        assertFalse(result.ready)
    }
}
