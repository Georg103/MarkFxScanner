package com.markfx.scanner

import org.junit.Assert.assertTrue
import org.junit.Test

class CandlePressureAnalyzerTest {
    private fun entry(id: Long, open: Double, high: Double, low: Double, close: Double) =
        ClosedCandleHistory.Entry(
            id,
            OHLCRecognizer.Candle(
                id.toInt(), open, high, low, close,
                if (close > open) "бычья" else if (close < open) "медвежья" else "нейтральная"
            ),
            3
        )

    @Test fun strongBullishBodyClosingNearHighSupportsBuy() {
        val result = CandlePressureAnalyzer.analyze(
            listOf(
                entry(1, 10.0, 10.4, 9.8, 10.2),
                entry(2, 10.2, 10.8, 10.1, 10.7),
                entry(3, 10.7, 12.0, 10.6, 11.9)
            ),
            TechnicalAnalysis.Signal.UP
        )
        assertTrue(result.supportingFactors.any { it.contains("сильное тело", ignoreCase = true) })
    }

    @Test fun longUpperWickWarnsAgainstBuy() {
        val result = CandlePressureAnalyzer.analyze(
            listOf(
                entry(1, 10.0, 10.4, 9.8, 10.2),
                entry(2, 10.2, 10.8, 10.1, 10.7),
                entry(3, 10.0, 12.0, 9.8, 10.2)
            ),
            TechnicalAnalysis.Signal.UP
        )
        assertTrue(result.opposingFactors.any { it.contains("верхняя тень") })
    }

    @Test fun missingCandleBreaksPressureSequence() {
        val result = CandlePressureAnalyzer.analyze(
            listOf(
                entry(1, 10.0, 10.4, 9.8, 10.2),
                entry(2, 10.2, 10.8, 10.1, 10.7),
                entry(4, 10.7, 12.0, 10.6, 11.9)
            ),
            TechnicalAnalysis.Signal.UP
        )
        assertTrue(result.supportingFactors.isEmpty())
        assertTrue(result.opposingFactors.isEmpty())
    }

    @Test fun noDirectionProducesNoEvidence() {
        val result = CandlePressureAnalyzer.analyze(
            listOf(
                entry(1, 10.0, 10.4, 9.8, 10.2),
                entry(2, 10.2, 10.8, 10.1, 10.7),
                entry(3, 10.7, 12.0, 10.6, 11.9)
            ),
            TechnicalAnalysis.Signal.NONE
        )
        assertTrue(result.supportingFactors.isEmpty())
        assertTrue(result.opposingFactors.isEmpty())
    }
}
