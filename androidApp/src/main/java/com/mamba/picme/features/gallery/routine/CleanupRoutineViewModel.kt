package com.mamba.picme.features.gallery.routine

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.mamba.picme.domain.routine.CleanupRoutineRepository
import com.mamba.picme.domain.routine.CleanupSchedule
import com.mamba.picme.domain.routine.nextCleanupRun
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.ZonedDateTime

class CleanupRoutineViewModel(
    private val repository: CleanupRoutineRepository,
    private val reschedule: (CleanupSchedule) -> Unit,
    private val runDue: suspend (String) -> Unit,
    private val now: () -> ZonedDateTime = { ZonedDateTime.now() },
    coroutineScope: CoroutineScope? = null,
) : ViewModel() {
    private val scope = coroutineScope ?: viewModelScope
    private val _schedule = MutableStateFlow(CleanupSchedule())
    val schedule: StateFlow<CleanupSchedule> = _schedule.asStateFlow()

    init {
        scope.launch { _schedule.value = repository.schedule.first() }
    }

    suspend fun save(schedule: CleanupSchedule): Boolean {
        if (!isValidCleanupSchedule(schedule)) return false
        repository.updateSchedule(schedule)
        reschedule(schedule)
        _schedule.value = schedule
        return true
    }

    suspend fun runDebugCycle() {
        val next = nextCleanupRun(schedule.value, now())
        val cycleId = next?.toInstant()?.toEpochMilli()?.toString()
            ?: now().toInstant().toEpochMilli().toString()
        runDue(cycleId)
    }
}

private const val MAX_HOUR = 23
private const val MAX_MINUTE = 59
private const val MAX_DAY_OF_WEEK = 7
private const val MAX_DAY_OF_MONTH = 31

fun isValidCleanupSchedule(schedule: CleanupSchedule): Boolean =
    schedule.hour in 0..MAX_HOUR &&
        schedule.minute in 0..MAX_MINUTE &&
        schedule.dayOfWeek in 1..MAX_DAY_OF_WEEK &&
        schedule.dayOfMonth in 1..MAX_DAY_OF_MONTH

class CleanupRoutineViewModelFactory(
    private val repository: CleanupRoutineRepository,
    private val reschedule: (CleanupSchedule) -> Unit,
    private val runDue: suspend (String) -> Unit,
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(CleanupRoutineViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return CleanupRoutineViewModel(repository, reschedule, runDue) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
