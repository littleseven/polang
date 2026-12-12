package com.mamba.picme.agent.core.mcp

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

interface McpServerConfigStore {
    val configs: Flow<List<McpServerConfig>>
    suspend fun upsert(config: McpServerConfig)
    suspend fun remove(id: String)
}

fun interface McpClientFactory {
    fun create(endpoint: String): McpClient
}

class McpServerRegistry(
    private val store: McpServerConfigStore,
    private val clientFactory: McpClientFactory,
    private val artifactHandler: McpArtifactHandler,
) {
    val servers: Flow<List<McpServerConfig>> = store.configs

    var catalogVersion: Int = 0
        private set

    private val connections = mutableMapOf<String, ConnectedServer>()

    suspend fun connect(endpoint: String): McpServerConfig {
        val id = McpToolNaming.serverId(endpoint)
        connections[id]?.client?.close()
        val client = clientFactory.create(endpoint)
        client.connect()
        val tools = client.listTools()
        val config = McpServerConfig(id, id, endpoint)
        connections[id] = ConnectedServer(config, client, tools)
        store.upsert(config)
        catalogVersion += 1
        return config
    }

    suspend fun restoreConnections() {
        val enabled = store.configs.firstEnabled()
        enabled.forEach { saved ->
            if (saved.id !in connections) {
                runCatching { connect(saved.endpoint) }
            }
        }
    }

    fun modelTools(): List<McpKoogTool> = connections.values
        .filter { it.config.enabled }
        .flatMap { connected ->
            connected.tools
                .filter { it.visibleToModel && it.readOnly }
                .map { tool -> McpKoogTool(connected.config, tool, connected.client, artifactHandler) }
        }

    suspend fun readResource(serverId: String, uri: String): McpResource {
        val connected = connections[serverId] ?: run {
            val saved = store.configs.first().firstOrNull { it.id == serverId && it.enabled }
                ?: throw McpException(-32001, "MCP server is not connected")
            connect(saved.endpoint)
            connections.getValue(serverId)
        }
        if (!connected.config.enabled) throw McpException(-32001, "MCP server is disabled")
        return connected.client.readResource(uri)
    }

    suspend fun setEnabled(id: String, enabled: Boolean) {
        val connected = connections[id] ?: return
        val updated = connected.config.copy(enabled = enabled)
        connections[id] = connected.copy(config = updated)
        store.upsert(updated)
        catalogVersion += 1
    }

    suspend fun remove(id: String) {
        connections.remove(id)?.client?.close()
        store.remove(id)
        catalogVersion += 1
    }

    private data class ConnectedServer(
        val config: McpServerConfig,
        val client: McpClient,
        val tools: List<McpTool>,
    )
}

private suspend fun Flow<List<McpServerConfig>>.firstEnabled(): List<McpServerConfig> =
    first().filter { it.enabled }
