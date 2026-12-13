package com.mamba.picme.agent.core.mcp

import com.mamba.picme.agent.core.platform.logging.Logger
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

interface McpServerConfigStore {
    val configs: Flow<List<McpServerConfig>>
    suspend fun upsert(config: McpServerConfig)
    suspend fun remove(id: String)
}

fun interface McpClientFactory {
    fun create(endpoint: String): McpClient
}

@OptIn(ExperimentalAtomicApi::class)
class McpServerRegistry(
    private val store: McpServerConfigStore,
    private val clientFactory: McpClientFactory,
    private val artifactHandler: McpArtifactHandler,
) {
    val servers: Flow<List<McpServerConfig>> = store.configs

    private val mutex = Mutex()
    private val connections = mutableMapOf<String, ConnectedServer>()

    private val catalog = AtomicReference(CatalogSnapshot(version = 0, tools = emptyList()))
    val catalogVersion: Int get() = catalog.load().version

    suspend fun connect(endpoint: String): McpServerConfig = mutex.withLock {
        connectLocked(endpoint)
    }

    private suspend fun connectLocked(endpoint: String): McpServerConfig {
        val normalizedEndpoint = endpoint.trim()
        val id = allocateServerId(normalizedEndpoint)
        val previous = connections[id]
        val client = clientFactory.create(normalizedEndpoint)
        val tools = try {
            client.connect()
            client.listTools()
        } catch (error: Throwable) {
            closeQuietly(client)
            throw error
        }
        val config = McpServerConfig(id, id, normalizedEndpoint)
        connections[id] = ConnectedServer(config, client, tools)
        store.upsert(config)
        publishCatalogLocked()
        previous?.client?.let { closeQuietly(it) }
        return config
    }

    suspend fun restoreConnections() {
        val enabled = store.configs.firstEnabled()
        enabled.forEach { saved ->
            val connected = mutex.withLock { saved.id in connections }
            if (!connected) {
                runCatching { connect(saved.endpoint) }
                    .onFailure { error -> if (error is CancellationException) throw error }
            }
        }
    }

    fun modelTools(): List<McpKoogTool> = catalog.load().tools

    fun toolCatalogSnapshot(): Pair<Int, List<McpKoogTool>> = catalog.load().version to catalog.load().tools

    suspend fun readResource(serverId: String, uri: String): McpResource {
        var connected = mutex.withLock { connections[serverId] }
        if (connected == null) {
            val saved = store.configs.first().firstOrNull { it.id == serverId && it.enabled }
                ?: throw McpException(-32001, "MCP server is not connected")
            connect(saved.endpoint)
            connected = mutex.withLock { connections.getValue(serverId) }
        }
        if (!connected.config.enabled) throw McpException(-32001, "MCP server is disabled")
        return connected.client.readResource(uri)
    }

    suspend fun setEnabled(id: String, enabled: Boolean) = mutex.withLock {
        val saved = store.configs.first().firstOrNull { it.id == id } ?: return@withLock
        if (!enabled) {
            val removed = connections.remove(id)
            store.upsert(saved.copy(enabled = false))
            publishCatalogLocked()
            removed?.client?.let { closeQuietly(it) }
            return@withLock
        }
        if (id in connections) {
            val updated = saved.copy(enabled = true)
            connections[id] = connections.getValue(id).copy(config = updated)
            store.upsert(updated)
            publishCatalogLocked()
        } else {
            connectLocked(saved.endpoint)
        }
    }

    suspend fun remove(id: String) = mutex.withLock {
        val removed = connections.remove(id)
        store.remove(id)
        publishCatalogLocked()
        removed?.client?.let { closeQuietly(it) }
    }

    private suspend fun allocateServerId(endpoint: String): String {
        val existing = connections.values.map { it.config } + store.configs.first()
        val base = McpToolNaming.serverId(endpoint)
        val collision = existing.firstOrNull { it.id == base }
        if (base != FIRST_PARTY_SERVER_ID && (collision == null || collision.endpoint == endpoint)) return base
        val hash = endpoint.hashCode().toUInt().toString(16)
        var candidate = "${base}_$hash"
        var suffix = 2
        while (existing.any { it.id == candidate && it.endpoint != endpoint }) {
            candidate = "${base}_${hash}_$suffix"
            suffix += 1
        }
        return candidate
    }

    private fun publishCatalogLocked() {
        val tools = connections.values
            .filter { it.config.enabled }
            .flatMap { connected ->
                connected.tools
                    .filter { it.visibleToModel && it.readOnly }
                    .mapNotNull { tool ->
                        runCatching { McpKoogTool(connected.config, tool, connected.client, artifactHandler) }
                            .onFailure { error ->
                                Logger.w("PoLang:McpRegistry", "Skipping unsupported tool ${tool.name}: ${error.message}")
                            }
                            .getOrNull()
                    }
            }
        catalog.store(CatalogSnapshot(catalog.load().version + 1, tools))
    }

    private companion object {
        const val FIRST_PARTY_SERVER_ID = "polang"
    }

    private suspend fun closeQuietly(client: McpClient) {
        withContext(NonCancellable) {
            withTimeoutOrNull(CLOSE_TIMEOUT_MILLIS) {
                runCatching { client.close() }
            }
        }
    }

    private data class ConnectedServer(
        val config: McpServerConfig,
        val client: McpClient,
        val tools: List<McpTool>,
    )

    private data class CatalogSnapshot(
        val version: Int,
        val tools: List<McpKoogTool>,
    )
}

private suspend fun Flow<List<McpServerConfig>>.firstEnabled(): List<McpServerConfig> =
    first().filter { it.enabled }

private const val CLOSE_TIMEOUT_MILLIS = 3000L
