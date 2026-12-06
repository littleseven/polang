package com.mamba.picme.features.person

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.mamba.picme.domain.person.export.PersonExportPlan
import com.mamba.picme.domain.person.export.PersonExportResult
import com.mamba.picme.domain.repository.PersonExportRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class PersonExportError {
    NO_PHOTOS,
    PREPARE_FAILED,
    EXPORT_FAILED
}

sealed interface PersonExportUiState {
    data object Idle : PersonExportUiState
    data object Preparing : PersonExportUiState
    data class Confirm(val plan: PersonExportPlan) : PersonExportUiState
    data class Running(
        val plan: PersonExportPlan,
        val processed: Int,
        val total: Int
    ) : PersonExportUiState
    data class Completed(val result: PersonExportResult) : PersonExportUiState
    data class Failed(val reason: PersonExportError) : PersonExportUiState
}

class PersonExportViewModel(
    private val personId: Long,
    private val personName: String?,
    private val repository: PersonExportRepository
) : ViewModel() {
    private val _state = MutableStateFlow<PersonExportUiState>(PersonExportUiState.Idle)
    val state: StateFlow<PersonExportUiState> = _state.asStateFlow()
    private var exportJob: Job? = null

    fun prepare() {
        if (exportJob != null || _state.value !is PersonExportUiState.Idle) return
        _state.value = PersonExportUiState.Preparing
        exportJob = viewModelScope.launch {
            try {
                val plan = repository.prepare(personId, personName)
                _state.value = if (plan.photos.isEmpty()) {
                    PersonExportUiState.Failed(PersonExportError.NO_PHOTOS)
                } else {
                    PersonExportUiState.Confirm(plan)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.value = PersonExportUiState.Failed(PersonExportError.PREPARE_FAILED)
            } finally {
                exportJob = null
            }
        }
    }

    fun confirmExport(editedFolderName: String? = null) {
        val defaultPlan = (_state.value as? PersonExportUiState.Confirm)?.plan ?: return
        if (exportJob != null) return
        val requestedName = editedFolderName?.trim()
            ?.takeIf { name -> name.isNotEmpty() }
            ?: defaultPlan.folderName
        _state.value = PersonExportUiState.Running(
            defaultPlan,
            processed = 0,
            total = defaultPlan.totalCount
        )
        exportJob = viewModelScope.launch {
            try {
                val plan = repository.prepare(personId, requestedName)
                val result = repository.export(plan) { progress ->
                    _state.value = PersonExportUiState.Running(
                        plan = plan,
                        processed = progress.processed,
                        total = progress.total
                    )
                }
                _state.value = PersonExportUiState.Completed(result)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.value = PersonExportUiState.Failed(PersonExportError.EXPORT_FAILED)
            } finally {
                exportJob = null
            }
        }
    }

    fun cancel() {
        exportJob?.cancel()
        exportJob = null
        _state.value = PersonExportUiState.Idle
    }

    fun dismiss() {
        if (_state.value is PersonExportUiState.Running ||
            _state.value is PersonExportUiState.Preparing
        ) {
            cancel()
        } else {
            _state.value = PersonExportUiState.Idle
        }
    }

    companion object {
        fun factory(
            personId: Long,
            personName: String?,
            repository: PersonExportRepository
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                if (modelClass.isAssignableFrom(PersonExportViewModel::class.java)) {
                    @Suppress("UNCHECKED_CAST")
                    return PersonExportViewModel(personId, personName, repository) as T
                }
                throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
            }
        }
    }
}
