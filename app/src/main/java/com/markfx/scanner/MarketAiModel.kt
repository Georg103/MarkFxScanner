package com.markfx.scanner

import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Small deterministic on-device logistic model.
 *
 * It is deliberately advisory-only: the scanner's BUY/SELL signal is not changed
 * by this model. Training uses an oldest/newest chronological holdout to avoid
 * random-shuffle leakage from adjacent candles.
 */
object MarketAiModel {
    private const val MIN_DIRECTIONAL_SAMPLES = 120
    private const val MIN_TRAIN_SAMPLES = 50
    private const val MIN_VALIDATION_SAMPLES = 20
    // Feature vectors use 35-candle windows. Leave at least 34 full samples
    // between train and validation so their input windows do not share candles.
    private const val VALIDATION_EMBARGO_SAMPLES = MarketFeatureExtractor.MIN_CANDLES - 1
    private const val EPOCHS = 500
    private const val LEARNING_RATE = 0.035
    private const val L2 = 0.002
    private const val MIN_BALANCED_ACCURACY = 0.52

    data class Prediction(
        val ready: Boolean,
        val probabilityUp: Double?,
        val probabilityDown: Double?,
        val confidence: Double?,
        val status: String,
        val validationBalancedAccuracy: Double?,
        val validationSamples: Int
    )

    private data class Row(val x: DoubleArray, val up: Boolean)
    private data class Normalizer(val means: DoubleArray, val scales: DoubleArray)
    private data class Model(val weights: DoubleArray, val bias: Double, val normalizer: Normalizer)

    fun evaluateAndPredict(
        entries: List<MarketTrainingDataset.Entry>,
        currentFeatures: List<Float>
    ): Prediction {
        if (currentFeatures.size != MarketFeatureExtractor.FEATURE_COUNT ||
            currentFeatures.any { !it.isFinite() }
        ) return notReady("Нет корректного вектора текущих признаков")

        val rows = entries.asSequence()
            .filter {
                it.features.size == MarketFeatureExtractor.FEATURE_COUNT &&
                    it.features.all(Float::isFinite) &&
                    it.outcome != MarketTrainingDataset.Outcome.FLAT
            }
            .sortedBy { it.boundaryId }
            .map {
                Row(
                    it.features.map(Float::toDouble).toDoubleArray(),
                    it.outcome == MarketTrainingDataset.Outcome.UP
                )
            }
            .toList()

        if (rows.size < MIN_DIRECTIONAL_SAMPLES) {
            return notReady("ИИ собирает примеры: ${rows.size}/$MIN_DIRECTIONAL_SAMPLES направленных исходов")
        }

        val split = (rows.size * 0.8).toInt().coerceIn(MIN_TRAIN_SAMPLES, rows.size - MIN_VALIDATION_SAMPLES)
        // Keep the newest training examples out of fitting: adjacent feature vectors
        // share most of their candle window, so the embargo spans the full 35-candle input window.
        val embargo = minOf(VALIDATION_EMBARGO_SAMPLES, split - MIN_TRAIN_SAMPLES)
        val trainRows = rows.take(split - embargo)
        val validationRows = rows.drop(split)
        if (!hasBothClasses(trainRows) || !hasBothClasses(validationRows)) {
            return notReady("Для честной проверки нужны BUY- и SELL-исходы в обучении и проверке")
        }

        val validationModel = fit(trainRows) ?: return notReady("Недостаточно разнообразных обучающих данных")
        val balancedAccuracy = balancedAccuracy(validationRows, validationModel)
        // Balanced accuracy's no-skill baseline is 50%, even when classes are imbalanced.
        val balancedBaseline = 0.5
        if (!balancedAccuracy.isFinite() || balancedAccuracy < MIN_BALANCED_ACCURACY ||
            balancedAccuracy <= balancedBaseline + 0.01
        ) {
            return Prediction(
                false, null, null, null,
                "ИИ пока не прошёл проверку: balanced accuracy ${percent(balancedAccuracy)}; сбалансированный базовый уровень ${percent(balancedBaseline)}",
                balancedAccuracy, validationRows.size
            )
        }

        // Refit on all labelled rows only after the chronological holdout passes.
        val finalModel = fit(rows) ?: return notReady("Не удалось обучить итоговую модель")
        val normalized = normalize(currentFeatures.map(Float::toDouble).toDoubleArray(), finalModel.normalizer)
        // Training uses balanced class weights; restore the observed UP/DOWN prior
        // before exposing a probability-like estimate to the UI.
        val upCount = rows.count { it.up }.toDouble()
        val downCount = rows.size - upCount
        val priorLogOdds = kotlin.math.ln(upCount / downCount)
        val probabilityUp = sigmoid(dot(finalModel.weights, normalized) + finalModel.bias + priorLogOdds)
        val probabilityDown = 1.0 - probabilityUp
        val confidence = maxOf(probabilityUp, probabilityDown)
        return Prediction(
            true,
            probabilityUp,
            probabilityDown,
            confidence,
            "Локальная ML-модель проверена на ${validationRows.size} более новых примерах; между обучением и проверкой исключено ${embargo}; balanced accuracy ${percent(balancedAccuracy)}",
            balancedAccuracy,
            validationRows.size
        )
    }

