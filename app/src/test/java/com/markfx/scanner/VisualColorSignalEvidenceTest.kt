package com.markfx.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualColorSignalEvidenceTest {
    private fun report(direction: String = "BUY: test") =
        SignalExplanation.Report(direction, listOf("EMA confirms"), emptyList(), true)

    @Test fun alignedStableColorObservationAddsSupport() {
        val result = VisualColorSignalEvidence.apply(report(), "уклон вверх по цветам",
            "сильная визуальная согласованность", 18, 5, 3)
        assertTrue(result.supportingFactors.any { it.startsWith("Цветовое наблюдение:") })
        assertTrue(result.headline.startsWith("BUY:"))
    }

    @Test fun opposingColorAddsWarningWithoutChangingDirection() {
        val result = VisualColorSignalEvidence.apply(report("SELL: test"), "уклон вверх по цветам",
            "умеренная визуальная согласованность", 18, 5, 3)
        assertTrue(result.opposingFactors.any { it.startsWith("Цветовое наблюдение противоречит") })
        assertTrue(result.headline.startsWith("SELL:"))
    }

    @Test fun weakOrUnstableColorIsIgnored() {
        val original = report()
        assertEquals(original, VisualColorSignalEvidence.apply(original, "уклон вверх по цветам",
            "сильная визуальная согласованность", 18, 5, 2))
        assertEquals(original, VisualColorSignalEvidence.apply(original, "уклон вверх по цветам",
            "слабая визуальная согласованность", 18, 5, 4))
    }

    @Test fun colorCannotCreateSignal() {
        val neutral = report("НЕТ СИГНАЛА — факторы не согласованы").copy(isActionable = false)
        val result = VisualColorSignalEvidence.apply(neutral, "уклон вверх по цветам",
            "сильная визуальная согласованность", 18, 5, 4)
        assertFalse(result.isActionable)
        assertEquals(neutral, result)
    }
}
