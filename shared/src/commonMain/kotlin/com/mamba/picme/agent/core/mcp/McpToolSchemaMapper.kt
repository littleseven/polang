package com.mamba.picme.agent.core.mcp

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.agents.core.tools.ToolParameterDescriptor
import ai.koog.agents.core.tools.ToolParameterType
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

class McpSchemaException(message: String) : IllegalArgumentException(message)

object McpToolSchemaMapper {
    fun map(tool: McpTool, internalName: String): ToolDescriptor {
        val schema = tool.inputSchema
        if (UNSUPPORTED_TOP_LEVEL_KEYS.any(schema::containsKey)) {
            throw McpSchemaException("Unsupported top-level schema composition")
        }
        if (schema.stringOrNull("type") != "object") throw McpSchemaException("Root schema must be an object")
        val properties = schema.jsonObjectOrNull("properties") ?: emptyObject()
        if ("required" in schema && schema.jsonArrayOrNull("required") == null) {
            throw McpSchemaException("Required must be an array")
        }
        val required = schema.jsonArrayOrNull("required")?.mapNotNull { it.stringOrNull() }?.toSet().orEmpty()
        if (required.any { it !in properties }) throw McpSchemaException("Required property is not declared")
        return ToolDescriptor(
            name = internalName,
            description = tool.description,
            requiredParameters = properties.mapNotNull { (name, schema) ->
                if (name in required) (schema as? JsonObject)?.let { parameter(name, it) } else null
            },
            optionalParameters = properties.mapNotNull { (name, schema) ->
                if (name !in required) (schema as? JsonObject)?.let { parameter(name, it) } else null
            },
        )
    }

    private fun parameter(name: String, schema: JsonObject): ToolParameterDescriptor =
        ToolParameterDescriptor(name, schema.stringOrNull("description").orEmpty(), type(schema))

    private fun type(schema: JsonObject): ToolParameterType {
        schema.jsonArrayOrNull("enum")?.let { values ->
            return ToolParameterType.Enum(values.map { it.stringOrNull() ?: throw McpSchemaException("Only string enums are supported") }.toTypedArray())
        }
        schema.jsonArrayOrNull("anyOf")?.let { variants ->
            return ToolParameterType.AnyOf(variants.map { variant ->
                ToolParameterDescriptor("variant", "", type(variant as? JsonObject ?: throw McpSchemaException("Invalid anyOf variant")))
            }.toTypedArray())
        }
        val declared = when (val value = schema["type"]) {
            is JsonPrimitive -> listOf(value.contentOrNull)
            is JsonArray -> value.map { it.stringOrNull() }
            else -> emptyList()
        }.filterNotNull()
        if (declared.isEmpty() && schema.jsonObjectOrNull("properties") != null) return objectType(schema)
        if (declared.size > 1) {
            return ToolParameterType.AnyOf(declared.map { typeName ->
                ToolParameterDescriptor("variant", "", typeOf(typeName, schema))
            }.toTypedArray())
        }
        return typeOf(declared.singleOrNull() ?: throw McpSchemaException("Missing schema type"), schema)
    }

    private fun typeOf(type: String, schema: JsonObject): ToolParameterType = when (type) {
        "string" -> ToolParameterType.String
        "number" -> ToolParameterType.Float
        "integer" -> ToolParameterType.Integer
        "boolean" -> ToolParameterType.Boolean
        "null" -> ToolParameterType.Null
        "array" -> ToolParameterType.List(type(schema.jsonObjectOrNull("items") ?: throw McpSchemaException("Array items are required")))
        "object" -> objectType(schema)
        else -> throw McpSchemaException("Unsupported schema type: $type")
    }

    private fun objectType(schema: JsonObject): ToolParameterType.Object {
        val properties = schema.jsonObjectOrNull("properties") ?: emptyObject()
        return ToolParameterType.Object(
            properties = properties.map { (name, child) -> parameter(name, child as? JsonObject ?: throw McpSchemaException("Invalid property: $name")) },
            requiredProperties = schema.jsonArrayOrNull("required")?.mapNotNull { it.stringOrNull() }.orEmpty(),
            additionalProperties = schema.boolOrNull("additionalProperties"),
            additionalPropertiesType = schema.jsonObjectOrNull("additionalProperties")?.let(::type),
        )
    }
}

private fun emptyObject() = JsonObject(emptyMap())

private val UNSUPPORTED_TOP_LEVEL_KEYS = setOf("${'$'}ref", "oneOf", "allOf")
