package com.markfx.scanner

/**
 * Оценка исторического исхода по котировкам внутри свечи.
 * Это исследовательский расчёт, не торговая рекомендация.
 * Требуются реальные временные метки; OHLC 10-секундных свечей недостаточно
 * для проверки экспирации 3 секунды.
 */
object HistoricalSignalEvaluator {
    data class Quote(val timestampMillis: Long, val price: Double)

    enum class Direction { BUY, SELL }
    enum class Outcome { WIN, LOSS, DRAW, UNVERIFIABLE }

    data class Result(
        val outcome: Outcome,
        val entryPrice: Double?,
        val exitPrice: Double?,
        val entryTimestampMillis: Long?,
        val exitTimestampMillis: Long?,
        val explanation: String
    )

    fun evaluate(
        quotes: List<Quote>,
        signalTimestampMillis: Long,
        direction: Direction,
        expiryMillis: Long = 3_000L,
        maxQuoteDistanceMillis: Long = 500L
    ): Result {
        if (signalTimestampMillis <= 0L || expiryMillis <= 0L || maxQuoteDistanceMillis < 0L) {
            return unverifiable("Некорректные временные параметры")
        }
        if (quotes.any { it.timestampMillis <= 0L || !it.price.isFinite() || it.price <= 0.0 }) {
            return unverifiable("В данных есть некорректные котировки")
        }
        val ordered = quotes.sortedBy { it.timestampMillis }
        if (ordered.zipWithNext().any { it.first.timestampMillis == it.second.timestampMillis }) {
            return unverifiable("Есть повторяющиеся временные метки котировок")
        }
        val entry = ordered.firstOrNull { it.timestampMillis >= signalTimestampMillis }
            ?: return unverifiable("Нет котировки на момент входа")
        if (entry.timestampMillis - signalTimestampMillis > maxQuoteDistanceMillis) {
            return unverifiable("Котировка входа слишком далеко от времени сигнала")
        }
        val targetExit = signalTimestampMillis + expiryMillis
        val exit = ordered.firstOrNull { it.timestampMillis >= targetExit }
            ?: return unverifiable("Нет котировки после экспирации")
        if (exit.timestampMillis - targetExit > maxQuoteDistanceMillis) {
            return unverifiable("Котировка выхода слишком далеко от экспирации")
        }
        val outcome = when {
            exit.price == entry.price -> Outcome.DRAW
            direction == Direction.BUY && exit.price > entry.price -> Outcome.WIN
            direction == Direction.SELL && exit.price < entry.price -> Outcome.WIN
            else -> Outcome.LOSS
        }
        return Result(
            outcome, entry.price, exit.price, entry.timestampMillis, exit.timestampMillis,
            "Сравнение котировки входа с котировкой после экспирации; спред и выплаты не учтены"
        )
    }

    private fun unverifiable(reason: String) = Result(
        Outcome.UNVERIFIABLE, null, null, null, null, reason
    )
}
