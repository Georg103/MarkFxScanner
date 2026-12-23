package com.markfx.scanner

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Scale-independent market feature extraction for the future on-device model.
 *
 * This class does not predict a trade. It converts validated closed OHLC candles
 * into a deterministic numeric vector that can later be used for training/inference.
 */
object MarketFeatureExtractor {
    const val FEATURE_COUNT = 17
    const val MIN_CANDLES = 35

    data class Snapshot(
        val candleCount: Int,
        val ready: Boolean,
        val features: FloatArray,
        val names: List<String>,
        val summary: String
    ) {
        fun featureMap(): Map<String, Float> = names.zip(features.toList()).toMap()
    }

    private val featureNames = listOf(
        "return_1", "return_3", "return_5", "return_10",
        "ema_gap_atr", "macd_hist_atr", "rsi_centered",
        "atr_percent", "volatility_10", "trend_efficiency_10",
        "body_ratio", "upper_wick_ratio", "lower_wick_ratio",
        "bullish_ratio_10", "bearish_ratio_10",
        "range_expansion", "close_location"
    )

    fun extract(entries: List<ClosedCandleHistory.Entry>): Snapshot {
        // Never build one feature vector from candles on both sides of a capture gap.
        // Keep only the newest continuous suffix; older valid candles remain available
        // for history display but must not contaminate the current model input.
        val candidates = entries.toList().takeLast(200)
        val lastGap = (0 until (candidates.size - 1)).lastOrNull { index ->
            candidates[index + 1].boundaryId != candidates[index].boundaryId + 1L
        }
        val continuous = if (lastGap == null) candidates else candidates.drop(lastGap + 1)
        val candles = continuous.map { it.candle }
        if (candles.size < MIN_CANDLES || candles.any { !valid(it) }) {
            return Snapshot(
                candles.size, false, FloatArray(FEATURE_COUNT), featureNames,
                "Недостаточно непрерывных проверенных OHLC: ${candles.size}/$MIN_CANDLES"
            )
        }

        val closes = candles.map { it.close }
        val technical = TechnicalAnalysis.analyze(closes)
        val last = candles.last()
        val atr = averageTrueRange(candles, 14).coerceAtLeast(abs(last.close) * 1e-9)
        val returns = (1..10).map { period ->
            val previous = closes[closes.lastIndex - period]
            (last.close / previous - 1.0).coerceIn(-1.0, 1.0)
        }
        val logReturns = (1 until closes.size).toList().takeLast(10).map { i ->
            ln(closes[i] / closes[i - 1])
        }
        val volatility = if (logReturns.isEmpty()) 0.0 else {
            val mean = logReturns.average()
            sqrt(logReturns.sumOf { (it - mean) * (it - mean) } / logReturns.size)
        }
        val netMove = abs(closes.last() - closes[closes.lastIndex - 10])
        val pathMove = (closes.lastIndex - 9 until closes.lastIndex + 1)
            .sumOf { i -> abs(closes[i] - closes[i - 1]) }
            .coerceAtLeast(1e-12)
        val recent = candles.takeLast(10)
        val bullish = recent.count { it.close > it.open } / 10.0
        val bearish = recent.count { it.close < it.open } / 10.0
        val candleRange = (last.high - last.low).coerceAtLeast(1e-12)
        val body = abs(last.close - last.open)
        val upperWick = last.high - maxOf(last.open, last.close)
        val lowerWick = minOf(last.open, last.close) - last.low
        val priorRanges = candles.dropLast(1).takeLast(14)
            .map { it.high - it.low }.sorted()
        val averageRange = when {
            priorRanges.isEmpty() -> 1e-12
            priorRanges.size % 2 == 0 ->
                (priorRanges[priorRanges.size / 2 - 1] + priorRanges[priorRanges.size / 2]) / 2.0
            else -> priorRanges[priorRanges.size / 2]
        }.coerceAtLeast(1e-12)
        val closeLocation = ((last.close - last.low) / candleRange).coerceIn(0.0, 1.0)

        val values = doubleArrayOf(
            returns[0], returns[2], returns[4], returns[9],
            ((technical.ema9 ?: last.close) - (technical.ema21 ?: last.close)) / atr,
            (technical.macdHistogram ?: 0.0) / atr,
            ((technical.rsi14 ?: 50.0) - 50.0) / 50.0,
            atr / abs(last.close).coerceAtLeast(1e-12),
            volatility,
            (netMove / pathMove).coerceIn(0.0, 1.0),
            body / candleRange,
            upperWick / candleRange,
            lowerWick / candleRange,
            bullish, bearish,
            (candleRange / averageRange).coerceIn(0.0, 5.0) / 5.0,
            closeLocation
        )
        val vector = values.map { value ->
            value.takeIf { it.isFinite() }?.coerceIn(-5.0, 5.0)?.toFloat() ?: 0f
        }.toFloatArray()

        return Snapshot(
            candleCount = candles.size,
            ready = true,
            features = vector,
            names = featureNames,
            summary = "Признаки рынка рассчитаны: ${candles.size} OHLC • вектор $FEATURE_COUNT"
        )
    }

    private fun valid(candle: OHLCRecognizer.Candle): Boolean {
        val direction = when (candle.direction) {
            "бычья" -> 1
            "медвежья" -> -1
            else -> 0
        }
        return candle.open > 0.0 && candle.high > 0.0 &&
            candle.low > 0.0 && candle.close > 0.0 &&
            OHLCRecognizer.isValidOhlc(
                candle.open, candle.high, candle.low, candle.close, direction
            )
    }

    private fun averageTrueRange(
        candles: List<OHLCRecognizer.Candle>,
        period: Int
    ): Double {
        val ranges = candles.indices.map { index ->
            val candle = candles[index]
            if (index == 0) candle.high - candle.low else {
                val previousClose = candles[index - 1].close
                maxOf(
                    candle.high - candle.low,
                    abs(candle.high - previousClose),
                    abs(candle.low - previousClose)
                )
            }
        }
        return ranges.takeLast(period).average()
    }
}