    private fun fit(rows: List<Row>): Model? {
        if (rows.isEmpty() || !hasBothClasses(rows)) return null
        val dimensions = MarketFeatureExtractor.FEATURE_COUNT
        val means = DoubleArray(dimensions) { j -> rows.map { it.x[j] }.average() }
        val scales = DoubleArray(dimensions) { j ->
            sqrt(rows.sumOf { (it.x[j] - means[j]) * (it.x[j] - means[j]) } / rows.size)
                .takeIf { it.isFinite() && it > 1e-8 } ?: 1.0
        }
        val normalizer = Normalizer(means, scales)
        val x = rows.map { normalize(it.x, normalizer) }
        val y = rows.map { if (it.up) 1.0 else 0.0 }
        val weights = DoubleArray(dimensions)
        val bias = 0.0.let { it }
        var currentBias = bias

        val upCount = rows.count { it.up }.toDouble()
        val downCount = rows.size - upCount
        // Give UP and DOWN equal total influence so a frequent class cannot dominate training.
        val upWeight = rows.size / (2.0 * upCount)
        val downWeight = rows.size / (2.0 * downCount)

        repeat(EPOCHS) {
            val gradients = DoubleArray(dimensions)
            var biasGradient = 0.0
            for (i in x.indices) {
                val classWeight = if (rows[i].up) upWeight else downWeight
                val error = (sigmoid(dot(weights, x[i]) + currentBias) - y[i]) * classWeight
                for (j in 0 until dimensions) gradients[j] += error * x[i][j]
                biasGradient += error
            }
            val rate = LEARNING_RATE / rows.size
            for (j in 0 until dimensions) {
                weights[j] -= rate * (gradients[j] + L2 * weights[j])
            }
            currentBias -= rate * biasGradient
        }
        if (weights.any { !it.isFinite() } || !currentBias.isFinite()) return null
        return Model(weights, currentBias, normalizer)
    }

    private fun balancedAccuracy(rows: List<Row>, model: Model): Double {
        var upCorrect = 0
        var upTotal = 0
        var downCorrect = 0
        var downTotal = 0
        for (row in rows) {
            val probability = sigmoid(dot(model.weights, normalize(row.x, model.normalizer)) + model.bias)
            if (row.up) {
                upTotal++
                if (probability >= 0.5) upCorrect++
            } else {
                downTotal++
                if (probability < 0.5) downCorrect++
            }
        }
        if (upTotal == 0 || downTotal == 0) return 0.0
        return (upCorrect.toDouble() / upTotal + downCorrect.toDouble() / downTotal) / 2.0
    }

    private fun hasBothClasses(rows: List<Row>) = rows.any { it.up } && rows.any { !it.up }

    private fun normalize(values: DoubleArray, normalizer: Normalizer) =
        DoubleArray(values.size) { i ->
            ((values[i] - normalizer.means[i]) / normalizer.scales[i]).coerceIn(-8.0, 8.0)
        }

    private fun dot(a: DoubleArray, b: DoubleArray): Double =
        a.indices.sumOf { a[it] * b[it] }

    private fun sigmoid(value: Double): Double {
        val safe = value.coerceIn(-30.0, 30.0)
        return 1.0 / (1.0 + exp(-safe))
    }

    private fun percent(value: Double) = "${"%.1f".format(java.util.Locale.US, value * 100)}%"

    private fun notReady(message: String) = Prediction(
        false, null, null, null, message, null, 0
    )
}
