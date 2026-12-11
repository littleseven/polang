package com.mamba.picme.data.remote.mcp

import org.junit.Assert.assertEquals
import org.junit.Test
import com.mamba.picme.agent.core.mcp.int
import com.mamba.picme.agent.core.mcp.string
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class McpSseDecoderTest {
    @Test
    fun decodesLastJsonRpcMessageAndUnwrapsResult() {
        val body = """
            event: message
            data: {"jsonrpc":"2.0","id":1,"result":{"tools":[]}}

            event: message
            data: {"jsonrpc":"2.0","id":2,"result":{"nextCursor":"next"}}

        """.trimIndent()

        val result = McpSseDecoder.decode(body)

        assertEquals("next", result.string("nextCursor"))
    }

    @Test
    fun preservesJsonRpcErrorEnvelope() {
        val body = "data: {\"jsonrpc\":\"2.0\",\"id\":1,\"error\":{\"code\":-32601,\"message\":\"missing\"}}\n\n"

        val result = McpSseDecoder.decode(body)

        assertEquals(-32601, result.jsonObject("error").int("code"))
    }

    @Test
    fun joinsMultilineDataFields() {
        val body = "data: {\"jsonrpc\":\"2.0\",\"id\":1,\ndata: \"result\":{\"answer\":42}}\n\n"

        val result = McpSseDecoder.decode(body)

        assertEquals(42, result.int("answer"))
    }
}

private fun kotlinx.serialization.json.JsonObject.jsonObject(key: String) = getValue(key) as kotlinx.serialization.json.JsonObject
