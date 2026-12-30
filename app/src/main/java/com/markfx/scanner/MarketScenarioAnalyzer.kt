package com.markfx.scanner

import kotlin.math.abs

/**
 * Оценивает вероятный сценарий движения по подтверждённым закрытым OHLC.
 * Это классификация структуры, а не вероятность выигрыша и не самостоятельный сигнал.
 */
object MarketScenarioAnalyzer {
    enum class Scenario { CONTINUATION, PULLBACK, REVERSAL_RISK, UNCLEAR }

    data class Assessment(
        val scenario: Scenario,
        val label: String,
        val evidenceScore: Int?,
        val supportingFactors: List<String>,
        val opposingFactors: List<String>
    )

    private const val WINDOW = 8

    fun analyze(
        entries: List<ClosedCandleHistory.Entry>,
        direction: TechnicalAnalysis.Signal
    ): Assessment {
        if (direction == TechnicalAnalysis.Signal.NONE) {
            return Assessment(Scenario.UNCLEAR, "СЦЕНАРИЙ НЕ ОПРЕДЕЛЁН", null,
                emptyList(), listOf("Нет направления для сценарного анализа"))
        }
        val recentEntries = entries.takeLast(WINDOW)
        if (recentEntries.size < WINDOW ||
            recentEntries.zipWithNext().any { (a, b) -> b.boundaryId != a.boundaryId + 1L }
        ) {
            return Assessment(Scenario.UNCLEAR, "НЕДОСТАТОЧНО ДАННЫХ", null,
                emptyList(), listOf("Для сценария нужно $WINDOW последовательных проверенных OHLC без разрывов"))
        }
        val candles = recentEntries.map { it.candle }
        if (candles.any { !valid(it) }) {
            return Assessment(Scenario.UNCLEAR, "НЕДОСТАТОЧНО ДАННЫХ", null,
                emptyList(), listOf("OHLC содержит некорректные значения"))
        }

        val expected = if (direction == TechnicalAnalysis.Signal.UP) 1 else -1
        val bodies = candles.map { abs(it.close - it.open) }
        val ranges = candles.map { it.high - it.low }.filter { it > 0.0 }.sorted()
        val medianRange = ranges[ranges.size / 2].coerceAtLeast(1e-12)
        val impulse = candles.subList(2, 5)
        val impulseBody = impulse.sumOf { abs(it.close - it.open) }
        val impulseCount = impulse.count { candleDirection(it) == expected }
        val impulseEstablished = impulseCount >= 2 && impulseBody >= medianRange * 1.25

        val recent = candles.takeLast(3)
        val counterCount = recent.count { candleDirection(it) == -expected }
        val counterBody = recent.filter { candleDirection(it) == -expected }
            .sumOf { abs(it.close - it.open) }
        val retracement = if (impulseBody <= 1e-12) 0.0 else counterBody / impulseBody

        val priorStructure = candles.subList(4, 7)
        val structureBroken = if (expected > 0) {
            candles.last().close < priorStructure.minOf { it.low }
        } else {
            candles.last().close > priorStructure.maxOf { it.high }
        }
        val recentDirectionCount = recent.count { candleDirection(it) == expected }
        val closeLocation = ((candles.last().close - candles.last().low) /
            (candles.last().high - candles.last().low).coerceAtLeast(1e-12)).coerceIn(0.0, 1.0)
        val closeSupportsDirection = if (expected > 0) closeLocation >= 0.65 else closeLocation <= 0.35

        val scenario = when {
            structureBroken || (impulseEstablished && counterCount >= 2 && retracement >= 0.65) ->
                Scenario.REVERSAL_RISK
            impulseEstablished && counterCount in 1..2 && retracement < 0.65 ->
                Scenario.PULLBACK
            impulseEstablished && recentDirectionCount >= 2 && closeSupportsDirection ->
                Scenario.CONTINUATION
            else -> Scenario.UNCLEAR
        }

        val label = when (scenario) {
            Scenario.CONTINUATION -> "ПРОДОЛЖЕНИЕ ДВИЖЕНИЯ"
            Scenario.PULLBACK -> "ВОЗМОЖЕН ОТКАТ"
            Scenario.REVERSAL_RISK -> "РИСК РАЗВОРОТА"
            Scenario.UNCLEAR -> "СЦЕНАРИЙ НЕОДНОЗНАЧЕН"
        }
        val support = mutableListOf<String>()
        val oppose = mutableListOf<String>()
        when (scenario) {
            Scenario.CONTINUATION -> {
                support.add("Сценарий: последние свечи сохраняют направление и закрытие поддерживает движение")
                oppose.add("Предупреждение: продолжение не гарантировано; сценарий оценивается только по закрытым свечам")
            }
            Scenario.PULLBACK -> {
                oppose.add("Предупреждение: после импульса появились встречные свечи, но структура ещё не сломана — возможен откат")
            }
            Scenario.REVERSAL_RISK -> {
                oppose.add(if (structureBroken) {
                    "Сценарий: закрытие пробило локальную структуру против сигнала — повышен риск разворота"
                } else {
                    "Сценарий: встречное движение поглотило значительную часть предыдущего импульса"
                })
            }
            Scenario.UNCLEAR -> {
                oppose.add("Предупреждение: сценарий неоднозначен — последние свечи не подтверждают ни продолжение, ни разворот")
            }
        }
        val score = when (scenario) {
            Scenario.CONTINUATION -> 70 + recentDirectionCount * 5 + if (closeSupportsDirection) 5 else 0
            Scenario.PULLBACK -> 55
            Scenario.REVERSAL_RISK -> 75
            Scenario.UNCLEAR -> 40
        }.coerceIn(0, 100)
        return Assessment(scenario, label, score, support, oppose)
    }

    private fun candleDirection(candle: OHLCRecognizer.Candle): Int = when {
        candle.close > candle.open -> 1
        candle.close < candle.open -> -1
        else -> 0
    }

    private fun valid(candle: OHLCRecognizer.Candle): Boolean {
        val direction = candleDirection(candle)
        val labelDirection = when (candle.direction) {
            "бычья" -> 1
            "медвежья" -> -1
            else -> 0
        }
        return candle.open.isFinite() && candle.high.isFinite() &&
            candle.low.isFinite() && candle.close.isFinite() &&
            direction == labelDirection &&
            OHLCRecognizer.isValidOhlc(candle.open, candle.high, candle.low, candle.close, direction)
    }
}
