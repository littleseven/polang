package com.mamba.picme.agent.core.remote.catalog

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine

interface IosByokCatalogTransportBridge {
    fun fetch(etag: String?, callback: (String?, String?, String) -> Unit)
}

interface IosByokCatalogCacheBridge {
    fun read(): String?
    fun write(snapshotJson: String): Boolean
}

class IosByokCatalogTransport(
    private val bridge: IosByokCatalogTransportBridge,
) : ByokCatalogTransport {
    override suspend fun fetch(etag: String?): ByokCatalogFetchResult = try {
        suspendCancellableCoroutine { continuation ->
            bridge.fetch(etag) { body, responseEtag, status ->
                val result = when (status) {
                    "success" -> body?.takeIf { it.isNotBlank() }?.let {
                        ByokCatalogFetchResult.Success(it, responseEtag.orEmpty())
                    } ?: ByokCatalogFetchResult.Failure
                    "not_modified" -> ByokCatalogFetchResult.NotModified
                    else -> ByokCatalogFetchResult.Failure
                }
                continuation.resume(result) {}
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        ByokCatalogFetchResult.Failure
    }
}

class IosByokCatalogCacheStore(
    private val bridge: IosByokCatalogCacheBridge,
) : ByokCatalogCacheStore {
    override suspend fun read(): String? = bridge.read()
    override suspend fun write(snapshotJson: String) {
        bridge.write(snapshotJson)
    }
}

fun createByokCatalogRepository(
    transportBridge: IosByokCatalogTransportBridge,
    cacheBridge: IosByokCatalogCacheBridge,
): ByokCatalogRepository = ByokCatalogRepository(
    transport = IosByokCatalogTransport(transportBridge),
    store = IosByokCatalogCacheStore(cacheBridge),
)
