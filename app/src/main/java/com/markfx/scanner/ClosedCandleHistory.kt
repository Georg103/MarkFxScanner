package com.markfx.scanner

/**
 * История закрытых свечей для расчёта индикаторов.
 * Принимает OHLC только после стабильного распознавания, проверки числовых
 * инвариантов, калибровки ценовой шкалы и перехода таймера.
 * Это валидация данных экрана, а не гарантия совпадения с брокерской котировкой.
 */
class ClosedCandleHistory(
    private val capacity: Int = 200,
    private val requiredStableFrames: Int = 3
) {
    data class Entry(
        val boundaryId: Long,
        val candle: OHLCRecognizer.Candle,
        val stableFrames: Int
    )

    private val entries = ArrayDeque<Entry>()
    private var lastBoundaryId = -1L
    private var lastQualitySummary = "ожидаем первую оценку формы свечи"
    private var lastRecordDecision = "ожидаем первое закрытие"

    init {
        require(capacity >= 35) { "capacity must retain at least 35 closes" }
        require(requiredStableFrames >= 1) { "requiredStableFrames must be positive" }
    }

    @Synchronized
    fun record(
        boundaryId: Long,
        candidate: OHLCRecognizer.Candle?,
        stableFrames: Int,
        priceScaleValidated: Boolean
    ): Boolean {
        if (boundaryId <= lastBoundaryId) {
            lastRecordDecision = "повторная или устаревшая граница таймера"
            return false
        }
        val candle = candidate ?: run {
            lastRecordDecision = "OHLC-кандидат не распознан"
            return false
        }
        if (!priceScaleValidated) {
            lastRecordDecision = "ценовая шкала не подтверждена или устарела"
            return false
        }
        if (stableFrames < requiredStableFrames) {
            lastRecordDecision = "недостаточная стабильность: $stableFrames/$requiredStableFrames кадров"
            return false
        }
        if (candle.open <= 0.0 || candle.high <= 0.0 ||
            candle.low <= 0.0 || candle.close <= 0.0
        ) {
            lastRecordDecision = "OHLC содержит нулевую или отрицательную цену"
            return false
        }
        val previousEntry = entries.lastOrNull()
        val adjacentPreviousClose = previousEntry
            ?.takeIf { it.boundaryId == boundaryId - 1L }
            ?.candle?.close
        val quality = CandleQualityAssessment.assess(
            candle,
            entries.takeLast(20).map { it.candle.high - it.candle.low },
            adjacentPreviousClose
        )
        lastQualitySummary = quality.summary
        if (!quality.valid) {
            lastRecordDecision = "проверка качества OHLC: ${quality.summary}"
            return false
        }
        // Mark a boundary consumed only after a valid candle is accepted.
        // An early OCR miss/unstable frame can then be retried at this boundary;
        // once a newer boundary is accepted, older ones remain rejected.
        lastBoundaryId = boundaryId
        lastRecordDecision = "принято: OHLC прошёл все проверки"
        entries.addLast(Entry(boundaryId, candle, stableFrames))
        while (entries.size > capacity) entries.removeFirst()
        return true
    }

    @Synchronized
    fun snapshot(): List<Entry> = entries.toList()

    /** Восстанавливает только ранее сохранённые записи, повторно проверяя OHLC. */
    @Synchronized
    fun restore(saved: List<Entry>) {
        entries.clear()
        lastBoundaryId = -1L
        lastQualitySummary = "история восстановлена; ожидаем новую оценку"
        saved.sortedBy { it.boundaryId }.takeLast(capacity).forEach { entry ->
            record(
                boundaryId = entry.boundaryId,
                candidate = entry.candle,
                stableFrames = entry.stableFrames,
                priceScaleValidated = true
            )
        }
    }

    /**
     * Возвращает только непрерывный хвост истории. Пропущенная граница означает,
     * что между двумя сохранёнными свечами неизвестно движение рынка.
     */
    @Synchronized
    fun analysisSnapshot(): List<Entry> {
        val ordered = entries.toList()
        if (ordered.isEmpty()) return emptyList()
        var start = ordered.lastIndex
        while (start > 0 &&
            ordered[start].boundaryId == ordered[start - 1].boundaryId + 1L
        ) {
            start--
        }
        return ordered.subList(start, ordered.size)
    }

    @Synchronized
    fun closes(): List<Double> = analysisSnapshot().map { it.candle.close }

    @Synchronized
    fun lastQualitySummary(): String = lastQualitySummary

    /** Последняя конкретная причина принятия или отклонения записи. */
    @Synchronized
    fun lastRecordDecision(): String = lastRecordDecision

    @Synchronized
    fun size(): Int = entries.size

    @Synchronized
    fun lastBoundaryId(): Long = lastBoundaryId
}
