package com.markfx.scanner

/**
 * Экспериментальный визуальный фильтр цветных объектов на графике.
 * Он не восстанавливает OHLC/цену и не подтверждает закрытие свечей.
 */
object CandleVision {
    data class Result(
        val greenBars: Int,
        val redBars: Int,
        val lastDirection: String,
        val confidence: String,
        val recentCount: Int,
        val recentTrend: String,
        val reversalStatus: String,
        val pattern: String,
        val patternDirection: String
    )

    private data class CandleColumn(val x: Int, val direction: Int, val top: Int, val bottom: Int) {
        val height: Int get() = bottom - top + 1
    }

    fun analyze(bytes: ByteArray, width: Int, height: Int, rowStride: Int, pixelStride: Int): Result {
        if (width <= 0 || height <= 0 || rowStride <= 0 || pixelStride < 4) {
            return emptyResult("нет корректного кадра")
        }

        // Приблизительная зона графика; окно сканера лучше держать за её пределами.
        val left = (width * 0.01f).toInt()
        val right = (width * 0.88f).toInt()
        val top = (height * 0.18f).toInt()
        val bottom = (height * 0.74f).toInt()
        if (right <= left || bottom <= top) return emptyResult("неверная область графика")

        val columns = ArrayList<CandleColumn>()
        for (x in left until right) {
            var best: CandleColumn? = null
            var runDirection = 0
            var runStart = -1
            var previousY = -2

            fun finishRun(endY: Int) {
                if (runDirection == 0 || runStart < 0) return
                val length = endY - runStart + 1
                // Отбрасываем короткие цветные штрихи и слишком длинные вертикальные линии.
                if (length in 8..190 && (best == null || length > best!!.height)) {
                    best = CandleColumn(x, runDirection, runStart, endY)
                }
            }

            for (y in top until bottom) {
                val index = y * rowStride + x * pixelStride
                if (index < 0 || index + 2 >= bytes.size) continue
                val r = bytes[index].toInt() and 0xff
                val g = bytes[index + 1].toInt() and 0xff
                val b = bytes[index + 2].toInt() and 0xff
                val direction = when {
                    g >= 105 && g > r * 1.32 && g > b * 1.12 -> 1
                    r >= 125 && r > g * 1.32 && r > b * 1.14 -> -1
                    else -> 0
                }

                if (direction != 0 && direction == runDirection && y == previousY + 1) {
                    previousY = y
                } else {
                    finishRun(previousY)
                    runDirection = direction
                    runStart = if (direction != 0) y else -1
                    previousY = y
                }
            }
            finishRun(previousY)
            best?.let { columns.add(it) }
        }

        if (columns.isEmpty()) return emptyResult("цветные тела не найдены")

        // Группируем только непрерывные соседние столбцы одного цвета.
        val candidates = ArrayList<CandleColumn>()
        var group = ArrayList<CandleColumn>()

        fun median(values: List<Int>): Int {
            val sorted = values.sorted()
            return sorted[sorted.size / 2]
        }

        fun finishGroup() {
            if (group.isEmpty()) return
            val objectWidth = group.size
            val heights = group.map { it.height }
            val medianHeight = median(heights)
            val medianTop = median(group.map { it.top })
            val medianBottom = median(group.map { it.bottom })
            val topSpread = group.maxOf { kotlin.math.abs(it.top - medianTop) }
            val bottomSpread = group.maxOf { kotlin.math.abs(it.bottom - medianBottom) }
            val heightSpread = group.maxOf { kotlin.math.abs(it.height - medianHeight) }
            val compactShape = topSpread <= maxOf(12, medianHeight / 2) &&
                bottomSpread <= maxOf(12, medianHeight / 2) &&
                heightSpread <= maxOf(16, medianHeight / 2)

            // Отсекаем длинные горизонтальные линии, одиночные пиксели и рыхлые объекты.
            if (objectWidth in 2..16 &&
                medianHeight in 8..190 &&
                group.size.toFloat() / objectWidth >= 0.90f &&
                compactShape
            ) {
                candidates.add(
                    CandleColumn(group.last().x, group.first().direction, medianTop, medianBottom)
                )
            }
            group = ArrayList()
        }

        for (column in columns) {
            val previous = group.lastOrNull()
            val joins = previous != null &&
                column.direction == previous.direction &&
                column.x - previous.x == 1
            if (!joins) finishGroup()
            group.add(column)
        }
        finishGroup()

        if (candidates.isEmpty()) return emptyResult("объекты отсеяны геометрическим фильтром")

        val green = candidates.count { it.direction > 0 }
        val red = candidates.count { it.direction < 0 }
        val lastDirection = when (candidates.last().direction) {
            1 -> "предположительно зелёная"
            -1 -> "предположительно красная"
            else -> "не определена"
        }

        // Баланс цветов — только описание видимых кандидатов, не прогноз следующей цены.
        val prior = candidates.dropLast(6).takeLast(5)
        val recent = candidates.dropLast(1).takeLast(5)
        val greenRecent = recent.count { it.direction > 0 }
        val redRecent = recent.count { it.direction < 0 }
        val trend = when {
            recent.size < 4 -> "недостаточно наблюдений"
            greenRecent >= redRecent + 2 -> "уклон вверх по цветам"
            redRecent >= greenRecent + 2 -> "уклон вниз по цветам"
            else -> "боковое / смешанное"
        }

        fun bias(items: List<CandleColumn>): Int {
            if (items.size < 4) return 0
            val up = items.count { it.direction > 0 }
            val down = items.count { it.direction < 0 }
            return when {
                up >= down + 2 -> 1
                down >= up + 2 -> -1
                else -> 0
            }
        }

        val oldBias = bias(prior)
        val newBias = bias(recent)
        val reversal = when {
            oldBias == 0 || newBias == 0 -> "нет подтверждения смены"
            oldBias != newBias -> "возможная смена цветового уклона"
            else -> "смена уклона не обнаружена"
        }
        val quality = when {
            candidates.size >= 25 -> "экспериментальная • проверяйте каждый объект"
            candidates.size >= 10 -> "низкая • возможны пропуски и ложные объекты"
            else -> "недостаточная • мало кандидатов"
        }
        val patternResult = detectPattern(candidates.takeLast(2))
        return Result(
            green, red, lastDirection, quality, recent.size, trend, reversal,
            patternResult.first, patternResult.second
        )
    }

