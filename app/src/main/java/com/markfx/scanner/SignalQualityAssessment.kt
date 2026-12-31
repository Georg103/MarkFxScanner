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
        // Count independent evidence domains, not the number of descriptive strings.
        // Several correlated clues inside one domain must not inflate the score.
        val domains = listOf("Тренд", "Импульс", "Свечи", "Структура", "Волатильность")
        val domainVotes = domains.associateWith { domain ->
            // Possible formations and unconfirmed breakouts are uncertainty warnings,
            // not evidence that the proposed direction is wrong.
            val supporting = report.supportingFactors.count { isDirectionalEvidence(it) && belongsToDomain(it, domain) }
            val opposing = report.opposingFactors.count { isDirectionalEvidence(it) && belongsToDomain(it, domain) }
            when {
                supporting > 0 && opposing > 0 -> 0.5
                supporting > 0 -> 1.0
                opposing > 0 -> 0.0
                else -> null
            }
        }
        val activeDomains = domainVotes.filterValues { it != null }
        // Missing evidence is neutral, not silently ignored: a single positive clue
        // must not produce a 100/100 score when the other independent blocks are unknown.
        val technicalAgreement = domainVotes.values.map { it ?: 0.5 }.average()
        val details = mutableListOf(
            "Независимые блоки: ${activeDomains.size}/5",
            "Блоки за: ${domainVotes.filterValues { it == 1.0 }.keys.joinToString().ifBlank { "нет" }}",
            "Блоки против: ${domainVotes.filterValues { it == 0.0 }.keys.joinToString().ifBlank { "нет" }}",
            "Конфликтующие блоки нейтральны"
        )
        details.addAll(domainVotes.filterValues { it == 1.0 }.keys.map { it + " за" })
        details.addAll(domainVotes.filterValues { it == 0.0 }.keys.map { it + " против" })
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
            details.add("Важно: ML оценивает направление следующего закрытия свечи, а не вероятность выигрыша сделки.")
        }
        val bounded = score.toInt().coerceIn(0, 100)
        val label = when {
            bounded >= 75 -> "ФАКТОРЫ ХОРОШО СОГЛАСОВАНЫ"
            bounded >= 55 -> "УМЕРЕННАЯ СОГЛАСОВАННОСТЬ"
            else -> "СЛАБАЯ СОГЛАСОВАННОСТЬ"
        }
        return Result(bounded, label, details)
    }
    private fun isDirectionalEvidence(factor: String): Boolean {
        val value = factor.lowercase(java.util.Locale.ROOT)
        return listOf("не подтвержд", "нейтральн", "предупреждение:", "ещё не подтверд", "не гарантировано")
            .none { value.contains(it) }
    }

    private fun belongsToDomain(factor: String, domain: String): Boolean {
        val value = factor.lowercase(java.util.Locale.ROOT)
        // A scenario is one structural assessment. Its explanatory words such as
        // "movement" or "reversal" must not double-count it as momentum or candle evidence.
        if (value.contains("сценарий:")) return domain == "Структура"
        return when (domain) {
            "Тренд" -> listOf("ema", "режим:", "тренд").any { value.contains(it) }
            "Импульс" -> listOf("macd", "rsi", "движение последних закрытий", "движение цены").any { value.contains(it) }
            "Свечи" -> !listOf("rsi", "macd", "ema").any { value.contains(it) } && listOf("ohlc", "свеч", "пин-бар", "поглощ", "разворот", "цветовое наблюдение").any { value.contains(it) }
            "Структура" -> listOf("структура рынка", "структура hh", "структура lh", "локальной поддерж", "локальному сопротив", "рядом с локальной", "смешанную структуру", "графическая модель", "рыночная геометрия", "сценарий:", "уровень:").any { value.contains(it) }
            "Волатильность" -> listOf("волатильност", "сжата", "расширяется").any { value.contains(it) }
            else -> false
        }
    }

}
