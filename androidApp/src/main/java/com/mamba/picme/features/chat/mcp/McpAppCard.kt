package com.mamba.picme.features.chat.mcp

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import com.mamba.picme.agent.core.mcp.McpResource
import com.mamba.picme.agent.core.mcp.McpTool
import com.mamba.picme.data.repository.McpAppArtifactRepository
import com.mamba.picme.domain.chat.McpAppDisplayMode
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.R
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
    var displayMode by remember(activePart.partId) { mutableStateOf(activePart.displayMode) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(activePart.resourceHash, activePart.resultSnapshotId, retry) {
        failed = false
        payload = null
        runCatching {
            val resource = repository.readResource(activePart)
            val result = repository.readResult(activePart)
            Payload(resource, result)
        }.onSuccess { payload = it }.onFailure { failed = true }
    }

    fun updateHeight(value: Int) {
        heightPx = value
        scope.launch { repository.updateDisplay(messageId, activePart.partId, displayMode, value) }
    }
    fun updateMode(value: McpAppDisplayMode) {
        displayMode = value
        scope.launch { repository.updateDisplay(messageId, activePart.partId, value, heightPx) }
    }

    Surface(modifier = modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
        Column {
            Text(
                text = "MCP App · ${activePart.serverId}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
            when {
                failed -> {
                    Text(
                        text = activePart.resultText,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                    TextButton(
                        onClick = {
                            scope.launch {
                                failed = false
                                runCatching { repository.reloadResource(activePart) }
                                    .onSuccess { updated ->
                                        activePart = updated
                                        retry += 1
                                    }
                                    .onFailure { failed = true }
                            }
                        },
                        modifier = Modifier.align(Alignment.End),
                    ) {
                        Text(stringResource(R.string.mcp_app_retry))
                    }
                }
                payload == null -> CircularProgressIndicator(modifier = Modifier.padding(16.dp))
                else -> McpAppContent(
                    payload = payload!!,
                    part = activePart,
                    heightPx = heightPx,
                    displayMode = displayMode,
                    callbacks = McpAppCallbacks(
                        onResize = ::updateHeight,
                        onDisplayMode = ::updateMode,
                        onOpenLink = onOpenLink,
                        onRenderFailed = { failed = true },
                    ),
                )
            }
        }
    }
}

@Composable
private fun McpAppContent(
    payload: Payload,
    part: MessagePart.InteractiveApp,
    heightPx: Int,
    displayMode: McpAppDisplayMode,
    callbacks: McpAppCallbacks,
) {
    val tool = McpTool(
        name = part.toolName,
        description = part.summary.orEmpty(),
        inputSchema = Json.parseToJsonElement(part.inputSchemaJson) as JsonObject,
        meta = buildJsonObject {
            putJsonObject("ui") { put("resourceUri", part.resourceUri) }
        },
    )
    val arguments = Json.parseToJsonElement(part.argumentsJson) as JsonObject
    McpAppWebView(
        resource = payload.resource,
        tool = tool,
        arguments = arguments,
        result = payload.result,
        callbacks = callbacks,
        modifier = Modifier.fillMaxWidth().height(heightPx.dp),
    )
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
                        tool = tool,
                        arguments = arguments,
                        result = payload.result,
                        callbacks = callbacks,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    )
                }
            }
        }
    }
}

private data class Payload(val resource: McpResource, val result: JsonObject)
