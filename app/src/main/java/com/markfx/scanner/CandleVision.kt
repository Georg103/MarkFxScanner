package com.markfx.scanner

/** Pixel-level candle-body detector for the portrait desktop web chart.
 * Returned closes are inverted screen Y coordinates, NOT market prices.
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

        // Approximate plot bounds for the user's portrait Chrome desktop layout.
        // Browser header, trading controls and lower indicator panes are excluded.
        val left = (width * 0.01).toInt()
        val right = (width * 0.88).toInt()
        val top = (height * 0.18).toInt()
        val bottom = (height * 0.74).toInt()
        if (right <= left || bottom <= top) return emptyResult("неверная область экрана")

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
                if (runDirection != 0 && length >= 5 && length > bestRun) {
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
            if (bestRun >= 5) columns.add(CandleColumn(x, bestDirection, bestTop, bestBottom))
        }

        if (columns.isEmpty()) return emptyResult("цветные тела свечей не найдены в области графика")

        // Merge neighboring columns into candle bodies; thin EMA traces are filtered by run height.
        val candles = ArrayList<CandleColumn>()
        var lastX = -1
        var groupTop = bottom
        var groupBottom = top
        var groupDirection = 0
        var hasGroup = false

        fun finishGroup() {
            if (hasGroup) candles.add(CandleColumn(lastX, groupDirection, groupTop, groupBottom))
        }

        for (column in columns) {
            val joins = hasGroup && column.direction == groupDirection && column.x - lastX <= 4
            if (!joins) {
                finishGroup()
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
        val closes = candles.map { candle ->
            -(if (candle.direction > 0) candle.top else candle.bottom).toDouble()
        }.takeLast(120)

        val lastDirection = when (candles.lastOrNull()?.direction) {
            1 -> "последнее распознанное тело зелёное"
            -1 -> "последнее распознанное тело красное"
            else -> "последнее тело не определено"
        }
        val quality = when {
            candles.size >= 35 -> "экспериментально: тела найдены, рыночные цены не распознаны"
            candles.size >= 10 -> "низкая: найдено мало тел свечей"
            else -> "очень низкая: возможны цветовые помехи"
        }
        return Result(green, red, lastDirection, quality, closes)
    }

    private fun emptyResult(reason: String) =
        Result(0, 0, "не определено", reason, emptyList())
}
