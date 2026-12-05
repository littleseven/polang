package com.mamba.picme.agent.core.inference.remote.tool

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class McpToolShapeTest {

    // ── tools/list 投影 ────────────────────────────────────────────

    @Test
    fun `toolsListResult covers all catalog local tools in declaration order`() {
        val tools = McpToolShape.toolsListResult().jsonArrayOf("tools")
        val names = tools.map { it.jsonObject.str("name") }
        assertEquals(CloudAgentToolCatalog.localTools().map { it.name }, names)
        assertEquals(4, names.size)
    }

    @Test
    fun `toolsListResult descriptions mirror catalog specs`() {
        val tools = McpToolShape.toolsListResult().jsonArrayOf("tools")
        tools.forEach { tool ->
            val obj = tool.jsonObject
            val spec = CloudAgentToolCatalog.specFor(obj.str("name"))!!
            assertEquals(spec.description, obj.str("description"))
        }
    }

    @Test
    fun `inputSchema is object type with string properties in declaration order`() {
        val spec = CloudAgentToolCatalog.specFor(CloudAgentToolContract.TOOL_SEARCH_MEDIA)!!
        val schema = McpToolShape.inputSchemaFor(spec)
        assertEquals("object", schema.str("type"))
        val properties = schema.getValue("properties").jsonObject
        assertEquals(spec.params.map { it.name }, properties.keys.toList())
        properties.values.forEach { prop ->
            assertEquals("string", prop.jsonObject.str("type"))
        }
        val required = schema.getValue("required").jsonArray.map { it.jsonPrimitive.content }
        assertEquals(spec.params.filter { it.required }.map { it.name }, required)
    }

    @Test
    fun `inputSchema splits required and optional params by declaration`() {
        val spec = CloudToolSpec(
            name = "fake_tool",
            executor = ToolExecutor.LOCAL,
            description = "d",
            params = listOf(
                CloudToolParam("a", "pa", required = true),
                CloudToolParam("b", "pb", required = false, default = "x"),
            ),
            resultSchema = "r",
            projectionSchema = "p",
        )
        val schema = McpToolShape.inputSchemaFor(spec)
        val properties = schema.getValue("properties").jsonObject
        assertEquals(listOf("a", "b"), properties.keys.toList())
        // optional 仍在 properties，required 只收声明 required=true 的
        assertEquals(
            listOf("a"),
            schema.getValue("required").jsonArray.map { it.jsonPrimitive.content },
        )
        // 端侧兼容缺省不进 LLM schema（与 descriptorFor 同口径）
        assertFalse(properties.getValue("b").jsonObject.containsKey("default"))
    }

    @Test
    fun `no-param tool emits empty properties and no required key`() {
        val spec = CloudAgentToolCatalog.specFor(CloudAgentToolContract.TOOL_GET_GALLERY_SUMMARY)!!
        val schema = McpToolShape.inputSchemaFor(spec)
        assertEquals("object", schema.str("type"))
        assertTrue(schema.getValue("properties").jsonObject.isEmpty())
        assertFalse(schema.containsKey("required"))
    }

    // ── tools/call 结果投影 ────────────────────────────────────────

    @Test
    fun `callToolResult wraps plain text with isError false`() {
        val result = McpToolShape.callToolResult("找到 229 张『2024』的照片（数据句柄 handle: scan/ab12cd）")
        assertFalse(result.getValue("isError").jsonPrimitive.boolean)
        val content = result.jsonArrayOf("content").single().jsonObject
        assertEquals("text", content.str("type"))
        assertEquals("找到 229 张『2024』的照片（数据句柄 handle: scan/ab12cd）", content.str("text"))
    }

    @Test
    fun `callToolResult maps error prefix to isError true keeping text verbatim`() {
        val text = CloudAgentToolContract.ERROR_DEVICE_TOOL_TIMEOUT
        val result = McpToolShape.callToolResult(text)
        assertTrue(result.getValue("isError").jsonPrimitive.boolean)
        assertEquals(text, result.jsonArrayOf("content").single().jsonObject.str("text"))
    }

    // ── JSON-RPC 错误码与信封 ──────────────────────────────────────

    @Test
    fun `errorCodeFor maps known bridge errors to jsonrpc codes`() {
        assertEquals(
            McpToolShape.CODE_METHOD_NOT_FOUND,
            McpToolShape.errorCodeFor(CloudAgentToolContract.unknownTool("x")),
        )
        assertEquals(
            McpToolShape.CODE_DEVICE_TOOL_TIMEOUT,
            McpToolShape.errorCodeFor(CloudAgentToolContract.ERROR_DEVICE_TOOL_TIMEOUT),
        )
        assertEquals(
            McpToolShape.CODE_DEVICE_OFFLINE,
            McpToolShape.errorCodeFor(CloudAgentToolContract.ERROR_PREFIX + " device_offline"),
        )
        assertEquals(
            McpToolShape.CODE_PROJECTION_BLOCKED,
            McpToolShape.errorCodeFor(CloudToolProjectionGate.BLOCKED_PREFIX + "search_media"),
        )
        assertEquals(
            McpToolShape.CODE_INTERNAL_ERROR,
            McpToolShape.errorCodeFor(CloudAgentToolContract.ERROR_PREFIX + " something_else"),
        )
    }

    @Test
    fun `respond dispatches error envelope for error prefix`() {
        val resp = McpToolShape.respond("tr_abc", CloudAgentToolContract.unknownTool("delete_media"))
        assertEquals(McpToolShape.JSONRPC_VERSION, resp.str("jsonrpc"))
        assertEquals("tr_abc", resp.str("id"))
        val error = resp.getValue("error").jsonObject
        assertEquals(McpToolShape.CODE_METHOD_NOT_FOUND, error.getValue("code").jsonPrimitive.int)
        assertTrue(error.str("message").contains("unknown_tool"))
    }

    @Test
    fun `respond dispatches success envelope for plain result`() {
        val resp = McpToolShape.respond("tr_abc", "相册共 1163 张照片")
        assertEquals(McpToolShape.JSONRPC_VERSION, resp.str("jsonrpc"))
        assertEquals("tr_abc", resp.str("id"))
        val result = resp.getValue("result").jsonObject
        assertFalse(result.getValue("isError").jsonPrimitive.boolean)
        assertEquals(
            "相册共 1163 张照片",
            result.jsonArrayOf("content").single().jsonObject.str("text"),
        )
    }

    // ── 断言辅助 ───────────────────────────────────────────────────

    private fun JsonObject.str(key: String): String =
        getValue(key).jsonPrimitive.content

    private fun JsonObject.jsonArrayOf(key: String): JsonArray =
        getValue(key).jsonArray
}
