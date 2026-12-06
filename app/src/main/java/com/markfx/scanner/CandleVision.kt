package com.markfx.scanner

import android.graphics.Rect

/**
 * Экспериментальный анализ видимых цветных тел на скриншоте.
 * Не восстанавливает OHLC, тени, цену или факт закрытия свечи.
 */
object CandleVision {
    data class Result(
        val greenBars: Int,
        val redBars: Int,
        val lastDirection: String,
        val confidence: String,
        val recentCount: Int,
        val recentTrend: String,
        val signalStrength: String,
        val reversalStatus: String,
        val pattern: String,
        val patternDirection: String,
        val visualCloses: List<Double>,
        val bodyCandidates: Int,
        val wickCandidates: Int,
        val wickSummary: String,
        val volatilityStatus: String,
        val bodyHeightSpread: String
    )

    private data class Column(val x: Int, val direction: Int, val top: Int, val bottom: Int) {
        val height: Int get() = bottom - top + 1
        // Approximate candle close in screen coordinates; green closes at top, red at bottom.
        val closeY: Int get() = if (direction > 0) top else bottom
    }

    fun analyze(bytes: ByteArray, width: Int, height: Int, rowStride: Int, pixelStride: Int, excludedRect: Rect? = null): Result {
        if (width <= 0 || height <= 0 || rowStride < width * pixelStride || pixelStride < 4 ||
            bytes.size < (height - 1) * rowStride + (width - 1) * pixelStride + 3
        ) return emptyResult("кадр неполный или некорректный")

        // Фиксированная предварительная зона графика; требует проверки на конкретном масштабе экрана.
        // Исключаем левую панель сканера и правую шкалу настроения/сделки.
        // В портретном макете график занимает примерно X=25–69% кадра.
        val left = (width * 0.25f).toInt()
        val right = (width * 0.62f).toInt()
        val top = (height * 0.18f).toInt()
        val bottom = (height * 0.74f).toInt()
        if (right <= left || bottom <= top) return emptyResult("неверная область графика")

        val columns = ArrayList<Column>()
        for (x in left until right) {
            var best: Column? = null
            var runDirection = 0
            var runStart = -1
            var previousY = -2

            fun finishRun(endY: Int) {
                if (runDirection == 0 || runStart < 0 || endY < runStart) return
                val length = endY - runStart + 1
                if (length in 7..180 && (best == null || length > best!!.height)) {
                    best = Column(x, runDirection, runStart, endY)
                }
            }

            for (y in top until bottom) {
                // Маскируем только пиксели панели: остальная часть той же свечи остаётся видимой.
                val coveredByOverlay = excludedRect != null &&
                    x >= excludedRect.left && x < excludedRect.right &&
                    y >= excludedRect.top && y < excludedRect.bottom
                val index = y * rowStride + x * pixelStride
                val r = bytes[index].toInt() and 0xff
                val g = bytes[index + 1].toInt() and 0xff
                val b = bytes[index + 2].toInt() and 0xff
                val direction = if (coveredByOverlay) 0 else when {
                    g >= 100 && g - r >= 35 && g - b >= 20 -> 1
                    r >= 115 && r - g >= 38 && r - b >= 25 -> -1
                    else -> 0
                }
                if (direction != 0 && direction == runDirection && y == previousY + 1) {
                    previousY = y
                } else {
                    finishRun(previousY)
                    runDirection = direction
                    runStart = if (direction == 0) -1 else y
                    previousY = y
                }
            }
            finishRun(previousY)
            best?.let { columns.add(it) }
        }
        if (columns.isEmpty()) return emptyResult("цветные тела не найдены")

        val candidates = ArrayList<Column>()
        var group = ArrayList<Column>()

        fun median(values: List<Int>): Int {
            val sorted = values.sorted()
            return sorted[sorted.size / 2]
        }

        fun finishGroup() {
            if (group.isEmpty()) return
            val span = group.last().x - group.first().x + 1
            val fillRatio = group.size.toFloat() / span.toFloat()
            val medianHeight = median(group.map { it.height })
            val medianTop = median(group.map { it.top })
            val medianBottom = median(group.map { it.bottom })
            val topSpread = group.maxOf { kotlin.math.abs(it.top - medianTop) }
            val bottomSpread = group.maxOf { kotlin.math.abs(it.bottom - medianBottom) }
            val heightSpread = group.maxOf { kotlin.math.abs(it.height - medianHeight) }
            val stableShape = topSpread <= maxOf(10, medianHeight / 3) &&
                bottomSpread <= maxOf(10, medianHeight / 3) &&
                heightSpread <= maxOf(12, medianHeight / 3)

            // Группируем соседние вертикальные срезы одного цветного тела-кандидата.
            // Это ещё не полноценная свеча: тени и OHLC требуют отдельной проверки.
            // Отсекаем тонкие/разреженные цветные фрагменты: свечное тело
            // должно занимать несколько соседних колонок и иметь плотную заливку.
            // Это консервативный фильтр кандидатов, а не доказательство свечи.
            if (span in 3..22 && fillRatio >= 0.82f &&
                medianHeight in 9..160 && stableShape &&
                topSpread <= maxOf(8, medianHeight / 4) &&
                bottomSpread <= maxOf(8, medianHeight / 4)
            ) {
                candidates.add(
                    Column(median(group.map { it.x }), group.first().direction, medianTop, medianBottom)
                )
            }
            group = ArrayList()
        }

        for (column in columns) {
            val previous = group.lastOrNull()
            val gap = if (previous == null) 0 else column.x - previous.x
            val sameObject = previous != null &&
                column.direction == previous.direction &&
                gap in 1..3 &&
                kotlin.math.abs(column.top - previous.top) <= 35 &&
                kotlin.math.abs(column.bottom - previous.bottom) <= 35
            if (!sameObject) finishGroup()
            group.add(column)
        }
        finishGroup()

        if (candidates.isEmpty()) return emptyResult("объекты не прошли геометрическую проверку")

        val green = candidates.count { it.direction > 0 }
        val red = candidates.count { it.direction < 0 }
        val lastDirection = if (candidates.last().direction > 0) "предположительно зелёная" else "предположительно красная"
        val recent = candidates.dropLast(1).takeLast(5)
        val prior = candidates.dropLast(6).takeLast(5)

        fun bias(items: List<Column>): Int {
            if (items.size < 4) return 0
            val up = items.count { it.direction > 0 }
            val down = items.count { it.direction < 0 }
            return when {
                up >= down + 2 -> 1
                down >= up + 2 -> -1
                else -> 0
            }
        }

        val recentBias = bias(recent)
        // Не показываем даже предварительный уклон, если найдено слишком мало объектов.
        // Количество кандидатов само по себе не доказывает, что это настоящие свечи.
        val enoughCandidatesForVisualRead = candidates.size >= 10
        val trend = when {
            !enoughCandidatesForVisualRead -> "недостаточно подтверждённых визуальных объектов"
            recent.size < 4 -> "недостаточно наблюдений"
            recentBias > 0 -> "уклон вверх по цветам"
            recentBias < 0 -> "уклон вниз по цветам"
            else -> "боковое / смешанное"
        }
        // Сила — только мера согласованности цветов последних кандидатов,
        // а не вероятность прибыльной сделки и не прогноз движения цены.
        val upRecent = recent.count { it.direction > 0 }
        val downRecent = recent.count { it.direction < 0 }
        val directionalDifference = kotlin.math.abs(upRecent - downRecent)
        val signalStrength = when {
            !enoughCandidatesForVisualRead || recent.size < 4 || recentBias == 0 -> "не определена"
            directionalDifference >= 4 -> "сильная визуальная согласованность"
            directionalDifference >= 3 -> "умеренная визуальная согласованность"
            else -> "слабая визуальная согласованность"
        }
        val oldBias = bias(prior)
        val reversal = when {
            oldBias == 0 || recentBias == 0 -> "нет подтверждения смены"
            oldBias != recentBias -> "возможная смена цветового уклона"
            else -> "смена уклона не обнаружена"
        }
        val quality = when {
            candidates.size >= 25 -> "экспериментальная • кандидаты не подтверждены как свечи"
            candidates.size >= 10 -> "низкая • возможны пропуски и посторонние объекты"
            else -> "недостаточная • направление скрыто до накопления объектов"
        }
        val pattern = detectPattern(candidates.takeLast(2), width)
        val visualCloses = candidates.map { -it.closeY.toDouble() }
        val wickHits = candidates.count { candidate ->
            hasWickNearBody(bytes, width, height, rowStride, pixelStride, candidate, excludedRect, top, bottom)
        }
        val wickSummary = when {
            candidates.size < 3 -> "мало объектов для оценки теней"
            wickHits == 0 -> "тени не найдены или неразличимы на скриншоте"
            else -> "возможные тонкие линии рядом с телами: $wickHits из ${candidates.size}; требуется визуальная проверка"
        }
        // Разброс высоты видимых тел в одном кадре — предварительная диагностика, не ATR.
        val heights = candidates.takeLast(12).map { it.height }.sorted()
        val medianBodyHeight = heights[heights.size / 2]
        val minBodyHeight = heights.first()
        val maxBodyHeight = heights.last()
        val deviations = heights.map { kotlin.math.abs(it - medianBodyHeight) }.sorted()
        val medianAbsoluteDeviation = deviations[deviations.size / 2]
        val robustSpread = medianAbsoluteDeviation.toFloat() / medianBodyHeight.coerceAtLeast(1)
        val bodyHeightSpread = "мин. ${minBodyHeight}px • медиана ${medianBodyHeight}px • макс. ${maxBodyHeight}px • MAD ${medianAbsoluteDeviation}px"
        // Это разброс размеров тел-кандидатов на всём видимом графике, не текущая волатильность.
        // MAD устойчивее к одному случайному крупному объекту, чем разница max-min.
        val volatilityStatus = when {
            heights.size < 7 -> "мало объектов для оценки разброса"
            robustSpread >= 0.50f -> "сильный разброс размеров тел — проверь график"
            robustSpread >= 0.25f -> "умеренный разброс размеров тел"
            else -> "разброс размеров тел небольшой"
        }
        return Result(green, red, lastDirection, quality, recent.size, trend, signalStrength, reversal, pattern.first, pattern.second, visualCloses, candidates.size, wickHits, wickSummary, volatilityStatus, bodyHeightSpread)
    }

