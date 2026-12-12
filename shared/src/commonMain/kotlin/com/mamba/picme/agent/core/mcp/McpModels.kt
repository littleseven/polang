package com.mamba.picme.agent.core.mcp

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class McpServerConfig(
    val id: String,
    val name: String,
    val endpoint: String,
    val enabled: Boolean = true,
)

@Serializable
data class McpTool(
    val name: String,
    val description: String = "",
    val inputSchema: JsonObject,
    @SerialName("_meta") val meta: JsonObject? = null,
    val annotations: JsonObject? = null,
) {
    val resourceUri: String?
        get() = meta?.jsonObjectOrNull("ui")?.stringOrNull("resourceUri")
            ?: meta?.stringOrNull("ui/resourceUri")

    val visibleToModel: Boolean get() = visibility.contains("model")
    val visibleToApp: Boolean get() = visibility.contains("app")

    val readOnly: Boolean
        get() = annotations?.boolOrNull("readOnlyHint") == true &&
            annotations?.boolOrNull("destructiveHint") != true

    private val visibility: Set<String>
        get() {
            val ui = meta?.jsonObjectOrNull("ui") ?: return setOf("model", "app")
            if ("visibility" !in ui) return setOf("model", "app")
            return ui.jsonArrayOrNull("visibility")
                ?.mapNotNull { (it as? JsonObject)?.stringOrNull("value") ?: it.stringOrNull() }
                ?.toSet()
                .orEmpty()
        }
}

data class McpResource(
    val uri: String,
    val mimeType: String,
    val text: String,
    val meta: JsonObject? = null,
)

class McpException(val code: Int, override val message: String) : Exception(message)

fun JsonObject.modelText(): String =
    (this["content"] as? JsonArray).orEmpty().mapNotNull { item ->
        (item as? JsonObject)?.takeIf { it.stringOrNull("type") == "text" }?.stringOrNull("text")
    }.joinToString("\n")

fun JsonObject.string(key: String): String =
    getValue(key).jsonPrimitive.content

fun JsonObject.stringOrNull(key: String): String? =
    (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull

fun JsonElement.stringOrNull(): String? =
    (this as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull

fun JsonElement.string(): String = jsonPrimitive.content

fun JsonObject.jsonObject(key: String): JsonObject =
    getValue(key) as JsonObject

fun JsonObject.jsonObjectOrNull(key: String): JsonObject? = this[key] as? JsonObject

fun JsonObject.jsonArray(key: String): JsonArray = getValue(key) as JsonArray

fun JsonObject.jsonArrayOrNull(key: String): JsonArray? = this[key] as? JsonArray

fun JsonObject.int(key: String): Int = getValue(key).jsonPrimitive.intOrNull
    ?: error("Expected integer at $key")

fun JsonObject.boolOrNull(key: String): Boolean? =
    (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.booleanOrNull
