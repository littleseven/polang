package com.mamba.picme.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.routine.CleanupCadence
import com.mamba.picme.domain.routine.CleanupReminderActionState
import com.mamba.picme.domain.routine.CleanupReminderRecord
import com.mamba.picme.domain.routine.CleanupRoutineRepository
import com.mamba.picme.domain.routine.CleanupRoutineSnapshot
import com.mamba.picme.domain.routine.CleanupRoutineSummary
import com.mamba.picme.domain.routine.CleanupSchedule
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import java.io.IOException

class DataStoreCleanupRoutineRepository(private val context: Context) : CleanupRoutineRepository {
    private val store get() = context.dataStore

    override val schedule: Flow<CleanupSchedule> = store.data
        .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
        .map(::readSchedule)

    override suspend fun snapshot(): CleanupRoutineSnapshot {
        val preferences = store.data.catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }.first()
        val pendingSummary = preferences[PENDING_SUMMARY]?.let(::decodeSummary)
        val pending = pendingSummary?.let { summary ->
            CleanupReminderRecord(
                summary = summary,
                state = preferences[PENDING_STATE].toReminderState(),
                deliveredCycleId = preferences[DELIVERED_CYCLE],
            )
        }
        return CleanupRoutineSnapshot(
            schedule = readSchedule(preferences),
            pending = pending,
            lastShownSummary = preferences[LAST_SHOWN_SUMMARY]?.let(::decodeSummary),
            reminderStates = readReminderStates(preferences),
        )
    }

    override suspend fun updateSchedule(schedule: CleanupSchedule) {
        store.edit { preferences ->
            preferences[SCHEDULE_CADENCE] = schedule.cadence.name
            preferences[SCHEDULE_HOUR] = schedule.hour
            preferences[SCHEDULE_MINUTE] = schedule.minute
            preferences[SCHEDULE_DAY_OF_WEEK] = schedule.dayOfWeek
            preferences[SCHEDULE_DAY_OF_MONTH] = schedule.dayOfMonth
        }
    }

    override suspend fun savePending(summary: CleanupRoutineSummary) {
        store.edit { preferences ->
            preferences[PENDING_SUMMARY] = encodeSummary(summary)
            preferences[PENDING_STATE] = CleanupReminderActionState.PENDING.name
            preferences[REMINDER_STATES] = encodeReminderStates(
                readReminderStates(preferences) + (summary.cycleId to CleanupReminderActionState.PENDING),
            )
            preferences.remove(DELIVERED_CYCLE)
        }
    }

    override suspend fun markReminder(cycleId: String, state: CleanupReminderActionState) {
        store.edit { preferences ->
            preferences[REMINDER_STATES] = encodeReminderStates(
                readReminderStates(preferences) + (cycleId to state),
            )
            if (preferences[PENDING_SUMMARY]?.let(::decodeSummary)?.cycleId == cycleId) {
                preferences[PENDING_STATE] = state.name
            }
        }
    }

    override suspend fun markDelivered(cycleId: String) {
        store.edit { preferences ->
            val pending = preferences[PENDING_SUMMARY]
            if (pending?.let(::decodeSummary)?.cycleId == cycleId) {
                preferences[DELIVERED_CYCLE] = cycleId
                preferences[LAST_SHOWN_SUMMARY] = pending
            }
        }
    }

    override fun reminderState(cycleId: String): Flow<CleanupReminderActionState?> = store.data
        .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
        .map { preferences ->
            val states = readReminderStates(preferences)
            states[cycleId]?.let { return@map it }
            val pending = preferences[PENDING_SUMMARY]?.let(::decodeSummary) ?: return@map null
            if (pending.cycleId != cycleId) return@map null
            preferences[PENDING_STATE].toReminderState()
        }

    private fun readSchedule(preferences: Preferences): CleanupSchedule = CleanupSchedule(
        cadence = preferences[SCHEDULE_CADENCE].toCadence(),
        hour = preferences[SCHEDULE_HOUR] ?: 20,
        minute = preferences[SCHEDULE_MINUTE] ?: 0,
        dayOfWeek = preferences[SCHEDULE_DAY_OF_WEEK] ?: 7,
        dayOfMonth = preferences[SCHEDULE_DAY_OF_MONTH] ?: 1,
    )

    private fun String?.toCadence(): CleanupCadence =
        runCatching { CleanupCadence.valueOf(this ?: CleanupCadence.OFF.name) }
            .getOrDefault(CleanupCadence.OFF)

    private fun String?.toReminderState(): CleanupReminderActionState =
        runCatching { CleanupReminderActionState.valueOf(this ?: CleanupReminderActionState.PENDING.name) }
            .getOrDefault(CleanupReminderActionState.PENDING)

    private fun readReminderStates(preferences: Preferences): Map<String, CleanupReminderActionState> =
        preferences[REMINDER_STATES]?.let { json ->
            runCatching {
                val root = JSONObject(json)
                buildMap {
                    root.keys().forEach { cycleId -> put(cycleId, root.getString(cycleId).toReminderState()) }
                }
            }.getOrDefault(emptyMap())
        }.orEmpty()

    private fun encodeReminderStates(states: Map<String, CleanupReminderActionState>): String =
        JSONObject().apply { states.forEach { (cycleId, state) -> put(cycleId, state.name) } }.toString()

    private fun encodeSummary(summary: CleanupRoutineSummary): String = JSONObject()
        .put("cycleId", summary.cycleId)
        .put("candidateCount", summary.candidateCount)
        .put("reclaimBytes", summary.reclaimBytes)
        .put("newCandidateCount", summary.newCandidateCount)
        .put("deltaBytes", summary.deltaBytes)
        .put("topSources", summary.topSources.joinToString(",") { it.name })
        .put("analyzedAt", summary.analyzedAt)
        .toString()

    private fun decodeSummary(json: String): CleanupRoutineSummary? = runCatching {
        val root = JSONObject(json)
        CleanupRoutineSummary(
            cycleId = root.getString("cycleId"),
            candidateCount = root.getInt("candidateCount"),
            reclaimBytes = root.getLong("reclaimBytes"),
            newCandidateCount = root.getInt("newCandidateCount"),
            deltaBytes = root.getLong("deltaBytes"),
            topSources = root.getString("topSources")
                .split(',')
                .filter { it.isNotBlank() }
                .map(AppSource::valueOf),
            analyzedAt = root.getLong("analyzedAt"),
        )
    }.getOrNull()

    private companion object {
        val SCHEDULE_CADENCE = stringPreferencesKey("cleanup_routine_cadence")
        val SCHEDULE_HOUR = intPreferencesKey("cleanup_routine_hour")
        val SCHEDULE_MINUTE = intPreferencesKey("cleanup_routine_minute")
        val SCHEDULE_DAY_OF_WEEK = intPreferencesKey("cleanup_routine_day_of_week")
        val SCHEDULE_DAY_OF_MONTH = intPreferencesKey("cleanup_routine_day_of_month")
        val PENDING_SUMMARY = stringPreferencesKey("cleanup_routine_pending_summary")
        val PENDING_STATE = stringPreferencesKey("cleanup_routine_pending_state")
        val REMINDER_STATES = stringPreferencesKey("cleanup_routine_reminder_states")
        val DELIVERED_CYCLE = stringPreferencesKey("cleanup_routine_delivered_cycle")
        val LAST_SHOWN_SUMMARY = stringPreferencesKey("cleanup_routine_last_shown_summary")
    }
}
