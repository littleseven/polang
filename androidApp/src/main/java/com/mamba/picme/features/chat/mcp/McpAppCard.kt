package com.mamba.picme.features.chat.mcp

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mamba.picme.R
import com.mamba.picme.agent.core.mcp.McpResource
import com.mamba.picme.agent.core.mcp.McpTool
import com.mamba.picme.data.repository.McpAppArtifactRepository
import com.mamba.picme.domain.chat.McpAppDisplayMode
import com.mamba.picme.domain.chat.MessagePart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

@Composable
fun McpAppCard(
    messageId: String,
    part: MessagePart.InteractiveApp,
    repository: McpAppArtifactRepository,
    onOpenLink: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var activePart by remember(part) { mutableStateOf(part) }
    var payload by remember(activePart.resourceHash, activePart.resultSnapshotId) { mutableStateOf<Payload?>(null) }
    var failed by remember(activePart.resourceHash, activePart.resultSnapshotId) { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var heightPx by remember(activePart.partId) { mutableIntStateOf(activePart.measuredHeightPx ?: 420) }
    var displayMode by remember(activePart.partId) { mutableStateOf(McpAppDisplayMode.INLINE) }
    var pendingLink by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(activePart.resourceHash, activePart.resultSnapshotId, retry) {
        failed = false
        payload = null
        runCatching {
            val resource = repository.readResource(activePart)
            val result = repository.readResult(activePart)
            Payload(resource, result)
        }.onSuccess { payload = it }
            .onFailure { error ->
                rethrowCancellation(error)
                failed = true
            }
    }

    fun updateHeight(value: Int) {
        heightPx = value
        scope.launch {
            repository.updateDisplay(messageId, activePart.toolCallId, McpAppDisplayMode.INLINE, value)
        }
    }

    fun updateMode(value: McpAppDisplayMode) {
        displayMode = value
        scope.launch {
            repository.updateDisplay(messageId, activePart.toolCallId, McpAppDisplayMode.INLINE, heightPx)
        }
    }

    fun handleLink(url: String) {
        when (PhotoMapActions.classifyLink(activePart, url)) {
            PhotoMapLinkAction.LOCAL_REGION -> {
                if (displayMode != McpAppDisplayMode.INLINE) updateMode(McpAppDisplayMode.INLINE)
                onOpenLink(url)
            }
            PhotoMapLinkAction.EXTERNAL -> pendingLink = url
            PhotoMapLinkAction.REJECT -> Unit
        }
    }

    Surface(modifier = modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
        Column {
            McpAppSourceLabel(activePart)
            when {
                failed -> McpAppFailure(text = activePart.resultText, onRetry = {
                        scope.launch {
                            failed = false
                            val cached = runCatching {
                                Payload(repository.readResource(activePart), repository.readResult(activePart))
                            }.onFailure(::rethrowCancellation).getOrNull()
                            if (cached != null) {
                                payload = cached
                                return@launch
                            }
                            runCatching { repository.reloadResource(messageId, activePart) }
                                .onSuccess { updated ->
                                    activePart = updated
                                    retry += 1
                                }
                                .onFailure { error ->
                                    rethrowCancellation(error)
                                    failed = true
                                }
                        }
                    },
                )
                payload == null -> CircularProgressIndicator(modifier = Modifier.padding(16.dp))
                else -> McpAppContent(
                    payload = payload!!,
                    part = activePart,
                    heightPx = heightPx,
                    displayMode = displayMode,
                    callbacks = McpAppCallbacks(
                        onResize = ::updateHeight,
                        onDisplayMode = ::updateMode,
                        onOpenLink = ::handleLink,
                        onRenderFailed = { payload = null; failed = true },
                    ),
                )
            }
        }
    }
    pendingLink?.let { url ->
        McpExternalLinkDialog(
            url = url,
            onDismiss = { pendingLink = null },
            onConfirm = {
                pendingLink = null
                onOpenLink(url)
            },
        )
    }
}

@Composable
private fun McpAppSourceLabel(part: MessagePart.InteractiveApp) {
    Text(
        text = "MCP App · ${part.serverOrigin.ifBlank { part.serverId }}",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

@Composable
private fun ColumnScope.McpAppFailure(text: String, onRetry: () -> Unit) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(horizontal = 12.dp),
    )
    TextButton(onClick = onRetry, modifier = Modifier.align(Alignment.End)) {
        Text(stringResource(R.string.mcp_app_retry))
    }
}

@Composable
private fun McpExternalLinkDialog(url: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.mcp_app_open_link_title)) },
        text = { Text(stringResource(R.string.mcp_app_open_link_message, url)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.mcp_app_open_link_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.mcp_server_close))
            }
        },
    )
}

@Composable
private fun McpAppContent(
    payload: Payload,
    part: MessagePart.InteractiveApp,
    heightPx: Int,
    displayMode: McpAppDisplayMode,
    callbacks: McpAppCallbacks,
) {
    val tool = remember(part.partId, part.toolName, part.summary, part.resourceUri, part.inputSchemaJson) {
        McpTool(
            name = part.toolName,
            description = part.summary.orEmpty(),
            inputSchema = parseJsonObjectOrEmpty(part.inputSchemaJson),
            meta = buildJsonObject {
                putJsonObject("ui") { put("resourceUri", part.resourceUri) }
            },
        )
    }
    val arguments = remember(part.partId, part.argumentsJson) { parseJsonObjectOrEmpty(part.argumentsJson) }
    val config = McpAppViewConfig(
        tool = tool,
        arguments = arguments,
        result = payload.result,
        toolCallId = part.toolCallId,
        displayMode = displayMode,
    )
    if (displayMode == McpAppDisplayMode.INLINE) {
        McpAppWebView(
            resource = payload.resource,
            config = config,
            callbacks = callbacks,
            modifier = Modifier.fillMaxWidth().height(heightPx.dp),
        )
    } else {
        Spacer(modifier = Modifier.fillMaxWidth().height(heightPx.dp))
    }
    if (displayMode == McpAppDisplayMode.FULLSCREEN) {
        Dialog(
            onDismissRequest = { callbacks.onDisplayMode(McpAppDisplayMode.INLINE) },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(modifier = Modifier.fillMaxSize()) {
                Column {
                    TextButton(onClick = { callbacks.onDisplayMode(McpAppDisplayMode.INLINE) }) {
                        Text(stringResource(R.string.mcp_server_close))
                    }
                    McpAppWebView(
                        resource = payload.resource,
                        config = config,
                        callbacks = callbacks.copy(onResize = { }),
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    )
                }
            }
        }
    }
}

private fun rethrowCancellation(error: Throwable) {
    if (error is CancellationException) throw error
}

private fun parseJsonObjectOrEmpty(text: String): JsonObject =
    runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())

private data class Payload(val resource: McpResource, val result: JsonObject)
