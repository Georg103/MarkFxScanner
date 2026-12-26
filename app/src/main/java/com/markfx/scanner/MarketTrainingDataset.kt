package com.markfx.scanner

/**
 * Collects supervised examples without influencing live signals.
 * A feature snapshot from one accepted candle is labelled by the next
 * consecutive accepted candle's close. Gaps/profile changes are censored.
 */
class MarketTrainingDataset(private val capacity: Int = 1000) {
    enum class Outcome { UP, DOWN, FLAT }

    data class Pending(
        val profile: String,
        val boundaryId: Long,
        val timestampMillis: Long,
        val referenceClose: Double,
        val features: List<Float>
    )

    data class Entry(
        val profile: String,
        val boundaryId: Long,
        val timestampMillis: Long,
        val referenceClose: Double,
        val outcomeClose: Double,
        val features: List<Float>,
        val outcome: Outcome
    )

    data class Update(
        val resolved: Boolean,
        val createdPending: Boolean,
        val discardedPending: Boolean
    )

    private val entries = ArrayDeque<Entry>()
    private var pending: Pending? = null

    init {
        require(capacity > 0)
    }

    @Synchronized
    fun observeAcceptedClose(
        profile: String,
        boundaryId: Long,
        timestampMillis: Long,
        close: Double,
        features: List<Float>
    ): Update {
        if (profile.isBlank() || boundaryId <= 0L || timestampMillis <= 0L ||
            !close.isFinite() || close <= 0.0
        ) return Update(false, false, false)

        var resolved = false
        var discarded = false
        val previous = pending
        if (previous != null) {
            if (previous.profile == profile && boundaryId == previous.boundaryId + 1L &&
                timestampMillis > previous.timestampMillis) {
                val outcome = when {
                    close > previous.referenceClose -> Outcome.UP
                    close < previous.referenceClose -> Outcome.DOWN
                    else -> Outcome.FLAT
                }
                entries.addLast(
                    Entry(
                        previous.profile, previous.boundaryId, previous.timestampMillis,
                        previous.referenceClose, close, previous.features, outcome
                    )
                )
                while (entries.size > capacity) entries.removeFirst()
                resolved = true
            } else {
                discarded = true
            }
            pending = null
        }

        val validFeatures = features.size == MarketFeatureExtractor.FEATURE_COUNT &&
            features.all { it.isFinite() }
        val created = if (validFeatures) {
            pending = Pending(profile, boundaryId, timestampMillis, close, features.toList())
            true
        } else false
        return Update(resolved, created, discarded)
    }

    @Synchronized
    fun snapshot(): List<Entry> = entries.toList()

    @Synchronized
    fun pendingSnapshot(): Pending? = pending

    @Synchronized
    fun restore(saved: List<Entry>, savedPending: Pending?) {
        entries.clear()
        // Persisted labels are training targets, so verify them against the saved
        // reference/outcome prices before allowing them into the learning set.
        val validEntries = saved.asSequence()
            .filter { entry ->
                entry.profile.isNotBlank() && entry.boundaryId > 0L &&
                    entry.timestampMillis > 0L && entry.referenceClose.isFinite() &&
                    entry.referenceClose > 0.0 && entry.outcomeClose.isFinite() &&
                    entry.outcomeClose > 0.0 &&
                    entry.features.size == MarketFeatureExtractor.FEATURE_COUNT &&
                    entry.features.all { it.isFinite() } &&
                    when (entry.outcome) {
                        Outcome.UP -> entry.outcomeClose > entry.referenceClose
                        Outcome.DOWN -> entry.outcomeClose < entry.referenceClose
                        Outcome.FLAT -> entry.outcomeClose == entry.referenceClose
                    }
            }
            // If storage contains duplicate versions of one sample, retain the
            // newest valid record rather than whichever happened to appear first.
            .groupBy { it.profile to it.boundaryId }
            .values
            .mapNotNull { duplicates -> duplicates.maxByOrNull { it.timestampMillis } }
            .sortedBy { it.timestampMillis }
            .takeLast(capacity)
        validEntries.forEach { entries.addLast(it) }

        pending = savedPending?.takeIf { candidate ->
            candidate.profile.isNotBlank() && candidate.boundaryId > 0L &&
                candidate.timestampMillis > 0L && candidate.referenceClose.isFinite() &&
                candidate.referenceClose > 0.0 &&
                candidate.features.size == MarketFeatureExtractor.FEATURE_COUNT &&
                candidate.features.all { it.isFinite() } &&
                (validEntries.filter { it.profile == candidate.profile }
                    .maxByOrNull { it.boundaryId }?.let { last ->
                        candidate.boundaryId > last.boundaryId &&
                            candidate.timestampMillis > last.timestampMillis
                    } ?: true)
        }
    }

    @Synchronized
    fun size(): Int = entries.size
}
