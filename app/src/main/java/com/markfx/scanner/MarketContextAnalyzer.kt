package com.markfx.scanner

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Дополнительный контекст по подтверждённым закрытым OHLC. Выводы мягкие и не блокируют сигнал. */
object MarketContextAnalyzer {
    data class Assessment(
        val structure: String,
        val volatility: String,
        val pattern: String,
        val supportingFactors: List<String>,
        val opposingFactors: List<String>
    )
    private data class Pivot(val value: Double)
    private enum class Structure { BULLISH, BEARISH, MIXED, UNKNOWN }

    fun analyze(entries: List<ClosedCandleHistory.Entry>, direction: TechnicalAnalysis.Signal): Assessment {
        val recentEntries = entries.takeLast(30)
        val candles = recentEntries.map { it.candle }
        if (candles.size < 10 || direction == TechnicalAnalysis.Signal.NONE) {
            return Assessment("Недостаточно данных (нужно 10 закрытий)", "Не оценена",
                "Не оценены", emptyList(), emptyList())
        }
        if (recentEntries.zipWithNext().any { (a, b) -> b.boundaryId != a.boundaryId + 1L } ||
            candles.any {
                !it.open.isFinite() || !it.high.isFinite() || !it.low.isFinite() || !it.close.isFinite() ||
                    it.high <= it.low || it.open !in it.low..it.high || it.close !in it.low..it.high
            }
        ) {
            return Assessment("История OHLC прервана или некорректна", "Не оценена",
                "Не оценены", emptyList(),
                listOf("Предупреждение: рыночная структура не оценена — последовательность закрытий прервана"))
        }
        val support = mutableListOf<String>()
        val oppose = mutableListOf<String>()
        val highs = pivots(candles, true)
        val lows = pivots(candles, false)
        val structure = classify(highs, lows)
        when (structure) {
            Structure.BULLISH -> if (direction == TechnicalAnalysis.Signal.UP)
                support.add("Структура HH/HL: максимумы и минимумы повышаются")
            else oppose.add("Структура HH/HL направлена вверх против SELL")
            Structure.BEARISH -> if (direction == TechnicalAnalysis.Signal.DOWN)
                support.add("Структура LH/LL: максимумы и минимумы понижаются")
            else oppose.add("Структура LH/LL направлена вниз против BUY")
            Structure.MIXED -> oppose.add("Максимумы и минимумы формируют смешанную структуру")
            Structure.UNKNOWN -> Unit
        }
        val ranges = candles.map { it.high - it.low }.filter { it.isFinite() && it > 0.0 }
        val atr = ranges.takeLast(14).average().takeIf { it.isFinite() && it > 0.0 }
        val volatility = volatility(candles, direction, support, oppose)
        val pattern = patterns(candles, direction, support, oppose)
        if (atr != null) {
            val close = candles.last().close
            val resistance = highs.asSequence().map { it.value }.filter { it > close }
                .minByOrNull { it - close }
            val supportLevel = lows.asSequence().map { it.value }.filter { it < close }
                .maxOrNull()
            if (direction == TechnicalAnalysis.Signal.UP && resistance != null &&
                (resistance - close) / atr <= 0.25)
                oppose.add("Цена близко к локальному сопротивлению")
            if (direction == TechnicalAnalysis.Signal.DOWN && supportLevel != null &&
                (close - supportLevel) / atr <= 0.25)
                oppose.add("Цена близко к локальной поддержке")
            if (direction == TechnicalAnalysis.Signal.UP && supportLevel != null &&
                (close - supportLevel) / atr <= 0.25)
                support.add("Цена рядом с локальной поддержкой")
            if (direction == TechnicalAnalysis.Signal.DOWN && resistance != null &&
                (resistance - close) / atr <= 0.25)
                support.add("Цена рядом с локальным сопротивлением")
        }
        val label = when (structure) {
            Structure.BULLISH -> "ВОСХОДЯЩАЯ (HH/HL)"
            Structure.BEARISH -> "НИСХОДЯЩАЯ (LH/LL)"
            Structure.MIXED -> "СМЕШАННАЯ"
            Structure.UNKNOWN -> "НЕДОСТАТОЧНО ПОВОРОТНЫХ ТОЧЕК"
        }
        return Assessment(label, volatility, pattern, support, oppose)
    }

    private fun pivots(c: List<OHLCRecognizer.Candle>, highs: Boolean): List<Pivot> {
        val out = mutableListOf<Pivot>()
        for (i in 1 until c.lastIndex) {
            val v = if (highs) c[i].high else c[i].low
            val a = if (highs) c[i - 1].high else c[i - 1].low
            val b = if (highs) c[i + 1].high else c[i + 1].low
            if (if (highs) v > a && v >= b else v < a && v <= b) out.add(Pivot(v))
        }
        return out
    }

