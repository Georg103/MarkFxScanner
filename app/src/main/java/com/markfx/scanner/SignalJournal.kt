package com.markfx.scanner

/**
 * Журнал фиксирует только события состояния, а не предполагаемый исход сделки.
 * Один результат на одну закрытую границу свечи; пиксельные кандидаты не становятся BUY/SELL.
 */
object SignalJournal {
    enum class Direction { BUY, SELL, NONE }

    data class Entry(
        val boundaryId: Long,
        val timestampMillis: Long,
        val direction: Direction,
        val reason: String,
        val features: List<Float> = emptyList()
    )

    data class Summary(
        val total: Int,
        val buys: Int,
        val sells: Int,
        val noSignals: Int
    )

    fun append(entries: List<Entry>, next: Entry, maxEntries: Int = 500): List<Entry> {
        require(maxEntries > 0)
        if (next.boundaryId <= 0L || next.timestampMillis <= 0L) return entries
        if (next.features.isNotEmpty() && (next.features.size != MarketFeatureExtractor.FEATURE_COUNT || next.features.any { !it.isFinite() })) return entries
        if (entries.any { it.boundaryId == next.boundaryId }) return entries
        return (entries + next).takeLast(maxEntries)
    }

    fun summarize(entries: List<Entry>): Summary = Summary(
        total = entries.size,
        buys = entries.count { it.direction == Direction.BUY },
        sells = entries.count { it.direction == Direction.SELL },
        noSignals = entries.count { it.direction == Direction.NONE }
    )
}
