package com.mamba.picme.data.repository

import com.mamba.picme.agent.core.mcp.McpServerConfig
import com.mamba.picme.agent.core.mcp.McpServerConfigStore
import com.mamba.picme.domain.repository.UserSettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

class McpServerRepository(
    private val settings: UserSettingsRepository,
) : McpServerConfigStore {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(McpServerConfig.serializer())
    private val mutex = Mutex()

    override val configs: Flow<List<McpServerConfig>> = settings.mcpServersJsonFlow.map { raw ->
        runCatching { json.decodeFromString(serializer, raw) }.getOrDefault(emptyList())
    }

    override suspend fun upsert(config: McpServerConfig) = mutex.withLock {
        val current = configs.first().filterNot { it.id == config.id }
        settings.updateMcpServersJson(json.encodeToString(serializer, current + config))
    }

    override suspend fun remove(id: String) = mutex.withLock {
        settings.updateMcpServersJson(json.encodeToString(serializer, configs.first().filterNot { it.id == id }))
    }
}
