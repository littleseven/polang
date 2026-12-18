package com.mamba.picme.service.organize

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.mamba.picme.domain.routine.CleanupSchedule
import com.mamba.picme.domain.routine.nextCleanupRun
import java.time.ZoneId
import java.time.ZonedDateTime

const val CLEANUP_ROUTINE_ALARM_REQUEST_CODE = 10046
const val CLEANUP_ROUTINE_ALARM_ACTION = "com.mamba.picme.organize.CLEANUP_ROUTINE_ALARM"
const val CLEANUP_ROUTINE_CYCLE_ID_EXTRA = "cycle_id"

fun isCleanupRoutineAction(action: String?): Boolean = action == CLEANUP_ROUTINE_ALARM_ACTION

interface CleanupRoutineAlarm {
    fun cancel(requestCode: Int)
    fun setAndAllowWhileIdle(requestCode: Int, triggerAtMs: Long, cycleId: String)
}

class CleanupRoutineScheduler(
    private val alarm: CleanupRoutineAlarm,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val now: () -> ZonedDateTime = { ZonedDateTime.now(zone) },
) {
    fun reschedule(schedule: CleanupSchedule): String? {
        alarm.cancel(CLEANUP_ROUTINE_ALARM_REQUEST_CODE)
        val next = nextCleanupRun(schedule, now()) ?: return null
        val cycleId = next.toInstant().toEpochMilli().toString()
        alarm.setAndAllowWhileIdle(CLEANUP_ROUTINE_ALARM_REQUEST_CODE, next.toInstant().toEpochMilli(), cycleId)
        return cycleId
    }
}

class AndroidCleanupRoutineAlarm(private val context: Context) : CleanupRoutineAlarm {
    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager

    override fun cancel(requestCode: Int) {
        alarmManager?.cancel(pendingIntent(requestCode, null))
    }

    override fun setAndAllowWhileIdle(requestCode: Int, triggerAtMs: Long, cycleId: String) {
        alarmManager?.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pendingIntent(requestCode, cycleId))
    }

    private fun pendingIntent(requestCode: Int, cycleId: String?): PendingIntent = PendingIntent.getBroadcast(
        context,
        requestCode,
        Intent(context, CleanupRoutineReceiver::class.java)
            .setAction(CLEANUP_ROUTINE_ALARM_ACTION)
            .putExtra(CLEANUP_ROUTINE_CYCLE_ID_EXTRA, cycleId),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