    private fun hasWickNearBody(
        bytes: ByteArray, width: Int, height: Int, rowStride: Int, pixelStride: Int,
        body: Column, excludedRect: Rect?, chartTop: Int, chartBottom: Int
    ): Boolean {
        val x = body.x.coerceIn(0, width - 1)
        fun isLinePixel(y: Int): Boolean {
            if (y !in chartTop until chartBottom || y !in 0 until height) return false
            if (excludedRect != null && x >= excludedRect.left && x < excludedRect.right &&
                y >= excludedRect.top && y < excludedRect.bottom
            ) return false
            val index = y * rowStride + x * pixelStride
            if (index < 0 || index + 2 >= bytes.size) return false
            val r = bytes[index].toInt() and 0xff
            val g = bytes[index + 1].toInt() and 0xff
            val b = bytes[index + 2].toInt() and 0xff
            val max = maxOf(r, g, b)
            val min = minOf(r, g, b)
            val colored = (g >= 100 && g - r >= 35 && g - b >= 20) ||
                (r >= 115 && r - g >= 38 && r - b >= 25)
            val neutral = max - min <= 32 && max in 55..220
            return colored || neutral
        }
        fun hasShortSegment(from: Int, step: Int): Boolean {
            var run = 0
            var y = from
            repeat(25) {
                if (y !in chartTop until chartBottom) return false
                if (isLinePixel(y)) {
                    run++
                    if (run >= 2) return true
                } else if (run > 0) {
                    return false
                }
                y += step
            }
            return false
        }
        return hasShortSegment(body.top - 1, -1) || hasShortSegment(body.bottom + 1, 1)
    }

