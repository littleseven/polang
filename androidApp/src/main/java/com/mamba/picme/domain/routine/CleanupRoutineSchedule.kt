package com.mamba.picme.domain.routine

import java.time.LocalTime
import java.time.YearMonth
import java.time.ZonedDateTime

private const val DAYS_PER_WEEK = 7

fun nextCleanupRun(schedule: CleanupSchedule, now: ZonedDateTime): ZonedDateTime? {
    if (schedule.cadence == CleanupCadence.OFF) return null
    val time = LocalTime.of(schedule.hour, schedule.minute)
    return when (schedule.cadence) {
        CleanupCadence.OFF -> null
        CleanupCadence.WEEKLY -> {
            val daysAhead = (schedule.dayOfWeek - now.dayOfWeek.value).mod(DAYS_PER_WEEK)
            val first = now.toLocalDate().plusDays(daysAhead.toLong()).atTime(time).atZone(now.zone)
            if (first.isAfter(now)) first else first.plusWeeks(1)
        }
        CleanupCadence.MONTHLY -> {
            val firstMonth = YearMonth.from(now)
            val first = firstMonth.atDay(minOf(schedule.dayOfMonth, firstMonth.lengthOfMonth()))
                .atTime(time)
                .atZone(now.zone)
            if (first.isAfter(now)) {
                first
            } else {
                val nextMonth = firstMonth.plusMonths(1)
                nextMonth.atDay(minOf(schedule.dayOfMonth, nextMonth.lengthOfMonth()))
                    .atTime(time)
                    .atZone(now.zone)
            }
        }
    }
}
