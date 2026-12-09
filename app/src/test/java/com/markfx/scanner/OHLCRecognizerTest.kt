package com.markfx.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OHLCRecognizerTest {
    private val width = 200
    private val height = 200
    private val pixelStride = 4
    private val rowStride = width * pixelStride
    private val levels = listOf(
        PriceScaleReader.PriceLevel(1.1200, 40f, "1.1200", 190f),
        PriceScaleReader.PriceLevel(1.0900, 140f, "1.0900", 190f)
    )

    private fun frame(): ByteArray = ByteArray(height * rowStride)

    private fun paint(bytes: ByteArray, x: Int, y: Int, direction: Int) {
        val i = y * rowStride + x * pixelStride
        if (direction > 0) {
            bytes[i] = 20
            bytes[i + 1] = 180.toByte()
            bytes[i + 2] = 40
        } else {
            bytes[i] = 190.toByte()
            bytes[i + 1] = 20
            bytes[i + 2] = 20
        }
        bytes[i + 3] = 255.toByte()
    }

    private fun drawCandle(bytes: ByteArray, centerX: Int, direction: Int) {
        // Тело шириной 5 px и высотой 21 px.
        for (y in 80..100) for (x in centerX - 2..centerX + 2) paint(bytes, x, y, direction)
        // Тонкие вертикальные тени — по одной линии, отдельно от тела.
        for (y in 70..79) paint(bytes, centerX, y, direction)
        for (y in 101..110) paint(bytes, centerX, y, direction)
    }

    @Test
    fun recognizesBullishCandleFromSyntheticPixels() {
        val bytes = frame()
        drawCandle(bytes, 80, 1)

        val result = OHLCRecognizer.recognize(
            bytes, width, height, rowStride, pixelStride, null, levels
        )

        assertEquals(1, result.candles.size)
        val candle = result.candles.single()
        assertEquals("бычья", candle.direction)
        assertTrue(candle.high > candle.close)
        assertTrue(candle.close > candle.open)
        assertTrue(candle.open > candle.low)
    }

    @Test
    fun recognizesBearishCandleFromSyntheticPixels() {
        val bytes = frame()
        drawCandle(bytes, 80, -1)

        val result = OHLCRecognizer.recognize(
            bytes, width, height, rowStride, pixelStride, null, levels
        )

        assertEquals(1, result.candles.size)
        val candle = result.candles.single()
        assertEquals("медвежья", candle.direction)
        assertTrue(candle.high > candle.open)
        assertTrue(candle.open > candle.close)
        assertTrue(candle.close > candle.low)
    }

    @Test
    fun recognizesCandleWithoutUpperWick() {
        val bytes = frame()
        for (y in 80..100) for (x in 78..82) paint(bytes, x, y, 1)
        for (y in 101..110) paint(bytes, 80, y, 1)

        val result = OHLCRecognizer.recognize(
            bytes, width, height, rowStride, pixelStride, null, levels
        )

        assertEquals(1, result.candles.size)
        val candle = result.candles.single()
        assertEquals(candle.close, candle.high, 0.0000001)
        assertTrue(candle.open > candle.low)
    }

    @Test
    fun recognizesCandleWithoutLowerWick() {
        val bytes = frame()
        for (y in 80..100) for (x in 78..82) paint(bytes, x, y, 1)
        for (y in 70..79) paint(bytes, 80, y, 1)

        val result = OHLCRecognizer.recognize(
            bytes, width, height, rowStride, pixelStride, null, levels
        )

        assertEquals(1, result.candles.size)
        val candle = result.candles.single()
        assertEquals(candle.open, candle.low, 0.0000001)
        assertTrue(candle.high > candle.close)
    }

    @Test
    fun rejectsCandleWhenPriceScaleDoesNotCoverWicks() {
        val bytes = frame()
        drawCandle(bytes, 80, 1)
        val narrowLevels = listOf(
            PriceScaleReader.PriceLevel(1.1150, 75f, "1.1150", 190f),
            PriceScaleReader.PriceLevel(1.0950, 105f, "1.0950", 190f)
        )

        val result = OHLCRecognizer.recognize(
            bytes, width, height, rowStride, pixelStride, null, narrowLevels
        )

        assertTrue(result.candles.isEmpty())
    }

    @Test
    fun refusesToGuessPricesWithoutValidatedScale() {
        val bytes = frame()
        drawCandle(bytes, 80, 1)
        val invalidLevels = listOf(
            PriceScaleReader.PriceLevel(1.0900, 40f, "1.0900", 190f),
            PriceScaleReader.PriceLevel(1.1200, 140f, "1.1200", 190f)
        )

        val result = OHLCRecognizer.recognize(
            bytes, width, height, rowStride, pixelStride, null, invalidLevels
        )

        assertTrue(result.candles.isEmpty())
        assertEquals("шкала не откалибрована", result.message)
    }

    @Test
    fun recognizesSeveralSeparatedCandlesIndependently() {
        val bytes = frame()
        drawCandle(bytes, 55, 1)
        drawCandle(bytes, 100, -1)
        drawCandle(bytes, 115, 1)

        val result = OHLCRecognizer.recognize(
            bytes, width, height, rowStride, pixelStride, null, levels
        )

        assertEquals(3, result.candles.size)
        assertEquals(listOf("бычья", "медвежья", "бычья"), result.candles.map { it.direction })
    }

    @Test
    fun ignoresCandleLikeObjectInRightPriceScaleArea() {
        val bytes = frame()
        drawCandle(bytes, 150, 1)
        val result = OHLCRecognizer.recognize(
            bytes, width, height, rowStride, pixelStride, null, levels
        )
        assertTrue(result.candles.isEmpty())
    }

    @Test
    fun thinVerticalWickAloneIsNotAcceptedAsCandleBody() {
        val bytes = frame()
        for (y in 70..110) paint(bytes, 80, y, 1)

        val result = OHLCRecognizer.recognize(
            bytes, width, height, rowStride, pixelStride, null, levels
        )

        assertTrue(result.candles.isEmpty())
    }

    @Test
    fun longHorizontalColoredLineIsNotAcceptedAsCandleBody() {
        val bytes = frame()
        for (x in 20..170) paint(bytes, x, 90, 1)

        val result = OHLCRecognizer.recognize(
            bytes, width, height, rowStride, pixelStride, null, levels
        )

        assertTrue(result.candles.isEmpty())
    }

    @Test
    fun malformedFrameIsRejectedWithoutThrowing() {
        val result = OHLCRecognizer.recognize(
            ByteArray(12), width, height, rowStride, pixelStride, null, levels
        )

        assertTrue(result.candles.isEmpty())
        assertEquals("кадр некорректен", result.message)
    }

    @Test
    fun recognizesCandleWithoutUpperWick() {
        val bytes = frame()
        for (y in 80..100) for (x in 78..82) paint(bytes, x, y, 1)
        for (y in 101..110) paint(bytes, 80, y, 1)

        val result = OHLCRecognizer.recognize(
            bytes, width, height, rowStride, pixelStride, null, levels
        )

        assertEquals(1, result.candles.size)
        val candle = result.candles.single()
        assertEquals("бычья", candle.direction)
        assertEquals(candle.close, candle.high, 0.0000001)
        assertTrue(candle.close > candle.open)
    }

    @Test
    fun recognizesCandleWithoutLowerWick() {
        val bytes = frame()
        for (y in 80..100) for (x in 78..82) paint(bytes, x, y, -1)
        for (y in 70..79) paint(bytes, 80, y, -1)

        val result = OHLCRecognizer.recognize(
            bytes, width, height, rowStride, pixelStride, null, levels
        )

        assertEquals(1, result.candles.size)
        val candle = result.candles.single()
        assertEquals("медвежья", candle.direction)
        assertEquals(candle.close, candle.low, 0.0000001)
        assertTrue(candle.open > candle.close)
    }

    @Test
    fun recognizesCandleWithoutAnyWicks() {
        val bytes = frame()
        for (y in 80..100) for (x in 78..82) paint(bytes, x, y, 1)

        val result = OHLCRecognizer.recognize(
            bytes, width, height, rowStride, pixelStride, null, levels
        )

        assertEquals(1, result.candles.size)
        val candle = result.candles.single()
        assertEquals(candle.high, candle.close, 0.0000001)
        assertEquals(candle.low, candle.open, 0.0000001)
    }
}
