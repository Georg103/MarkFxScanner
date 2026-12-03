package com.markfx.scanner

/** Experimental detector for colored candle bodies on the portrait chart.
 * Pixel Y values are NOT market prices. A candidate is not a confirmed candle.
 */
object CandleVision {
    data class Result(
        val greenBars: Int,
        val redBars: Int,
        val lastDirection: String,
        val confidence: String,
        val closes: List<Double>
    )

    private data class CandleColumn(val x: Int, val direction: Int, val top: Int, val bottom: Int)

    fun analyze(bytes: ByteArray, width: Int, height: Int, rowStride: Int, pixelStride: Int): Result {
        if (width <= 0 || height <= 0 || rowStride <= 0 || pixelStride < 4) {
            return emptyResult("нет корректного кадра")
        }

        // Keep the chart pane only: exclude browser chrome and lower indicators.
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
                if (runDirection != 0 && length >= 6 && length > bestRun) {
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
                    g > 105 && g > r * 1.28 && g > b * 1.08 -> 1
                    r > 125 && r > g * 1.28 && r > b * 1.12 -> -1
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
            if (bestRun >= 6) columns.add(CandleColumn(x, bestDirection, bestTop, bestBottom))
        }

        if (columns.isEmpty()) return emptyResult("цветные тела не найдены")

        // Merge adjacent columns into objects, then reject one-pixel EMA traces
        // and implausibly wide overlays. This is still a visual heuristic.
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
            if (objectWidth in 2..24 && objectHeight in 6..220) {
                candles.add(CandleColumn(lastX, groupDirection, groupTop, groupBottom))
            }
        }

        for (column in columns) {
            val joins = hasGroup && column.direction == groupDirection && column.x - lastX <= 3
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

        val green = candles.count { it.direction > 0 }
        val red = candles.count { it.direction < 0 }
        val lastDirection = when (candles.lastOrNull()?.direction) {
            1 -> "предположительно зелёная"
            -1 -> "предположительно красная"
            else -> "не определена"
        }
        val quality = when {
            candles.size >= 25 -> "экспериментальная • проверяйте глазами"
            candles.size >= 10 -> "низкая • возможны пропуски и ложные объекты"
            else -> "недостаточная • свечи не подтверждены"
        }
        // Deliberately empty: screen coordinates must never be treated as prices.
        return Result(green, red, lastDirection, quality, emptyList())
    }

    private fun emptyResult(reason: String) =
        Result(0, 0, "не определена", reason, emptyList())
}
