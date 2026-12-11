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
        val averageRange = candles.map { it.high - it.low }.filter { it > 0.0 }.average()
        val impulse = lastThree.sumOf { abs(it.close - it.open) }
        if (sameWay && averageRange.isFinite() && averageRange > 0.0 && impulse >= averageRange * 2.4) {
            return Assessment(
                true,
                "Последние три свечи уже прошли сильный импульс; поздний вход рискован",
                emptyList(),
                listOf("OHLC: движение последних трёх свечей слишком растянуто — ждём откат или новую структуру")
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

    private fun candleDirection(candle: OHLCRecognizer.Candle): Int = when {
        candle.close > candle.open -> 1
        candle.close < candle.open -> -1
        else -> 0
    }
}
