package com.markfx.scanner

/**
 * Исследовательская оценка сигнала по следующему принятому закрытию свечи.
 * Это НЕ фактический результат брокерской сделки: экспирация, спред и выплаты
 * здесь не учитываются. Сигнал разрешается только на соседней границе свечи.
 */
class SignalOutcomeAudit(private val capacity: Int = 500) {
    enum class Direction { BUY, SELL }
    enum class Outcome { WIN, LOSS, DRAW }

    data class Pending(
        val boundaryId: Long,
        val timestampMillis: Long,
        val direction: Direction,
        val entryClose: Double,
        val reason: String
    )

    data class Entry(
        val boundaryId: Long,
        val timestampMillis: Long,
        val direction: Direction,
        val entryClose: Double,
        val exitBoundaryId: Long,
        val exitTimestampMillis: Long,
        val exitClose: Double,
        val outcome: Outcome,
        val reason: String
    )

    data class Stats(val total: Int, val wins: Int, val losses: Int, val draws: Int) {
        val winRate: Double? get() = if (wins + losses == 0) null else wins.toDouble() / (wins + losses)
    }

    private val entries = ArrayDeque<Entry>()
    private var pending: Pending? = null

    init { require(capacity > 0) }

    @Synchronized
    fun resolveAtClose(boundaryId: Long, timestampMillis: Long, close: Double): Entry? {
        val previous = pending ?: return null
        pending = null
        if (boundaryId != previous.boundaryId + 1L || timestampMillis <= previous.timestampMillis ||
            !close.isFinite() || close <= 0.0
        ) return null
        val outcome = when {
            close == previous.entryClose -> Outcome.DRAW
            previous.direction == Direction.BUY && close > previous.entryClose -> Outcome.WIN
            previous.direction == Direction.SELL && close < previous.entryClose -> Outcome.WIN
            else -> Outcome.LOSS
        }
        val result = Entry(
            previous.boundaryId, previous.timestampMillis, previous.direction,
            previous.entryClose, boundaryId, timestampMillis, close, outcome, previous.reason
        )
        entries.addLast(result)
        while (entries.size > capacity) entries.removeFirst()
        return result
    }

    @Synchronized
    fun recordSignal(signal: Pending): Boolean {
        if (signal.boundaryId <= 0L || signal.timestampMillis <= 0L ||
            !signal.entryClose.isFinite() || signal.entryClose <= 0.0
        ) return false
        // Never let a duplicate or older signal replace a newer pending audit item.
        val current = pending
        if (current != null && signal.boundaryId <= current.boundaryId) return false
        pending = signal
        return true
    }

    @Synchronized
    fun snapshot(): List<Entry> = entries.toList()

    @Synchronized
    fun pendingSnapshot(): Pending? = pending

    @Synchronized
    fun restore(saved: List<Entry>, savedPending: Pending?) {
        entries.clear()
        val validEntries = saved.asSequence().filter {
            it.boundaryId > 0L && it.timestampMillis > 0L &&
                it.exitBoundaryId == it.boundaryId + 1L &&
                it.exitTimestampMillis > it.timestampMillis &&
                it.entryClose.isFinite() && it.entryClose > 0.0 &&
                it.exitClose.isFinite() && it.exitClose > 0.0 &&
                when (it.outcome) {
                    Outcome.DRAW -> it.exitClose == it.entryClose
                    Outcome.WIN -> if (it.direction == Direction.BUY) it.exitClose > it.entryClose else it.exitClose < it.entryClose
                    Outcome.LOSS -> if (it.direction == Direction.BUY) it.exitClose < it.entryClose else it.exitClose > it.entryClose
                }
        }
            // Repeated persisted records must not inflate research statistics.
            .groupBy { it.boundaryId to it.direction }
            .values
            .mapNotNull { duplicates -> duplicates.maxByOrNull { it.timestampMillis } }
            .sortedWith(compareBy<Entry> { it.timestampMillis }.thenBy { it.boundaryId })
            .takeLast(capacity)
        validEntries.forEach { entries.addLast(it) }
        val lastResolved = entries.lastOrNull()
        pending = savedPending?.takeIf { candidate ->
            candidate.boundaryId > 0L && candidate.timestampMillis > 0L &&
                candidate.entryClose.isFinite() && candidate.entryClose > 0.0 &&
                (lastResolved == null ||
                    (candidate.boundaryId >= lastResolved.exitBoundaryId &&
                        candidate.timestampMillis >= lastResolved.exitTimestampMillis))
        }
    }

    @Synchronized
    fun stats(direction: Direction? = null): Stats {
        val filtered = entries.filter { direction == null || it.direction == direction }
        return Stats(
            filtered.size,
            filtered.count { it.outcome == Outcome.WIN },
            filtered.count { it.outcome == Outcome.LOSS },
            filtered.count { it.outcome == Outcome.DRAW }
        )
    }
}
