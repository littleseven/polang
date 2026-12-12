package com.mamba.picme.agent.core.mcp

import com.mamba.picme.domain.chat.McpAppDisplayMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

sealed interface McpAppEffect {
    data class SendToView(val message: JsonObject) : McpAppEffect
    data class Resize(val heightPx: Int) : McpAppEffect
    data class SetDisplayMode(val mode: McpAppDisplayMode) : McpAppEffect
    data class OpenLink(val url: String) : McpAppEffect
    data class Reject(val id: Int, val code: Int, val message: String) : McpAppEffect
    data class Audit(val method: String) : McpAppEffect
}

class McpAppsProtocol(
    private val tool: McpTool,
    private val arguments: JsonObject,
    private val result: JsonObject,
) {
    val outbound = mutableListOf<McpAppEffect>()

    private var initialized = false
    private var inputSent = false
    private var resultSent = false
    private var displayMode = McpAppDisplayMode.INLINE
    private var appDisplayModes = setOf(McpAppDisplayMode.INLINE)

    fun onMessage(message: JsonObject) {
        val method = message.stringOrNull("method") ?: return
        val params = message.jsonObjectOrNull("params") ?: JsonObject(emptyMap())
        when (method) {
            "ui/initialize" -> initialize(message, params)
            "ui/notifications/initialized" -> sendInitialData()
            "ping" -> message.intOrNull("id")?.let { id -> respond(id, buildJsonObject { }) }
            "ui/notifications/size-changed" -> resize(params)
            "ui/request-display-mode" -> requestDisplayMode(message, params)
            "ui/open-link" -> openLink(message, params)
            "notifications/message" -> outbound += McpAppEffect.Audit(method)
            else -> message.intOrNull("id")?.let { id -> reject(id, -32601, "Method not supported: $method") }
        }
    }

    fun hostContextChanged(theme: String? = null, mode: McpAppDisplayMode? = null) {
        mode?.let {
            displayMode = it
            outbound += McpAppEffect.SetDisplayMode(it)
        }
        outbound += McpAppEffect.SendToView(buildJsonObject {
            put("jsonrpc", "2.0")
            put("method", "ui/notifications/host-context-changed")
            putJsonObject("params") {
                theme?.let { put("theme", it) }
                mode?.let { put("displayMode", it.name.lowercase()) }
            }
        })
    }

    fun cancelled(reason: String) {
        outbound += McpAppEffect.SendToView(buildJsonObject {
            put("jsonrpc", "2.0")
            put("method", "ui/notifications/tool-cancelled")
            putJsonObject("params") { put("reason", reason) }
        })
    }

    fun teardown(reason: String) {
        outbound += McpAppEffect.SendToView(buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", Int.MAX_VALUE)
            put("method", "ui/resource-teardown")
            putJsonObject("params") { put("reason", reason) }
        })
    }

    private fun initialize(message: JsonObject, params: JsonObject) {
        appDisplayModes = params.jsonObjectOrNull("appCapabilities")
            ?.jsonArrayOrNull("availableDisplayModes")
            ?.mapNotNull { it.stringOrNull() }
            ?.mapNotNull { value -> McpAppDisplayMode.entries.firstOrNull { it.name.equals(value, true) } }
            ?.toSet()
            ?: setOf(McpAppDisplayMode.INLINE, McpAppDisplayMode.FULLSCREEN)
        message.intOrNull("id")?.let { id ->
            outbound += McpAppEffect.SendToView(buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", id)
                putJsonObject("result") {
                    put("protocolVersion", "2026-01-26")
                    putJsonObject("hostCapabilities") { putJsonObject("openLinks") { } }
                    putJsonObject("hostInfo") {
                        put("name", "polang")
                        put("version", "1.0")
                    }
                    putJsonObject("hostContext") {
                        putJsonObject("toolInfo") {
                            put("id", message["id"] ?: kotlinx.serialization.json.JsonNull)
                            put("tool", Json.encodeToJsonElement(McpTool.serializer(), tool))
                        }
                        put("theme", "light")
                        put("displayMode", displayMode.name.lowercase())
                        putJsonArray("availableDisplayModes") {
                            add("inline")
                            add("fullscreen")
                        }
                        putJsonObject("containerDimensions") {
                            put("width", 360)
                            put("maxHeight", 1200)
                        }
                        put("platform", "mobile")
                        putJsonObject("deviceCapabilities") { put("touch", true) }
                    }
                }
            })
        }
    }

    private fun sendInitialData() {
        if (initialized) return
        initialized = true
        if (!inputSent) {
            inputSent = true
            outbound += McpAppEffect.SendToView(buildJsonObject {
                put("jsonrpc", "2.0")
                put("method", "ui/notifications/tool-input")
                putJsonObject("params") { put("arguments", arguments) }
            })
        }
        if (!resultSent) {
            resultSent = true
            outbound += McpAppEffect.SendToView(buildJsonObject {
                put("jsonrpc", "2.0")
                put("method", "ui/notifications/tool-result")
                put("params", result)
            })
        }
    }

    private fun resize(params: JsonObject) {
        val height = params.intOrNull("height") ?: return
        outbound += McpAppEffect.Resize(height.coerceIn(120, 1200))
    }

    private fun requestDisplayMode(message: JsonObject, params: JsonObject) {
        val id = message.intOrNull("id") ?: return
        val requested = params.stringOrNull("mode")
        val mode = McpAppDisplayMode.entries.firstOrNull { it.name.equals(requested, true) }
        if (mode != null && mode in appDisplayModes) displayMode = mode
        outbound += McpAppEffect.SetDisplayMode(displayMode)
        respond(id, buildJsonObject { put("mode", displayMode.name.lowercase()) })
    }

    private fun openLink(message: JsonObject, params: JsonObject) {
        val id = message.intOrNull("id") ?: return
        val url = params.stringOrNull("url").orEmpty()
        if (url.startsWith("https://") || url.startsWith("http://")) {
            outbound += McpAppEffect.OpenLink(url)
            respond(id, buildJsonObject { })
        } else {
            reject(id, -32000, "Invalid URL")
        }
    }

    private fun respond(id: Int, result: JsonObject) {
        outbound += McpAppEffect.SendToView(buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("result", result)
        })
    }

    private fun reject(id: Int, code: Int, message: String) {
        outbound += McpAppEffect.Reject(id, code, message)
        outbound += McpAppEffect.SendToView(buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            putJsonObject("error") {
                put("code", code)
                put("message", message)
            }
        })
    }
}

private fun JsonObject.intOrNull(key: String): Int? =
    (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.intOrNull
