package com.mamba.picme.domain.capability

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.agents.core.tools.ToolParameterDescriptor
import ai.koog.agents.core.tools.ToolParameterType
import com.mamba.picme.agent.core.model.command.CommandRisk
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull

enum class CapabilityExecutorKind { NATIVE, QUICKJS, MCP, CLOUD }

enum class DataExitPolicy { LOCAL_ONLY, TEXT_METADATA, REMOTE_TEXT }

data class CapabilityDescriptor(
    val id: String,
    val version: Int,
    val inputSchemaJson: String,
    val outputSchemaJson: String,
    val executorKind: CapabilityExecutorKind,
    val riskLevel: CommandRisk?,
    val scopes: Set<String>?,
    val dataExitPolicy: DataExitPolicy?,
    val requiredPermissions: Set<String>,
    val timeoutMs: Long,
    val idempotent: Boolean,
    val reversible: Boolean,
    val remoteInvocable: Boolean,
    val description: String,
)

internal fun CapabilityDescriptor.toKoogDescriptor(): ToolDescriptor {
    val schema = Json.parseToJsonElement(inputSchemaJson).jsonObject
    val properties = schema["properties"] as? JsonObject ?: JsonObject(emptyMap())
    val required = schema["required"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }?.toSet()
        ?: properties.keys
    fun parameter(name: String, definition: JsonObject): ToolParameterDescriptor {
        val type = when (definition["type"]?.jsonPrimitive?.contentOrNull) {
            "number" -> ToolParameterType.Float
            "integer" -> ToolParameterType.Integer
            "boolean" -> ToolParameterType.Boolean
            else -> ToolParameterType.String
        }
        return ToolParameterDescriptor(
            name = name,
            description = definition["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            type = type,
        )
    }
    return ToolDescriptor(
        name = id,
        description = description,
        requiredParameters = properties.mapNotNull { (name, value) ->
            (value as? JsonObject)?.takeIf { name in required }?.let { parameter(name, it) }
        },
        optionalParameters = properties.mapNotNull { (name, value) ->
            (value as? JsonObject)?.takeIf { name !in required }?.let { parameter(name, it) }
        },
    )
}
