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
}
