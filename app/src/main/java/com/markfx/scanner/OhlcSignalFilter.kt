package com.markfx.scanner

import kotlin.math.abs
import kotlin.math.max

/** Проверяет структуру подтверждённых закрытых OHLC-свечей. */
object OhlcSignalFilter {
    data class Assessment(
        val blocked: Boolean,
        val explanation: String,
        val supportingFactors: List<String>,
        val opposingFactors: List<String>
    )

    fun assess(
        entries: List<ClosedCandleHistory.Entry>,
        direction: TechnicalAnalysis.Signal
    ): Assessment {
        if (direction == TechnicalAnalysis.Signal.NONE) {
            return Assessment(false, "Нет направления для проверки OHLC", emptyList(), emptyList())
        }
        val candles = entries.takeLast(10).map { it.candle }
        if (candles.size < 5) {
            return Assessment(false, "Недостаточно OHLC для фильтра формы свечей (${candles.size}/5)", emptyList(), emptyList())
        }

        val latest = candles.last()
        val range = latest.high - latest.low
        if (!range.isFinite() || range <= 0.0) {
            return Assessment(false, "Диапазон последней свечи некорректен", emptyList(), emptyList())
        }

        val body = abs(latest.close - latest.open)
        val upperWick = latest.high - max(latest.open, latest.close)
        val lowerWick = minOf(latest.open, latest.close) - latest.low
        val rejection = when (direction) {
            TechnicalAnalysis.Signal.UP -> upperWick >= body * 1.5 && upperWick / range >= 0.45
            TechnicalAnalysis.Signal.DOWN -> lowerWick >= body * 1.5 && lowerWick / range >= 0.45
            TechnicalAnalysis.Signal.NONE -> false
        }
        if (rejection) {
            val label = if (direction == TechnicalAnalysis.Signal.UP) "верхняя" else "нижняя"
            return Assessment(
                true,
                "Последняя свеча показывает сильное отклонение цены от ${label} части диапазона",
                emptyList(),
                listOf("OHLC: выраженная ${label} тень против предполагаемого входа — сигнал отложен")
            )
        }

        val lastThree = candles.takeLast(3)
        val expectedDirection = if (direction == TechnicalAnalysis.Signal.UP) 1 else -1
        val sameWay = lastThree.all { candleDirection(it) == expectedDirection }
        // Compare the current impulse with the range before it began; including the
        // impulse candles in their own baseline can hide an already-stretched move.
        val baselineRanges = candles.dropLast(3).map { it.high - it.low }
            .filter { it.isFinite() && it > 0.0 }
        val typicalRange = medianRange(baselineRanges)
        val impulse = lastThree.sumOf { abs(it.close - it.open) }
        if (sameWay && typicalRange != null && impulse >= typicalRange * 2.4) {
            return Assessment(
                true,
                "Последние три свечи уже прошли сильный импульс; поздний вход рискован",
                emptyList(),
                listOf("OHLC: движение последних трёх свечей слишком растянуто — ждём откат или новую структуру")
            )
        }

        // Две сильные встречные свечи после направленного импульса — ранний признак смены структуры.
        val priorFive = candles.takeLast(5)
        val impulseBeforeReversal = priorFive.take(3).all { candleDirection(it) == expectedDirection } &&
            priorFive.take(3).sumOf { abs(it.close - it.open) } >= (typicalRange ?: 0.0) * 1.8
        val reversalPair = priorFive.takeLast(2).all { candleDirection(it) == -expectedDirection } &&
            priorFive.takeLast(2).sumOf { abs(it.close - it.open) } >= (typicalRange ?: 0.0) * 0.7
        if (impulseBeforeReversal && reversalPair) {
            return Assessment(
                false,
                "Две закрытые свечи против прежнего импульса могут указывать на разворот",
                emptyList(),
                listOf("Риск смены направления: прежний импульс пока не подтверждает продолжение")
            )
        }

        // Мягкое предупреждение о возможном откате/развороте:
        // три свечи импульса, затем закрытие последней свечи против импульса.
        // Не блокируем сигнал автоматически — показываем риск в объяснении.
        val priorFour = candles.takeLast(4)
        val priorThree = priorFour.take(3)
        val priorImpulse = priorThree.all { candleDirection(it) == expectedDirection } &&
            priorThree.sumOf { abs(it.close - it.open) } >= (typicalRange ?: 0.0) * 1.8
        val latestDirection = candleDirection(latest)
        val latestBody = abs(latest.close - latest.open)
        val possiblePullback = priorImpulse &&
            latestDirection == -expectedDirection &&
            latestBody >= (typicalRange ?: 0.0) * 0.35
        if (possiblePullback) {
            val label = if (expectedDirection > 0) "вверх" else "вниз"
            val against = if (expectedDirection > 0) "вниз" else "вверх"
            return Assessment(
                false,
                "После импульса $label появилась встречная свеча — возможен откат или разворот",
                emptyList(),
                listOf("Внимание: импульс $label ослаб, последняя свеча закрылась $against; дождись подтверждения")
            )
        }

        val directionCount = lastThree.count { candleDirection(it) == expectedDirection }
        val support = if (directionCount >= 2) {
            listOf("OHLC: ${directionCount} из 3 последних свечей поддерживают направление")
        } else emptyList()
        val oppose = if (directionCount == 0) {
            listOf("OHLC: последние три свечи пока не подтверждают направление индикаторов")
        } else emptyList()
        return Assessment(false, "Критического свечного препятствия не обнаружено", support, oppose)
    }

    private fun medianRange(values: List<Double>): Double? {
        val sorted = values.filter { it.isFinite() && it > 0.0 }.sorted()
        if (sorted.isEmpty()) return null
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 0) {
            (sorted[middle - 1] + sorted[middle]) / 2.0
        } else sorted[middle]
    }

    private fun candleDirection(candle: OHLCRecognizer.Candle): Int = when {
        candle.close > candle.open -> 1
        candle.close < candle.open -> -1
        else -> 0
    }
}
