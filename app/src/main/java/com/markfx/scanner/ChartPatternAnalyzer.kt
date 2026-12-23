package com.markfx.scanner

import kotlin.math.abs
import kotlin.math.max

/**
 * Распознаёт многосвечные фигуры только на непрерывной последовательности
 * подтверждённых закрытий. Неподтверждённая геометрия остаётся нейтральной.
 */
object ChartPatternAnalyzer {
    enum class Bias { UP, DOWN, NEUTRAL }
    data class Finding(val name: String, val bias: Bias, val explanation: String)
    private data class Bar(val high: Double, val low: Double, val close: Double)
    private data class Pivot(val index: Int, val price: Double)

    fun analyze(entries: List<ClosedCandleHistory.Entry>): List<Finding> {
        if (entries.size < 13) return emptyList()
        val recent = entries.takeLast(30)
        if (recent.zipWithNext().any { (a, b) -> b.boundaryId != a.boundaryId + 1L }) return emptyList()
        val bars = recent.map { Bar(it.candle.high, it.candle.low, it.candle.close) }
        if (bars.any {
            !it.high.isFinite() || !it.low.isFinite() || !it.close.isFinite() ||
                it.high <= it.low || it.close < it.low || it.close > it.high
        }) return emptyList()

        val medianRange = bars.map { it.high - it.low }.sorted()[bars.size / 2]
        if (medianRange <= 0.0) return emptyList()
        val tolerance = max(medianRange * 0.8, 1e-12)
        val highs = mutableListOf<Pivot>()
        val lows = mutableListOf<Pivot>()
        for (i in 2 until bars.lastIndex - 1) {
            val center = bars[i]
            val neighbours = (i - 2..i + 2).filter { it != i }.map { bars[it] }
            if (neighbours.all { center.high >= it.high } && neighbours.any { center.high > it.high }) {
                highs.add(Pivot(i, center.high))
            }
            if (neighbours.all { center.low <= it.low } && neighbours.any { center.low < it.low }) {
                lows.add(Pivot(i, center.low))
            }
        }

        val out = mutableListOf<Finding>()
        detectHeadShoulders(bars, highs, lows, tolerance, out)
        detectTriangles(bars, highs, lows, tolerance, out)
        return out.distinctBy { it.name }
    }

    private fun detectHeadShoulders(
        bars: List<Bar>, highs: List<Pivot>, lows: List<Pivot>,
        tolerance: Double, out: MutableList<Finding>
    ) {
        if (highs.size >= 3) {
            val (left, head, right) = highs.takeLast(3)
            val necklineLeft = lows.lastOrNull { it.index in (left.index + 1) until head.index }
            val necklineRight = lows.lastOrNull { it.index in (head.index + 1) until right.index }
            if (left.index < head.index && head.index < right.index &&
                abs(left.price - right.price) <= tolerance * 1.5 &&
                head.price >= max(left.price, right.price) + tolerance * 0.6 &&
                necklineLeft != null && necklineRight != null
            ) {
                val neckline = (necklineLeft.price + necklineRight.price) / 2.0
                val confirmed = bars.last().close < neckline - tolerance * 0.15
                out.add(Finding(
                    if (confirmed) "Голова и плечи подтверждена" else "Возможная фигура «голова и плечи»",
                    if (confirmed) Bias.DOWN else Bias.NEUTRAL,
                    if (confirmed) "Закрытие ушло ниже линии шеи" else "Плечи и голова сформированы, но пробой линии шеи не подтверждён"
                ))
            }
        }

        if (lows.size >= 3) {
            val (left, head, right) = lows.takeLast(3)
            val necklineLeft = highs.lastOrNull { it.index in (left.index + 1) until head.index }
            val necklineRight = highs.lastOrNull { it.index in (head.index + 1) until right.index }
            if (left.index < head.index && head.index < right.index &&
                abs(left.price - right.price) <= tolerance * 1.5 &&
                head.price <= minOf(left.price, right.price) - tolerance * 0.6 &&
                necklineLeft != null && necklineRight != null
            ) {
                val neckline = (necklineLeft.price + necklineRight.price) / 2.0
                val confirmed = bars.last().close > neckline + tolerance * 0.15
                out.add(Finding(
                    if (confirmed) "Перевёрнутая голова и плечи подтверждена" else "Возможная перевёрнутая «голова и плечи»",
                    if (confirmed) Bias.UP else Bias.NEUTRAL,
                    if (confirmed) "Закрытие ушло выше линии шеи" else "Модель сформирована, но пробой линии шеи не подтверждён"
                ))
            }
        }
    }

    private fun detectTriangles(
        bars: List<Bar>, highs: List<Pivot>, lows: List<Pivot>,
        tolerance: Double, out: MutableList<Finding>
    ) {
        if (highs.size < 3 || lows.size < 3) return
        val upper = highs.takeLast(3)
        val lower = lows.takeLast(3)
        val upperDrop = upper.first().price - upper.last().price
        val lowerRise = lower.last().price - lower.first().price
        val converging = upperDrop > tolerance * 0.5 && lowerRise > tolerance * 0.5 &&
            upper.last().index > upper.first().index && lower.last().index > lower.first().index
        if (!converging) return

        val resistance = upper.last().price
        val support = lower.last().price
        if (resistance <= support) return
        val lastClose = bars.last().close
        val confirmedUp = lastClose > resistance + tolerance * 0.15
        val confirmedDown = lastClose < support - tolerance * 0.15
        val finding = when {
            confirmedUp -> Finding("Симметричный треугольник: пробой вверх", Bias.UP,
                "Максимумы снижаются, минимумы повышаются; закрытие выше верхней границы")
            confirmedDown -> Finding("Симметричный треугольник: пробой вниз", Bias.DOWN,
                "Максимумы снижаются, минимумы повышаются; закрытие ниже нижней границы")
            else -> Finding("Возможный симметричный треугольник", Bias.NEUTRAL,
                "Диапазон сужается, но закрытие ещё не подтвердило пробой")
        }
        out.add(finding)
    }
}
