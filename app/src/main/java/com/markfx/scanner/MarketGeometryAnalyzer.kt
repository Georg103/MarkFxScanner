package com.markfx.scanner

import kotlin.math.abs

/** Контекстные фигуры: каналы, флаги/вымпелы, зоны уровней и коррекции Фибоначчи. */
object MarketGeometryAnalyzer {
    enum class Bias { UP, DOWN, NEUTRAL }
    data class Finding(val name: String, val bias: Bias, val explanation: String)
    private data class Pivot(val index: Int, val price: Double)

    fun analyze(entries: List<ClosedCandleHistory.Entry>): List<Finding> {
        if (entries.size < 12) return emptyList()
        val data = entries.takeLast(30)
        if (data.zipWithNext().any { (a, b) -> b.boundaryId != a.boundaryId + 1L }) return emptyList()
        val candles = data.map { it.candle }
        if (candles.any {
                !it.open.isFinite() || !it.high.isFinite() || !it.low.isFinite() ||
                    !it.close.isFinite() || it.high <= it.low ||
                    it.open !in it.low..it.high || it.close !in it.low..it.high
            }
        ) return emptyList()

        val ranges = candles.map { it.high - it.low }.sorted()
        val medianRange = ranges[ranges.size / 2]
        if (medianRange <= 0.0) return emptyList()

        val highs = pivots(candles, high = true)
        val lows = pivots(candles, high = false)
        val findings = mutableListOf<Finding>()
        detectChannel(highs, lows, medianRange, findings)
        detectFlag(candles, medianRange, findings)
        detectZones(highs, lows, medianRange, findings)
        detectFibonacci(candles, medianRange, findings)
        return findings.distinctBy { it.name }
    }

    private fun pivots(candles: List<OHLCRecognizer.Candle>, high: Boolean): List<Pivot> {
        val result = mutableListOf<Pivot>()
        for (i in 1 until candles.lastIndex) {
            val value = if (high) candles[i].high else candles[i].low
            val left = if (high) candles[i - 1].high else candles[i - 1].low
            val right = if (high) candles[i + 1].high else candles[i + 1].low
            if (if (high) value >= left && value > right else value <= left && value < right) {
                result.add(Pivot(i, value))
            }
        }
        return result
    }

    private fun slope(points: List<Pivot>): Double =
        if (points.size < 2) 0.0 else
            (points.last().price - points.first().price) /
                (points.last().index - points.first().index).coerceAtLeast(1)

    private fun detectChannel(
        highs: List<Pivot>,
        lows: List<Pivot>,
        range: Double,
        out: MutableList<Finding>
    ) {
        if (highs.size < 3 || lows.size < 3) return
        val upper = highs.takeLast(3)
        val lower = lows.takeLast(3)
        val upperSlope = slope(upper)
        val lowerSlope = slope(lower)
        val tolerance = range * 0.18
        if (abs(upperSlope - lowerSlope) > tolerance) return
        val top = upper.map { it.price - upperSlope * it.index }.average()
        val bottom = lower.map { it.price - lowerSlope * it.index }.average()
        if (top <= bottom || top - bottom < range * 1.2) return
        val name = when {
            upperSlope > tolerance * 0.15 -> "Восходящий канал"
            upperSlope < -tolerance * 0.15 -> "Нисходящий канал"
            else -> "Горизонтальный канал"
        }
        out.add(Finding(name, Bias.NEUTRAL, "Границы примерно параллельны; канал задаёт контекст, но не направление входа"))
    }

    private fun detectFlag(
        candles: List<OHLCRecognizer.Candle>,
        range: Double,
        out: MutableList<Finding>
    ) {
        if (candles.size < 12) return
        val pole = candles.subList(candles.size - 12, candles.size - 7)
        // The current candle is the possible breakout candle, not part of the range.
        val consolidation = candles.subList(candles.size - 7, candles.size - 1)
        val breakout = candles.last()
        val move = pole.last().close - pole.first().open
        if (abs(move) < range * 3.0) return
        val upward = move > 0.0
        val height = abs(move)
        val top = consolidation.maxOf { it.high }
        val bottom = consolidation.minOf { it.low }
        val retracement = if (upward) {
            (pole.last().close - bottom) / height
        } else {
            (top - pole.last().close) / height
        }
        if (top <= bottom || retracement !in 0.0..0.65 || top - bottom > height * 0.8) return
        val firstHalf = consolidation.take(2)
        val secondHalf = consolidation.takeLast(3)
        val narrowing =
            (secondHalf.maxOf { it.high } - secondHalf.minOf { it.low }) <
                (firstHalf.maxOf { it.high } - firstHalf.minOf { it.low }) * 0.82
        val bias = when {
            upward && breakout.close > top + range * 0.12 -> Bias.UP
            !upward && breakout.close < bottom - range * 0.12 -> Bias.DOWN
            else -> Bias.NEUTRAL
        }
        val label = if (narrowing) "Вымпел" else "Флаг"
        val name = if (bias == Bias.NEUTRAL) "Возможный $label" else "$label: пробой по импульсу"
        val explanation = if (bias == Bias.NEUTRAL) {
            "После импульса возникла консолидация; пробой закрытием не подтверждён"
        } else {
            "Пробой консолидации закрытием подтверждён по направлению импульса"
        }
        out.add(Finding(name, bias, explanation))
    }

    private fun detectZones(
        highs: List<Pivot>,
        lows: List<Pivot>,
        range: Double,
        out: MutableList<Finding>
    ) {
        fun largestCluster(points: List<Pivot>): List<Pivot> {
            val remaining = points.takeLast(8)
            return remaining.maxByOrNull { candidate ->
                remaining.count { abs(it.price - candidate.price) <= range * 0.65 }
            }?.let { center ->
                remaining.filter { abs(it.price - center.price) <= range * 0.65 }
            }.orEmpty()
        }

        if (largestCluster(highs).size >= 2) {
            out.add(Finding("Зона сопротивления", Bias.NEUTRAL,
                "Несколько локальных максимумов сосредоточены в одной ценовой области"))
        }
        if (largestCluster(lows).size >= 2) {
            out.add(Finding("Зона поддержки", Bias.NEUTRAL,
                "Несколько локальных минимумов сосредоточены в одной ценовой области"))
        }
    }

    private fun detectFibonacci(
        candles: List<OHLCRecognizer.Candle>,
        range: Double,
        out: MutableList<Finding>
    ) {
        val window = candles.takeLast(20)
        val highIndex = window.indices.maxByOrNull { window[it].high } ?: return
        val lowIndex = window.indices.minByOrNull { window[it].low } ?: return
        val high = window[highIndex].high
        val low = window[lowIndex].low
        val span = high - low
        if (span < range * 4.0 || highIndex == lowIndex) return
        val levels = if (lowIndex < highIndex) {
            listOf(high - span * 0.382, high - span * 0.5, high - span * 0.618)
        } else {
            listOf(low + span * 0.382, low + span * 0.5, low + span * 0.618)
        }
        val price = candles.last().close
        val levelIndex = levels.indices.minByOrNull { abs(price - levels[it]) } ?: return
        if (abs(price - levels[levelIndex]) <= range * 0.35) {
            val label = listOf("38,2%", "50%", "61,8%")[levelIndex]
            out.add(Finding("Уровень Фибоначчи $label", Bias.NEUTRAL,
                "Цена рядом с коррекцией $label последнего локального импульса; уровень не является самостоятельным сигналом"))
        }
    }
}
