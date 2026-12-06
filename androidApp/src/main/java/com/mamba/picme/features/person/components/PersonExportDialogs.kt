package com.mamba.picme.features.person.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.mamba.picme.R
import com.mamba.picme.domain.person.export.PERSON_EXPORT_ROOT
import com.mamba.picme.domain.person.export.PersonExportResult
import com.mamba.picme.domain.person.export.PersonExportedMedia
import com.mamba.picme.domain.person.export.personExportFolderName
import com.mamba.picme.features.person.PersonExportError
import com.mamba.picme.features.person.PersonExportUiState

@Composable
fun PersonExportDialogs(
    state: PersonExportUiState,
    onConfirm: (String) -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onOpenFolder: (PersonExportResult) -> Unit
) {
    when (state) {
        is PersonExportUiState.Confirm -> {
            var editedName by remember(state.plan) { mutableStateOf(state.plan.folderName) }
            val previewName = personExportFolderName(
                personId = state.plan.personId,
                proposedName = editedName.ifBlank { state.plan.folderName }
            )
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text(stringResource(R.string.person_export_confirm_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            stringResource(
                                R.string.person_export_confirm_message,
                                state.plan.folderName,
                                state.plan.totalCount
                            )
                        )
                        OutlinedTextField(
                            value = editedName,
                            onValueChange = { value -> editedName = value },
                            label = { Text(stringResource(R.string.person_export_folder_name)) },
                            supportingText = {
                                Text(stringResource(R.string.person_export_folder_name_hint))
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = "$PERSON_EXPORT_ROOT$previewName/",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = stringResource(R.string.person_export_public_notice),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = { onConfirm(editedName) }) {
                        Text(stringResource(R.string.person_export_start))
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            )
        }

        is PersonExportUiState.Running -> {
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.person_export_running_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("${state.processed}/${state.total}")
                        LinearProgressIndicator(
                            progress = {
                                if (state.total == 0) 0f else state.processed.toFloat() / state.total
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = onCancel) {
                        Text(stringResource(R.string.cancel))
                    }
                },
                properties = DialogProperties(
                    dismissOnBackPress = false,
                    dismissOnClickOutside = false
                )
            )
        }

        is PersonExportUiState.Completed -> {
            val result = state.result
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text(stringResource(R.string.person_export_complete_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            stringResource(
                                R.string.person_export_result_summary,
                                result.exportedCount,
                                result.skippedCount,
                                result.failedCount
                            )
                        )
                        Text(
                            text = result.plan.relativePath,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (result.failedCount > 0) {
                            Text(
                                text = stringResource(R.string.person_export_partial_notice),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = result.items.isNotEmpty(),
                        onClick = { onOpenFolder(result) }
                    ) {
                        Text(stringResource(R.string.person_export_open_folder))
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.person_export_done))
                    }
                }
            )
        }

        is PersonExportUiState.Failed -> {
            val message = when (state.reason) {
                PersonExportError.NO_PHOTOS -> R.string.person_export_no_photos
                PersonExportError.PREPARE_FAILED -> R.string.person_export_prepare_failed
                PersonExportError.EXPORT_FAILED -> R.string.person_export_failed
            }
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text(stringResource(R.string.person_export_confirm_title)) },
                text = { Text(stringResource(message)) },
                confirmButton = {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.person_export_done))
                    }
                }
            )
        }

        PersonExportUiState.Idle,
        PersonExportUiState.Preparing -> Unit
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonExportFolderDialog(
    result: PersonExportResult,
    onDismiss: () -> Unit
) {
    var preview by remember { mutableStateOf<PersonExportedMedia?>(null) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = {
                            Column {
                                Text(result.plan.folderName)
                                Text(
                                    text = stringResource(
                                        R.string.person_export_folder_count,
                                        result.items.size
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        navigationIcon = {
                            IconButton(onClick = onDismiss) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.cancel)
                                )
                            }
                        }
                    )
                }
            ) { padding ->
                if (result.items.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(stringResource(R.string.person_export_folder_empty))
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding),
                        contentPadding = PaddingValues(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(result.items, key = { media -> media.uri }) { media ->
                            AsyncImage(
                                model = media.uri,
                                contentDescription = media.displayName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .aspectRatio(1f)
                                    .clip(MaterialTheme.shapes.small)
                                    .clickable { preview = media }
                            )
                        }
                    }
                }
            }
        }
    }
    preview?.let { media ->
        PersonExportPhotoPreview(media = media, onDismiss = { preview = null })
    }
}

@Composable
private fun PersonExportPhotoPreview(
    media: PersonExportedMedia,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            AsyncImage(
                model = media.uri,
                contentDescription = media.displayName,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.cancel),
                    tint = Color.White
                )
            }
        }
    }
}
