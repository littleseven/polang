package com.mamba.picme.features.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mamba.picme.R
import com.mamba.picme.agent.core.remote.config.RemoteModelConfig
import com.mamba.picme.agent.core.remote.config.RemoteModelConfigs
import com.mamba.picme.core.designsystem.SettingsTokens

@Composable
internal fun RuntimeModelSelectionSection(
    configsJson: String,
    localOverrideKey: String,
    cloudOverrideKey: String,
    onLocalOverrideChange: (String) -> Unit,
    onCloudOverrideChange: (String) -> Unit,
) {
    val configs = remember(configsJson) {
        RemoteModelConfigs.fromJson(configsJson).configs.filter { it.isConfigured }
    }
    SettingsListSection {
        RuntimeModelOverrideRow(
            title = stringResource(R.string.local_agent_model_title),
            selectedKey = localOverrideKey,
            configs = configs,
            onSelected = onLocalOverrideChange,
        )
        SettingsListDivider()
        RuntimeModelOverrideRow(
            title = stringResource(R.string.cloud_agent_model_title),
            selectedKey = cloudOverrideKey,
            configs = configs.filter { it.cloudAgentAllowed },
            onSelected = onCloudOverrideChange,
        )
    }
}

@Composable
private fun RuntimeModelOverrideRow(
    title: String,
    selectedKey: String,
    configs: List<RemoteModelConfig>,
    onSelected: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedModel = configs.find { it.uniqueKey == selectedKey }?.modelId
        ?: stringResource(R.string.follow_default_model)
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(SettingsTokens.listRowHeight)
                .clickable { expanded = true }
                .padding(horizontal = SettingsTokens.listRowPaddingH),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    selectedModel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.follow_default_model)) },
                onClick = {
                    onSelected("")
                    expanded = false
                },
            )
            configs.forEach { config ->
                DropdownMenuItem(
                    text = { Text(config.modelId) },
                    onClick = {
                        onSelected(config.uniqueKey)
                        expanded = false
                    },
                )
            }
        }
    }
}