    private fun classify(highs: List<Pivot>, lows: List<Pivot>): Structure {
        if (highs.size < 2 || lows.size < 2) return Structure.UNKNOWN
        val hh = highs.last().value > highs[highs.lastIndex - 1].value
        val lh = highs.last().value < highs[highs.lastIndex - 1].value
        val hl = lows.last().value > lows[lows.lastIndex - 1].value
        val ll = lows.last().value < lows[lows.lastIndex - 1].value
        return when {
            hh && hl -> Structure.BULLISH
            lh && ll -> Structure.BEARISH
            else -> Structure.MIXED
        }
    }

    private fun volatility(c: List<OHLCRecognizer.Candle>, direction: TechnicalAnalysis.Signal,
        support: MutableList<String>, oppose: MutableList<String>): String {
        val ranges = c.map { it.high - it.low }
        val recent = ranges.takeLast(3).average()
        // A single oversized candle in the reference window must not inflate
        // the baseline and conceal a fresh volatility expansion.
        val baselineRanges = ranges.dropLast(3).takeLast(10).filter { it.isFinite() && it > 0.0 }.sorted()
        if (baselineRanges.isEmpty()) return "Не оценена"
        val middle = baselineRanges.size / 2
        val baseline = if (baselineRanges.size % 2 == 0) {
            (baselineRanges[middle - 1] + baselineRanges[middle]) / 2.0
        } else baselineRanges[middle]
        if (!recent.isFinite() || !baseline.isFinite() || baseline <= 0.0) return "Не оценена"
        val ratio = recent / baseline
        val net = c.takeLast(3).sumOf { it.close - it.open }
        val move = when { net > 0.0 -> TechnicalAnalysis.Signal.UP
            net < 0.0 -> TechnicalAnalysis.Signal.DOWN else -> TechnicalAnalysis.Signal.NONE }
        if (ratio >= 2.0) {
            // A volatility shock is a risk warning even when the last candles
            // point in the proposed direction. It remains soft evidence: do not
            // suppress the signal solely because the market became unusually fast.
            oppose.add("Предупреждение: резкий всплеск волатильности — повышен риск резких колебаний и проскальзывания")
            return "РЕЗКИЙ ВСПЛЕСК ${"%.2f".format(java.util.Locale.US, ratio)}x"
        }
        if (ratio >= 1.35) {
            if (move == direction) support.add("Волатильность расширяется в направлении сигнала")
            else oppose.add("Волатильность выросла без подтверждения направления")
            return "РАСШИРЕНИЕ ${"%.2f".format(java.util.Locale.US, ratio)}x"
        }
        if (ratio <= 0.60) {
            oppose.add("Предупреждение: волатильность сжата — движение может быть недостаточным")
            return "СЖАТИЕ ${"%.2f".format(java.util.Locale.US, ratio)}x"
        }
        return "НОРМАЛЬНАЯ ${"%.2f".format(java.util.Locale.US, ratio)}x"
    }

    private fun patterns(c: List<OHLCRecognizer.Candle>, direction: TechnicalAnalysis.Signal,
        support: MutableList<String>, oppose: MutableList<String>): String {
        val last = c.last()
        val prev = c[c.lastIndex - 1]
        val body = abs(last.close - last.open)
        val range = last.high - last.low
        val bullPin = range > 0.0 && min(last.open, last.close) - last.low >= max(body * 2.0, range * 0.55)
        val bearPin = range > 0.0 && last.high - max(last.open, last.close) >= max(body * 2.0, range * 0.55)
        val bullEngulf = prev.close < prev.open && last.close > last.open &&
            last.open <= prev.close && last.close >= prev.open
        val bearEngulf = prev.close > prev.open && last.close < last.open &&
            last.open >= prev.close && last.close <= prev.open
        val prior = c.dropLast(2).takeLast(8)
        val priorHigh = prior.maxOfOrNull { it.high }
        val priorLow = prior.minOfOrNull { it.low }
        val falseUp = priorHigh != null && prev.high > priorHigh && last.close <= priorHigh
        val falseDown = priorLow != null && prev.low < priorLow && last.close >= priorLow
        val bull = bullPin || bullEngulf || falseDown
        val bear = bearPin || bearEngulf || falseUp
        if (bull) {
            val name = when { falseDown -> "ложный пробой вниз"; bullEngulf -> "бычье поглощение"; else -> "нижний пин-бар" }
            if (direction == TechnicalAnalysis.Signal.UP) support.add("Свечная модель: $name")
            else oppose.add("Свечная модель $name против SELL")
        }
        if (bear) {
            val name = when { falseUp -> "ложный пробой вверх"; bearEngulf -> "медвежье поглощение"; else -> "верхний пин-бар" }
            if (direction == TechnicalAnalysis.Signal.DOWN) support.add("Свечная модель: $name")
            else oppose.add("Свечная модель $name против BUY")
        }
        return when { bull && bear -> "СМЕШАННЫЕ МОДЕЛИ"; bull -> "БЫЧИЙ ПРИЗНАК"
            bear -> "МЕДВЕЖИЙ ПРИЗНАК"; else -> "ЯВНАЯ МОДЕЛЬ НЕ ОБНАРУЖЕНА" }
    }
}
