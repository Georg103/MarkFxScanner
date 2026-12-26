package com.markfx.scanner

/**
 * Authoritative validation for the full candle lifecycle.
 *
 * A close must match the active timeframe, come from a fresh price-scale
 * calibration, remain stable across frames, and be recorded only once.
 */
class CandleLifecycleGuard(
    private val requiredStableFrames: Int = 3,
    private val maxCandidateAgeFrames: Int = 18,
    private val maxScaleAgeFrames: Int = 60
) {
    data class Candidate(
        val candle: OHLCRecognizer.Candle?,
        val stableFrames: Int,
        val sourceFrame: Int,
        val scaleFrame: Int,
        val priceScaleValidated: Boolean,
        val timeframe: String
    )

    data class Decision(
        val accepted: Boolean,
        val reason: String
    )

    private var lastBoundaryId = -1L

    init {
        require(requiredStableFrames >= 1)
        require(maxCandidateAgeFrames >= 0)
        require(maxScaleAgeFrames >= 0)
    }

    @Synchronized
    fun validate(
        boundaryId: Long,
        timerTimeframe: String,
        timerPeriodSeconds: Int,
        candidate: Candidate,
        currentFrame: Int
    ): Decision {
        if (boundaryId <= lastBoundaryId) return Decision(false, "повторный/старый boundaryId")

        val expectedPeriod = timeframeSeconds(timerTimeframe)
            ?: return Decision(false, "неизвестный таймфрейм таймера")
        if (timerPeriodSeconds != expectedPeriod) {
            return Decision(false, "период таймера не совпадает с таймфреймом")
        }
        if (!candidate.timeframe.equals(timerTimeframe, ignoreCase = true)) {
            return Decision(false, "кандидат получен для другого таймфрейма")
        }
        val candle = candidate.candle ?: return Decision(false, "нет OHLC-кандидата")
        if (candidate.stableFrames < requiredStableFrames) {
            return Decision(false, "недостаточная межкадровая стабильность")
        }
        if (!candidate.priceScaleValidated) {
            return Decision(false, "ценовая шкала не подтверждена")
        }
        if (candidate.sourceFrame < 0 || candidate.sourceFrame > currentFrame ||
            currentFrame - candidate.sourceFrame > maxCandidateAgeFrames
        ) {
            return Decision(false, "кандидат устарел или имеет неверный кадр")
        }
        if (candidate.scaleFrame < 0 || candidate.scaleFrame > candidate.sourceFrame ||
            candidate.sourceFrame - candidate.scaleFrame > maxScaleAgeFrames
        ) {
            return Decision(false, "калибровка ценовой шкалы устарела")
        }

        val direction = when (candle.direction) {
            "бычья" -> 1
            "медвежья" -> -1
            else -> 0
        }
        if (candle.open <= 0.0 || candle.high <= 0.0 ||
            candle.low <= 0.0 || candle.close <= 0.0 ||
            !OHLCRecognizer.isValidOhlc(
                candle.open, candle.high, candle.low, candle.close, direction
            )
        ) {
            return Decision(false, "нарушены числовые инварианты OHLC")
        }

        // Validation is non-consuming: downstream OHLC quality checks may
        // still reject this candle. The caller commits after history accepts it.
        return Decision(true, "проверки lifecycle пройдены")
    }

    @Synchronized
    fun markAccepted(boundaryId: Long): Boolean {
        if (boundaryId <= lastBoundaryId) return false
        lastBoundaryId = boundaryId
        return true
    }

    @Synchronized
    fun reset() {
        lastBoundaryId = -1L
    }

    private fun timeframeSeconds(value: String): Int? = when (value.uppercase()) {
        "S5" -> 5
        "S10" -> 10
        "M1" -> 60
        "M5" -> 300
        else -> null
    }
}
