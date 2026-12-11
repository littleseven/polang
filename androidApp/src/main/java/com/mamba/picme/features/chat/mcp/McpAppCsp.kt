package com.mamba.picme.features.chat.mcp

import java.net.URI
import com.mamba.picme.agent.core.mcp.jsonArrayOrNull
import com.mamba.picme.agent.core.mcp.jsonObjectOrNull
import com.mamba.picme.agent.core.mcp.stringOrNull
import kotlinx.serialization.json.JsonObject

class McpAppCsp(
    private val connectDomains: List<String>,
    private val resourceDomains: List<String>,
    private val frameDomains: List<String>,
    private val baseUriDomains: List<String>,
) {
    fun headerValue(): String = buildString {
        append("default-src 'none'; ")
        append("script-src 'self' 'unsafe-inline' ${resourceDomains.joinToString(" ")}; ")
        append("style-src 'self' 'unsafe-inline' ${resourceDomains.joinToString(" ")}; ")
        append("connect-src ${if (connectDomains.isEmpty()) "'none'" else "'self' ${connectDomains.joinToString(" ")}"}; ")
        append("img-src 'self' data: ${resourceDomains.joinToString(" ")}; ")
        append("font-src 'self' ${resourceDomains.joinToString(" ")}; ")
        append("media-src 'self' data: ${resourceDomains.joinToString(" ")}; ")
        append("frame-src ${if (frameDomains.isEmpty()) "'none'" else frameDomains.joinToString(" ")}; ")
        append("object-src 'none'; ")
        append("base-uri ${if (baseUriDomains.isEmpty()) "'self'" else baseUriDomains.joinToString(" ")};")
    }

    fun allows(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        if (uri.scheme != "https" || uri.host.isNullOrBlank()) return false
        return (connectDomains + resourceDomains).any { allowed -> matches(allowed, uri) }
    }

    fun inject(html: String): String {
        val meta = "<meta http-equiv=\"Content-Security-Policy\" content=\"${headerValue().replace("\"", "&quot;")}\">"
        val head = Regex("<head[^>]*>", RegexOption.IGNORE_CASE).find(html)
        return if (head != null) {
            html.replaceRange(head.range.last + 1, head.range.last + 1, meta)
        } else {
            meta + html
        }
    }

    private fun matches(allowed: String, uri: URI): Boolean {
        val expected = runCatching { URI(allowed) }.getOrNull() ?: return false
        if (expected.scheme != uri.scheme) return false
        if (expected.port != uri.port && expected.port != -1 && uri.port != -1) return false
        val host = expected.host ?: allowed.substringAfter("://").substringBefore('/').substringBefore(':')
        return if (host.startsWith("*.")) {
            uri.host.orEmpty().endsWith(host.removePrefix("*."), ignoreCase = true)
        } else {
            uri.host.equals(host, ignoreCase = true)
        }
    }

    companion object {
        fun from(meta: JsonObject): McpAppCsp {
            val csp = meta.jsonObjectOrNull("ui")?.jsonObjectOrNull("csp")
            fun domains(key: String): List<String> =
                csp?.jsonArrayOrNull(key)?.mapNotNull { it.stringOrNull() }?.filter { it.startsWith("https://") }.orEmpty()
            return McpAppCsp(
                connectDomains = domains("connectDomains"),
                resourceDomains = domains("resourceDomains"),
                frameDomains = domains("frameDomains"),
                baseUriDomains = domains("baseUriDomains"),
            )
        }
    }
}
