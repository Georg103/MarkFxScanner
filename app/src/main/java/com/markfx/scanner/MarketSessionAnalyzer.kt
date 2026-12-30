package com.markfx.scanner
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** Session context only; it never creates or changes BUY/SELL. Regional zones handle DST. */
object MarketSessionAnalyzer {
    enum class Session { ASIA, LONDON, NEW_YORK }
    data class Assessment(val zoneId: String, val localTime: String, val activeSessions: Set<Session>, val overlap: Boolean, val summary: String)
    fun analyze(instant: Instant = Instant.now(), displayZone: ZoneId = ZoneId.systemDefault()): Assessment {
        val local = instant.atZone(displayZone)
        val active = linkedSetOf<Session>()
        if (isOpen(instant, ZoneId.of("Asia/Tokyo"), 9, 18)) active.add(Session.ASIA)
        if (isOpen(instant, ZoneId.of("Europe/London"), 8, 17)) active.add(Session.LONDON)
        if (isOpen(instant, ZoneId.of("America/New_York"), 8, 17)) active.add(Session.NEW_YORK)
        val names = active.map { when (it) { Session.ASIA -> "Азия"; Session.LONDON -> "Лондон"; Session.NEW_YORK -> "Нью-Йорк" } }
        val overlap = active.size >= 2
        val context = when {
            active.isEmpty() -> "межсессионный период; ликвидность может быть ниже"
            overlap -> "пересечение ${names.joinToString(" + ")} — обычно повышенная активность и волатильность"
            active.singleOrNull() == Session.ASIA -> "Азиатская сессия — часто спокойнее, возможен диапазон"
            active.singleOrNull() == Session.LONDON -> "Лондонская сессия — часто растут ликвидность и импульс"
            active.singleOrNull() == Session.NEW_YORK -> "Нью-Йоркская сессия — активность на американских инструментах"
            else -> names.joinToString(" + ")
        }
        val clock = "%02d:%02d".format(java.util.Locale.US, local.hour, local.minute)
        return Assessment(displayZone.id, clock, active, overlap, "$context • местное время $clock (${displayZone.id})")
    }
    private fun isOpen(instant: Instant, zone: ZoneId, openHour: Int, closeHour: Int): Boolean {
        val local = instant.atZone(zone)
        if (local.dayOfWeek == DayOfWeek.SATURDAY || local.dayOfWeek == DayOfWeek.SUNDAY) return false
        val time = local.toLocalTime()
        return !time.isBefore(LocalTime.of(openHour, 0)) && time.isBefore(LocalTime.of(closeHour, 0))
    }
}