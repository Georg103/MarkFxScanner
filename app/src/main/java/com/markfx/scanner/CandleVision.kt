package com.markfx.scanner

/**
 * Экспериментальное распознавание цветных тел свечей по изображению экрана.
 * Координаты пикселей не являются рыночными ценами и не используются для RSI/EMA/MACD.
 */
object CandleVision {
    data class Result(
        val greenBars: Int,
        val redBars: Int,
        val lastDirection: String,
        val confidence: String,
        val recentCount: Int,
        val recentTrend: String,
        val reversalStatus: String
    )

    private data class CandleColumn(val x: Int, val direction: Int, val top: Int, val bottom: Int)

    fun analyze(bytes: ByteArray, width: Int, height: Int, rowStride: Int, pixelStride: Int): Result {
        if (width <= 0 || height <= 0 || rowStride <= 0 || pixelStride < 4) {
            return emptyResult("нет корректного кадра")
        }

        // Область графика: исключаем верхнюю панель браузера и нижние индикаторы.
        val left = (width * 0.01f).toInt()
        val right = (width * 0.88f).toInt()
        val top = (height * 0.18f).toInt()
        val bottom = (height * 0.74f).toInt()
        if (right <= left || bottom <= top) return emptyResult("неверная область графика")

        val columns = ArrayList<CandleColumn>()
        for (x in left until right) {
            var bestDirection = 0
            var bestTop = bottom
            var bestBottom = top
            var bestRun = 0
            var runDirection = 0
            var runStart = -1
            var previousY = -2

            fun finishRun(endY: Int) {
                val length = endY - runStart + 1
                // Отбрасываем тонкие линии индикаторов и одиночные шумовые пиксели.
                if (runDirection != 0 && length >= 8 && length > bestRun) {
                    bestRun = length
                    bestDirection = runDirection
                    bestTop = runStart
                    bestBottom = endY
                }
            }

            for (y in top until bottom) {
                val index = y * rowStride + x * pixelStride
                if (index < 0 || index + 2 >= bytes.size) continue
                val r = bytes[index].toInt() and 0xff
                val g = bytes[index + 1].toInt() and 0xff
                val b = bytes[index + 2].toInt() and 0xff
                val direction = when {
                    g > 105 && g > r * 1.30 && g > b * 1.10 -> 1
                    r > 125 && r > g * 1.30 && r > b * 1.12 -> -1
                    else -> 0
                }
                if (direction == runDirection && direction != 0 && y == previousY + 1) {
                    previousY = y
                } else {
                    if (runDirection != 0) finishRun(previousY)
                    runDirection = direction
                    runStart = if (direction != 0) y else -1
                    previousY = y
                }
            }
            if (runDirection != 0) finishRun(previousY)
            if (bestRun >= 8) columns.add(CandleColumn(x, bestDirection, bestTop, bestBottom))
        }

        if (columns.isEmpty()) return emptyResult("цветные тела не найдены")

        // Объединяем только соседние столбцы одного цвета. Широкие полосы отсекаем.
        val candles = ArrayList<CandleColumn>()
        var firstX = -1
        var lastX = -1
        var groupTop = bottom
        var groupBottom = top
        var groupDirection = 0
        var hasGroup = false

        fun finishGroup() {
            if (!hasGroup) return
            val objectWidth = lastX - firstX + 1
            val objectHeight = groupBottom - groupTop + 1
            if (objectWidth in 2..18 && objectHeight in 8..260) {
                candles.add(CandleColumn(lastX, groupDirection, groupTop, groupBottom))
            }
        }

        for (column in columns) {
            val joins = hasGroup && column.direction == groupDirection && column.x - lastX <= 2
            if (!joins) {
                finishGroup()
                firstX = column.x
                groupDirection = column.direction
                groupTop = column.top
                groupBottom = column.bottom
                hasGroup = true
            } else {
                groupTop = minOf(groupTop, column.top)
                groupBottom = maxOf(groupBottom, column.bottom)
            }
            lastX = column.x
        }
        finishGroup()

        if (candles.isEmpty()) return emptyResult("кандидаты не прошли фильтр формы")

        val green = candles.count { it.direction > 0 }
        val red = candles.count { it.direction < 0 }
        // Последняя видимая группа считается текущей только как визуальное предположение.
        val lastDirection = when (candles.last().direction) {
            1 -> "предположительно зелёная"
            -1 -> "предположительно красная"
            else -> "не определена"
        }
        // Короткие соседние выборки показывают изменение цветового баланса,
        // но не предсказывают следующую цену и не подтверждают закрытие свечей.
        val prior = candles.dropLast(6).takeLast(5)
        val recent = candles.dropLast(1).takeLast(5)
        val greenRecent = recent.count { it.direction > 0 }
        val redRecent = recent.count { it.direction < 0 }
        val trend = when {
            recent.size < 4 -> "недостаточно наблюдений"
            greenRecent >= redRecent + 2 -> "уклон вверх по цветам"
            redRecent >= greenRecent + 2 -> "уклон вниз по цветам"
            else -> "боковое / смешанное"
        }
        fun bias(items: List<CandleColumn>): Int {
            val up = items.count { it.direction > 0 }
            val down = items.count { it.direction < 0 }
            return when {
                items.size < 4 -> 0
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
            candles.size >= 25 -> "экспериментальная • сверяйте с графиком"
            candles.size >= 10 -> "низкая • возможны пропуски и ложные объекты"
            else -> "недостаточная • свечи не подтверждены"
        }
        return Result(green, red, lastDirection, quality, recent.size, trend, reversal)
    }

    private fun emptyResult(reason: String) =
        Result(0, 0, "не определена", reason, 0, "нет данных", "нет данных")
}
