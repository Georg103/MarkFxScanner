package com.markfx.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TechnicalAnalysisTest {

    @Test
    fun insufficientHistoryNeverProducesSignal() {
        val result = TechnicalAnalysis.analyze(List(34) { 1.0 })

        assertEquals(TechnicalAnalysis.Signal.NONE, result.signal)
        assertNull(result.rsi14)
        assertNull(result.ema9)
        assertNull(result.ema21)
        assertNull(result.macd)
        assertTrue(result.explanation.contains("не менее 35"))
    }

    @Test
    fun flatMarketProducesNeutralIndicatorsAndNoSignal() {
        val result = TechnicalAnalysis.analyze(List(50) { 1.2345 })

        assertEquals(TechnicalAnalysis.Signal.NONE, result.signal)
        assertNotNull(result.rsi14)
        assertEquals(50.0, result.rsi14!!, 0.000001)
        assertEquals(1.2345, result.ema9!!, 0.000001)
        assertEquals(1.2345, result.ema21!!, 0.000001)
        assertEquals(0.0, result.macd!!, 0.000001)
        assertEquals(0.0, result.macdSignal!!, 0.000001)
        assertEquals(TechnicalAnalysis.Signal.NONE, result.emaVote)
        assertEquals(TechnicalAnalysis.Signal.NONE, result.macdVote)
        assertEquals(TechnicalAnalysis.Signal.NONE, result.rsiVote)
        assertEquals(TechnicalAnalysis.Signal.NONE, result.priceActionSignal)
    }

    @Test
    fun nonFinitePricesNeverProduceSignal() {
        val closes = MutableList(40) { 1.0 }
        closes[20] = Double.NaN

        val result = TechnicalAnalysis.analyze(closes)

        assertEquals(TechnicalAnalysis.Signal.NONE, result.signal)
        assertNull(result.rsi14)
        assertTrue(result.explanation.contains("Недостаточно данных"))
    }

    @Test
    fun steadyUpwardDriftWithPullbacksProducesUpSignal() {
        val closes = mutableListOf(1.10000)
        repeat(80) { index ->
            val change = if (index % 2 == 0) 0.00020 else -0.00010
            closes.add(closes.last() + change)
        }
        val result = TechnicalAnalysis.analyze(closes)
        assertTrue(result.rsi14!! in 50.0..70.0)
        assertTrue(result.ema9!! > result.ema21!!)
        // Two agreeing factors (EMA + RSI) are enough for a regular signal.
        assertEquals(TechnicalAnalysis.Signal.UP, result.signal)
        assertEquals(TechnicalAnalysis.Signal.UP, result.rsiVote)
        assertTrue(result.macd!! <= result.macdSignal!!)
        assertTrue(result.explanation.contains("из 4 факторов"))
    }

    @Test
    fun steadyDownwardDriftWithRecoveriesProducesDownSignal() {
        val closes = mutableListOf(1.10000)
        repeat(80) { index ->
            val change = if (index % 2 == 0) -0.00020 else 0.00010
            closes.add(closes.last() + change)
        }
        val result = TechnicalAnalysis.analyze(closes)
        assertTrue(result.rsi14!! in 30.0..50.0)
        assertTrue(result.ema9!! < result.ema21!!)
        // Two agreeing factors (EMA + RSI) are enough for a regular signal.
        assertEquals(TechnicalAnalysis.Signal.DOWN, result.signal)
        assertEquals(TechnicalAnalysis.Signal.DOWN, result.rsiVote)
        assertTrue(result.macd!! >= result.macdSignal!!)
        assertTrue(result.explanation.contains("из 4 факторов"))
    }


    @Test
    fun steadyRecentPriceActionAddsBullishVote() {
        val closes = mutableListOf(1.10000)
        repeat(60) { index ->
            val change = if (index % 5 < 3) 0.00020 else -0.00010
            closes.add(closes.last() + change)
        }
        val result = TechnicalAnalysis.analyze(closes)
        assertEquals(TechnicalAnalysis.Signal.UP, result.priceActionSignal)
        assertEquals(TechnicalAnalysis.Signal.UP, result.signal)
        assertTrue(result.explanation.contains("из 4 факторов"))
    }

    @Test
    fun isolatedLargeCloseJumpDoesNotInflateIndicatorDeadbands() {
        val closes = mutableListOf(1.10000)
        repeat(70) { index ->
            val change = if (index % 2 == 0) 0.00020 else -0.00010
            closes.add(closes.last() + change)
        }
        // A single unusually large move should not redefine the typical
        // movement scale used to judge EMA and MACD significance.
        closes.add(closes.last() + 0.05)

        val result = TechnicalAnalysis.analyze(closes)

        assertEquals(TechnicalAnalysis.Signal.UP, result.emaVote)
        assertEquals(TechnicalAnalysis.Signal.UP, result.signal)
    }

    @Test
    fun alternatingPriceActionRemainsNeutral() {
        val closes = mutableListOf(1.10000)
        repeat(60) { index ->
            val change = if (index % 2 == 0) 0.00010 else -0.00010
            closes.add(closes.last() + change)
        }
        val result = TechnicalAnalysis.analyze(closes)
        assertEquals(TechnicalAnalysis.Signal.NONE, result.priceActionSignal)
    }

}
