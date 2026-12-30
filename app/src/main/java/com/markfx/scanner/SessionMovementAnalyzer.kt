package com.markfx.scanner

import kotlin.math.abs

/**
 * Session-aware reading of recent, validated closed candles.
 * Session type changes the interpretation threshold, never the signal direction itself.
 */
object SessionMovementAnalyzer {
    data class Assessment(
        val label: String,
        val supportingFactors: List<String>,
        val opposingFactors: List<String>
    )

    private const val WINDOW = 8

    fun analyze(
        entries: List<ClosedCandleHistory.Entry>,
        direction: TechnicalAnalysis.Signal,
        session: MarketSessionAnalyzer.Assessment
    ): Assessment {
        if (direction == TechnicalAnalysis.Signal.NONE || session.activeSessions.isEmpty()) {
            return Assessment("нет активной сессии для оценки", emptyList(), emptyList())
        }
        val recentEntries = entries.takeLast(WINDOW)
        if (recentEntries.size < WINDOW ||
            recentEntries.zipWithNext().any { (a, b) -> b.boundaryId != a.boundaryId + 1L }
        ) {
            return Assessment("недостаточно последовательных закрытых свечей", emptyList(),
                listOf("Предупреждение: сессионное движение не оценено — нужно $WINDOW последовательных OHLC"))
        }
        val candles = recentEntries.map { it.candle }
        if (candles.any { !valid(it) }) {
            return Assessment("некорректные OHLC", emptyList(),
                listOf("Предупреждение: сессионное движение не оценено — некорректные OHLC"))
        }

        val expected = if (direction == TechnicalAnalysis.Signal.UP) 1 else -1
        val recent = candles.takeLast(3)
        val priorMedianRange = candles.dropLast(3).map { it.high - it.low }.sorted()
            .let { values -> values[values.size / 2].coerceAtLeast(1e-12) }
        val recentAverageRange = recent.map { it.high - it.low }.average()
        val expansion = recentAverageRange / priorMedianRange
        val aligned = recent.count { candleDirection(it) == expected }
        val opposed = recent.count { candleDirection(it) == -expected }
        val closes = candles.map { it.close }
        val path = closes.zipWithNext().sumOf { (a, b) -> abs(b - a) }.coerceAtLeast(1e-12)
        val efficiency = abs(closes.last() - closes.first()) / path
        val netDirection = if (closes.last() > closes.first()) 1 else if (closes.last() < closes.first()) -1 else 0
        val last = candles.last()
        val closeLocation = ((last.close - last.low) / (last.high - last.low).coerceAtLeast(1e-12)).coerceIn(0.0, 1.0)
        val closeStrong = if (expected > 0) closeLocation >= 0.68 else closeLocation <= 0.32
        val sessionName = when {
            session.overlap -> "пересечение сессий"
            MarketSessionAnalyzer.Session.LONDON in session.activeSessions -> "Лондонская сессия"
            MarketSessionAnalyzer.Session.NEW_YORK in session.activeSessions -> "Нью-Йоркская сессия"
            else -> "Азиатская сессия"
        }
        val asiaOnly = session.activeSessions == setOf(MarketSessionAnalyzer.Session.ASIA)
        val support = mutableListOf<String>()
        val oppose = mutableListOf<String>()

        if (asiaOnly) {
            // Asia often rotates in a narrower range; only a clearly directional
            // sequence with efficient movement is treated as support.
            when {
                aligned >= 3 && netDirection == expected && efficiency >= 0.38 && closeStrong ->
                    support.add("Свечное движение в сессию: азиатский импульс сохраняет направление сигнала (эффективность ${"%.2f".format(java.util.Locale.US, efficiency)})")
                opposed >= 3 && netDirection == -expected && efficiency >= 0.38 ->
                    oppose.add("Свечное движение в сессию: азиатский импульс идёт против сигнала")
                efficiency <= 0.22 ->
                    oppose.add("Предупреждение: азиатское движение похоже на диапазон; направленное продолжение не подтверждено")
            }
        } else {
            // London/New York and overlaps can expand ranges. Require both
            // expansion and directional closes to avoid treating volatility alone as a vote.
            when {
                expansion >= 1.15 && aligned >= 2 && netDirection == expected && closeStrong ->
                    support.add("Свечное движение в сессию: импульс ${sessionName.lowercase(java.util.Locale.ROOT)} расширяется по направлению сигнала (диапазон ×${"%.2f".format(java.util.Locale.US, expansion)})")
                expansion >= 1.15 && opposed >= 2 && netDirection == -expected ->
                    oppose.add("Свечное движение в сессию: расширяющийся импульс ${sessionName.lowercase(java.util.Locale.ROOT)} направлен против сигнала")
                expansion < 0.85 && efficiency <= 0.25 ->
                    oppose.add("Предупреждение: в активную сессию нет подтверждённого импульса; свечи сжаты и разнонаправленны")
            }
        }
        val label = when {
            support.isNotEmpty() -> "движение подтверждает направление"
            oppose.any { it.startsWith("Свечное движение") } -> "движение против направления"
            oppose.isNotEmpty() -> "нет подтверждённого импульса"
            else -> "сессионное движение нейтрально"
        }
        return Assessment(label, support, oppose)
    }

    private fun candleDirection(candle: OHLCRecognizer.Candle): Int =
        if (candle.close > candle.open) 1 else if (candle.close < candle.open) -1 else 0

    private fun valid(candle: OHLCRecognizer.Candle): Boolean {
        val direction = candleDirection(candle)
        val labelDirection = when (candle.direction) {
            "бычья" -> 1
            "медвежья" -> -1
            else -> 0
        }
        return direction != 0 && direction == labelDirection &&
            OHLCRecognizer.isValidOhlc(candle.open, candle.high, candle.low, candle.close, direction)
    }
}
