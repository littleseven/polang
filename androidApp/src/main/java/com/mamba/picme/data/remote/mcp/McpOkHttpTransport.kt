package com.mamba.picme.data.remote.mcp

import com.mamba.picme.agent.core.mcp.McpException
import com.mamba.picme.agent.core.mcp.McpTransport
import com.mamba.picme.BuildConfig
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

const val MAX_MCP_BODY_BYTES = 12 * 1024 * 1024

class McpOkHttpTransport(
    private val endpoint: String,
    private val client: OkHttpClient,
    debug: Boolean = BuildConfig.DEBUG,
) : McpTransport {
    @Volatile
    var sessionId: String? = null
        private set

    init {
        if (!McpEndpointPolicy.isAllowed(endpoint, debug)) {
            throw McpException(CODE_INVALID_ENDPOINT, "Invalid MCP endpoint")
        }
    }

    override suspend fun post(request: JsonObject): JsonObject = execute(
        Request.Builder()
            .url(endpoint)
            .header("Accept", "application/json, text/event-stream")
            .header("Content-Type", "application/json")
            .apply { sessionId?.let { header("Mcp-Session-Id", it) } }
            .post(request.toString().toRequestBody("application/json".toMediaType()))
            .build(),
    ) { response ->
        response.use {
            if (response.code in REDIRECT_RANGE_START..REDIRECT_RANGE_END) throw McpException(CODE_REDIRECT, "MCP redirects are not allowed")
            if (!response.isSuccessful) throw McpException(response.code, "HTTP ${response.code}")
            response.header("Mcp-Session-Id")?.let { sessionId = it }
            val body = response.body?.let(::readLimited) ?: ""
            if (body.isBlank()) return@use buildEmptyObject()
            McpSseDecoder.decode(body, request["id"])
        }
    }

    override suspend fun close() {
        val id = sessionId ?: return
        sessionId = null
        runCatching {
            execute(
                Request.Builder()
                    .url(endpoint)
                    .header("Mcp-Session-Id", id)
                    .delete()
                    .build(),
            ) { response -> response.close() }
        }
    }

    private suspend fun <T> execute(request: Request, block: (Response) -> T): T = withContext(Dispatchers.IO) {
        suspendCancellableCoroutine { continuation ->
            val call = client.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
                .newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            continuation.resumeWith(runCatching { block(call.execute()) })
        }
    }

    private fun readLimited(body: okhttp3.ResponseBody): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        body.byteStream().use { input ->
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (output.size() + count > MAX_MCP_BODY_BYTES) {
                    throw McpException(CODE_INTERNAL_ERROR, "MCP response exceeds ${MAX_MCP_BODY_BYTES / BYTES_PER_KIB / BYTES_PER_KIB} MiB")
                }
                output.write(buffer, BUFFER_START, count)
            }
        }
        return output.toString(Charsets.UTF_8.name())
    }
}

object McpEndpointPolicy {
    fun isAllowed(endpoint: String, debug: Boolean): Boolean {
        val uri = runCatching { URI(endpoint.trim()) }.getOrNull() ?: return false
        if (uri.userInfo != null || uri.host.isNullOrBlank()) return false
        return when (uri.scheme?.lowercase()) {
            "https" -> true
            "http" -> debug && uri.host in setOf("localhost", "127.0.0.1", "::1", "0:0:0:0:0:0:0:1")
            else -> false
        }
    }
}

private fun buildEmptyObject(): JsonObject = kotlinx.serialization.json.buildJsonObject { }

private const val CODE_INVALID_ENDPOINT = -32600
private const val CODE_REDIRECT = -32000
private const val CODE_INTERNAL_ERROR = -32603
private const val READ_TIMEOUT_SECONDS = 30L
private const val CALL_TIMEOUT_SECONDS = 30L
private const val CONNECT_TIMEOUT_SECONDS = 15L
private const val REDIRECT_RANGE_START = 300
private const val REDIRECT_RANGE_END = 399
private const val BYTES_PER_KIB = 1024
private const val BUFFER_START = 0
