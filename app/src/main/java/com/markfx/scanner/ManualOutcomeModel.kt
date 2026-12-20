package com.markfx.scanner

import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Learns only from outcomes explicitly marked by the user for real trades.
 * It is a separate model from next-candle direction training and never gates signals.
 */
object ManualOutcomeModel {
    private const val INPUT_COUNT = MarketFeatureExtractor.FEATURE_COUNT + 1
    private const val MIN_SAMPLES = 60
    private const val MIN_TRAIN = 40
    private const val MIN_VALIDATION = 20
    private const val VALIDATION_EMBARGO = 10
    private const val EPOCHS = 450
    private const val LEARNING_RATE = 0.03
    private const val L2 = 0.003

    data class Assessment(
        val ready: Boolean,
        val probabilityWin: Double?,
        val balancedAccuracy: Double?,
        val sampleCount: Int,
        val validationCount: Int,
        val status: String
    )

    private data class Row(val values: DoubleArray, val win: Boolean)
    private data class Model(val weights: DoubleArray, val bias: Double, val means: DoubleArray, val scales: DoubleArray)

    fun evaluate(
        entries: List<ManualTradeJournal.Entry>,
        currentFeatures: List<Float>,
        currentDirection: SignalJournal.Direction
    ): Assessment {
        val rows = entries.asSequence()
            .filter {
                (it.outcome == ManualTradeJournal.Outcome.WIN || it.outcome == ManualTradeJournal.Outcome.LOSS) &&
                    it.features.size == MarketFeatureExtractor.FEATURE_COUNT &&
                    it.features.all(Float::isFinite) &&
                    (it.direction == SignalJournal.Direction.BUY || it.direction == SignalJournal.Direction.SELL)
            }
            .sortedBy { it.signalBoundaryId }
            .map { row(it.features, it.direction, it.outcome == ManualTradeJournal.Outcome.WIN) }
            .toList()

        if (rows.size < MIN_SAMPLES) {
            return notReady(rows.size, "Нужно минимум $MIN_SAMPLES размеченных WIN/LOSS со снимками признаков")
        }
        val split = (rows.size * 0.8).toInt().coerceIn(MIN_TRAIN, rows.size - MIN_VALIDATION)
        // Signal feature windows overlap. Exclude up to 10 immediately preceding
        // examples from fitting so the holdout is less contaminated by near-duplicates.
        val embargo = minOf(VALIDATION_EMBARGO, split - MIN_TRAIN)
        val train = rows.take(split - embargo)
        val validation = rows.drop(split)
        if (!hasBothClasses(train) || !hasBothClasses(validation)) {
            return notReady(rows.size, "Для проверки нужны и WIN, и LOSS в обучающей и контрольной частях")
        }
        val validationModel = fit(train) ?: return notReady(rows.size, "Недостаточно разнообразных данных")
        val accuracy = balancedAccuracy(validation, validationModel)
        // Compare balanced accuracy with its 50% no-skill baseline, not raw class prevalence.
        val balancedBaseline = 0.5
        if (!accuracy.isFinite() || accuracy < 0.52 || accuracy <= balancedBaseline + 0.01) {
            return Assessment(
                false, null, accuracy, rows.size, validation.size,
                "Модель не прошла контроль: balanced accuracy ${percent(accuracy)}, сбалансированный базовый уровень ${percent(balancedBaseline)}"
            )
        }
        if (currentFeatures.size != MarketFeatureExtractor.FEATURE_COUNT ||
            currentFeatures.any { !it.isFinite() } ||
            (currentDirection != SignalJournal.Direction.BUY && currentDirection != SignalJournal.Direction.SELL)
        ) {
            return Assessment(
                false, null, accuracy, rows.size, validation.size,
                "Модель проверена, но сейчас нет полного снимка BUY/SELL для оценки"
            )
        }
        val finalModel = fit(rows) ?: return notReady(rows.size, "Не удалось переобучить модель на полной выборке")
        // Undo the artificial 50/50 training prior so the estimate reflects the
        // observed WIN/LOSS prevalence in the labelled journal.
        val winCount = rows.count { it.win }.toDouble()
        val lossCount = rows.size - winCount
        val priorLogOdds = kotlin.math.ln(winCount / lossCount)
        val probability = sigmoid(
            dot(finalModel.weights, normalize(row(currentFeatures, currentDirection, true).values, finalModel)) +
                finalModel.bias + priorLogOdds
        )
        return Assessment(
            true, probability, accuracy, rows.size, validation.size,
            "Проверка на ${validation.size} более новых вручную размеченных сделках; между обучением и проверкой исключено ${embargo}; balanced accuracy ${percent(accuracy)}"
        )
    }

