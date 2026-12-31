package com.markfx.scanner

import android.graphics.Rect
import kotlin.math.abs

/**
 * Experimental OHLC recovery from chart pixels.
 *
 * Candle bodies are detected as wide horizontal same-colour runs across
 * consecutive rows. Thin vertical runs are not accepted as bodies; they are
 * checked separately as possible wicks after a body has been found.
 */
object OHLCRecognizer {
    data class Candle(
        val x: Int,
        val open: Double,
        val high: Double,
        val low: Double,
        val close: Double,
        val direction: String
    )

    data class Result(val candles: List<Candle>, val message: String, val rejected: Int)
    private data class RowRun(val y: Int, val direction: Int, val left: Int, val right: Int) {
        val center get() = (left + right) / 2
        val width get() = right - left + 1
    }
    private data class Body(val x: Int, val direction: Int, val top: Int, val bottom: Int)

    /**
     * Classifies candle-body pixels conservatively. Anti-aliased edges can be
     * much less saturated than the center, so use relative channel dominance
     * rather than requiring the strong colors seen in the middle of a body.
     * Grey, blue and near-neutral pixels remain unclassified.
     */
    internal fun colorDirection(r: Int, g: Int, b: Int): Int {
        if (r !in 0..255 || g !in 0..255 || b !in 0..255) return 0
        return when {
            g >= 90 && g - r >= 22 && g - b >= 12 -> 1
            r >= 90 && r - g >= 22 && r - b >= 12 -> -1
            else -> 0
        }
    }

    /** Проверяет числовые инварианты OHLC и согласованность направления тела. */
    internal fun isValidOhlc(open: Double, high: Double, low: Double, close: Double, direction: Int): Boolean {
        if (!open.isFinite() || !high.isFinite() || !low.isFinite() || !close.isFinite()) return false
        if (direction !in -1..1 || direction == 0) return false
        if (high < maxOf(open, close) || low > minOf(open, close) || high <= low) return false
        return if (direction > 0) close > open else close < open
    }

