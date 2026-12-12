package com.mamba.picme.features.chat.mcp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpAppCspTest {
    @Test
    fun declaredDomainsAreAllowedAndOthersRejected() {
        val policy = McpAppCsp.from(meta("""{
          "ui": {"csp": {
            "connectDomains": ["https://api.open-meteo.com"],
            "resourceDomains": ["https://www.onemap.gov.sg", "https://*.openstreetmap.org"]
          }}
        }"""))

        assertTrue(policy.allows("https://www.onemap.gov.sg/tiles/1.png"))
        assertTrue(policy.allows("https://tile.openstreetmap.org/1.png"))
        assertTrue(policy.allows("https://api.open-meteo.com/weather"))
        assertFalse(policy.allows("https://evil.test/x.js"))
        assertFalse(policy.allows("http://www.onemap.gov.sg/tiles/1.png"))
    }

    @Test
    fun missingCspUsesRestrictiveDefault() {
        val policy = McpAppCsp.from(JsonObject(emptyMap()))
        val header = policy.headerValue()

        assertTrue(header.contains("default-src 'none'"))
        assertTrue(header.contains("connect-src 'none'"))
        assertTrue(header.contains("frame-src 'none'"))
        assertFalse(policy.allows("https://evil.test"))
    }

    @Test
    fun cspMetaIsInjectedIntoExistingHead() {
        val policy = McpAppCsp.from(meta("""{"ui":{"csp":{"resourceDomains":["https://www.onemap.gov.sg"]}}}"""))
        val html = policy.inject("<html><head><title>map</title></head><body></body></html>")

        assertTrue(html.indexOf("Content-Security-Policy") > html.indexOf("<head>"))
        assertTrue(html.contains("https://www.onemap.gov.sg"))
    }

    private fun meta(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
}