    private fun detectPattern(items: List<Column>, screenWidth: Int): Pair<String, String> {
        if (items.size < 2) return "Недостаточно объектов для паттерна" to "нет"
        val previous = items[items.lastIndex - 1]
        val current = items.last()
        // Если объекты далеко друг от друга, нельзя считать их соседними свечами.
        if (current.x - previous.x > screenWidth * 0.12f) {
            return "Паттерн не оценён: объекты не соседние" to "нет"
        }
        if (previous.direction < 0 && current.direction > 0 &&
            current.top <= previous.top && current.bottom >= previous.bottom
        ) return "Возможное бычье поглощение (по видимым телам)" to "вверх"
        if (previous.direction > 0 && current.direction < 0 &&
            current.top <= previous.top && current.bottom >= previous.bottom
        ) return "Возможное медвежье поглощение (по видимым телам)" to "вниз"
        if (current.top >= previous.top && current.bottom <= previous.bottom &&
            current.height < previous.height
        ) return "Возможный внутренний бар (по видимым телам)" to "нейтрально"
        if (current.height <= 10) return "Возможное малое тело; доджи не подтверждён" to "нейтрально"
        return "Выраженный свечной паттерн не распознан" to "нет"
    }

    private fun emptyResult(reason: String) = Result(
        0, 0, "не определена", reason, 0, "нет данных", "не определена", "нет данных",
        "Паттерн не распознан", "нет", emptyList(), 0, 0, "нет данных", "недостаточно объектов", "нет данных"
    )
}
