package com.mamba.picme.service.organize

import com.mamba.picme.domain.routine.CleanupCadence
import com.mamba.picme.domain.routine.CleanupSchedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

class CleanupRoutineSchedulerTest {
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val now: ZonedDateTime = LocalDateTime.parse("2026-12-18T09:00").atZone(zone)

    @Test
    fun `off cancels the shared alarm without scheduling`() {
        val alarm = FakeAlarm()
        val cycle = CleanupRoutineScheduler(alarm, zone) { now }.reschedule(CleanupSchedule())
        assertNull(cycle)
        assertEquals(listOf(CLEANUP_ROUTINE_ALARM_REQUEST_CODE), alarm.cancelCodes)
        assertTrue(alarm.schedules.isEmpty())
    }

    @Test
    fun `weekly schedule reuses request code and carries cycle id`() {
        val alarm = FakeAlarm()
        val scheduler = CleanupRoutineScheduler(alarm, zone) { now }
        val first = scheduler.reschedule(CleanupSchedule(cadence = CleanupCadence.WEEKLY))
        val second = scheduler.reschedule(CleanupSchedule(cadence = CleanupCadence.WEEKLY))
        assertEquals(first, second)
        assertEquals(listOf(CLEANUP_ROUTINE_ALARM_REQUEST_CODE, CLEANUP_ROUTINE_ALARM_REQUEST_CODE), alarm.cancelCodes)
        assertEquals(listOf(CLEANUP_ROUTINE_ALARM_REQUEST_CODE, CLEANUP_ROUTINE_ALARM_REQUEST_CODE), alarm.schedules.map { it.requestCode })
        assertEquals(first, alarm.schedules.last().cycleId)
        assertTrue(isCleanupRoutineAction(CLEANUP_ROUTINE_ALARM_ACTION))
        assertEquals(false, isCleanupRoutineAction(android.content.Intent.ACTION_BOOT_COMPLETED))
    }

    private class FakeAlarm : CleanupRoutineAlarm {
        val cancelCodes = mutableListOf<Int>()
        val schedules = mutableListOf<Schedule>()

        override fun cancel(requestCode: Int) {
            cancelCodes += requestCode
        }

        override fun setAndAllowWhileIdle(requestCode: Int, triggerAtMs: Long, cycleId: String) {
            schedules += Schedule(requestCode, triggerAtMs, cycleId)
        }
    }

    private data class Schedule(val requestCode: Int, val triggerAtMs: Long, val cycleId: String)
}
