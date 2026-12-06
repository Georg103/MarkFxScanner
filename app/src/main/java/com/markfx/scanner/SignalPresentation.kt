package com.markfx.scanner

/**
 * Единая безопасная точка подготовки статуса для панели.
 * BUY/SELL разрешены только при подтверждённой истории закрытых свечей;
 * визуальные кандидаты экрана не являются такой историей.
 */
object SignalPresentation {
    enum class Direction { BUY, SELL, NONE }

    data class State(
        val direction: Direction,
        val headline: String,
        val explanation: String,
        val boundaryId: Long,
        val sourceFrame: Int
    )

    fun create(
        report: SignalExplanation.Report?,
        hasValidatedCloseHistory: Boolean,
        boundaryId: Long,
        sourceFrame: Int,
        currentFrame: Int,
        maxAgeFrames: Int = 90
    ): State {
        val fresh = sourceFrame >= 0 && currentFrame >= sourceFrame &&
            currentFrame - sourceFrame <= maxAgeFrames
        val allowed = hasValidatedCloseHistory && fresh && report?.isActionable == true
        if (!allowed) {
            val reason = when {
                !hasValidatedCloseHistory -> "Нет подтверждённой истории закрытых свечей"
                !fresh -> "Данные устарели — ожидаем новый анализ"
                report == null -> "Недостаточно данных для анализа"
                else -> report.headline
            }
            return State(
                Direction.NONE,
                "НЕТ СИГНАЛА",
                reason,
                boundaryId,
                sourceFrame
            )
        }

        val direction = when {
            report!!.headline.startsWith("BUY:") -> Direction.BUY
            report.headline.startsWith("SELL:") -> Direction.SELL
            else -> Direction.NONE
        }
        if (direction == Direction.NONE) {
            return State(Direction.NONE, "НЕТ СИГНАЛА", report!!.headline, boundaryId, sourceFrame)
        }
        return State(direction, report!!.headline, report.supportingFactors.joinToString("; "), boundaryId, sourceFrame)
    }

    /** Повторный статус в рамках той же свечи не считается новым сигналом. */
    fun isNewActionable(previous: State?, next: State): Boolean {
        if (next.direction == Direction.NONE) return false
        return previous == null ||
            previous.direction != next.direction ||
            previous.boundaryId != next.boundaryId
    }
}
