package com.markfx.scanner

/**
 * Расчёт индикаторов по последовательности цен закрытия свечей.
 *
 * Важно: этот класс не распознаёт свечи на изображении экрана.
 * Для реального сигнала ему ещё нужно передать корректные цены закрытия,
 * полученные модулем распознавания графика.
 */
object TechnicalAnalysis {
    enum class Signal { UP, DOWN, NONE }

    data class Result(
        val rsi14: Double?,
        val ema9: Double?,
        val ema21: Double?,
        val macd: Double?,
        val macdSignal: Double?,
        val macdHistogram: Double?,
        val signal: Signal,
        val explanation: String,
        val priceActionSignal: Signal = Signal.NONE,
        val emaVote: Signal = Signal.NONE,
        val macdVote: Signal = Signal.NONE,
        val rsiVote: Signal = Signal.NONE
    )

    fun analyze(closes: List<Double>): Result {
        if (closes.size < 35 || closes.any { !it.isFinite() || it <= 0.0 }) {
            return Result(null, null, null, null, null, null, Signal.NONE,
                "Недостаточно данных свечей: нужно не менее 35 корректных закрытий")
        }

        val ema9Series = emaSeries(closes, 9)
        val ema21Series = emaSeries(closes, 21)
        val ema12Series = emaSeries(closes, 12)
        val ema26Series = emaSeries(closes, 26)
        val macdLine = closes.indices.map { i -> ema12Series[i] - ema26Series[i] }
        val macdSignalSeries = emaSeries(macdLine, 9)
        val last = closes.lastIndex

        val rsi = rsiWilder(closes, 14)
        val ema9 = ema9Series[last]
        val ema21 = ema21Series[last]
        val macd = macdLine[last]
        val macdSignal = macdSignalSeries[last]
        val histogram = macd - macdSignal

        val recentChanges = closes.takeLast(15).zipWithNext { a, b -> kotlin.math.abs(b - a) }
        // Use the typical move rather than the mean: one OCR spike or genuine
        // shock candle must not inflate both deadbands and silence every vote.
        val sortedMoves = recentChanges.filter { it.isFinite() }.sorted()
        val middleMove = sortedMoves.size / 2
        val typicalMove = when {
            sortedMoves.isEmpty() -> 0.0
            sortedMoves.size % 2 == 0 ->
                (sortedMoves[middleMove - 1] + sortedMoves[middleMove]) / 2.0
            else -> sortedMoves[middleMove]
        }
        val priceFloor = kotlin.math.abs(closes.last()) * 1e-10
        // EMA/MACD can differ by tiny amounts in a flat or noisy market.
        // Such near-zero differences are neutral, not directional votes.
        val emaDeadband = maxOf(typicalMove * 0.25, priceFloor)
        val macdDeadband = maxOf(typicalMove * 0.08, priceFloor * 0.1)
        val emaGap = ema9 - ema21
        val emaUp = emaGap > emaDeadband
        val emaDown = emaGap < -emaDeadband
        val macdUp = histogram > macdDeadband
        val macdDown = histogram < -macdDeadband

        val priceRange = (closes.maxOrNull() ?: closes.last()) -
            (closes.minOrNull() ?: closes.last())
        val flatTolerance = maxOf(kotlin.math.abs(closes.last()) * 1e-10, 1e-12)
        val isFlatMarket = priceRange <= flatTolerance
        val priceActionSignal = assessPriceAction(closes)

        val rsiVote = when {
            isFlatMarket -> Signal.NONE
            rsi != null && rsi > 52.0 && rsi <= 70.0 -> Signal.UP
            rsi != null && rsi >= 30.0 && rsi < 48.0 -> Signal.DOWN
            else -> Signal.NONE
        }

        val bullishVotes = if (isFlatMarket) 0 else listOf(
            emaUp,
            macdUp,
            rsiVote == Signal.UP,
            priceActionSignal == Signal.UP
        ).count { it }
        val bearishVotes = if (isFlatMarket) 0 else listOf(
            emaDown,
            macdDown,
            rsiVote == Signal.DOWN,
            priceActionSignal == Signal.DOWN
        ).count { it }

        val signal = when {
            bullishVotes >= 2 && bullishVotes > bearishVotes -> Signal.UP
            bearishVotes >= 2 && bearishVotes > bullishVotes -> Signal.DOWN
            else -> Signal.NONE
        }
        val explanation = when (signal) {
            Signal.UP -> "${if (bullishVotes >= 3) "УСИЛЕННЫЙ" else "ОБЫЧНЫЙ"} BUY: совпали $bullishVotes из 4 факторов (EMA, MACD, RSI, движение цены)"
            Signal.DOWN -> "${if (bearishVotes >= 3) "УСИЛЕННЫЙ" else "ОБЫЧНЫЙ"} SELL: совпали $bearishVotes из 4 факторов (EMA, MACD, RSI, движение цены)"
            Signal.NONE -> if (isFlatMarket) "Боковой рынок: заметного движения цены нет, сигнал пропущен" else
                "Недостаточно согласованных факторов: BUY $bullishVotes/4, SELL $bearishVotes/4; нужно минимум 2"
        }
        return Result(rsi, ema9, ema21, macd, macdSignal, histogram, signal, explanation, priceActionSignal,
            when { emaUp -> Signal.UP; emaDown -> Signal.DOWN; else -> Signal.NONE },
            when { macdUp -> Signal.UP; macdDown -> Signal.DOWN; else -> Signal.NONE }, rsiVote)
    }

    /** Оценивает пять последних изменений; одиночный скачок не считается устойчивой структурой. */
    private fun assessPriceAction(closes: List<Double>): Signal {
        if (closes.size < 6) return Signal.NONE
        val changes = closes.takeLast(6).zipWithNext { a, b -> b - a }
        val path = changes.sumOf { kotlin.math.abs(it) }.coerceAtLeast(1e-12)
        val net = changes.sum()
        val efficiency = kotlin.math.abs(net) / path
        val upSteps = changes.count { it > 0.0 }
        val downSteps = changes.count { it < 0.0 }
        return when {
            net > 0.0 && upSteps >= 3 && efficiency >= 0.35 -> Signal.UP
            net < 0.0 && downSteps >= 3 && efficiency >= 0.35 -> Signal.DOWN
            else -> Signal.NONE
        }
    }

    private fun emaSeries(values: List<Double>, period: Int): List<Double> {
        if (values.isEmpty()) return emptyList()
        val alpha = 2.0 / (period + 1.0)
        val result = ArrayList<Double>(values.size)
        var current = values.first()
        result.add(current)
        for (i in 1 until values.size) {
            current = values[i] * alpha + current * (1.0 - alpha)
            result.add(current)
        }
        return result
    }

    private fun rsiWilder(values: List<Double>, period: Int): Double? {
        if (values.size <= period) return null
        var gain = 0.0
        var loss = 0.0
        for (i in 1..period) {
            val change = values[i] - values[i - 1]
            if (change > 0) gain += change else loss -= change
        }
        var averageGain = gain / period
        var averageLoss = loss / period
        for (i in period + 1 until values.size) {
            val change = values[i] - values[i - 1]
            val currentGain = if (change > 0) change else 0.0
            val currentLoss = if (change < 0) -change else 0.0
            averageGain = (averageGain * (period - 1) + currentGain) / period
            averageLoss = (averageLoss * (period - 1) + currentLoss) / period
        }
        if (averageLoss == 0.0) return if (averageGain == 0.0) 50.0 else 100.0
        val relativeStrength = averageGain / averageLoss
        return 100.0 - (100.0 / (1.0 + relativeStrength))
    }
}
