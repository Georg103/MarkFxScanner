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


    data class FeatureSplit(
        val featureName: String,
        val threshold: Float?,
        val lowerOrEqual: Stats,
        val above: Stats
    )

    /** Descriptive split at this sample's median; not a predictive threshold. */
    fun splitByFeature(
        entries: List<Entry>,
        featureIndex: Int,
        featureName: String,
        direction: SignalJournal.Direction? = null
    ): FeatureSplit {
        require(featureIndex in 0 until MarketFeatureExtractor.FEATURE_COUNT)
        require(direction == null || direction == SignalJournal.Direction.BUY || direction == SignalJournal.Direction.SELL)
        val valid = entries.filter {
            (direction == null || it.direction == direction) &&
                it.features.size == MarketFeatureExtractor.FEATURE_COUNT &&
                it.features[featureIndex].isFinite()
        }
        if (valid.isEmpty()) return FeatureSplit(featureName, null, Stats(0, 0, 0), Stats(0, 0, 0))
        val sorted = valid.map { it.features[featureIndex] }.sorted()
        val threshold = if (sorted.size % 2 == 0) {
            (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2f
        } else sorted[sorted.size / 2]
        return FeatureSplit(
            featureName, threshold,
            summarize(valid.filter { it.features[featureIndex] <= threshold }),
            summarize(valid.filter { it.features[featureIndex] > threshold })
        )
    }

    /** A median split is only worth comparing when both sides contain enough decisive outcomes. */
    fun hasComparableSplitSample(split: FeatureSplit, minimumDecisivePerGroup: Int = 5): Boolean {
        require(minimumDecisivePerGroup > 0)
        return split.lowerOrEqual.decisiveTotal >= minimumDecisivePerGroup &&
            split.above.decisiveTotal >= minimumDecisivePerGroup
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
