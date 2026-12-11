package com.mamba.picme.agent.core.inference.remote.tool

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * MCP 形状投影层（第一档对齐，2026-12-05）：把云端 Agent 端侧工具桥的现有声明与结果
 * 投影为 MCP / JSON-RPC 2.0 线格式，**零行为变化**——现有 AG-UI CUSTOM(device_tool_request)
 * 下行帧与 HTTP 上行文本协议不变，本层只是面向未来「server 边缘 MCP 门面」的形状接缝。
 *
 * 映射口径：
 * - [CloudAgentToolCatalog] → MCP `tools/list` 结果：name/description 真引用 catalog 条目；
 *   inputSchema 为 JSON Schema object 型（桥参数现行全 String 型，required 按声明分流；
 *   参数缺省（`CloudToolParam.default`）是端侧兼容兜底，不进 LLM schema，同 [CloudAgentToolCatalog.descriptorFor] 口径）。
 * - 结果文本 → MCP `tools/call` 结果：`{content:[{type:"text",text}],isError}`；isError 复用
 *   [CloudAgentToolContract.isError]（`error:` 前缀）单源判定，文本原样透传（截断在上游已做）。
 * - `error:` 错误族 → JSON-RPC 错误码（[errorCodeFor]）+ 2.0 响应信封（[respond]）。
 *
 * 注意：本层**不含传输**——MCP 标准 Streamable HTTP 要求 client 直达 server 端点，
 * 而工具提供方是 NAT 后的手机，反向通道（端拨出、请求下行、结果上行）为私有协议，
 * 这是刻意保留的非标部分。
 */
object McpToolShape {

    const val JSONRPC_VERSION = "2.0"

    /** JSON-RPC 2.0 标准错误码。 */
    const val CODE_METHOD_NOT_FOUND = -32601
    const val CODE_INVALID_PARAMS = -32602
    const val CODE_INTERNAL_ERROR = -32603

    /** server 自定义错误段（-32000 ~ -32099），桥层错误信号落位。 */
    const val CODE_DEVICE_OFFLINE = -32001
    const val CODE_DEVICE_TOOL_TIMEOUT = -32002
    const val CODE_PROJECTION_BLOCKED = -32003

    /**
     * MCP `tools/list` 的 result 载荷：`{"tools":[{name,description,inputSchema}]}`。
     * 条目序 = [CloudAgentToolCatalog.localTools] 声明序。
     */
    fun toolsListResult(): JsonObject = buildJsonObject {
        putJsonArray("tools") {
            CloudAgentToolCatalog.localTools().forEach { spec ->
                add(buildJsonObject {
                    put("name", spec.name)
                    put("description", spec.description)
                    put("inputSchema", inputSchemaFor(spec))
                })
            }
        }
    }

    /** catalog 条目 → MCP inputSchema（JSON Schema object 型）。 */
    fun inputSchemaFor(spec: CloudToolSpec): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            spec.params.forEach { param ->
                putJsonObject(param.name) {
                    put("type", "string")
                    put("description", param.description)
                }
            }
        }
        val required = spec.params.filter { it.required }.map { it.name }
        if (required.isNotEmpty()) {
            putJsonArray("required") { required.forEach { add(it) } }
        }
    }

    /**
     * 端侧上行结果文本 → MCP `tools/call` 的 result 载荷。
     * 文本原样透传；isError 复用契约前缀单源判定。
     */
    fun callToolResult(resultText: String): JsonObject = buildJsonObject {
        putJsonArray("content") {
            add(buildJsonObject {
                put("type", "text")
                put("text", resultText)
            })
        }
        put("isError", CloudAgentToolContract.isError(resultText))
    }

    /**
     * `error:` 结果文本 → JSON-RPC 错误码。调用方只对错误结果调用（成功结果无码）。
     * 已知错误信号落自定义段；其余 `error:` 文本兜底 [CODE_INTERNAL_ERROR]。
     */
    fun errorCodeFor(resultText: String): Int = when {
        resultText.startsWith(CloudAgentToolContract.ERROR_PREFIX + " unknown_tool") ->
            CODE_METHOD_NOT_FOUND
        resultText.startsWith(CloudAgentToolContract.ERROR_DEVICE_TOOL_TIMEOUT) ->
            CODE_DEVICE_TOOL_TIMEOUT
        resultText.startsWith(CloudAgentToolContract.ERROR_PREFIX + " device_offline") ->
            CODE_DEVICE_OFFLINE
        resultText.startsWith(CloudToolProjectionGate.BLOCKED_PREFIX) ->
            CODE_PROJECTION_BLOCKED
        else -> CODE_INTERNAL_ERROR
    }

    /** JSON-RPC 2.0 错误响应信封：`{"jsonrpc":"2.0","id":…,"error":{code,message}}`。 */
    fun errorResponse(requestId: String, resultText: String): JsonObject = buildJsonObject {
        put("jsonrpc", JSONRPC_VERSION)
        put("id", requestId)
        putJsonObject("error") {
            put("code", errorCodeFor(resultText))
            put("message", resultText)
        }
    }

    /** JSON-RPC 2.0 成功响应信封（result = MCP tools/call 结果载荷）。 */
    fun successResponse(requestId: String, resultText: String): JsonObject = buildJsonObject {
        put("jsonrpc", JSONRPC_VERSION)
        put("id", requestId)
        put("result", callToolResult(resultText))
    }

    /**
     * 按契约前缀分流成功/错误信封——桥结果 → JSON-RPC 响应的唯一入口。
     * `error:` 前缀文本走 error 信封（工具执行失败语义），其余走 result 信封。
     */
    fun respond(requestId: String, resultText: String): JsonObject =
        if (CloudAgentToolContract.isError(resultText)) {
            errorResponse(requestId, resultText)
        } else {
            successResponse(requestId, resultText)
        }

    /** toolsListResult 的确定性序列化（pretty print，供 golden 钉住与人工 review）。 */
    private val prettyJson = kotlinx.serialization.json.Json { prettyPrint = true }

    fun toolsListPretty(): String = prettyJson.encodeToString(JsonObject.serializer(), toolsListResult())
}
