package com.mamba.picme.domain.chat.cloud

import com.mamba.picme.agent.core.inference.remote.tool.CloudAgentToolContract
import com.mamba.picme.agent.core.platform.logging.Logger
import com.mamba.picme.domain.chat.openui.OpenUiProgramSummary
import com.mamba.picme.domain.chat.streaming.AgUiFrame
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

class AgUiCloudTurnTranslator {

    private data class TextBlock(val role: String, val buf: StringBuilder, var chunks: Int)

    private val textBlocks = mutableMapOf<String, TextBlock>()
    private val toolNames = mutableMapOf<String, String>()
    private val toolArgs = mutableMapOf<String, StringBuilder>()
    private var pendingFinal: CloudTurnEvent? = null

    fun onFrame(
        frame: AgUiFrame,
        onEvent: (CloudTurnEvent) -> Unit,
        onToolRequest: (CloudDeviceToolRequest) -> Unit,
    ) {
        when {
            // evt-*（assistant）权威全文到达：stream 块的终结候选作废
            frame is AgUiFrame.TextMessageStart && frame.isFinalAssistantBlock -> pendingFinal = null
            // 程序候选遇到工具调用边界即作废。模型会在同一轮里先吐一整份程序草稿、再发起工具调用
            // （服务端 agent_event 里没有这条草稿的 Message），之后还会有真正的终答，落卡即双卡；
            // 纯文本候选（中途说明）不受此限，照旧先 flush。
            pendingFinal is CloudTurnEvent.OpenUiCard && frame.isToolBoundary -> pendingFinal = null
            else -> flushPendingFinal(onEvent)
        }
        when (frame) {
            is AgUiFrame.RunStarted -> Unit
            is AgUiFrame.TextMessageStart -> textBlocks[frame.messageId] =
                TextBlock(frame.role, StringBuilder(), 0)
            is AgUiFrame.TextMessageContent -> textBlocks[frame.messageId]?.let { block ->
                block.buf.append(frame.delta)
                block.chunks++
                if (block.role == "assistant" && block.chunks >= 2 &&
                    OpenUiProgramSummary.looksLikeProgramPrefix(block.buf.toString())
                ) {
                    onEvent(CloudTurnEvent.OpenUiCardDelta(block.buf.toString()))
                }
            }
            is AgUiFrame.TextMessageEnd -> textBlocks.remove(frame.messageId)?.let { block ->
                if (block.role != "assistant") return@let
                val content = block.buf.toString()
                val event = if (OpenUiProgramSummary.looksLikeProgram(content)) {
                    CloudTurnEvent.OpenUiCard(
                        program = content,
                        fallbackSummary = OpenUiProgramSummary.extractFallbackSummary(content),
                    )
                } else {
                    CloudTurnEvent.AssistantText(content)
                }
                if (frame.messageId.startsWith(STREAM_MESSAGE_PREFIX)) {
                    pendingFinal = event
                } else {
                    onEvent(event)
                }
            }
            is AgUiFrame.ToolCallStart -> {
                toolNames[frame.toolCallId] = frame.toolCallName
                toolArgs[frame.toolCallId] = StringBuilder()
                parseActEventId(frame.toolCallId)?.let { stepId ->
                    onEvent(CloudTurnEvent.StepStarted(stepId, frame.toolCallName))
                }
            }
            is AgUiFrame.ToolCallArgs -> toolArgs[frame.toolCallId]?.append(frame.delta)
            is AgUiFrame.ToolCallEnd -> {
                val args = toolArgs.remove(frame.toolCallId)?.toString() ?: ""
                if (toolNames.remove(frame.toolCallId) == CloudAgentToolContract.TOOL_RENDER_UI_OPENUI) {
                    runCatching {
                        val argsJson = Json.parseToJsonElement(args).jsonObject
                        CloudTurnEvent.OpenUiCard(
                            program = argsJson.getValue("program").jsonPrimitive.content,
                            fallbackSummary = argsJson["fallbackSummary"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        )
                    }.onSuccess(onEvent)
                        .onFailure { e -> Logger.w(TAG, "render_ui_openui v2 args ignored: ${e.message}") }
                }
            }
            is AgUiFrame.ToolCallResult -> {
                val stepId = parseActEventId(frame.toolCallId)
                if (stepId != null && stepId != 0L) {
                    onEvent(CloudTurnEvent.StepFinished(stepId, !frame.content.startsWith("error")))
                }
            }
            is AgUiFrame.Custom -> if (frame.name == CUSTOM_DEVICE_TOOL_REQUEST) {
                val value = frame.value
                val requestId = value.stringOrNull("request_id").orEmpty()
                val tool = value.stringOrNull("tool").orEmpty()
                if (requestId.isNotBlank() && tool.isNotBlank()) {
                    onEvent(CloudTurnEvent.ToolCall(tool))
                    onToolRequest(
                        CloudDeviceToolRequest(
                            requestId = requestId,
                            tool = tool,
                            argsJson = value?.get("args")?.toString() ?: "{}",
                        ),
                    )
                }
            }
            is AgUiFrame.RunFinished -> onEvent(
                CloudTurnEvent.Done(
                    promptTokens = frame.metadata.longOrNull("prompt_tokens"),
                    completionTokens = frame.metadata.longOrNull("completion_tokens"),
                    elapsedMs = frame.metadata.longOrNull("elapsed_ms"),
                    langVersion = frame.metadata.intOrNull("openui_lang_version"),
                ),
            )
            is AgUiFrame.RunError -> onEvent(CloudTurnEvent.Error(frame.message))
        }
    }

    private val AgUiFrame.TextMessageStart.isFinalAssistantBlock: Boolean
        get() = messageId.startsWith(FINAL_MESSAGE_PREFIX) && role == "assistant"

    /** 工具调用边界帧：TOOL_CALL_RESULT 不算——迟到的观察帧可能排在新一轮文本之后，不能据此丢终答。 */
    private val AgUiFrame.isToolBoundary: Boolean
        get() = this is AgUiFrame.ToolCallStart || this is AgUiFrame.ToolCallArgs ||
            this is AgUiFrame.ToolCallEnd || this is AgUiFrame.Custom

    private fun flushPendingFinal(onEvent: (CloudTurnEvent) -> Unit) {
        pendingFinal?.let(onEvent)
        pendingFinal = null
    }

    private fun parseActEventId(toolCallId: String): Long? =
        toolCallId.removePrefix("act-").toLongOrNull()

    private fun JsonObject?.stringOrNull(key: String): String? =
        (this?.get(key) as? JsonPrimitive)?.contentOrNull

    private fun JsonObject?.longOrNull(key: String): Long? =
        (this?.get(key) as? JsonPrimitive)?.longOrNull

    private fun JsonObject?.intOrNull(key: String): Int? =
        (this?.get(key) as? JsonPrimitive)?.intOrNull

    private companion object {
        const val TAG = "CloudAgent"
        const val CUSTOM_DEVICE_TOOL_REQUEST = "device_tool_request"
        const val STREAM_MESSAGE_PREFIX = "stream-"
        const val FINAL_MESSAGE_PREFIX = "evt-"
    }
}
