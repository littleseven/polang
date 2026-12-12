package com.mamba.picme.server.websearch

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSearchServiceTest {

    @Test
    fun `extractImageUrls and excerpt filter https images, dedup, cap, and clean markdown`() {
        val md = """
            正文 ![封面](https://cdn.example.com/a.jpg) 中间
            ![重复](https://cdn.example.com/a.jpg)
            ![非https](http://cdn.example.com/b.jpg)
            ![另一张](<https://cdn.example.com/c.png>)
        """.trimIndent()
        assertEquals(listOf("https://cdn.example.com/a.jpg", "https://cdn.example.com/c.png"), WebSearchService.extractImageUrls(md))

        val sixImages = (1..6).joinToString("\n") { "![图$it](https://cdn.example.com/$it.jpg)" }
        assertEquals(
            listOf("https://cdn.example.com/1.jpg", "https://cdn.example.com/2.jpg", "https://cdn.example.com/3.jpg"),
            WebSearchService.extractImageUrls(sixImages),
        )
        assertEquals(emptyList<String>(), WebSearchService.extractImageUrls("纯文本 [链接](https://example.com)"))

        assertEquals("第一段 第二段 第三段", WebSearchService.excerpt("第一段 ![图](https://cdn.example.com/a.jpg) 第二段\n\n  第三段"))
        assertEquals(WebSearchService.MAX_CONTENT_EXCERPT_CHARS, WebSearchService.excerpt("字".repeat(1000)).length)
    }

    @Test
    fun `parseResults and toClientJson normalize results and omit empty fields`() {
        val body = """
            {"results":[
              {"title":"标题A","url":"https://a.example.com","snippet":"摘要A",
               "content":"正文 ![配图](https://cdn.example.com/a.jpg) 后续",
               "site_name":"站点A","date":"2026-06-01T00:00:00+00:00","authority":3},
              {"title":"","url":"https://b.example.com","snippet":"无标题应被丢弃","content":""},
              {"title":"标题C","url":"https://c.example.com","snippet":"摘要C","content":null}
            ]}
        """.trimIndent()
        val results = WebSearchService.parseResults(body)
        assertEquals(2, results.size)
        assertEquals("标题A", results[0].title)
        assertEquals(listOf("https://cdn.example.com/a.jpg"), results[0].images)
        assertEquals("正文 后续", results[0].contentExcerpt)
        assertEquals("站点A", results[0].siteName)
        assertEquals(emptyList<String>(), results[1].images)

        assertEquals(emptyList<WebSearchResult>(), WebSearchService.parseResults("not json"))
        assertEquals(emptyList<WebSearchResult>(), WebSearchService.parseResults("{}"))

        val json = WebSearchService.toClientJson(
            listOf(WebSearchResult("标题", "https://a.example.com", "摘要", null, null, listOf("https://cdn.example.com/a.jpg"), "")),
        )
        assertEquals("ok", json["status"]?.toString()?.trim('"'))
        val resultStr = json["results"]!!.toString()
        assertTrue(resultStr.contains("images") && !resultStr.contains("site_name") && !resultStr.contains("content_excerpt"))
    }

    @Test
    fun `search maps 200, 402, network errors, and upstream timeout`() {
        runBlocking {
            val okService = WebSearchService(
                HttpClient(MockEngine {
                    respond("""{"results":[{"title":"t","url":"https://a.example.com","snippet":"s","content":"x ![i](https://cdn.example.com/i.jpg)"}]}""", HttpStatusCode.OK)
                }),
                apiKey = "k",
            )
            val okOutcome = okService.search("q", 5) as SearchOutcome.Success
            assertEquals(listOf("https://cdn.example.com/i.jpg"), okOutcome.results.single().images)

            val billingService = WebSearchService(
                HttpClient(MockEngine { respond("""{"error":{"message":"balance"}}""", HttpStatusCode.PaymentRequired) }),
                apiKey = "k",
            )
            assertEquals(SearchOutcome.Unavailable("insufficient_balance"), billingService.search("q", 5))

            val netErrService = WebSearchService(
                HttpClient(MockEngine { throw java.net.SocketTimeoutException("timeout") }),
                apiKey = "k",
            )
            assertTrue(netErrService.search("q", 5) is SearchOutcome.Unavailable)
        }

        runTest {
            val timeoutService = WebSearchService(
                HttpClient(MockEngine {
                    kotlinx.coroutines.delay(WebSearchService.UPSTREAM_TIMEOUT_MS + 60_000L)
                    respond("""{"results":[]}""", HttpStatusCode.OK)
                }),
                apiKey = "k",
            )
            assertEquals(SearchOutcome.Unavailable("upstream_timeout"), timeoutService.search("q", 5))
        }
    }
}
