package com.markfx.scanner

/** Результаты реальных сделок, отмечаемые пользователем вручную. */
object ManualTradeJournal {
    enum class Outcome { WIN, LOSS, DRAW }

    data class Entry(
        val signalBoundaryId: Long,
        val timestampMillis: Long,
        val direction: SignalJournal.Direction,
        val outcome: Outcome,
        val features: List<Float> = emptyList()
    )

    data class Stats(val wins: Int, val losses: Int, val draws: Int) {
        val total: Int get() = wins + losses + draws
        val decisiveTotal: Int get() = wins + losses
        // Ничья не является ни победой, ни поражением и не должна занижать win rate.
        val winRate: Double? get() = if (decisiveTotal == 0) null else wins.toDouble() / decisiveTotal
    }

    fun append(entries: List<Entry>, next: Entry, maxEntries: Int = 500): List<Entry> {
        require(maxEntries > 0)
        if (next.signalBoundaryId <= 0L || next.timestampMillis <= 0L) return entries
        if (next.features.isNotEmpty() && (next.features.size != MarketFeatureExtractor.FEATURE_COUNT || next.features.any { !it.isFinite() })) return entries
        if (entries.any { it.signalBoundaryId == next.signalBoundaryId }) return entries
        return (entries + next).takeLast(maxEntries)
    }

    /** Signals still available for manual outcome tagging, newest first. */
    fun unrecordedSignals(
        signals: List<SignalJournal.Entry>,
        entries: List<Entry>,
        limit: Int = 10
    ): List<SignalJournal.Entry> {
        require(limit > 0)
        val recordedIds = entries.mapTo(mutableSetOf()) { it.signalBoundaryId }
        return signals.asSequence()
            .filter {
                (it.direction == SignalJournal.Direction.BUY || it.direction == SignalJournal.Direction.SELL) &&
                    it.boundaryId > 0L && it.timestampMillis > 0L
            }
            .filterNot { it.boundaryId in recordedIds }
            .sortedByDescending { it.timestampMillis }
            .take(limit)
            .toList()
    }

    fun summarize(entries: List<Entry>, direction: SignalJournal.Direction? = null): Stats {
        val selected = entries.filter { direction == null || it.direction == direction }
        return Stats(
            wins = selected.count { it.outcome == Outcome.WIN },
            losses = selected.count { it.outcome == Outcome.LOSS },
            draws = selected.count { it.outcome == Outcome.DRAW }
        )
    }
}
