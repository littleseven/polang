package com.mamba.picme.server.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenUsageTest {

    @Test
    fun `fromUpstreamBytes parses usage, cached tokens, derived total, and invalid payloads`() {
        assertEquals(
            TokenUsage(100, 50, 150, cached = null),
            fromUpstreamBytes("""{"id":"x","usage":{"prompt_tokens":100,"completion_tokens":50,"total_tokens":150}}""".toByteArray()),
        )
        assertEquals(
            TokenUsage(10, 5, 15),
            fromUpstreamBytes("""{"usage":{"prompt_tokens":10,"completion_tokens":5}}""".toByteArray()),
        )
        assertEquals(
            TokenUsage(100, 50, 150, cached = 64),
            fromUpstreamBytes("""{"usage":{"prompt_tokens":100,"completion_tokens":50,"total_tokens":150,"prompt_tokens_details":{"cached_tokens":64}}}""".toByteArray()),
        )
        assertNull(fromUpstreamBytes("""{"id":"x"}""".toByteArray()))
        assertNull(fromUpstreamBytes("not json".toByteArray()))
    }

    @Test
    fun `fromSseStream parses trailing usage, crlf, cached tokens, and skips garbage`() {
        assertEquals(
            TokenUsage(10, 5, 15),
            fromSseStream(
                "data: {\"choices\":[{\"delta\":{\"content\":\"你\"}}]}\n\n" +
                    "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5,\"total_tokens\":15}}\n\n" +
                    "data: [DONE]\n\n",
            ),
        )
        assertEquals(
            TokenUsage(3, 2, 5),
            fromSseStream(
                "data: {\"choices\":[{\"delta\":{\"content\":\"hi\"}}]}\r\n\r\n" +
                    "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":3,\"completion_tokens\":2,\"total_tokens\":5}}\r\n\r\n" +
                    "data: [DONE]\r\n\r\n",
            ),
        )
        assertEquals(
            TokenUsage(1, 2, 3),
            fromSseStream("data: not-json\n\n: comment line\n\ndata: {\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":2}}\n\ndata: [DONE]\n\n"),
        )
        assertEquals(
            TokenUsage(12, 7, 19, cached = 0),
            fromSseStream(
                "data: {\"choices\":[{\"delta\":{\"content\":\"hi\"}}]}\n\n" +
                    "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":7,\"total_tokens\":19,\"prompt_tokens_details\":{\"cached_tokens\":0}}}\n\n" +
                    "data: [DONE]\n\n",
            ),
        )
        assertNull(fromSseStream("data: {\"choices\":[{\"delta\":{\"content\":\"hi\"}}]}\n\ndata: [DONE]\n\n"))
    }

    @Test
    fun `costCny and defaultPrices compute costs and cover routed deepseek models`() {
        val prices = mapOf("m" to Price(inPerMillion = 2.0, outPerMillion = 8.0))
        assertEquals(6.0, costCny(TokenUsage(1_000_000, 500_000, 1_500_000), "m", prices), 0.000001)
        assertEquals(0.0, costCny(TokenUsage(1_000_000, 0, 1_000_000), "nope", prices), 0.0)
        assertEquals(0.0, costCny(null, "m", prices), 0.0)

        val defaults = defaultPrices()
        listOf(
            "deepseek/deepseek-chat",
            "deepseek-v4-flash", "deepseek-v4-pro",
            "deepseek-v4-flash-202605", "deepseek-v4-pro-202606",
        ).forEach { model ->
            assertNotNull("defaultPrices 缺 $model", defaults[model])
        }
        defaults.values.forEach { price ->
            assertTrue("单价应为正数: $price", price.inPerMillion > 0 && price.outPerMillion > 0)
        }
    }
}
