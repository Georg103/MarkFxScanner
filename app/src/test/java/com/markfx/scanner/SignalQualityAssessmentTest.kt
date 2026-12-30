package com.markfx.scanner

import org.junit.Assert.*
import org.junit.Test

class SignalQualityAssessmentTest {
    @Test fun technicalScoreRemainsAvailableBeforeModelValidation() {
        val report = SignalExplanation.Report("BUY: test", listOf("EMA за", "MACD за"), listOf("RSI против"), true)
        val prediction = MarketAiModel.Prediction(false, null, null, null, "not ready", null, 0)
        val result = SignalQualityAssessment.evaluate(report, prediction)
        assertNotNull(result.score)
        assertTrue(result.score!! > 0)
        assertTrue(result.label.contains("СОГЛАСОВАННОСТЬ"))
        assertTrue(result.details.any { it.contains("ML не включён") })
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

    @Test fun repeatedCluesFromOneDomainDoNotInflateTheScore() {
        val report = SignalExplanation.Report(
            "BUY: test",
            listOf("EMA confirms trend", "EMA slope confirms trend", "EMA gap is positive"),
            listOf("MACD opposes direction"),
            true
        )
        val prediction = MarketAiModel.Prediction(false, null, null, null, "not ready", null, 0)
        val result = SignalQualityAssessment.evaluate(report, prediction)
        assertEquals(50, result.score)
        assertTrue(result.details.any { it.contains("Независимые блоки") })
    }

    @Test fun conflictingEvidenceInsideOneDomainIsNeutral() {
        val report = SignalExplanation.Report(
            "BUY: test",
            listOf("MACD supports momentum"),
            listOf("RSI opposes momentum"),
            true
        )
        val prediction = MarketAiModel.Prediction(false, null, null, null, "not ready", null, 0)
        val result = SignalQualityAssessment.evaluate(report, prediction)
        assertEquals(50, result.score)
    }

    @Test fun independentDomainsIncreaseAgreementMoreThanRepeatedTrendClues() {
        val oneDomain = SignalExplanation.Report(
            "BUY: test",
            listOf("EMA supports trend", "EMA confirms trend"),
            listOf("MACD opposes momentum"),
            true
        )
        val threeDomains = SignalExplanation.Report(
            "BUY: test",
            listOf("EMA supports trend", "OHLC supports candle"),
            listOf("MACD opposes momentum"),
            true
        )
        val prediction = MarketAiModel.Prediction(false, null, null, null, "not ready", null, 0)
        val one = SignalQualityAssessment.evaluate(oneDomain, prediction)
        val three = SignalQualityAssessment.evaluate(threeDomains, prediction)
        assertEquals(50, one.score)
        assertTrue(three.score!! > one.score!!)
        assertTrue(three.details.any { it.contains("Независимые блоки: 3/5") })
    }

    @Test fun mixedSwingStructureCountsAsOpposingEvidence() {
        val report = SignalExplanation.Report(
            "BUY: test",
            emptyList(),
            listOf("Максимумы и минимумы формируют смешанную структуру"),
            true
        )
        val prediction = MarketAiModel.Prediction(false, null, null, null, "not ready", null, 0)
        val result = SignalQualityAssessment.evaluate(report, prediction)
        assertEquals(40, result.score)
        assertTrue(result.details.any { it.contains("Структура против") })
    }

    @Test fun unconfirmedChartPatternIsNeutralRatherThanOpposing() {
        val report = SignalExplanation.Report(
            "BUY: test",
            emptyList(),
            listOf("Графическая модель (не подтверждена): Возможный треугольник — пробой ещё не подтверждён"),
            true
        )
        val prediction = MarketAiModel.Prediction(false, null, null, null, "not ready", null, 0)
        val result = SignalQualityAssessment.evaluate(report, prediction)
        assertEquals(50, result.score)
        assertTrue(result.details.any { it.contains("Независимые блоки: 0/5") })
    }

    @Test fun actualMarketStructureIsCountedAsItsOwnEvidenceDomain() {
        val report = SignalExplanation.Report(
            "BUY: test",
            listOf("Структура рынка: Восходящая структура HH/HL — максимумы и минимумы повышаются"),
            emptyList(),
            true
        )
        val prediction = MarketAiModel.Prediction(false, null, null, null, "not ready", null, 0)
        val result = SignalQualityAssessment.evaluate(report, prediction)
        assertEquals(60, result.score)
        assertTrue(result.details.any { it.contains("Структура за") })
    }

    @Test fun neutralCandlePatternDoesNotCountAsOpposingEvidence() {
        val report = SignalExplanation.Report(
            "BUY: test", emptyList(),
            listOf("Свечной паттерн (нейтральный): Доджи — нерешительность рынка"), true
        )
        val prediction = MarketAiModel.Prediction(false, null, null, null, "not ready", null, 0)
        val result = SignalQualityAssessment.evaluate(report, prediction)
        assertEquals(50, result.score)
        assertTrue(result.details.any { it.contains("Независимые блоки: 0/5") })
    }

    @Test fun neutralMarketStructureDoesNotCountAsOpposingEvidence() {
        val report = SignalExplanation.Report(
            "BUY: test", emptyList(),
            listOf("Структура рынка (нейтральная): Возможная двойная вершина — пробой не подтверждён"), true
        )
        val prediction = MarketAiModel.Prediction(false, null, null, null, "not ready", null, 0)
        val result = SignalQualityAssessment.evaluate(report, prediction)
        assertEquals(50, result.score)
        assertTrue(result.details.any { it.contains("Независимые блоки: 0/5") })
    }

    @Test fun possiblePullbackInAnExtremeRsiZoneRemainsDirectionalCaution() {
        val report = SignalExplanation.Report(
            "BUY: test", emptyList(),
            listOf("RSI 75.0 в экстремальной зоне — возможен откат"), true
        )
        val prediction = MarketAiModel.Prediction(false, null, null, null, "not ready", null, 0)
        val result = SignalQualityAssessment.evaluate(report, prediction)
        assertEquals(40, result.score)
        assertTrue(result.details.any { it.contains("Импульс против") })
    }

    @Test fun directionalMarketGeometryCountsAsStructureEvidence() {
        val report = SignalExplanation.Report(
            "BUY: test",
            listOf("Рыночная геометрия: Флаг: пробой по импульсу — пробой консолидации закрытием подтверждён"),
            emptyList(),
            true
        )
        val prediction = MarketAiModel.Prediction(false, null, null, null, "not ready", null, 0)
        val result = SignalQualityAssessment.evaluate(report, prediction)
        assertEquals(60, result.score)
        assertTrue(result.details.any { it.contains("Структура за") })
    }

    @Test fun neutralMarketGeometryDoesNotCountAsOpposingEvidence() {
        val report = SignalExplanation.Report(
            "BUY: test",
            emptyList(),
            listOf("Рыночная геометрия (нейтральная): Возможный флаг — пробой не подтверждён"),
            true
        )
        val prediction = MarketAiModel.Prediction(false, null, null, null, "not ready", null, 0)
        val result = SignalQualityAssessment.evaluate(report, prediction)
        assertEquals(50, result.score)
        assertTrue(result.details.any { it.contains("Независимые блоки: 0/5") })
    }


    @Test fun continuationScenarioCountsAsStructuralSupport() {
        val report = SignalExplanation.Report(
            "BUY: test",
            listOf("Сценарий: последние свечи сохраняют направление и закрытие поддерживает движение"),
            emptyList(),
            true
        )
        val prediction = MarketAiModel.Prediction(false, null, null, null, "not ready", null, 0)
        val result = SignalQualityAssessment.evaluate(report, prediction)
        assertEquals(60, result.score)
        assertTrue(result.details.any { it.contains("Структура за") })
    }

    @Test fun ambiguousScenarioIsNeutralNotOpposingEvidence() {
        val report = SignalExplanation.Report(
            "BUY: test",
            emptyList(),
            listOf("Предупреждение: сценарий неоднозначен — последние свечи не подтверждают ни продолжение, ни разворот"),
            true
        )
        val prediction = MarketAiModel.Prediction(false, null, null, null, "not ready", null, 0)
        val result = SignalQualityAssessment.evaluate(report, prediction)
        assertEquals(50, result.score)
        assertTrue(result.details.any { it.contains("Независимые блоки: 0/5") })
    }

    @Test fun reversalRiskScenarioCountsAgainstProposedDirection() {
        val report = SignalExplanation.Report(
            "BUY: test",
            emptyList(),
            listOf("Сценарий: закрытие пробило локальную структуру против сигнала — повышен риск разворота"),
            true
        )
        val prediction = MarketAiModel.Prediction(false, null, null, null, "not ready", null, 0)
        val result = SignalQualityAssessment.evaluate(report, prediction)
        assertEquals(40, result.score)
        assertTrue(result.details.any { it.contains("Структура против") })
    }

    @Test fun alignedVisualColorAddsSupportInsideExistingCandleDomain() {
        val base = SignalExplanation.Report("BUY: test", listOf("EMA за", "MACD за"), emptyList(), true)
        val withColor = base.copy(
            supportingFactors = base.supportingFactors + "Цветовое наблюдение: сильное согласованность последних 5 визуальных объектов за рост"
        )
        val prediction = MarketAiModel.Prediction(false, null, null, null, "not ready", null, 0)
        val baseScore = SignalQualityAssessment.evaluate(base, prediction).score
        val colorScore = SignalQualityAssessment.evaluate(withColor, prediction).score
        assertEquals(70, baseScore)
        assertEquals(80, colorScore)
        assertTrue(SignalQualityAssessment.evaluate(withColor, prediction).details.any { it.contains("Свечи за") })
    }

    @Test fun opposingVisualColorReducesAgreementInsideExistingCandleDomain() {
        val base = SignalExplanation.Report("BUY: test", listOf("EMA за", "MACD за"), emptyList(), true)
        val withColor = base.copy(
            opposingFactors = listOf("Цветовое наблюдение противоречит сигналу: сильный уклон вниз")
        )
        val prediction = MarketAiModel.Prediction(false, null, null, null, "not ready", null, 0)
        val baseScore = SignalQualityAssessment.evaluate(base, prediction).score
        val colorScore = SignalQualityAssessment.evaluate(withColor, prediction).score
        assertEquals(70, baseScore)
        assertEquals(60, colorScore)
        assertTrue(SignalQualityAssessment.evaluate(withColor, prediction).details.any { it.contains("Свечи против") })
    }

    @Test fun noDirectionHasNoQualityScore() {
        val report = SignalExplanation.Report("НЕТ СИГНАЛА", emptyList(), emptyList(), false)
        val prediction = MarketAiModel.Prediction(true, 0.6, 0.4, 0.6, "validated", 0.6, 25)
        assertNull(SignalQualityAssessment.evaluate(report, prediction).score)
    }

    @Test fun neutralLevelRetestWarningDoesNotReduceDirectionalAgreement() {
        val report = SignalExplanation.Report(
            "BUY: test", emptyList(),
            listOf("Уровень: предупреждение: область проверялась неоднократно; возможны пробой или резкая реакция"),
            true
        )
        val prediction = MarketAiModel.Prediction(false, null, null, null, "not ready", null, 0)
        val result = SignalQualityAssessment.evaluate(report, prediction)
        assertEquals(50, result.score)
        assertTrue(result.details.any { it.contains("Независимые блоки: 0/5") })
    }

    @Test fun volatilityRiskWarningsDoNotCountAsDirectionalOpposition() {
        val report = SignalExplanation.Report(
            "BUY: test", emptyList(),
            listOf("Предупреждение: резкий всплеск волатильности — повышен риск резких колебаний"),
            true
        )
        val prediction = MarketAiModel.Prediction(false, null, null, null, "not ready", null, 0)
        val result = SignalQualityAssessment.evaluate(report, prediction)
        assertEquals(50, result.score)
        assertTrue(result.details.any { it.contains("Независимые блоки: 0/5") })
    }


    @Test fun volatilityContractionWarningDoesNotCountAsDirectionalOpposition() {
        val report = SignalExplanation.Report(
            "SELL: test", emptyList(),
            listOf("Предупреждение: волатильность сжата — движение может быть недостаточным"),
            true
        )
        val prediction = MarketAiModel.Prediction(false, null, null, null, "not ready", null, 0)
        val result = SignalQualityAssessment.evaluate(report, prediction)
        assertEquals(50, result.score)
        assertTrue(result.details.any { it.contains("Независимые блоки: 0/5") })
    }


    @Test fun continuationScenarioCautionDoesNotCancelItsOwnSupport() {
        val report = SignalExplanation.Report(
            "BUY: test",
            listOf("Сценарий: последние свечи сохраняют направление и закрытие поддерживает движение"),
            listOf("Предупреждение: продолжение не гарантировано; сценарий оценивается только по закрытым свечам"),
            true
        )
        val prediction = MarketAiModel.Prediction(false, null, null, null, "not ready", null, 0)
        val result = SignalQualityAssessment.evaluate(report, prediction)
        assertEquals(60, result.score)
        assertTrue(result.details.any { it.contains("Структура за") })
    }

    @Test fun transitionRegimeWarningDoesNotCountAsTrendOpposition() {
        val report = SignalExplanation.Report(
            "SELL: test", emptyList(),
            listOf("Предупреждение: переходное состояние рынка, тренд ещё не подтверждён"),
            true
        )
        val prediction = MarketAiModel.Prediction(false, null, null, null, "not ready", null, 0)
        val result = SignalQualityAssessment.evaluate(report, prediction)
        assertEquals(50, result.score)
        assertTrue(result.details.any { it.contains("Независимые блоки: 0/5") })
    }

}
