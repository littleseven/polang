package com.mamba.picme.features.chat.mcp

import com.mamba.picme.agent.core.mcp.jsonArrayOrNull
import com.mamba.picme.agent.core.mcp.jsonObjectOrNull
import com.mamba.picme.agent.core.mcp.stringOrNull
import java.net.URI
import kotlinx.serialization.json.JsonObject

class McpAppCsp private constructor(
    private val connectDomains: List<AllowedOrigin>,
    private val resourceDomains: List<AllowedOrigin>,
    private val baseUriDomains: List<AllowedOrigin>,
) {
    fun headerValue(): String = buildString {
        append("default-src 'none'; ")
        append("script-src 'self' 'unsafe-inline' ${resourceDomains.headers()}; ")
        append("style-src 'self' 'unsafe-inline' ${resourceDomains.headers()}; ")
        append("connect-src ${if (connectDomains.isEmpty()) "'none'" else "'self' ${connectDomains.headers()}"}; ")
        append("img-src 'self' data: ${resourceDomains.headers()}; ")
        append("font-src 'self' ${resourceDomains.headers()}; ")
        append("media-src 'self' data: ${resourceDomains.headers()}; ")
        append("frame-src 'none'; ")
        append("object-src 'none'; ")
        append("base-uri ${if (baseUriDomains.isEmpty()) "'self'" else baseUriDomains.headers()};")
    }

    fun allows(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        if (uri.scheme != "https" || uri.host.isNullOrBlank() || uri.userInfo != null) return false
        val port = uri.port.takeIf { it >= 0 } ?: HTTPS_DEFAULT_PORT
        val host = uri.host.lowercase()
        return (connectDomains + resourceDomains).any { allowed -> allowed.matches(host, port) }
    }

    fun inject(html: String): String {
        val meta = "<meta http-equiv=\"Content-Security-Policy\" content=\"${headerValue().replace("\"", "&quot;")}\">"
        return "<!DOCTYPE html>$meta$html"
    }

    private data class AllowedOrigin(
        val wildcard: Boolean,
        val host: String,
        val port: Int,
    ) {
        fun header(): String = buildString {
            append("https://")
            if (wildcard) append("*.")
            append(host)
            if (port != HTTPS_DEFAULT_PORT) append(":$port")
        }

        fun matches(actualHost: String, actualPort: Int): Boolean {
            if (port != actualPort) return false
            if (!wildcard) return host == actualHost
            val suffix = ".$host"
            return actualHost.endsWith(suffix) && actualHost.length > suffix.length
        }

        companion object {
            fun parse(raw: String): AllowedOrigin? {
                if (!raw.startsWith("https://") || raw.any { it.code <= ' '.code || it in ";',\"" }) return null
                val authority = raw.removePrefix("https://")
                if (authority.isBlank() || authority.any { it in "/?#@\\" }) return null
                val colon = authority.lastIndexOf(':')
                val hostPort = if (colon >= 0) authority.substring(0, colon) else authority
                val port = if (colon >= 0) {
                    if (authority.indexOf(':') != colon) return null
                    authority.substring(colon + 1).toIntOrNull()?.takeIf { it in 1..MAX_PORT } ?: return null
                } else {
                    HTTPS_DEFAULT_PORT
                }
                val wildcard = hostPort.startsWith("*.")
                val host = hostPort.removePrefix("*.").lowercase()
                if (!validHost(host)) return null
                return AllowedOrigin(wildcard, host, port)
            }

            private fun validHost(host: String): Boolean =
                host.isNotBlank() && host.split('.').all { label ->
                    label.isNotEmpty() && label.length <= MAX_DNS_LABEL_LENGTH &&
                        label.first().isLetterOrDigit() && label.last().isLetterOrDigit() &&
                        label.all { it.isLetterOrDigit() || it == '-' }
                }
        }
    }

    companion object {
        fun from(meta: JsonObject): McpAppCsp {
            val csp = meta.jsonObjectOrNull("ui")?.jsonObjectOrNull("csp")
            fun domains(key: String): List<AllowedOrigin> =
                csp?.jsonArrayOrNull(key)?.mapNotNull { it.stringOrNull() }
                    ?.mapNotNull(AllowedOrigin::parse).orEmpty()
            return McpAppCsp(
                connectDomains = domains("connectDomains"),
                resourceDomains = domains("resourceDomains"),
                baseUriDomains = domains("baseUriDomains"),
            )
        }
    }

    private fun List<AllowedOrigin>.headers(): String = joinToString(" ") { it.header() }
}

private const val HTTPS_DEFAULT_PORT = 443
private const val MAX_PORT = 65535
private const val MAX_DNS_LABEL_LENGTH = 63
