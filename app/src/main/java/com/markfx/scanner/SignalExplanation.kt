package com.markfx.scanner

/**
 * Формирует объяснение только по реально рассчитанным индикаторам.
 * Пока нет проверенной истории закрытий, приложение обязано объяснять отсутствие сигнала.
 */
object SignalExplanation {
    data class Report(
        val headline: String,
        val supportingFactors: List<String>,
        val opposingFactors: List<String>,
        val isActionable: Boolean
    )

    fun from(
        result: TechnicalAnalysis.Result?,
        hasValidatedCloseHistory: Boolean,
        regime: MarketRegimeAnalyzer.Assessment? = null,
        candleEntries: List<ClosedCandleHistory.Entry> = emptyList(),
        session: MarketSessionAnalyzer.Assessment? = null
    ): Report {
        if (!hasValidatedCloseHistory || result == null ||
            result.rsi14 == null || result.ema9 == null || result.ema21 == null ||
            result.macd == null || result.macdSignal == null
        ) {
            return Report(
                "НЕТ СИГНАЛА — недостаточно проверенных рыночных данных",
                listOf("OHLC ещё не подтверждены на последовательности закрытых свечей"),
                listOf("RSI, EMA и MACD нельзя безопасно рассчитывать по неподтверждённым пикселям"),
                false
            )
        }

        val proposedDirection = result.signal
        val regimeBlocks = when {
            regime?.regime == MarketRegimeAnalyzer.Regime.RANGE ->
                "Рынок в боковом движении — направленный сигнал заблокирован"
            proposedDirection == TechnicalAnalysis.Signal.UP && regime?.regime == MarketRegimeAnalyzer.Regime.TREND_DOWN ->
                "BUY противоречит подтверждённому нисходящему режиму"
            proposedDirection == TechnicalAnalysis.Signal.DOWN && regime?.regime == MarketRegimeAnalyzer.Regime.TREND_UP ->
                "SELL противоречит подтверждённому восходящему режиму"
            else -> null
        }
        if (regimeBlocks != null) {
            return Report(
                "НЕТ СИГНАЛА — фильтр рыночного режима",
                listOfNotNull(regime?.explanation),
                listOf(regimeBlocks),
                false
            )
        }

        val ohlc = OhlcSignalFilter.assess(candleEntries, proposedDirection)
        if (ohlc.blocked) {
            return Report(
                "НЕТ СИГНАЛА — фильтр свечной структуры",
                ohlc.supportingFactors,
                ohlc.opposingFactors,
                false
            )
        }

        val marketContext = MarketContextAnalyzer.analyze(candleEntries, proposedDirection)
        val scenario = MarketScenarioAnalyzer.analyze(candleEntries, proposedDirection)
        val structure = MarketStructureAnalyzer.analyze(candleEntries)
        val support = mutableListOf<String>()
        val oppose = mutableListOf<String>()
        session?.let { assessment ->
            support.add("Контекст сессии (нейтрально, не самостоятельный сигнал): ${assessment.summary}")
            val movement = SessionMovementAnalyzer.analyze(candleEntries, proposedDirection, assessment)
            support.addAll(movement.supportingFactors)
            oppose.addAll(movement.opposingFactors)
        }
        when (regime?.regime) {
            MarketRegimeAnalyzer.Regime.TREND_UP ->
                if (proposedDirection == TechnicalAnalysis.Signal.UP) support.add("Режим: подтверждён восходящий тренд")
                else oppose.add("Режим: восходящий тренд против SELL")
            MarketRegimeAnalyzer.Regime.TREND_DOWN ->
                if (proposedDirection == TechnicalAnalysis.Signal.DOWN) support.add("Режим: подтверждён нисходящий тренд")
                else oppose.add("Режим: нисходящий тренд против BUY")
            MarketRegimeAnalyzer.Regime.RANGE -> oppose.add("Режим: боковой рынок")
            MarketRegimeAnalyzer.Regime.TRANSITION -> oppose.add("Предупреждение: переходное состояние рынка, тренд ещё не подтверждён")
            MarketRegimeAnalyzer.Regime.INSUFFICIENT, null -> Unit
        }
        support.addAll(ohlc.supportingFactors)
        oppose.addAll(ohlc.opposingFactors)
        // Structure, volatility, patterns and nearby levels contribute soft evidence only.
        support.addAll(marketContext.supportingFactors)
        oppose.addAll(marketContext.opposingFactors)
        support.addAll(scenario.supportingFactors)
        oppose.addAll(scenario.opposingFactors)
        structure.forEach { finding ->
            when {
                finding.bias == MarketStructureAnalyzer.Bias.NEUTRAL -> oppose.add("Структура рынка (нейтральная): ${finding.name} — ${finding.explanation}")
                proposedDirection == TechnicalAnalysis.Signal.UP && finding.bias == MarketStructureAnalyzer.Bias.UP -> support.add("Структура рынка: ${finding.name} — ${finding.explanation}")
                proposedDirection == TechnicalAnalysis.Signal.DOWN && finding.bias == MarketStructureAnalyzer.Bias.DOWN -> support.add("Структура рынка: ${finding.name} — ${finding.explanation}")
                else -> oppose.add("Структура рынка против сигнала: ${finding.name} — ${finding.explanation}")
            }
        }
        CandlePatternAnalyzer.analyze(candleEntries).forEach { pattern ->
            when {
                pattern.bias == CandlePatternAnalyzer.Bias.NEUTRAL ->
                    oppose.add("Свечной паттерн (нейтральный): ${pattern.name} — ${pattern.explanation}")
                proposedDirection == TechnicalAnalysis.Signal.UP && pattern.bias == CandlePatternAnalyzer.Bias.UP ->
                    support.add("Свечной паттерн ${pattern.name}: ${pattern.explanation}")
                proposedDirection == TechnicalAnalysis.Signal.DOWN && pattern.bias == CandlePatternAnalyzer.Bias.DOWN ->
                    support.add("Свечной паттерн ${pattern.name}: ${pattern.explanation}")
                else -> oppose.add("Свечной паттерн ${pattern.name} против сигнала: ${pattern.explanation}")
            }
        }

        val levelReaction = LevelReactionAnalyzer.analyze(candleEntries, proposedDirection)
        support.addAll(levelReaction.supportingFactors)
        oppose.addAll(levelReaction.opposingFactors)

        val candlePressure = CandlePressureAnalyzer.analyze(candleEntries, proposedDirection)
        support.addAll(candlePressure.supportingFactors)
        oppose.addAll(candlePressure.opposingFactors)

        ChartPatternAnalyzer.analyze(candleEntries).forEach { pattern ->
            when {
                pattern.bias == ChartPatternAnalyzer.Bias.NEUTRAL ->
                    oppose.add("Графическая модель (не подтверждена): ${pattern.name} — ${pattern.explanation}")
                proposedDirection == TechnicalAnalysis.Signal.UP && pattern.bias == ChartPatternAnalyzer.Bias.UP ->
                    support.add("Графическая модель: ${pattern.name} — ${pattern.explanation}")
                proposedDirection == TechnicalAnalysis.Signal.DOWN && pattern.bias == ChartPatternAnalyzer.Bias.DOWN ->
                    support.add("Графическая модель: ${pattern.name} — ${pattern.explanation}")
                else -> oppose.add("Графическая модель против сигнала: ${pattern.name} — ${pattern.explanation}")
            }
        }
        MarketGeometryAnalyzer.analyze(candleEntries).forEach { finding ->
            when {
                finding.bias == MarketGeometryAnalyzer.Bias.NEUTRAL -> oppose.add("Рыночная геометрия (нейтральная): " + finding.name + " — " + finding.explanation)
                proposedDirection == TechnicalAnalysis.Signal.UP && finding.bias == MarketGeometryAnalyzer.Bias.UP -> support.add("Рыночная геометрия: " + finding.name + " — " + finding.explanation)
                proposedDirection == TechnicalAnalysis.Signal.DOWN && finding.bias == MarketGeometryAnalyzer.Bias.DOWN -> support.add("Рыночная геометрия: " + finding.name + " — " + finding.explanation)
                else -> oppose.add("Рыночная геометрия против сигнала: " + finding.name + " — " + finding.explanation)
            }
        }
        val rsi = result.rsi14

        if (proposedDirection != TechnicalAnalysis.Signal.NONE) {
            // Match the exact deadband-filtered votes used by TechnicalAnalysis.
            // Neutral EMA/MACD values are not directional confirmation.
            val emaAligned = result.emaVote == proposedDirection
            val macdAligned = result.macdVote == proposedDirection
            val emaOpposes = result.emaVote != TechnicalAnalysis.Signal.NONE && !emaAligned
            if (emaAligned) support.add("EMA 9 и EMA 21 подтверждают направление сигнала")
            else if (emaOpposes) oppose.add("EMA 9 и EMA 21 противоречат направлению сигнала")
            else oppose.add("EMA 9 и EMA 21 нейтральны: направленного подтверждения нет")
            val macdOpposes = result.macdVote != TechnicalAnalysis.Signal.NONE && !macdAligned
            if (macdAligned) support.add("MACD подтверждает направление импульса")
            else if (macdOpposes) oppose.add("MACD противоречит направлению импульса")
            else oppose.add("MACD нейтрален: направленного подтверждения нет")

            val rsiAligned = result.rsiVote == proposedDirection
            val rsiOpposes = result.rsiVote != TechnicalAnalysis.Signal.NONE && !rsiAligned
            val rsiExtreme = if (proposedDirection == TechnicalAnalysis.Signal.UP) rsi >= 70.0 else rsi <= 30.0
            val priceActionAligned = result.priceActionSignal == proposedDirection
            if (priceActionAligned) support.add("Движение последних закрытий подтверждает направление")
            else if (result.priceActionSignal != TechnicalAnalysis.Signal.NONE) oppose.add("Последнее движение цены противоречит направлению сигнала")
            when {
                rsiAligned -> support.add("RSI ${"%.1f".format(rsi)} находится в зоне, поддерживающей сигнал")
                rsiOpposes -> oppose.add("RSI ${"%.1f".format(rsi)} противоречит направлению сигнала")
                rsiExtreme -> oppose.add("RSI ${"%.1f".format(rsi)} в экстремальной зоне — возможен откат")
                else -> oppose.add("RSI ${"%.1f".format(rsi)} нейтрален: направленного подтверждения нет")
            }
        }

        return when (proposedDirection) {
            TechnicalAnalysis.Signal.UP -> Report("BUY: ${result.explanation}", support, oppose, true)
            TechnicalAnalysis.Signal.DOWN -> Report("SELL: ${result.explanation}", support, oppose, true)
            TechnicalAnalysis.Signal.NONE -> Report(
                "НЕТ СИГНАЛА — факторы не согласованы",
                support,
                oppose,
                false
            )
        }
    }
}
