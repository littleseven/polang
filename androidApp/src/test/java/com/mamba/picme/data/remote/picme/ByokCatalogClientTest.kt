package com.mamba.picme.data.remote.picme

import com.mamba.picme.agent.core.remote.catalog.ByokCatalogFetchResult
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Test

class ByokCatalogClientTest {

    @Test
    fun `maps success and not modified responses`() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setHeader("ETag", "\"rev-1\"").setBody("{}"))
        server.enqueue(MockResponse().setResponseCode(304))
        server.start()
        val client = ByokCatalogClient(baseUrl = server.url("/").toString().trimEnd('/'))

        val success = client.fetch(null)
        assertEquals(ByokCatalogFetchResult.Success("{}", "\"rev-1\""), success)
        assertEquals(ByokCatalogFetchResult.NotModified, client.fetch("\"rev-1\""))
        server.takeRequest()
        assertEquals("\"rev-1\"", server.takeRequest().getHeader("If-None-Match"))
        server.shutdown()
    }

    @Test
    fun `maps http failure to failure result`() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(503))
        server.start()
        val client = ByokCatalogClient(baseUrl = server.url("/").toString().trimEnd('/'))

        assertEquals(ByokCatalogFetchResult.Failure, client.fetch(null))
        server.shutdown()
    }
}
