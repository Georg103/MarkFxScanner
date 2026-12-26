package com.markfx.scanner

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalExplanationTest {
    private fun bullishResult() = TechnicalAnalysis.Result(
        rsi14 = 60.0, ema9 = 1.1010, ema21 = 1.1000,
        macd = 0.0004, macdSignal = 0.0002, macdHistogram = 0.0002,
        signal = TechnicalAnalysis.Signal.UP, explanation = "test bullish alignment",
        emaVote = TechnicalAnalysis.Signal.UP, macdVote = TechnicalAnalysis.Signal.UP,
        rsiVote = TechnicalAnalysis.Signal.UP
    )

    @Test
    fun unvalidatedHistoryAlwaysBlocksActionableReport() {
        val report = SignalExplanation.from(bullishResult(), false)
        assertFalse(report.isActionable)
        assertTrue(report.headline.startsWith("НЕТ СИГНАЛА"))
    }

    @Test
    fun validatedBullishResultExplainsSupportingFactors() {
        val report = SignalExplanation.from(bullishResult(), true)
        assertTrue(report.isActionable)
        assertTrue(report.headline.startsWith("BUY:"))
        assertTrue(report.supportingFactors.any { it.contains("EMA 9") })
        assertTrue(report.supportingFactors.any { it.contains("MACD") })
        assertTrue(report.supportingFactors.any { it.contains("RSI") })
    }

    @Test
    fun noneSignalIsNotActionableEvenWithValidatedHistory() {
        val neutral = bullishResult().copy(signal = TechnicalAnalysis.Signal.NONE, explanation = "mixed factors")
        val report = SignalExplanation.from(neutral, true)
        assertFalse(report.isActionable)
        assertTrue(report.headline.startsWith("НЕТ СИГНАЛА"))
    }

    @Test
    fun transitionRegimeAndInsufficientOhlcDoNotSuppressValidIndicatorSignal() {
        val transition = MarketRegimeAnalyzer.Assessment(
            regime = MarketRegimeAnalyzer.Regime.TRANSITION, efficiency = 0.25,
            bullishRatio = 0.45, bearishRatio = 0.45, averageRangeRatio = 1.0,
            explanation = "Переходный режим"
        )
        val report = SignalExplanation.from(
            bullishResult(), hasValidatedCloseHistory = true,
            regime = transition, candleEntries = emptyList()
        )
        assertTrue(report.isActionable)
        assertTrue(report.headline.startsWith("BUY:"))
    }

    @Test
    fun confirmedRangeStillBlocksDirectionalSignal() {
        val range = MarketRegimeAnalyzer.Assessment(
            regime = MarketRegimeAnalyzer.Regime.RANGE, efficiency = 0.08,
            bullishRatio = 0.45, bearishRatio = 0.45, averageRangeRatio = 1.0,
            explanation = "Боковое движение"
        )
        val report = SignalExplanation.from(bullishResult(), true, regime = range)
        assertFalse(report.isActionable)
        assertTrue(report.headline.contains("фильтр рыночного режима"))
    }

    @Test
    fun bearishReportKeepsDirectionalIndicatorEvidence() {
        val bearish = bullishResult().copy(
            rsi14 = 40.0, ema9 = 1.0990, ema21 = 1.1000,
            macd = -0.0004, macdSignal = -0.0002,
            signal = TechnicalAnalysis.Signal.DOWN, explanation = "test bearish alignment",
            emaVote = TechnicalAnalysis.Signal.DOWN, macdVote = TechnicalAnalysis.Signal.DOWN,
            rsiVote = TechnicalAnalysis.Signal.DOWN
        )
        val report = SignalExplanation.from(bearish, true)
        assertTrue(report.isActionable)
        assertTrue(report.headline.startsWith("SELL:"))
        assertTrue(report.supportingFactors.any { it.contains("EMA 9") })
        assertTrue(report.supportingFactors.any { it.contains("MACD") })
        assertTrue(report.supportingFactors.any { it.contains("RSI") })
    }
 
    @Test
    fun rsiInsideBroadNeutralBandIsNotReportedAsConfirmation() {
        val borderline = bullishResult().copy(rsi14 = 51.0, rsiVote = TechnicalAnalysis.Signal.NONE)
        val report = SignalExplanation.from(borderline, true)
        assertTrue(report.isActionable)
        assertFalse(report.supportingFactors.any { it.contains("RSI") })
        assertTrue(report.opposingFactors.any { it.contains("RSI") })
    }

    @Test
    fun neutralIndicatorVotesAreNotMisreportedAsConfirmation() {
        val neutralVotes = bullishResult().copy(
            emaVote = TechnicalAnalysis.Signal.NONE,
            macdVote = TechnicalAnalysis.Signal.NONE
        )
        val report = SignalExplanation.from(neutralVotes, true)
        assertTrue(report.isActionable)
        assertFalse(report.supportingFactors.any { it.contains("EMA 9") })
        assertFalse(report.supportingFactors.any { it.contains("MACD") })
        assertTrue(report.opposingFactors.any { it.contains("EMA 9") && it.contains("нейтральны") })
        assertTrue(report.opposingFactors.any { it.contains("MACD") && it.contains("нейтрален") })
    }
    @Test
    fun oppositeIndicatorVotesAreDistinguishedFromNeutralVotes() {
        val opposite = bullishResult().copy(
            emaVote = TechnicalAnalysis.Signal.DOWN,
            macdVote = TechnicalAnalysis.Signal.DOWN,
            rsiVote = TechnicalAnalysis.Signal.DOWN
        )
        val report = SignalExplanation.from(opposite, true)
        assertTrue(report.opposingFactors.any { it.contains("EMA 9") && it.contains("противоречат") })
        assertTrue(report.opposingFactors.any { it.contains("MACD") && it.contains("противоречит") })
        assertTrue(report.opposingFactors.any { it.contains("RSI") && it.contains("противоречит") })
    }

}
