package com.mamba.picme.agent.core.remote.catalog

import com.mamba.picme.agent.core.remote.config.RemoteModelConfig
import com.mamba.picme.agent.core.remote.config.RemoteModelProvider
import kotlin.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface ByokCatalogFetchResult {
    data class Success(val body: String, val etag: String) : ByokCatalogFetchResult
    data object NotModified : ByokCatalogFetchResult
    data object Failure : ByokCatalogFetchResult
}

interface ByokCatalogTransport {
    suspend fun fetch(etag: String?): ByokCatalogFetchResult
}

interface ByokCatalogCacheStore {
    suspend fun read(): String?
    suspend fun write(snapshotJson: String)
}

class ByokCatalogRepository(
    private val transport: ByokCatalogTransport,
    private val store: ByokCatalogCacheStore,
    bundledProviders: List<RemoteModelProvider> = RemoteModelConfig.PROVIDERS,
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val mutex = Mutex()
    private val _providers = MutableStateFlow(bundledProviders)
    val providers: StateFlow<List<RemoteModelProvider>> = _providers.asStateFlow()

    private var loaded = false
    private var cached: CachedByokCatalog? = null
    private var lastAttemptMs = 0L

    suspend fun refresh(force: Boolean = false) {
        mutex.withLock {
            ensureLoaded()
            val now = nowMs()
            if (!force) {
                if (lastAttemptMs != 0L && now - lastAttemptMs < RETRY_INTERVAL_MS) return
                cached?.let { if (now - it.syncedAtMs < SYNC_TTL_MS) return }
            }
            lastAttemptMs = now
            when (val result = transport.fetch(cached?.etag)) {
                is ByokCatalogFetchResult.Success -> {
                    val catalog = ByokCatalogCodec.parseOrNull(result.body) ?: return
                    val snapshot = CachedByokCatalog(result.body, result.etag, nowMs())
                    cached = snapshot
                    _providers.value = catalog.providers
                    persist(snapshot)
                }
                ByokCatalogFetchResult.NotModified -> {
                    val current = cached ?: return
                    val snapshot = current.copy(syncedAtMs = nowMs())
                    cached = snapshot
                    persist(snapshot)
                }
                ByokCatalogFetchResult.Failure -> Unit
            }
        }
    }

    private suspend fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val snapshot = store.read()?.let(ByokCatalogCodec::decodeCache) ?: return
        val catalog = ByokCatalogCodec.parseOrNull(snapshot.catalogJson) ?: return
        cached = snapshot
        _providers.value = catalog.providers
    }

    private suspend fun persist(snapshot: CachedByokCatalog) {
        runCatching { store.write(ByokCatalogCodec.encodeCache(snapshot)) }
    }

    companion object {
        const val SYNC_TTL_MS = 30 * 60 * 1000L
        const val RETRY_INTERVAL_MS = 60 * 1000L
    }
}
