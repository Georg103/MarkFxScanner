package com.markfx.scanner

/**
 * Экспериментально выделяет цветные свечные группы на скриншоте.
 * Значения close являются координатами пикселей, а не рыночными ценами.
 */
object CandleVision {
    data class Result(
        val greenBars: Int,
        val redBars: Int,
        val lastDirection: String,
        val confidence: String,
        val closes: List<Double>
    )

    private data class Column(val x: Int, val direction: Int, val minY: Int, val maxY: Int)

    fun analyze(bytes: ByteArray, width: Int, height: Int, rowStride: Int, pixelStride: Int): Result {
        if (width <= 0 || height <= 0 || rowStride <= 0 || pixelStride < 3) return emptyResult("нет данных изображения")
        val left = (width * 0.01).toInt()
        val right = (width * 0.82).toInt()
        val top = (height * 0.285).toInt()
        val bottom = (height * 0.435).toInt()
        if (bottom <= top || right <= left) return emptyResult("неверная область графика")

        val xStep = (width / 700).coerceAtLeast(1)
        val yStep = (height / 700).coerceAtLeast(1)
        val columns = ArrayList<Column>()
        var x = left
        while (x < right) {
            var red = 0
            var green = 0
            var minY = bottom
            var maxY = top
            var y = top
            while (y < bottom) {
                val index = y * rowStride + x * pixelStride
                if (index >= 0 && index + 2 < bytes.size) {
                    val r = bytes[index].toInt() and 0xff
                    val g = bytes[index + 1].toInt() and 0xff
                    val b = bytes[index + 2].toInt() and 0xff
                    if (g > 105 && g > r * 1.28 && g > b * 1.08) {
                        green++
                        minY = minOf(minY, y)
                        maxY = maxOf(maxY, y)
                    }
                    if (r > 130 && r > g * 1.28 && r > b * 1.12) {
                        red++
                        minY = minOf(minY, y)
                        maxY = maxOf(maxY, y)
                    }
                }
                y += yStep
            }
            val direction = when {
                green >= 2 && green > red * 1.25 -> 1
                red >= 2 && red > green * 1.25 -> -1
                else -> 0
            }
            if (direction != 0) columns.add(Column(x, direction, minY, maxY))
            x += xStep
        }
        if (columns.isEmpty()) return emptyResult("цветные свечи не найдены в выбранной области")

        val closes = ArrayList<Double>()
        var groupDirection = 0
        var groupLastX = -1
        var groupMinY = bottom
        var groupMaxY = top
        fun finishGroup() {
            if (groupDirection != 0) {
                val closeY = if (groupDirection > 0) groupMinY else groupMaxY
                closes.add(-closeY.toDouble())
            }
        }
        for (column in columns) {
            val sameGroup = column.direction == groupDirection && groupDirection != 0 &&
                column.x - groupLastX <= xStep * 4
            if (!sameGroup) {
                finishGroup()
                groupDirection = column.direction
                groupMinY = column.minY
                groupMaxY = column.maxY
            } else {
                groupMinY = minOf(groupMinY, column.minY)
                groupMaxY = maxOf(groupMaxY, column.maxY)
            }
            groupLastX = column.x
        }
        finishGroup()

        val greenBars = countDirectionGroups(columns, 1, xStep)
        val redBars = countDirectionGroups(columns, -1, xStep)
        val lastDirection = when (columns.lastOrNull()?.direction) {
            1 -> "последняя найденная свеча зелёная"
            -1 -> "последняя найденная свеча красная"
            else -> "направление не определено"
        }
        val confidence = if (closes.size >= 35) "низкая: расчёт по координатам свечей" else "недостаточно свечей: нужно минимум 35"
        return Result(greenBars, redBars, lastDirection, confidence, closes.takeLast(80))
    }

    private fun countDirectionGroups(columns: List<Column>, direction: Int, xStep: Int): Int {
        var count = 0
        var lastX = -1
        for (column in columns) {
            if (column.direction == direction) {
                if (lastX < 0 || column.x - lastX > xStep * 4) count++
                lastX = column.x
            } else lastX = -1
        }
        return count
    }

    private fun emptyResult(reason: String) = Result(0, 0, "не определено", reason, emptyList())
}
