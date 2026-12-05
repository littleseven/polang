package com.mamba.picme.agent.core.remote.catalog

import com.mamba.picme.agent.core.remote.config.RemoteModelProvider
import com.mamba.picme.agent.core.remote.config.RemotePlanKind
import com.mamba.picme.agent.core.remote.config.RemoteProtocol
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

object ByokCatalogCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(value: String): ByokCatalog {
        val wire = json.decodeFromString<ByokCatalogWire>(value)
        require(wire.schemaVersion == SUPPORTED_SCHEMA_VERSION) { "unsupported BYOK catalog schema" }
        require(wire.revision.isNotBlank()) { "missing BYOK catalog revision" }
        val providers = wire.providers.mapNotNull { it.toProvider() }.distinctBy { it.providerId }
        require(providers.isNotEmpty()) { "BYOK catalog has no supported providers" }
        return ByokCatalog(wire.schemaVersion, wire.revision, providers)
    }

    fun parseOrNull(value: String): ByokCatalog? = runCatching { parse(value) }.getOrNull()

    fun encodeCache(snapshot: CachedByokCatalog): String =
        json.encodeToString(CachedByokCatalog.serializer(), snapshot)

    fun decodeCache(value: String): CachedByokCatalog? =
        runCatching { json.decodeFromString<CachedByokCatalog>(value) }.getOrNull()

    private fun ByokProviderWire.toProvider(): RemoteModelProvider? {
        val id = providerId.trim()
        if (!PROVIDER_ID_REGEX.matches(id) || displayName.isBlank() || models.isEmpty()) return null
        if (models.any { it.isBlank() } || models.distinct().size != models.size) return null
        if (!baseUrl.isHttpsUrl() || (apiKeyUrl.isNotEmpty() && !apiKeyUrl.isHttpsUrl())) return null
        val remoteProtocol = runCatching { RemoteProtocol.valueOf(protocol) }.getOrNull() ?: return null
        val remotePlanKind = runCatching { RemotePlanKind.valueOf(planKind) }.getOrNull() ?: return null
        return RemoteModelProvider(
            providerId = id,
            displayName = displayName,
            baseUrl = baseUrl,
            protocol = remoteProtocol,
            models = models,
            isVisible = isVisible,
            apiKeyUrl = apiKeyUrl,
            planKind = remotePlanKind,
            cloudAgentAllowed = cloudAgentAllowed,
        )
    }

    private fun String.isHttpsUrl(): Boolean =
        startsWith("https://", ignoreCase = true) && !contains('?') && !contains('#')

    private const val SUPPORTED_SCHEMA_VERSION = 1
    private val PROVIDER_ID_REGEX = Regex("[a-z0-9][a-z0-9-]{0,63}")
}

@Serializable
private data class ByokCatalogWire(
    val schemaVersion: Int,
    val revision: String,
    val providers: List<ByokProviderWire>,
)

@Serializable
private data class ByokProviderWire(
    val providerId: String,
    val displayName: String,
    val baseUrl: String,
    val protocol: String,
    val models: List<String>,
    val isVisible: Boolean = true,
    val apiKeyUrl: String = "",
    val planKind: String = "STANDARD",
    val cloudAgentAllowed: Boolean = true,
)
