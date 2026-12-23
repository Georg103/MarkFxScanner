package com.markfx.scanner

import kotlin.math.abs
import kotlin.math.max

/** Closed-OHLC candle formations. Descriptive evidence only, never a win probability. */
object CandlePatternAnalyzer {
    enum class Bias { UP, DOWN, NEUTRAL }
    data class Pattern(val name: String, val bias: Bias, val explanation: String)
    private data class Bar(val open: Double, val high: Double, val low: Double, val close: Double) {
        val range get() = high - low
        val body get() = abs(close - open)
        val upperWick get() = high - max(open, close)
        val lowerWick get() = minOf(open, close) - low
        val direction get() = when { close > open -> 1; close < open -> -1; else -> 0 }
        val bodyLow get() = minOf(open, close)
        val bodyHigh get() = max(open, close)
        val bodyRatio get() = if (range > 0.0) body / range else 1.0
    }

    fun analyze(entries: List<ClosedCandleHistory.Entry>): List<Pattern> {
        if (entries.size < 2) return emptyList()
        val recent = entries.takeLast(5)
        if (recent.zipWithNext().any { (a, b) -> b.boundaryId != a.boundaryId + 1L }) return emptyList()
        val bars = recent.map { e -> e.candle.let { Bar(it.open, it.high, it.low, it.close) } }
        if (bars.any { !valid(it) }) return emptyList()
        val out = mutableListOf<Pattern>()
        val last = bars.last()
        val prev = bars[bars.lastIndex - 1]
        val sortedRanges = bars.map { it.range }.sorted()
        val epsilon = max(sortedRanges[sortedRanges.size / 2] * 0.08, 1e-12)

        if (last.bodyRatio <= 0.10)
            out.add(Pattern("Доджи", Bias.NEUTRAL, "Очень малое тело относительно диапазона: нерешительность рынка"))
        if (last.lowerWick >= max(last.body * 2.0, epsilon) &&
            last.upperWick <= max(last.body * 0.6, epsilon) && last.bodyRatio <= 0.42)
            out.add(Pattern("Молот", Bias.UP, "Длинная нижняя тень: цену отвергли от минимума; требуется контекст"))
        if (last.upperWick >= max(last.body * 2.0, epsilon) &&
            last.lowerWick <= max(last.body * 0.6, epsilon) && last.bodyRatio <= 0.42)
            out.add(Pattern("Падающая звезда", Bias.DOWN, "Длинная верхняя тень: цену отвергли от максимума; требуется контекст"))

        if (prev.direction == -1 && last.direction == 1 &&
            last.bodyLow <= prev.bodyLow + epsilon && last.bodyHigh >= prev.bodyHigh - epsilon)
            out.add(Pattern("Бычье поглощение", Bias.UP, "Бычье тело перекрывает тело предыдущей медвежьей свечи"))
        if (prev.direction == 1 && last.direction == -1 &&
            last.bodyLow <= prev.bodyLow + epsilon && last.bodyHigh >= prev.bodyHigh - epsilon)
            out.add(Pattern("Медвежье поглощение", Bias.DOWN, "Медвежье тело перекрывает тело предыдущей бычьей свечи"))
        if (prev.direction == -1 && last.direction == 1 &&
            last.open < prev.low && last.close > (prev.open + prev.close) / 2.0 && last.close < prev.open)
            out.add(Pattern("Просвет в облаках", Bias.UP, "Бычье закрытие вернулось выше середины предыдущего тела"))
        if (prev.direction == 1 && last.direction == -1 &&
            last.open > prev.high && last.close < (prev.open + prev.close) / 2.0 && last.close > prev.open)
            out.add(Pattern("Завеса из тёмных облаков", Bias.DOWN, "Медвежье закрытие опустилось ниже середины предыдущего тела"))
        if (last.high < prev.high && last.low > prev.low)
            out.add(Pattern("Внутренний бар", Bias.NEUTRAL, "Диапазон сжался внутри предыдущей свечи"))
        if (last.high > prev.high && last.low < prev.low)
            out.add(Pattern("Внешний бар", when { last.direction > 0 -> Bias.UP; last.direction < 0 -> Bias.DOWN; else -> Bias.NEUTRAL },
                "Последняя свеча перекрыла диапазон предыдущей; направление задаёт закрытие"))

        if (bars.size >= 3) {
            val a = bars[bars.lastIndex - 2]
            val b = prev
            val c = last
            if (a.direction < 0 && a.bodyRatio >= 0.45 && b.bodyRatio <= 0.35 &&
                c.direction > 0 && c.close > (a.open + a.close) / 2.0)
                out.add(Pattern("Утренняя звезда", Bias.UP, "Три свечи: сильная медвежья, малая средняя и бычье восстановление"))
            if (a.direction > 0 && a.bodyRatio >= 0.45 && b.bodyRatio <= 0.35 &&
                c.direction < 0 && c.close < (a.open + a.close) / 2.0)
                out.add(Pattern("Вечерняя звезда", Bias.DOWN, "Три свечи: сильная бычья, малая средняя и медвежье снижение"))
            val trio = bars.takeLast(3)
            val soldiers = trio.all { it.direction > 0 && it.bodyRatio >= 0.45 } &&
                trio.zipWithNext().all { (x, y) -> y.close > x.close && y.open >= x.bodyLow && y.open <= x.bodyHigh }
            val crows = trio.all { it.direction < 0 && it.bodyRatio >= 0.45 } &&
                trio.zipWithNext().all { (x, y) -> y.close < x.close && y.open >= x.bodyLow && y.open <= x.bodyHigh }
            if (soldiers) out.add(Pattern("Три белых солдата", Bias.UP, "Три сильные бычьи свечи с повышающимися закрытиями"))
            if (crows) out.add(Pattern("Три чёрные вороны", Bias.DOWN, "Три сильные медвежьи свечи с понижающимися закрытиями"))
        }
        return out.distinctBy { it.name }
    }

    private fun valid(b: Bar): Boolean = b.open.isFinite() && b.high.isFinite() &&
        b.low.isFinite() && b.close.isFinite() && b.high > b.low &&
        b.high >= max(b.open, b.close) && b.low <= minOf(b.open, b.close)
}
