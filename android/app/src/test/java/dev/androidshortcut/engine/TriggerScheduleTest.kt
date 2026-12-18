package dev.androidshortcut.engine

import dev.androidshortcut.triggers.TriggerManager
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class TriggerScheduleTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private fun at(s: String) = ZonedDateTime.of(java.time.LocalDateTime.parse(s), zone)

    @Test
    fun laterTodayOrTomorrow() {
        val t = Trigger("time", mapOf("at" to "07:30"))
        assertEquals(at("2026-12-18T07:30"), TriggerManager.nextOccurrence(t, at("2026-12-18T06:00")))
        assertEquals(at("2026-12-19T07:30"), TriggerManager.nextOccurrence(t, at("2026-12-18T07:30")))
        assertEquals(at("2026-12-19T07:30"), TriggerManager.nextOccurrence(t, at("2026-12-18T07:29:45")))
    }

    @Test
    fun respectsWeekdays() {
        // 2026-12-18 is a Friday
        val t = Trigger("time", mapOf("at" to "08:00", "days" to listOf("mon", "tue", "wed", "thu", "fri")))
        assertEquals(at("2026-12-21T08:00"), TriggerManager.nextOccurrence(t, at("2026-12-18T09:00")))
        assertEquals(at("2026-12-18T08:00"), TriggerManager.nextOccurrence(t, at("2026-12-18T07:00")))
    }
}
