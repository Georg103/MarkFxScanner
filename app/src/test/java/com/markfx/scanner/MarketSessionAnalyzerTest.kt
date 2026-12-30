package com.markfx.scanner
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
class MarketSessionAnalyzerTest {
    private val utc = ZoneId.of("UTC")
    @Test fun tokyoMorningIsAsianSession() {
        val r = MarketSessionAnalyzer.analyze(Instant.parse("2026-01-13T01:00:00Z"), utc)
        assertEquals(setOf(MarketSessionAnalyzer.Session.ASIA), r.activeSessions)
        assertFalse(r.overlap)
    }
    @Test fun londonAndNewYorkOverlapDuringWinter() {
        val r = MarketSessionAnalyzer.analyze(Instant.parse("2026-01-13T14:00:00Z"), utc)
        assertTrue(r.activeSessions.contains(MarketSessionAnalyzer.Session.LONDON))
        assertTrue(r.activeSessions.contains(MarketSessionAnalyzer.Session.NEW_YORK))
        assertTrue(r.overlap)
    }
    @Test fun regionalTimeZonesHandleDaylightSaving() {
        val r = MarketSessionAnalyzer.analyze(Instant.parse("2026-03-23T12:30:00Z"), utc)
        assertTrue(r.activeSessions.contains(MarketSessionAnalyzer.Session.LONDON))
        assertTrue(r.activeSessions.contains(MarketSessionAnalyzer.Session.NEW_YORK))
    }
    @Test fun weekendsHaveNoRegularForexSession() {
        val r = MarketSessionAnalyzer.analyze(Instant.parse("2026-01-17T12:00:00Z"), utc)
        assertTrue(r.activeSessions.isEmpty())
    }
    @Test fun displayTimezoneIsReported() {
        val r = MarketSessionAnalyzer.analyze(Instant.parse("2026-01-13T14:00:00Z"), ZoneId.of("Europe/Paris"))
        assertEquals("Europe/Paris", r.zoneId)
        assertEquals("15:00", r.localTime)
    }
}