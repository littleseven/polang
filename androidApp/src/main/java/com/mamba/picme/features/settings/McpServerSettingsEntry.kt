package com.mamba.picme.features.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mamba.picme.agent.core.mcp.McpServerConfig
import com.mamba.picme.BuildConfig
import com.mamba.picme.PoLangApplication
import com.mamba.picme.R
import com.mamba.picme.data.remote.mcp.McpEndpointPolicy
import com.mamba.picme.core.designsystem.AppColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

data class McpServerConnectionUiState(val connecting: Boolean = false, val error: String? = null)

object McpServerSettingsReducer {
    fun started(state: McpServerConnectionUiState) = state.copy(connecting = true, error = null)
    fun succeeded(state: McpServerConnectionUiState) = state.copy(connecting = false, error = null)
    fun failed(state: McpServerConnectionUiState, error: String) = state.copy(connecting = false, error = error)
}

@Composable
internal fun McpServerSettingsEntry() {
    val context = LocalContext.current
    val resources = LocalResources.current
    val app = context.applicationContext as PoLangApplication
    val registry = app.container.mcpServerRegistry
    val scope = rememberCoroutineScope()
    val servers by registry.servers.collectAsState(initial = emptyList())
    val cloudAgent by app.container.userPreferencesRepository.cloudAgentEnabledFlow.collectAsState(initial = false)
    var showDialog by remember { mutableStateOf(false) }
    var endpoint by remember { mutableStateOf("https://weathersg.sausheong.dev/mcp") }
    var state by remember { mutableStateOf(McpServerConnectionUiState()) }
    var connectJob by remember { mutableStateOf<Job?>(null) }

    fun closeDialog() {
        connectJob?.cancel()
        state = McpServerSettingsReducer.succeeded(state)
        showDialog = false
    }

    LaunchedEffect(Unit) { registry.restoreConnections() }

    McpServerEntryRow(serverCount = servers.size, onClick = { showDialog = true })

    if (!showDialog) return
    AlertDialog(
        onDismissRequest = ::closeDialog,
        title = { Text(stringResource(R.string.mcp_servers_title)) },
        text = {
            McpServerDialogContent(
                endpoint = endpoint,
                onEndpointChange = { endpoint = it },
                cloudAgent = cloudAgent,
                state = state,
                servers = servers,
                onEnabledChange = { serverId, enabled ->
                    scope.launch {
                        runCatching { registry.setEnabled(serverId, enabled) }
                            .onFailure { error ->
                                if (error is CancellationException) throw error
                                state = McpServerSettingsReducer.failed(
                                    state,
                                    resources.getString(R.string.mcp_server_connect_failed),
                                )
                            }
                    }
                },
                onDelete = { serverId ->
                    scope.launch {
                        registry.remove(serverId)
                        app.container.mcpAppArtifactRepository.deleteServer(serverId)
                    }
                },
            )
        },
        confirmButton = {
            TextButton(
                enabled = !state.connecting && !cloudAgent &&
                    McpEndpointPolicy.isAllowed(endpoint, BuildConfig.DEBUG),
                onClick = {
                    state = McpServerSettingsReducer.started(state)
                    connectJob = scope.launch {
                        runCatching { registry.connect(endpoint.trim()) }
                            .onSuccess { state = McpServerSettingsReducer.succeeded(state) }
                            .onFailure { error ->
                                if (error is CancellationException) throw error
                                state = McpServerSettingsReducer.failed(
                                    state,
                                    resources.getString(R.string.mcp_server_connect_failed),
                                )
                            }
                    }
                },
            ) {
                Text(stringResource(if (state.connecting) R.string.mcp_server_connecting else R.string.mcp_server_connect))
            }
        },
        dismissButton = {
            TextButton(onClick = ::closeDialog) {
                Text(stringResource(R.string.mcp_server_close))
            }
        },
    )
}

@Composable
private fun McpServerEntryRow(serverCount: Int, onClick: () -> Unit) {
    SettingsListRow(
        title = stringResource(R.string.mcp_servers_title),
        subtitle = stringResource(R.string.mcp_servers_subtitle),
        valueText = serverCount.takeIf { it > 0 }?.toString(),
        icon = Icons.Outlined.Cloud,
        iconBlockColor = AppColors.vibrantBlue,
        onClick = onClick,
    )
}

@Composable
private fun McpServerDialogContent(
    endpoint: String,
    onEndpointChange: (String) -> Unit,
    cloudAgent: Boolean,
    state: McpServerConnectionUiState,
    servers: List<McpServerConfig>,
    onEnabledChange: (String, Boolean) -> Unit,
    onDelete: (String) -> Unit,
) {
    Column {
        Text(
            text = stringResource(R.string.mcp_server_weathersg_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = endpoint,
            onValueChange = onEndpointChange,
            label = { Text(stringResource(R.string.mcp_server_endpoint_label)) },
            singleLine = true,
            enabled = !state.connecting,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        )
        if (cloudAgent) {
            Text(
                text = stringResource(R.string.mcp_server_cloud_required),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        state.error?.let { error ->
            Text(
                text = error,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        servers.forEach { server ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(server.name, style = MaterialTheme.typography.bodyLarge)
                    Text(server.endpoint, style = MaterialTheme.typography.bodySmall)
                }
                Switch(
                    checked = server.enabled,
                    onCheckedChange = { enabled -> onEnabledChange(server.id, enabled) },
                )
                IconButton(onClick = { onDelete(server.id) }) {
                    Icon(
                        imageVector = Icons.Outlined.Delete,
                        contentDescription = stringResource(R.string.mcp_server_delete),
                    )
                }
            }
        }
    }
}
