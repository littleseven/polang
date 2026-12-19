package com.mamba.picme.domain.routine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

class CleanupRoutineScheduleTest {
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private fun at(value: String): ZonedDateTime = LocalDateTime.parse(value).atZone(zone)

    @Test
    fun `monthly schedule clamps to the last day and rolls year`() {
        val schedule = CleanupSchedule(cadence = CleanupCadence.MONTHLY, dayOfMonth = 31, hour = 20)
        assertEquals("2026-02-28T20:00", nextCleanupRun(schedule, at("2026-02-01T09:00"))?.toLocalDateTime().toString())
        assertEquals("2027-01-31T20:00", nextCleanupRun(schedule, at("2026-12-31T20:00"))?.toLocalDateTime().toString())
    }

    @Test
    fun `weekly schedule selects the requested weekday and next week at the boundary`() {
        val schedule = CleanupSchedule(cadence = CleanupCadence.WEEKLY, dayOfWeek = 7, hour = 20)
        assertEquals("2026-12-20T20:00", nextCleanupRun(schedule, at("2026-12-18T09:00"))?.toLocalDateTime().toString())
        assertEquals("2026-12-27T20:00", nextCleanupRun(schedule, at("2026-12-20T20:00"))?.toLocalDateTime().toString())
    }

    @Test
    fun `weekly schedule survives daylight saving transition`() {
        val newYork = ZoneId.of("America/New_York")
        val now = LocalDateTime.parse("2026-03-07T09:00").atZone(newYork)
        val schedule = CleanupSchedule(cadence = CleanupCadence.WEEKLY, dayOfWeek = 7, hour = 20)
        val next = nextCleanupRun(schedule, now)
        assertEquals("2026-03-08T20:00", next?.toLocalDateTime().toString())
        assertEquals("-04:00", next?.offset.toString())
    }

    @Test
    fun `off has no next run`() {
        assertNull(nextCleanupRun(CleanupSchedule(), at("2026-12-18T09:00")))
    }
}
