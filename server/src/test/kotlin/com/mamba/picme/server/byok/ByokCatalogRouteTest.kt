package com.mamba.picme.server.byok

import com.mamba.picme.agent.core.remote.catalog.ByokCatalogCodec
import com.mamba.picme.server.routes.byokCatalogRoute
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import java.io.File
import kotlin.io.path.createTempDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ByokCatalogRouteTest {

    @Test
    fun servesCompletePublicCatalog() = testApplication {
        val file = File(System.getProperty("user.dir"), "byok-catalog.json")
        application { routing { byokCatalogRoute(ByokCatalogCenter(file)) } }

        val response = client.get("/v1/byok/catalog")
        val body = response.bodyAsText()
        val catalog = ByokCatalogCodec.parse(body)
        val ids = catalog.providers.map { it.providerId }

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("public, max-age=300", response.headers[HttpHeaders.CacheControl])
        assertTrue(ids.containsAll(setOf(
            "zhipu-glm", "google-gemini", "zhipu-glm-coding", "kimi-code-plan",
            "aliyun-token-plan", "aliyun-coding-plan", "volcengine-ark-coding",
            "baidu-qianfan-token-plan", "tencent-tokenhub-coding", "minimax-token-plan",
        )))
        assertTrue(catalog.providers.filter { it.planKind.name != "STANDARD" }.all { !it.cloudAgentAllowed })
        assertFalse(body.contains("modelMap"))
        assertFalse(body.contains("defaultModel"))
        assertFalse(body.contains("ChannelConfig"))
        assertFalse(body.contains("apiToken"))
    }

    @Test
    fun returnsNotModifiedForMatchingEtag() = testApplication {
        val file = File(System.getProperty("user.dir"), "byok-catalog.json")
        application { routing { byokCatalogRoute(ByokCatalogCenter(file)) } }

        val first = client.get("/v1/byok/catalog")
        val etag = first.headers[HttpHeaders.ETag]!!
        val second = client.get("/v1/byok/catalog") { header(HttpHeaders.IfNoneMatch, etag) }

        assertEquals(HttpStatusCode.NotModified, second.status)
    }

    @Test
    fun malformedAssetReturnsServiceUnavailable() = testApplication {
        val directory = createTempDirectory("byok-catalog-test")
        val file = directory.resolve("catalog.json").toFile().apply { writeText("{broken") }
        application { routing { byokCatalogRoute(ByokCatalogCenter(file)) } }

        val response = client.get("/v1/byok/catalog")

        assertEquals(HttpStatusCode.ServiceUnavailable, response.status)
        assertTrue(response.bodyAsText().contains("byok_catalog_unavailable"))
        file.delete()
        directory.toFile().delete()
    }
}
