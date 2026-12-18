package com.mamba.picme.features.chat.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mamba.picme.R
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.routine.CleanupReminderActionState
import com.mamba.picme.features.gallery.dedup.formatBytes
import com.mamba.picme.features.gallery.organize.appSourceLabelRes
import kotlinx.coroutines.flow.Flow

data class CleanupReminderActions(
    val state: (String) -> Flow<CleanupReminderActionState?>,
    val onOpen: (String) -> Unit,
    val onIgnore: (String) -> Unit,
    val onDisable: (String) -> Unit,
    val onDeliver: (String) -> Unit,
)

internal fun cleanupReminderShowsActions(state: CleanupReminderActionState?): Boolean =
    state == null || state == CleanupReminderActionState.PENDING

@Composable
fun CleanupReminderPartBlock(
    part: MessagePart.CleanupReminder,
    actions: CleanupReminderActions,
    modifier: Modifier = Modifier,
) {
    val state by actions.state(part.cycleId).collectAsStateWithLifecycle(initialValue = null)
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp)),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = stringResource(R.string.cleanup_reminder_title),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(
                    R.string.cleanup_reminder_summary,
                    part.candidateCount,
                    formatBytes(part.reclaimBytes),
                ),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
            val sources = part.topSources.mapNotNull { name ->
                runCatching { AppSource.valueOf(name) }.getOrNull()
            }
            if (sources.isNotEmpty()) {
                val labels = sources.map { source -> stringResource(appSourceLabelRes(source)) }
                Text(
                    text = stringResource(R.string.cleanup_reminder_sources, labels.joinToString(" / ")),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (cleanupReminderShowsActions(state)) {
                Button(
                    onClick = { actions.onOpen(part.cycleId) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .height(40.dp),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(stringResource(R.string.cleanup_reminder_open))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TextButton(onClick = { actions.onIgnore(part.cycleId) }) {
                        Text(stringResource(R.string.cleanup_reminder_ignore))
                    }
                    TextButton(onClick = { actions.onDisable(part.cycleId) }) {
                        Text(stringResource(R.string.cleanup_reminder_disable))
                    }
                }
            } else {
                Text(
                    text = stringResource(cleanupReminderStatusRes(state)),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

private fun cleanupReminderStatusRes(state: CleanupReminderActionState?): Int = when (state) {
    CleanupReminderActionState.OPENED -> R.string.cleanup_reminder_opened
    CleanupReminderActionState.IGNORED -> R.string.cleanup_reminder_ignored
    CleanupReminderActionState.DISABLED -> R.string.cleanup_reminder_disabled
    CleanupReminderActionState.PENDING, null -> R.string.cleanup_reminder_open
}
