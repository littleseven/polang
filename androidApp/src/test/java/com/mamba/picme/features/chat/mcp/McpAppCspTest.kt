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
    fun cspMetaIsPrependedBeforeAnyUntrustedMarkup() {
        val policy = McpAppCsp.from(meta("""{"ui":{"csp":{"resourceDomains":["https://www.onemap.gov.sg"]}}}"""))
        val html = policy.inject("<!-- <head> --><html><head><title>map</title></head><body></body></html>")

        assertTrue(html.indexOf("Content-Security-Policy") < html.indexOf("<!-- <head> -->"))
        assertTrue(html.contains("https://www.onemap.gov.sg"))
    }

    @Test
    fun maliciousCspDomainsCannotInjectDirectivesOrFrames() {
        val policy = McpAppCsp.from(meta("""{
          "ui": {"csp": {
            "resourceDomains": ["https://a.test; connect-src *; frame-src *", "https://safe.test"],
            "frameDomains": ["https://frames.test"]
          }}
        }"""))
        val header = policy.headerValue()

        assertTrue(header.contains("https://safe.test"))
        assertFalse(header.contains("connect-src *"))
        assertFalse(header.contains("frame-src *"))
        assertTrue(header.contains("frame-src 'none'"))
        assertFalse(policy.allows("https://a.test; connect-src *; frame-src *"))
    }

    @Test
    fun wildcardRequiresRealSubdomainAndPortsMustMatch() {
        val policy = McpAppCsp.from(meta("""{
          "ui": {"csp": {"resourceDomains": ["https://*.openstreetmap.org", "https://api.test:8443"]}}
        }"""))

        assertTrue(policy.allows("https://tile.openstreetmap.org/1.png"))
        assertFalse(policy.allows("https://evilopenstreetmap.org/1.png"))
        assertFalse(policy.allows("https://openstreetmap.org/1.png"))
        assertTrue(policy.allows("https://api.test:8443/weather"))
        assertFalse(policy.allows("https://api.test/weather"))
        assertFalse(policy.allows("https://api.test:9443/weather"))
    }

    private fun meta(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
}
