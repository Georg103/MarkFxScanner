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
        candleEntries: List<ClosedCandleHistory.Entry> = emptyList()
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
        val support = mutableListOf<String>()
        val oppose = mutableListOf<String>()
        regime?.let { support.add("Режим: ${it.explanation}") }
        support.addAll(ohlc.supportingFactors)
        oppose.addAll(ohlc.opposingFactors)
        // Structure, volatility, patterns and nearby levels contribute soft evidence only.
        support.addAll(marketContext.supportingFactors)
        oppose.addAll(marketContext.opposingFactors)
        val bullish = result.ema9 > result.ema21
        val macdBullish = result.macd > result.macdSignal
        val rsi = result.rsi14
        when {
            bullish -> support.add("EMA 9 выше EMA 21 — краткосрочный тренд направлен вверх")
            else -> oppose.add("EMA 9 не выше EMA 21 — восходящий тренд не подтверждён")
        }
        when {
            macdBullish -> support.add("MACD выше сигнальной линии — импульс направлен вверх")
            else -> oppose.add("MACD не выше сигнальной линии — восходящий импульс не подтверждён")
        }
        when (rsi) {
            in 50.0..70.0 -> support.add("RSI ${"%.1f".format(rsi)} — положительная зона без явной перекупленности")
            in 0.0..30.0 -> oppose.add("RSI ${"%.1f".format(rsi)} — зона перепроданности; возможен отскок")
            in 70.0..100.0 -> oppose.add("RSI ${"%.1f".format(rsi)} — высокая зона, риск перегрева")
            else -> oppose.add("RSI ${"%.1f".format(rsi)} не подтверждает сильное восходящее движение")
        }
        val downSupport = mutableListOf<String>()
        val downOppose = mutableListOf<String>()
        if (!bullish) downSupport.add("EMA 9 ниже EMA 21 — краткосрочный тренд направлен вниз")
        else downOppose.add("EMA 9 выше EMA 21 — это противоречит SELL")
        if (!macdBullish) downSupport.add("MACD ниже сигнальной линии — импульс направлен вниз")
        else downOppose.add("MACD выше сигнальной линии — это противоречит SELL")
        if (rsi in 30.0..50.0) downSupport.add("RSI ${"%.1f".format(rsi)} — отрицательная зона")
        else downOppose.add("RSI ${"%.1f".format(rsi)} не подтверждает нисходящую зону 30–50")

        return when (result.signal) {
            TechnicalAnalysis.Signal.UP -> Report("BUY: ${result.explanation}", support, oppose, true)
            TechnicalAnalysis.Signal.DOWN -> Report("SELL: ${result.explanation}", downSupport, downOppose, true)
            TechnicalAnalysis.Signal.NONE -> Report(
                "НЕТ СИГНАЛА — факторы не согласованы",
                support + downSupport,
                oppose + downOppose,
                false
            )
        }
    }
}
