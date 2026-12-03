package com.markfx.scanner

/**
 * Экспериментальное распознавание цветных свечных столбиков на скриншоте.
 * Возвращает только количество обнаруженных цветных групп, не OHLC и не цены.
 */
object CandleVision {
    data class Result(
        val greenBars: Int,
        val redBars: Int,
        val lastDirection: String,
        val confidence: String
    )

    fun analyze(
        bytes: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int
    ): Result {
        if (width <= 0 || height <= 0 || rowStride <= 0 || pixelStride < 3) {
            return Result(0, 0, "не определено", "нет данных изображения")
        }

        // Верхняя область графика цены; исключаем нижние панели RSI/MACD.
        val left = (width * 0.01).toInt()
        val right = (width * 0.82).toInt()
        val top = (height * 0.285).toInt()
        val bottom = (height * 0.435).toInt()
        if (bottom <= top || right <= left) {
            return Result(0, 0, "не определено", "неверная область графика")
        }

        val columnDirections = ArrayList<Int>()
        val xStep = (width / 500).coerceAtLeast(1)
        val yStep = (height / 500).coerceAtLeast(1)
        var x = left
        while (x < right) {
            var red = 0
            var green = 0
            var y = top
            while (y < bottom) {
                val index = y * rowStride + x * pixelStride
                if (index >= 0 && index + 2 < bytes.size) {
                    val r = bytes[index].toInt() and 0xff
                    val g = bytes[index + 1].toInt() and 0xff
                    val b = bytes[index + 2].toInt() and 0xff
                    // Пороги отсеивают большинство серых/синих элементов интерфейса.
                    if (g > 105 && g > r * 1.28 && g > b * 1.08) green++
                    if (r > 130 && r > g * 1.28 && r > b * 1.12) red++
                }
                y += yStep
            }
            columnDirections.add(
                when {
                    green >= 2 && green > red * 1.25 -> 1
                    red >= 2 && red > green * 1.25 -> -1
                    else -> 0
                }
            )
            x += xStep
        }

        // Объединяем соседние цветные колонки в одну предполагаемую свечу.
        val minGap = 2
        var greenBars = 0
        var redBars = 0
        var activeDirection = 0
        var gap = 0
        for (direction in columnDirections) {
            if (direction == 0) {
                if (activeDirection != 0) {
                    gap++
                    if (gap > minGap) {
                        if (activeDirection > 0) greenBars++ else redBars++
                        activeDirection = 0
                        gap = 0
                    }
                }
            } else if (direction == activeDirection) {
                gap = 0
            } else {
                if (activeDirection != 0) {
                    if (activeDirection > 0) greenBars++ else redBars++
                }
                activeDirection = direction
                gap = 0
            }
        }
        if (activeDirection > 0) greenBars++ else if (activeDirection < 0) redBars++

        val direction = when {
            columnDirections.lastOrNull { it != 0 } == 1 -> "последняя свеча зелёная"
            columnDirections.lastOrNull { it != 0 } == -1 -> "последняя свеча красная"
            else -> "не определено"
        }
        val total = greenBars + redBars
        val confidence = when {
            total >= 8 -> "низкая: требуется проверка распознавания"
            total >= 3 -> "очень низкая: возможны ошибки интерфейса"
            else -> "недостаточно данных"
        }
        return Result(greenBars, redBars, direction, confidence)
    }
}
