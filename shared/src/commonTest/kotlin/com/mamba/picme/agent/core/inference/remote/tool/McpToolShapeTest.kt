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

    @Test
    fun `toolsListResult and inputSchema mirror catalog local tools and required flags`() {
        val tools = McpToolShape.toolsListResult().jsonArrayOf("tools")
        assertEquals(CloudAgentToolCatalog.localTools().map { it.name }, tools.map { it.jsonObject.str("name") })
        tools.forEach { tool ->
            val obj = tool.jsonObject
            assertEquals(CloudAgentToolCatalog.specFor(obj.str("name"))!!.description, obj.str("description"))
        }

        val searchSpec = CloudAgentToolCatalog.specFor(CloudAgentToolContract.TOOL_SEARCH_MEDIA)!!
        val searchSchema = McpToolShape.inputSchemaFor(searchSpec)
        assertEquals("object", searchSchema.str("type"))
        val searchProps = searchSchema.getValue("properties").jsonObject
        assertEquals(searchSpec.params.map { it.name }, searchProps.keys.toList())
        assertTrue(searchProps.values.all { it.jsonObject.str("type") == "string" })
        assertEquals(
            searchSpec.params.filter { it.required }.map { it.name },
            searchSchema.getValue("required").jsonArray.map { it.jsonPrimitive.content },
        )

        val customSpec = CloudToolSpec(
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
        val customSchema = McpToolShape.inputSchemaFor(customSpec)
        assertEquals(listOf("a"), customSchema.getValue("required").jsonArray.map { it.jsonPrimitive.content })
        assertFalse(customSchema.getValue("properties").jsonObject.getValue("b").jsonObject.containsKey("default"))

        val noParamSchema = McpToolShape.inputSchemaFor(CloudAgentToolCatalog.specFor(CloudAgentToolContract.TOOL_GET_GALLERY_SUMMARY)!!)
        assertTrue(noParamSchema.getValue("properties").jsonObject.isEmpty())
        assertFalse(noParamSchema.containsKey("required"))
    }

    @Test
    fun `callToolResult wraps text and maps error prefix to isError`() {
        val okText = "找到 229 张『2024』的照片（数据句柄 handle: scan/ab12cd）"
        val ok = McpToolShape.callToolResult(okText)
        assertFalse(ok.getValue("isError").jsonPrimitive.boolean)
        val okContent = ok.jsonArrayOf("content").single().jsonObject
        assertEquals("text", okContent.str("type"))
        assertEquals(okText, okContent.str("text"))

        val errText = CloudAgentToolContract.ERROR_DEVICE_TOOL_TIMEOUT
        val err = McpToolShape.callToolResult(errText)
        assertTrue(err.getValue("isError").jsonPrimitive.boolean)
        assertEquals(errText, err.jsonArrayOf("content").single().jsonObject.str("text"))
    }

    @Test
    fun `errorCodeFor and respond dispatch jsonrpc success and error envelopes`() {
        listOf(
            CloudAgentToolContract.unknownTool("x") to McpToolShape.CODE_METHOD_NOT_FOUND,
            CloudAgentToolContract.ERROR_DEVICE_TOOL_TIMEOUT to McpToolShape.CODE_DEVICE_TOOL_TIMEOUT,
            CloudAgentToolContract.ERROR_PREFIX + " device_offline" to McpToolShape.CODE_DEVICE_OFFLINE,
            CloudToolProjectionGate.BLOCKED_PREFIX + "search_media" to McpToolShape.CODE_PROJECTION_BLOCKED,
            CloudAgentToolContract.ERROR_PREFIX + " something_else" to McpToolShape.CODE_INTERNAL_ERROR,
        ).forEach { (msg, expectedCode) ->
            assertEquals(expectedCode, McpToolShape.errorCodeFor(msg), msg)
        }

        val errResp = McpToolShape.respond("tr_abc", CloudAgentToolContract.unknownTool("delete_media"))
        assertEquals(McpToolShape.JSONRPC_VERSION, errResp.str("jsonrpc"))
        assertEquals("tr_abc", errResp.str("id"))
        val error = errResp.getValue("error").jsonObject
        assertEquals(McpToolShape.CODE_METHOD_NOT_FOUND, error.getValue("code").jsonPrimitive.int)
        assertTrue(error.str("message").contains("unknown_tool"))

        val okResp = McpToolShape.respond("tr_abc", "相册共 1163 张照片")
        assertEquals(McpToolShape.JSONRPC_VERSION, okResp.str("jsonrpc"))
        assertEquals("tr_abc", okResp.str("id"))
        val result = okResp.getValue("result").jsonObject
        assertFalse(result.getValue("isError").jsonPrimitive.boolean)
        assertEquals("相册共 1163 张照片", result.jsonArrayOf("content").single().jsonObject.str("text"))
    }

    private fun JsonObject.str(key: String): String = getValue(key).jsonPrimitive.content
    private fun JsonObject.jsonArrayOf(key: String): JsonArray = getValue(key).jsonArray
}
