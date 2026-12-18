package com.mamba.picme.features.gallery.routine

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mamba.picme.R
import com.mamba.picme.domain.routine.CleanupCadence
import com.mamba.picme.domain.routine.CleanupSchedule
import com.mamba.picme.domain.routine.nextCleanupRun
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.time.ZonedDateTime
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CleanupRoutineSheet(viewModel: CleanupRoutineViewModel, onDismiss: () -> Unit) {
    val stored by viewModel.schedule.collectAsStateWithLifecycle()
    var local by remember(stored) { mutableStateOf(stored) }
    val scope = rememberCoroutineScope()
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.cleanup_routine_title), style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = local.cadence == CleanupCadence.WEEKLY,
                    onClick = { local = local.copy(cadence = CleanupCadence.WEEKLY) },
                    label = { Text(stringResource(R.string.cleanup_routine_weekly)) },
                )
                FilterChip(
                    selected = local.cadence == CleanupCadence.MONTHLY,
                    onClick = { local = local.copy(cadence = CleanupCadence.MONTHLY) },
                    label = { Text(stringResource(R.string.cleanup_routine_monthly)) },
                )
            }
            when (local.cadence) {
                CleanupCadence.WEEKLY -> RoutineNumberField(
                    label = stringResource(R.string.cleanup_routine_day_of_week),
                    value = local.dayOfWeek.toString(),
                    onValueChange = { value -> local = local.copy(dayOfWeek = value.toIntOrNull() ?: 0) },
                )
                CleanupCadence.MONTHLY -> RoutineNumberField(
                    label = stringResource(R.string.cleanup_routine_day_of_month),
                    value = local.dayOfMonth.toString(),
                    onValueChange = { value -> local = local.copy(dayOfMonth = value.toIntOrNull() ?: 0) },
                )
                CleanupCadence.OFF -> Unit
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RoutineNumberField(
                    label = stringResource(R.string.cleanup_routine_hour),
                    value = local.hour.toString(),
                    onValueChange = { value -> local = local.copy(hour = value.toIntOrNull() ?: -1) },
                    modifier = Modifier.weight(1f),
                )
                RoutineNumberField(
                    label = stringResource(R.string.cleanup_routine_minute),
                    value = local.minute.toString(),
                    onValueChange = { value -> local = local.copy(minute = value.toIntOrNull() ?: -1) },
                    modifier = Modifier.weight(1f),
                )
            }
            if (!isValidCleanupSchedule(local)) {
                Text(
                    text = stringResource(R.string.cleanup_routine_invalid),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Button(
                onClick = {
                    scope.launch {
                        if (viewModel.save(local)) onDismiss()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = isValidCleanupSchedule(local),
            ) {
                Text(stringResource(R.string.cleanup_routine_save))
            }
            if (stored.cadence != CleanupCadence.OFF) {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            if (viewModel.save(CleanupSchedule())) onDismiss()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.cleanup_routine_disable))
                }
            }
        }
    }
}

@Composable
private fun RoutineNumberField(label: String, value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = { input -> onValueChange(input.filter { it.isDigit() }) },
        label = { Text(label) },
        singleLine = true,
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
fun CleanupRoutineEntry(schedule: CleanupSchedule, onOpenRoutine: () -> Unit) {
    TextButton(onClick = onOpenRoutine, modifier = Modifier.fillMaxWidth()) {
        Text(
            text = if (schedule.cadence == CleanupCadence.OFF) {
                stringResource(R.string.cleanup_routine_off)
            } else {
                val next = nextCleanupRun(schedule, ZonedDateTime.now())
                if (next == null) {
                    stringResource(R.string.cleanup_routine_off)
                } else {
                    stringResource(R.string.cleanup_routine_next, formatRoutineTime(next))
                }
            },
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

private fun formatRoutineTime(time: ZonedDateTime): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date.from(time.toInstant()))
