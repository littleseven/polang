package com.mamba.picme.agent.core.mcp

import ai.koog.agents.core.tools.ToolParameterType
import ai.koog.agents.core.tools.ToolParameterDescriptor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

class McpToolSchemaMapperTest {
    @Test
    fun weatherEnumMapsToOptionalKoogEnum() {
        val tool = McpTool(
            name = "show_singapore_weather_map",
            description = "show map",
            inputSchema = schema("""{"type":"object","properties":{"layer":{"type":"string","enum":["all","forecast","rainfall"]}}}"""),
        )

        val descriptor = McpToolSchemaMapper.map(tool, "mcp_weather__show_map")

        assertEquals("mcp_weather__show_map", descriptor.name)
        val parameter = descriptor.optionalParameters.single()
        assertEquals("layer", parameter.name)
        assertEquals(listOf("all", "forecast", "rainfall"), assertIs<ToolParameterType.Enum>(parameter.type).entries.toList())
    }

    @Test
    fun nestedObjectArrayAndAnyOfKeepTheirShape() {
        val tool = McpTool(
            name = "complex",
            inputSchema = schema("""{
              "type":"object","required":["filters"],
              "properties":{
                "filters":{"type":"array","items":{"type":"object","required":["value"],"properties":{"value":{"type":"integer"}}}},
                "maybe":{"anyOf":[{"type":"string"},{"type":"null"}]}
              }
            }"""),
        )

        val descriptor = McpToolSchemaMapper.map(tool, "complex")
        val filters = assertIs<ToolParameterType.List>(descriptor.requiredParameters.single().type)
        val item = assertIs<ToolParameterType.Object>(filters.itemsType)
        assertEquals(listOf("value"), item.requiredProperties)
        assertIs<ToolParameterType.AnyOf>(descriptor.optionalParameters.single().type)
    }

    @Test
    fun unsupportedTopLevelShapesAndUnknownRequiredNamesAreRejected() {
        assertFailsWith<McpSchemaException> {
            McpToolSchemaMapper.map(McpTool(name = "ref", inputSchema = schema("""{"${'$'}ref":"#/${'$'}defs/tool"}""")), "ref")
        }
        assertFailsWith<McpSchemaException> {
            McpToolSchemaMapper.map(
                McpTool(name = "required", inputSchema = schema("""{"type":"object","required":["missing"]}""")),
                "required",
            )
        }
        assertFailsWith<McpSchemaException> {
            McpToolSchemaMapper.map(McpTool(name = "empty", inputSchema = schema("""{}""")), "empty")
        }
    }

    @Test
    fun unknownSchemaTypeIsRejected() {
        val tool = McpTool(name = "bad", inputSchema = schema("""{"type":"object","properties":{"x":{"type":"custom"}}}"""))
        assertFailsWith<McpSchemaException> { McpToolSchemaMapper.map(tool, "bad") }
    }
}

private fun schema(text: String) = Json.parseToJsonElement(text).jsonObject
