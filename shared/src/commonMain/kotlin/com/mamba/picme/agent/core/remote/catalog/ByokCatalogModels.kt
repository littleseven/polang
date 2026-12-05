package com.mamba.picme.agent.core.remote.catalog

import com.mamba.picme.agent.core.remote.config.RemoteModelProvider
import kotlinx.serialization.Serializable

data class ByokCatalog(
    val schemaVersion: Int,
    val revision: String,
    val providers: List<RemoteModelProvider>,
)

@Serializable
data class CachedByokCatalog(
    val catalogJson: String,
    val etag: String,
    val syncedAtMs: Long,
)
