package com.markfx.scanner

/**
 * Heuristic agreement score for diagnostics only.
 * It is NOT a win probability and never changes the scanner's BUY/SELL state.
 */
object SignalQualityAssessment {
    data class Result(
        val score: Int?,
        val label: String,
        val details: List<String>
    )

    fun evaluate(
        report: SignalExplanation.Report,
        prediction: MarketAiModel.Prediction
    ): Result {
        val direction = when {
            report.headline.startsWith("BUY:") -> SignalPresentation.Direction.BUY
            report.headline.startsWith("SELL:") -> SignalPresentation.Direction.SELL
            else -> SignalPresentation.Direction.NONE
        }
        if (direction == SignalPresentation.Direction.NONE) {
            return Result(null, "НЕТ НАПРАВЛЕННОГО СИГНАЛА", listOf("Оценка качества не рассчитывается без BUY/SELL"))
        }
        val total = report.supportingFactors.size + report.opposingFactors.size
        val technicalAgreement = if (total == 0) 0.5 else
            report.supportingFactors.size.toDouble() / total
        val details = mutableListOf(
            "Технические факторы: ${report.supportingFactors.size} за • ${report.opposingFactors.size} против"
        )
        // A useful technical-only score is shown while the local model is still collecting
        // enough chronological examples. ML contributes only after its holdout validation.
        var score = technicalAgreement * 100.0
        if (!prediction.ready) {
            details.add("ML не включён в балл: модель ещё не прошла проверку на новых данных")
        } else {
            val aiUp = prediction.probabilityUp ?: 0.5
            val aiDirection = if (aiUp >= 0.5) SignalPresentation.Direction.BUY else SignalPresentation.Direction.SELL
            val aligned = aiDirection == direction
            val aiStrength = (kotlin.math.abs(aiUp - 0.5) * 2.0).coerceIn(0.0, 1.0)
            val aiAgreement = if (aligned) 0.5 + 0.5 * aiStrength else 0.5 - 0.5 * aiStrength
            score = technicalAgreement * 70.0 + aiAgreement * 30.0
            details.add(
                "ML: ${if (aligned) "согласен" else "расходится"} с сигналом • оценка направления ${"%.1f".format(java.util.Locale.US, maxOf(aiUp, 1.0 - aiUp) * 100)}%"
            )
        }
        val bounded = score.toInt().coerceIn(0, 100)
        val label = when {
            bounded >= 75 -> "ФАКТОРЫ ХОРОШО СОГЛАСОВАНЫ"
            bounded >= 55 -> "УМЕРЕННАЯ СОГЛАСОВАННОСТЬ"
            else -> "СЛАБАЯ СОГЛАСОВАННОСТЬ"
        }
        return Result(bounded, label, details)
    }
}