    private fun row(features: List<Float>, direction: SignalJournal.Direction, win: Boolean): Row {
        val values = DoubleArray(INPUT_COUNT)
        features.forEachIndexed { index, value -> values[index] = value.toDouble() }
        values[INPUT_COUNT - 1] = if (direction == SignalJournal.Direction.BUY) 1.0 else -1.0
        return Row(values, win)
    }

    private fun fit(rows: List<Row>): Model? {
        if (rows.isEmpty() || !hasBothClasses(rows)) return null
        val means = DoubleArray(INPUT_COUNT) { j -> rows.map { it.values[j] }.average() }
        val scales = DoubleArray(INPUT_COUNT) { j ->
            sqrt(rows.sumOf { (it.values[j] - means[j]) * (it.values[j] - means[j]) } / rows.size)
                .takeIf { it.isFinite() && it > 1e-8 } ?: 1.0
        }
        val normalized = rows.map { normalize(it.values, means, scales) }
        val weights = DoubleArray(INPUT_COUNT)
        var bias = 0.0
        val winCount = rows.count { it.win }.toDouble()
        val lossCount = rows.size - winCount
        // Balance the training loss: wins and losses each contribute half of total weight.
        val winWeight = rows.size / (2.0 * winCount)
        val lossWeight = rows.size / (2.0 * lossCount)

        repeat(EPOCHS) {
            val gradients = DoubleArray(INPUT_COUNT)
            var biasGradient = 0.0
            for (i in normalized.indices) {
                val target = if (rows[i].win) 1.0 else 0.0
                val classWeight = if (rows[i].win) winWeight else lossWeight
                val error = (sigmoid(dot(weights, normalized[i]) + bias) - target) * classWeight
                for (j in 0 until INPUT_COUNT) gradients[j] += error * normalized[i][j]
                biasGradient += error
            }
            val rate = LEARNING_RATE / rows.size
            for (j in 0 until INPUT_COUNT) weights[j] -= rate * (gradients[j] + L2 * weights[j])
            bias -= rate * biasGradient
        }
        if (weights.any { !it.isFinite() } || !bias.isFinite()) return null
        return Model(weights, bias, means, scales)
    }

    private fun balancedAccuracy(rows: List<Row>, model: Model): Double {
        var winCorrect = 0
        var winTotal = 0
        var lossCorrect = 0
        var lossTotal = 0
        rows.forEach { row ->
            val probability = sigmoid(dot(model.weights, normalize(row.values, model)))
            if (row.win) {
                winTotal++
                if (probability >= 0.5) winCorrect++
            } else {
                lossTotal++
                if (probability < 0.5) lossCorrect++
            }
        }
        if (winTotal == 0 || lossTotal == 0) return 0.0
        return (winCorrect.toDouble() / winTotal + lossCorrect.toDouble() / lossTotal) / 2.0
    }

    private fun normalize(values: DoubleArray, model: Model) = normalize(values, model.means, model.scales)
    private fun normalize(values: DoubleArray, means: DoubleArray, scales: DoubleArray) =
        DoubleArray(INPUT_COUNT) { i -> ((values[i] - means[i]) / scales[i]).coerceIn(-8.0, 8.0) }

    private fun hasBothClasses(rows: List<Row>) = rows.any { it.win } && rows.any { !it.win }
    private fun dot(a: DoubleArray, b: DoubleArray) = a.indices.sumOf { a[it] * b[it] }
    private fun sigmoid(value: Double) = 1.0 / (1.0 + exp(-value.coerceIn(-30.0, 30.0)))
    private fun percent(value: Double) = "${"%.1f".format(java.util.Locale.US, value * 100)}%"
    private fun notReady(count: Int, reason: String) = Assessment(false, null, null, count, 0, reason)
}
