package com.markfx.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarketFeatureExtractorTest {
    private fun candles(scale: Double = 1.0): List<ClosedCandleHistory.Entry> {
        val result = mutableListOf<ClosedCandleHistory.Entry>()
        var close = 100.0 * scale
        repeat(60) { index ->
            val open = close
            close += (if (index % 5 == 0) -0.15 else 0.25) * scale
            val high = maxOf(open, close) + 0.12 * scale
            val low = minOf(open, close) - 0.10 * scale
            val candle = OHLCRecognizer.Candle(
                x = index, open = open, high = high, low = low,
                close = close, direction = if (close > open) "бычья" else "медвежья"
            )
            result.add(ClosedCandleHistory.Entry(index + 1L, candle, 3))
        }
        return result
    }

    @Test
    fun insufficientHistoryIsNotReady() {
        val snapshot = MarketFeatureExtractor.extract(candles().take(20))
        assertFalse(snapshot.ready)
        assertEquals(MarketFeatureExtractor.FEATURE_COUNT, snapshot.features.size)
    }

    @Test
    fun validHistoryProducesFiniteFixedLengthVector() {
        val snapshot = MarketFeatureExtractor.extract(candles())
        assertTrue(snapshot.ready)
        assertEquals(MarketFeatureExtractor.FEATURE_COUNT, snapshot.features.size)
        assertTrue(snapshot.features.all { it.isFinite() })
        assertEquals(MarketFeatureExtractor.FEATURE_COUNT, snapshot.featureMap().size)
    }

    @Test
    fun featuresAreMostlyScaleIndependent() {
        val normal = MarketFeatureExtractor.extract(candles(1.0))
        val scaled = MarketFeatureExtractor.extract(candles(1000.0))
        assertTrue(normal.ready && scaled.ready)
        for (i in normal.features.indices) {
            assertEquals(normal.features[i], scaled.features[i], 0.0002f)
        }
    }

    @Test
    fun oldRangeSpikeDoesNotHideCurrentExpansionFeature() {
        val entries = candles().toMutableList()
        val spike = entries[50]
        entries[50] = spike.copy(candle = spike.candle.copy(
            high = spike.candle.high + 5.0,
            low = spike.candle.low - 5.0
        ))
        val last = entries.last()
        entries[entries.lastIndex] = last.copy(candle = last.candle.copy(
            high = maxOf(last.candle.open, last.candle.close) + 1.0,
            low = minOf(last.candle.open, last.candle.close) - 1.0
        ))
        val snapshot = MarketFeatureExtractor.extract(entries)
        assertTrue(snapshot.ready)
        assertTrue("range expansion should use robust median", snapshot.features[15] > 0.8f)
    }

    @Test
    fun featureVectorUsesOnlyNewestContinuousCandleSuffix() {
        val entries = candles().toMutableList()
        entries[40] = entries[40].copy(boundaryId = 100L)
        val snapshot = MarketFeatureExtractor.extract(entries)
        assertFalse(snapshot.ready)
        assertEquals(19, snapshot.candleCount)
        assertTrue(snapshot.summary.contains("непрерывных"))
    }

    @Test
    fun oldGapDoesNotInvalidateAFullNewestContinuousSuffix() {
        val entries = candles().toMutableList()
        entries[10] = entries[10].copy(boundaryId = 100L)
        val snapshot = MarketFeatureExtractor.extract(entries)
        assertTrue(snapshot.ready)
        assertEquals(49, snapshot.candleCount)
    }

    @Test
    fun invalidOhlcNeverProducesReadySnapshot() {
        val invalid = candles().toMutableList()
        val original = invalid.last()
        val bad = original.candle.copy(high = original.candle.low - 1.0)
        invalid[invalid.lastIndex] = original.copy(candle = bad)
        assertFalse(MarketFeatureExtractor.extract(invalid).ready)
    }
}
