package com.mamba.picme.agent.core.remote.catalog

import com.mamba.picme.agent.core.remote.config.RemoteModelProvider
import com.mamba.picme.agent.core.remote.config.RemoteProtocol
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ByokCatalogRepositoryTest {

    @Test
    fun `replaces valid cache with remote catalog`() = runTest {
        val cached = catalogJson("cached", "cached-model")
        val remote = catalogJson("remote", "remote-model")
        val store = FakeStore(ByokCatalogCodec.encodeCache(CachedByokCatalog(cached, "old", 1_000)))
        val transport = FakeTransport(ByokCatalogFetchResult.Success(remote, "new"))
        var now = 40 * 60 * 1000L
        val repository = ByokCatalogRepository(transport, store, bundled, nowMs = { now })

        repository.refresh()
        assertEquals(listOf("remote-model"), repository.providers.value.models())
        assertEquals("new", ByokCatalogCodec.decodeCache(store.value.orEmpty())?.etag)
    }

    @Test
    fun `keeps last valid catalog on network failure and throttles retries`() = runTest {
        val transport = FakeTransport(ByokCatalogFetchResult.Failure)
        var now = 100_000L
        val repository = ByokCatalogRepository(transport, FakeStore(), bundled, nowMs = { now })

        repository.refresh()
        repository.refresh()
        assertEquals(listOf("bundled-model"), repository.providers.value.models())
        assertEquals(1, transport.calls)

        now += 61_000
        repository.refresh()
        assertEquals(2, transport.calls)
    }

    @Test
    fun `not modified refreshes timestamp without replacing providers`() = runTest {
        val cached = catalogJson("cached", "cached-model")
        val store = FakeStore(ByokCatalogCodec.encodeCache(CachedByokCatalog(cached, "etag", 1_000)))
        val transport = FakeTransport(ByokCatalogFetchResult.NotModified)
        var now = 40 * 60 * 1000L
        val repository = ByokCatalogRepository(transport, store, bundled, nowMs = { now })

        repository.refresh()
        repository.refresh()
        assertEquals(listOf("cached-model"), repository.providers.value.models())
        assertEquals(now, ByokCatalogCodec.decodeCache(store.value.orEmpty())?.syncedAtMs)
        assertEquals("cached-model", ByokCatalogCodec.parseOrNull(
            ByokCatalogCodec.decodeCache(store.value.orEmpty())!!.catalogJson
        )?.providers?.single()?.models?.single())
    }

    private fun List<RemoteModelProvider>.models(): List<String> = flatMap { it.models }

    private class FakeTransport(vararg results: ByokCatalogFetchResult) : ByokCatalogTransport {
        private val results = results.toMutableList()
        var calls = 0
        override suspend fun fetch(etag: String?): ByokCatalogFetchResult {
            calls++
            return if (results.size > 1) results.removeAt(0) else results.first()
        }
    }

    private class FakeStore(var value: String? = null) : ByokCatalogCacheStore {
        override suspend fun read(): String? = value
        override suspend fun write(snapshotJson: String) { value = snapshotJson }
    }

    private companion object {
        val bundled = listOf(
            RemoteModelProvider(
                providerId = "bundled",
                displayName = "Bundled",
                baseUrl = "https://example.com/v1/",
                protocol = RemoteProtocol.OPENAI,
                models = listOf("bundled-model"),
            )
        )

        fun catalogJson(id: String, model: String): String = """
            {"schemaVersion":1,"revision":"$id","providers":[{
              "providerId":"$id","displayName":"$id","baseUrl":"https://example.com/v1/",
              "protocol":"OPENAI","models":["$model"]
            }]}
        """.trimIndent()
    }
}