    /**
     * Detects only simple body-based formations from visible colored rectangles.
     * Wicks, exact OHLC and candle close times are unavailable, so results remain tentative.
     */
    private fun detectPattern(items: List<CandleColumn>): Pair<String, String> {
        if (items.size < 2) return "Недостаточно объектов для паттерна" to "нет"

        val previous = items[items.lastIndex - 1]
        val current = items.last()
        val previousHeight = previous.height
        val currentHeight = current.height

        if (previous.direction < 0 && current.direction > 0 &&
            current.top <= previous.top && current.bottom >= previous.bottom
        ) {
            return "Возможное бычье поглощение (по видимым телам)" to "вверх"
        }
        if (previous.direction > 0 && current.direction < 0 &&
            current.top <= previous.top && current.bottom >= previous.bottom
        ) {
            return "Возможное медвежье поглощение (по видимым телам)" to "вниз"
        }
        if (current.top >= previous.top && current.bottom <= previous.bottom &&
            currentHeight < previousHeight
        ) {
            return "Возможный внутренний бар (по видимым телам)" to "нейтрально"
        }
        if (currentHeight <= 10) {
            return "Возможное малое тело; доджи не подтверждён" to "нейтрально"
        }
        return "Выраженный свечной паттерн не распознан" to "нет"
    }

    private fun emptyResult(reason: String) =
        Result(0, 0, "не определена", reason, 0, "нет данных", "нет данных",
            "Паттерн не распознан", "нет")
}