    fun recognize(
        bytes: ByteArray, width: Int, height: Int, rowStride: Int, pixelStride: Int,
        excludedRect: Rect?, rawLevels: List<PriceScaleReader.PriceLevel>
    ): Result {
        if (width <= 0 || height <= 0 || pixelStride < 4 || rowStride < width * pixelStride ||
            bytes.size < (height - 1) * rowStride + (width - 1) * pixelStride + 3
        ) return Result(emptyList(), "кадр некорректен", 0)

        val levels = PriceScaleReader.validatedLevels(rawLevels)
        if (levels.size < 2) return Result(emptyList(), "шкала не откалибрована", 0)

        // Анализируем только полотно графика, исключая правую цветную шкалу BUY/SELL.
        val left = (width * 0.25f).toInt()
        val right = (width * 0.62f).toInt()
        val top = (height * 0.18f).toInt()
        val bottom = (height * 0.78f).toInt()

        fun directionAt(x: Int, y: Int): Int {
            if (x !in left until right || y !in top until bottom) return 0
            if (excludedRect != null && x >= excludedRect.left && x < excludedRect.right &&
                y >= excludedRect.top && y < excludedRect.bottom) return 0
            val i = y * rowStride + x * pixelStride
            val r = bytes[i].toInt() and 255
            val g = bytes[i + 1].toInt() and 255
            val b = bytes[i + 2].toInt() and 255
            return colorDirection(r, g, b)
        }

        // A body is wide on the same scan row. A narrow wick alone cannot pass.
        val runs = ArrayList<RowRun>()
        for (y in top until bottom) {
            var x = left
            while (x < right) {
                val direction = directionAt(x, y)
                if (direction == 0) { x++; continue }
                val start = x
                var lastColoredX = x
                var neutralGap = 0
                x++
                while (x < right) {
                    val nextDirection = directionAt(x, y)
                    when {
                        nextDirection == direction -> {
                            lastColoredX = x
                            neutralGap = 0
                            x++
                        }
                        nextDirection == 0 && neutralGap == 0 &&
                            x + 1 < right && directionAt(x + 1, y) == direction &&
                            y > top && y + 1 < bottom &&
                            directionAt(x, y - 1) == direction &&
                            directionAt(x, y + 1) == direction -> {
                            // Bridge only an isolated neutral pixel inside a body:
                            // same-colour pixels immediately above and below prove
                            // vertical continuity. A full-height one-pixel space
                            // between two candles must remain a real separator.
                            neutralGap = 1
                            x++
                        }
                        else -> break
                    }
                }
                val widthRun = lastColoredX - start + 1
                if (widthRun in 3..22) runs.add(RowRun(y, direction, start, lastColoredX))
                x = maxOf(x, lastColoredX + 1)
            }
        }

        val bodies = mutableListOf<Body>()
        // Runs are emitted in ascending Y order. Expire clusters after two rows,
        // avoiding repeated scans of every remaining run on large phone screenshots.
        data class ActiveBody(
            val seed: RowRun,
            val ys: MutableList<Int> = mutableListOf(seed.y),
            val centers: MutableList<Int> = mutableListOf(seed.center),
            var lastY: Int = seed.y,
            var minX: Int = seed.left,
            var maxX: Int = seed.right
        )
        val active = mutableListOf<ActiveBody>()

        fun finishBody(cluster: ActiveBody) {
            val ys = cluster.ys
            val bodyHeight = ys.last() - ys.first() + 1
            val fill = ys.size.toFloat() / bodyHeight
            val centers = cluster.centers.sorted()
            val centerX = centers[centers.size / 2]
            if (bodyHeight in 9..160 && fill >= 0.75f &&
                (cluster.maxX - cluster.minX + 1) in 3..22
            ) {
                bodies.add(Body(centerX, cluster.seed.direction, ys.first(), ys.last()))
            }
        }

        for (candidate in runs) {
            val expired = active.filter { candidate.y - it.lastY > 2 }
            expired.forEach(::finishBody)
            active.removeAll { it in expired }

            val match = active.firstOrNull { cluster ->
                val seed = cluster.seed
                if (candidate.direction != seed.direction || candidate.y - cluster.lastY !in 1..2) {
                    false
                } else {
                    // Preserve seed alignment/overlap so adjacent candles do not merge.
                    val overlap = minOf(seed.right, candidate.right) - maxOf(seed.left, candidate.left) + 1
                    val minWidth = minOf(seed.width, candidate.width)
                    abs(candidate.center - seed.center) <= 3 &&
                        overlap >= maxOf(2, (minWidth * 0.45f).toInt())
                }
            }
            if (match == null) {
                active.add(ActiveBody(candidate))
            } else {
                match.ys.add(candidate.y)
                match.centers.add(candidate.center)
                match.lastY = candidate.y
                match.minX = minOf(match.minX, candidate.left)
                match.maxX = maxOf(match.maxX, candidate.right)
            }
        }
        active.forEach(::finishBody)

        var rejected = 0
        val candles = bodies.distinctBy { it.x / 2 to it.top / 3 }.mapNotNull { body ->
            val x = body.x.coerceIn(left, right - 1)
            // Центр тела иногда попадает на антиалиасинг/пустой пиксель.
            // Проверяем узкую центральную полосу, но не расширяем её до соседней свечи.
            fun wickEnd(from: Int, step: Int, scanX: Int): Int? {
                var y = from
                var last: Int? = null
                var run = 0
                var leadingGap = 0
                while (y in top until bottom && abs(y - from) <= 260) {
                    if (directionAt(scanX, y) == body.direction) {
                        run++
                        last = y
                    } else if (run > 0) {
                        // A wick must be one continuous segment attached to the body.
                        break
                    } else {
                        // Allow at most one anti-aliased/transparent pixel at the join.
                        // Never search farther up/down: another candle or chart marker
                        // must not be mistaken for this candle's wick.
                        leadingGap++
                        if (leadingGap > 1) return null
                    }
                    y += step
                }
                return if (run >= 2) last else null
            }

            val wickXs = (x - 2..x + 2).filter { it in left until right }
            // У свечи может не быть одной из теней. В таком случае экстремум
            // совпадает с краем тела: отсутствие цветного продолжения не делает
            // само тело недействительным и не должно выбрасывать всю свечу.
            // Отсутствующая тень — нормальная форма свечи, а не ошибка распознавания.
            // Если цветная тень не найдена, край тела сам задаёт High/Low.
            val upperWickY = wickXs.mapNotNull { wickEnd(body.top - 1, -1, it) }.minOrNull()
            val lowerWickY = wickXs.mapNotNull { wickEnd(body.bottom + 1, 1, it) }.maxOrNull()
            val highY = upperWickY ?: body.top
            val lowY = lowerWickY ?: body.bottom
            val openY = if (body.direction > 0) body.bottom else body.top
            val closeY = if (body.direction > 0) body.top else body.bottom
            val open = PriceScaleReader.priceAtY(openY.toFloat(), levels)
            val high = PriceScaleReader.priceAtY(highY.toFloat(), levels)
            val low = PriceScaleReader.priceAtY(lowY.toFloat(), levels)
            val close = PriceScaleReader.priceAtY(closeY.toFloat(), levels)
            if (open == null || high == null || low == null || close == null ||
                !isValidOhlc(open, high, low, close, body.direction)
            ) {
                rejected++
                null
            } else Candle(x, open, high, low, close,
                if (body.direction > 0) "бычья" else "медвежья")
        }

        val message = when {
            candles.isNotEmpty() -> "экспериментально восстановлено OHLC: ${candles.size}; нужна сверка"
            rejected > 0 -> "широкие тела найдены, но тени или цены не прошли проверку"
            runs.isNotEmpty() -> "цветные участки найдены, но геометрия тела не подтверждена"
            else -> "горизонтальные тела свечей не найдены"
        }
        return Result(candles, message, rejected)
    }
}
