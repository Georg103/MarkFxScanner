package com.markfx.scanner

import org.junit.Assert.assertEquals
import org.junit.Test

class CandleVisionTest {
    private val width = 200
    private val height = 200
    private val pixelStride = 4
    private val rowStride = width * pixelStride

    private fun frame(): ByteArray = ByteArray(height * rowStride)

    private fun paint(bytes: ByteArray, x: Int, y: Int, red: Int, green: Int, blue: Int) {
        val i = y * rowStride + x * pixelStride
        bytes[i] = red.toByte()
        bytes[i + 1] = green.toByte()
        bytes[i + 2] = blue.toByte()
        bytes[i + 3] = 255.toByte()
    }

    @Test
    fun visualAnalyzerUsesSameAntiAliasedGreenClassifierAsOhlc() {
        val bytes = frame()
        for (x in 60..64) for (y in 60..80) paint(bytes, x, y, 150, 172, 158)

        val result = CandleVision.analyze(bytes, width, height, rowStride, pixelStride)

        assertEquals(1, result.bodyCandidates)
        assertEquals(1, result.greenBars)
        assertEquals(0, result.redBars)
    }

    @Test
    fun separatesAdjacentSameColorCandlesWithVisibleGap() {
        val bytes = frame()
        // Two separate green bodies, similar height and vertical position.
        for (x in 60..64) for (y in 60..80) paint(bytes, x, y, 150, 172, 158)
        for (x in 67..71) for (y in 60..80) paint(bytes, x, y, 150, 172, 158)

        val result = CandleVision.analyze(bytes, width, height, rowStride, pixelStride)

        assertEquals(2, result.bodyCandidates)
        assertEquals(2, result.greenBars)
    }

    @Test
    fun contiguousColumnsOfOneBodyRemainOneCandidate() {
        val bytes = frame()
        for (x in 60..66) for (y in 60..80) paint(bytes, x, y, 150, 172, 158)

        val result = CandleVision.analyze(bytes, width, height, rowStride, pixelStride)

        assertEquals(1, result.bodyCandidates)
        assertEquals(1, result.greenBars)
    }

    @Test
    fun visualAnalyzerUsesSameAntiAliasedRedClassifierAsOhlc() {
        val bytes = frame()
        for (x in 60..64) for (y in 60..80) paint(bytes, x, y, 180, 155, 160)

        val result = CandleVision.analyze(bytes, width, height, rowStride, pixelStride)

        assertEquals(1, result.bodyCandidates)
        assertEquals(0, result.greenBars)
        assertEquals(1, result.redBars)
    }

    @Test
    fun ignoresColoredObjectsOutsideChartCrop() {
        val bytes = frame()
        for (x in 20..24) for (y in 60..80) paint(bytes, x, y, 150, 172, 158)
        for (x in 130..134) for (y in 60..80) paint(bytes, x, y, 180, 155, 160)
        for (x in 60..64) for (y in 20..30) paint(bytes, x, y, 150, 172, 158)

        val result = CandleVision.analyze(bytes, width, height, rowStride, pixelStride)

        assertEquals(0, result.bodyCandidates)
        assertEquals(0, result.greenBars)
        assertEquals(0, result.redBars)
    }

    @Test
    fun excludedOverlayRegionDoesNotBecomeAVisualCandle() {
        val bytes = frame()
        for (x in 60..66) for (y in 60..80) paint(bytes, x, y, 150, 172, 158)

        val result = CandleVision.analyze(
            bytes, width, height, rowStride, pixelStride,
            android.graphics.Rect(55, 55, 75, 85)
        )

        assertEquals(0, result.bodyCandidates)
        assertEquals(0, result.greenBars)
        assertEquals(0, result.redBars)
    }
}
