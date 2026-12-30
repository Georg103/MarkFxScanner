package com.markfx.scanner

import org.junit.Assert.assertTrue
import org.junit.Test

class MarketContextAnalyzerTest {
    private fun entries(highs: List<Double>, lows: List<Double>): List<ClosedCandleHistory.Entry> =
        highs.indices.map { i ->
            val midpoint = (highs[i] + lows[i]) / 2.0
            val up = i % 2 == 0
            val open = if (up) midpoint - 0.1 else midpoint + 0.1
            val close = if (up) midpoint + 0.1 else midpoint - 0.1
            ClosedCandleHistory.Entry(
                i + 1L,
                OHLCRecognizer.Candle(i, open, highs[i], lows[i], close,
                    if (up) "бычья" else "медвежья"),
                3
            )
        }

    @Test fun recognizesHigherHighsAndHigherLows() {
        val high = listOf(10.0, 11.0, 15.0, 12.0, 13.0, 14.0, 16.0, 13.0, 14.0, 15.0, 17.0, 16.0)
        val low = listOf(8.0, 7.0, 9.0, 6.0, 8.0, 9.0, 10.0, 7.0, 9.0, 10.0, 11.0, 10.0)
        val result = MarketContextAnalyzer.analyze(entries(high, low), TechnicalAnalysis.Signal.UP)
        assertTrue(result.structure.contains("ВОСХОДЯЩАЯ"))
        assertTrue(result.supportingFactors.any { it.contains("HH/HL") })
    }

    @Test fun recognizesLowerHighsAndLowerLows() {
        val high = listOf(17.0, 16.0, 15.0, 16.0, 14.0, 15.0, 13.0, 14.0, 12.0, 13.0, 11.0, 12.0)
        val low = listOf(15.0, 14.0, 12.0, 14.0, 11.0, 13.0, 10.0, 12.0, 9.0, 11.0, 8.0, 10.0)
        val result = MarketContextAnalyzer.analyze(entries(high, low), TechnicalAnalysis.Signal.DOWN)
        assertTrue(result.structure.contains("НИСХОДЯЩАЯ"))
        assertTrue(result.supportingFactors.any { it.contains("LH/LL") })
    }

    @Test fun usesNearestSwingLevelInsteadOfMostRecentDistantPivot() {
        val high = listOf(10.7, 10.7, 10.7, 10.7, 10.7, 10.7, 10.7, 10.7, 10.7, 10.7, 10.6, 10.5)
        val low = listOf(10.4, 10.3, 10.2, 10.35, 10.25, 10.4, 10.15, 10.45, 10.0, 10.4, 5.0, 10.1)
        val result = MarketContextAnalyzer.analyze(entries(high, low), TechnicalAnalysis.Signal.UP)
        assertTrue(result.supportingFactors.any { it.contains("рядом с локальной поддержкой") })
    }

    @Test fun extremeVolatilityExpansionIsRiskWarningEvenWhenDirectionAligns() {
        val entries = (0 until 12).map { i ->
            val midpoint = 10.0 + i * 0.1
            val halfRange = if (i >= 9) 1.5 else 0.5
            val open = midpoint - 0.1
            val close = midpoint + 0.1
            ClosedCandleHistory.Entry(
                i + 1L,
                OHLCRecognizer.Candle(i, open, midpoint + halfRange, midpoint - halfRange, close, "бычья"),
                3
            )
        }
        val result = MarketContextAnalyzer.analyze(entries, TechnicalAnalysis.Signal.UP)
        assertTrue(result.volatility.contains("РЕЗКИЙ ВСПЛЕСК"))
        assertTrue(result.opposingFactors.any { it.contains("всплеск волатильности") })
        assertTrue(result.supportingFactors.none { it.contains("Волатильность расширяется") })
    }

    @Test fun insufficientHistoryDoesNotCreateDirectionalEvidence() {
        val result = MarketContextAnalyzer.analyze(emptyList(), TechnicalAnalysis.Signal.UP)
        assertTrue(result.supportingFactors.isEmpty())
        assertTrue(result.opposingFactors.isEmpty())
        assertTrue(result.structure.contains("Недостаточно"))
    }
    @Test fun isolatedOldRangeSpikeDoesNotHideNewVolatilityExpansion() {
        val entries = (0 until 12).map { i ->
            val midpoint = 10.0 + i * 0.1
            val range = when {
                i == 2 -> 3.0
                i >= 9 -> 1.2
                else -> 0.5
            }
            val open = midpoint - 0.1
            val close = midpoint + 0.1
            ClosedCandleHistory.Entry(
                i + 1L,
                OHLCRecognizer.Candle(i, open, midpoint + range / 2.0,
                    midpoint - range / 2.0, close, "бычья"),
                3
            )
        }
        val result = MarketContextAnalyzer.analyze(entries, TechnicalAnalysis.Signal.UP)
        assertTrue(result.volatility.contains("РЕЗКИЙ ВСПЛЕСК"))
        assertTrue(result.opposingFactors.any { it.contains("всплеск волатильности") })
    }


    @Test fun discontinuousHistoryDoesNotCreateStructureOrLevelEvidence() {
        val continuous = entries(
            listOf(10.0, 11.0, 15.0, 12.0, 13.0, 14.0, 16.0, 13.0, 14.0, 15.0, 17.0, 16.0),
            listOf(8.0, 7.0, 9.0, 6.0, 8.0, 9.0, 10.0, 7.0, 9.0, 10.0, 11.0, 10.0)
        ).mapIndexed { index, entry ->
            if (index == 8) entry.copy(boundaryId = entry.boundaryId + 1L) else entry
        }
        val result = MarketContextAnalyzer.analyze(continuous, TechnicalAnalysis.Signal.UP)
        assertTrue(result.supportingFactors.isEmpty())
        assertTrue(result.opposingFactors.single().contains("последовательность закрытий прервана"))
    }

}
