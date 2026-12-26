package com.markfx.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PriceScaleReaderTest {
    private fun level(price: Double, y: Float, label: String = price.toString()) =
        PriceScaleReader.PriceLevel(price, y, label, 900f)

    @Test
    fun validatesOnlyIncreasingScreenYAndDecreasingPrice() {
        val input = listOf(
            level(1.0800, 100f),
            level(1.0810, 150f), // wrong direction: reject
            level(1.0790, 200f),
            level(1.0780, 300f)
        )

        val validated = PriceScaleReader.validatedLevels(input)

        assertEquals(listOf(1.0800, 1.0790, 1.0780), validated.map { it.price })
        assertTrue(validated.zipWithNext().all { (a, b) -> b.y > a.y && b.price < a.price })
    }

    @Test
    fun interpolatesOnlyInsideAValidatedAdjacentInterval() {
        val levels = listOf(level(1.1000, 100f), level(1.0900, 200f))

        assertEquals(1.0950, PriceScaleReader.priceAtY(150f, levels)!!, 0.0000001)
        assertNull(PriceScaleReader.priceAtY(99f, levels))
        assertNull(PriceScaleReader.priceAtY(201f, levels))
    }

    @Test
    fun refusesInsufficientOrNonMonotonicScale() {
        assertTrue(PriceScaleReader.validatedLevels(listOf(level(1.1, 100f))).isEmpty())
        assertNull(PriceScaleReader.priceAtY(150f, listOf(level(1.1, 100f), level(1.2, 200f))))
        assertTrue(PriceScaleReader.validatedLevels(
            listOf(level(1.1, 100f), level(1.1, 200f))
        ).isEmpty())
    }


    @Test
    fun flagsOnePriceScaleIntervalWithAnUnusualSlope() {
        val levels = listOf(
            level(1.1200, 100f),
            level(1.1100, 200f),
            level(1.0500, 300f),
            level(1.0400, 400f)
        )
        assertTrue(PriceScaleReader.spacingDiagnostic(levels).contains("подозрительных интервалов"))
        assertEquals(4, PriceScaleReader.validatedLevels(levels).size)
    }

    @Test
    fun acceptsEvenPriceScaleSpacing() {
        val levels = listOf(
            level(1.1200, 100f),
            level(1.1100, 200f),
            level(1.1000, 300f),
            level(1.0900, 400f)
        )
        assertTrue(PriceScaleReader.spacingDiagnostic(levels).contains("согласованным"))
    }

    @Test
    fun refusesInterpolationThroughAnExtremeOcrScaleInterval() {
        val levels = listOf(
            level(1.1200, 100f),
            level(1.1100, 200f),
            level(1.0500, 300f), // monotonic, but likely a misread digit
            level(1.0400, 400f)
        )
        assertEquals(1.1150, PriceScaleReader.priceAtY(150f, levels)!!, 0.0000001)
        assertNull(PriceScaleReader.priceAtY(250f, levels))
        assertEquals(1.0450, PriceScaleReader.priceAtY(350f, levels)!!, 0.0000001)
    }

    @Test
    fun spacingDiagnosticNeedsEnoughLevels() {
        assertTrue(
            PriceScaleReader.spacingDiagnostic(listOf(level(1.1, 100f), level(1.09, 200f)))
                .contains("недостаточно")
        )
    }

    @Test
    fun interpolationUsesOnlyAdjacentLevelsNotExtrapolation() {
        val levels = listOf(
            level(1.1200, 100f),
            level(1.1100, 200f),
            level(1.1000, 300f)
        )

        assertEquals(1.1050, PriceScaleReader.priceAtY(250f, levels)!!, 0.0000001)
    }
}
