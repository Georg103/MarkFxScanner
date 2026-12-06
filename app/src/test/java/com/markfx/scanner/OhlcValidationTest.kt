package com.markfx.scanner

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OhlcValidationTest {
    @Test
    fun acceptsValidBullishAndBearishCandles() {
        assertTrue(OHLCRecognizer.isValidOhlc(1.1000, 1.1210, 1.0890, 1.1150, 1))
        assertTrue(OHLCRecognizer.isValidOhlc(1.1150, 1.1210, 1.0890, 1.1000, -1))
    }

    @Test
    fun rejectsHighBelowBodyOrLowAboveBody() {
        assertFalse(OHLCRecognizer.isValidOhlc(1.1000, 1.1100, 1.1050, 1.1150, 1))
        assertFalse(OHLCRecognizer.isValidOhlc(1.1000, 1.0950, 1.0800, 1.0900, -1))
    }

    @Test
    fun rejectsFlatOrWrongDirectionBodies() {
        assertFalse(OHLCRecognizer.isValidOhlc(1.1000, 1.1200, 1.0800, 1.1000, 1))
        assertFalse(OHLCRecognizer.isValidOhlc(1.1000, 1.1200, 1.0800, 1.1100, -1))
        assertFalse(OHLCRecognizer.isValidOhlc(1.1000, 1.1200, 1.0800, 1.1100, 0))
    }

    @Test
    fun rejectsNonFiniteAndImpossibleRanges() {
        assertFalse(OHLCRecognizer.isValidOhlc(Double.NaN, 1.12, 1.08, 1.11, 1))
        assertFalse(OHLCRecognizer.isValidOhlc(1.10, Double.POSITIVE_INFINITY, 1.08, 1.11, 1))
        assertFalse(OHLCRecognizer.isValidOhlc(1.10, 1.10, 1.10, 1.10, 1))
    }
}
