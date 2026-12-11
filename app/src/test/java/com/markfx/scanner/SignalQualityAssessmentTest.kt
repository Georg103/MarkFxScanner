package com.markfx.scanner

import org.junit.Assert.*
import org.junit.Test

class SignalQualityAssessmentTest {
    @Test fun noScoreWhenModelHasNotPassedValidation() {
        val report = SignalExplanation.Report("BUY: test", listOf("EMA за", "MACD за"), listOf("RSI против"), true)
        val prediction = MarketAiModel.Prediction(false, null, null, null, "not ready", null, 0)
        val result = SignalQualityAssessment.evaluate(report, prediction)
        assertNull(result.score)
        assertTrue(result.label.contains("НЕДОСТАТОЧНО"))
    }

    @Test fun alignedModelAndTechnicalFactorsProduceHighAgreement() {
        val report = SignalExplanation.Report("BUY: test", listOf("EMA за", "MACD за", "RSI за"), listOf("один фактор против"), true)
        val prediction = MarketAiModel.Prediction(true, 0.9, 0.1, 0.9, "validated", 0.6, 25)
        val result = SignalQualityAssessment.evaluate(report, prediction)
        assertNotNull(result.score)
        assertTrue(result.score!! >= 75)
        assertTrue(result.details.any { it.contains("согласен") })
    }

    @Test fun opposingModelReducesAgreementScore() {
        val report = SignalExplanation.Report("BUY: test", listOf("EMA за", "MACD за"), listOf("RSI против"), true)
        val prediction = MarketAiModel.Prediction(true, 0.1, 0.9, 0.9, "validated", 0.6, 25)
        val result = SignalQualityAssessment.evaluate(report, prediction)
        assertNotNull(result.score)
        assertTrue(result.score!! < 75)
        assertTrue(result.details.any { it.contains("расходится") })
    }

    @Test fun noDirectionHasNoQualityScore() {
        val report = SignalExplanation.Report("НЕТ СИГНАЛА", emptyList(), emptyList(), false)
        val prediction = MarketAiModel.Prediction(true, 0.6, 0.4, 0.6, "validated", 0.6, 25)
        assertNull(SignalQualityAssessment.evaluate(report, prediction).score)
    }
}
