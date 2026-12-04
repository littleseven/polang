package com.mamba.picme.features.cloudagent

import com.mamba.picme.agent.core.inference.remote.tool.CloudAgentToolContract
import com.mamba.picme.core.agenttools.CloudAgentScriptTools
import com.mamba.picme.core.agenttools.DeviceToolExecutor
import com.mamba.picme.core.common.Logger
import com.mamba.picme.data.remote.picme.CloudAgentApi
import com.mamba.picme.data.remote.picme.CloudFrame
import com.mamba.picme.domain.chat.cloud.AgUiCloudTurnTranslator
import com.mamba.picme.domain.chat.cloud.CloudTurnEvent
import com.mamba.picme.domain.chat.openui.OpenUiProgramSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * 云端 Agent 单回合执行器（状态机的共享内核，自 CloudAgentChatViewModel 提取）：
 * postMessage SSE 收帧 → Event 解析上屏 / ToolRequest 端执行 + postToolResult 上行 / Done / Error。
 *
 * 工具执行 launch 到 [toolScope]（不阻塞收帧循环）；回合取消（停止按钮）穿透 postMessage
 * 断流，已受理的工具上行不随回合取消（对齐调试页既有语义）。
 * 纯 JVM 可测：[CloudAgentApi] 是接口，单测 fake 注入。
 */
class CloudAgentTurnRunner(
    private val api: CloudAgentApi,
    private val deviceToolExecutor: DeviceToolExecutor,
    private val toolScope: CoroutineScope,
) {

    /**
     * HYBRID 云端段（spec §11.3）：`POST /agent/handoffs/{id}/start`，仅 AG-UI v2 帧
     * （无 v1 回落——HYBRID 控制面本就要求新服务端）；译码/设备工具桥与 v2 回合同一 translator。
     */
    suspend fun runHandoffSegment(
        appToken: String,
        sessionId: String,
        handoffId: String,
        byokApiKey: String?,
        replyLanguage: String? = null,
        onEvent: (CloudTurnEvent) -> Unit,
    ): Result<Unit> {
        val translator = AgUiCloudTurnTranslator()
        return api.startHandoffSegment(appToken, sessionId, handoffId, byokApiKey?.takeIf { k -> k.isNotBlank() }, replyLanguage) { frame ->
            translator.onFrame(frame, onEvent) { request ->
                val args = runCatching { JSONObject(request.argsJson) }.getOrElse { JSONObject() }
                handleDeviceToolRequest(appToken, sessionId, request.requestId, request.tool, args, onEvent)
            }
        }
    }

    suspend fun runTurn(
        appToken: String,
        sessionId: String,
        text: String,
        byokApiKey: String?,
        /** App 界面语言（shared `ReplyLanguage.name`；null 走服务端简中缺省）。 */
        replyLanguage: String? = null,
        /**
         * AG-UI 回滚闸（DataStore `cloud_ag_ui_enabled` 默认 true）：
         * true = 优先 v2 端点，路由缺失（老服务端 404/406 无 error 体）自动回落 v1 同会话重发
         * （v2 路由未命中不产生副作用，重发安全）；false = 强制 v1 kind 帧链路。
         */
        agUiEnabled: Boolean = true,
        onEvent: (CloudTurnEvent) -> Unit,
    ): Result<Unit> {
        val key = byokApiKey?.takeIf { k -> k.isNotBlank() }
        if (agUiEnabled && api.agUiEndpointSupported) {
            val translator = AgUiCloudTurnTranslator()
            val v2 = api.postMessageV2(appToken, sessionId, text, key, replyLanguage) { frame ->
                translator.onFrame(frame, onEvent) { request ->
                    val args = runCatching { JSONObject(request.argsJson) }.getOrElse { JSONObject() }
                    handleDeviceToolRequest(appToken, sessionId, request.requestId, request.tool, args, onEvent)
                }
            }
            if (v2.isSuccess || !isAgUiRouteMissing(v2.exceptionOrNull())) return v2
            api.markAgUiEndpointUnsupported()
            Logger.w(TAG, "AG-UI v2 endpoint missing, fall back to v1 (session=${sessionId.take(8)})")
        }
        return api.postMessage(appToken, sessionId, text, key, replyLanguage) { frame ->
            when (frame) {
                is CloudFrame.Event -> handleEvent(frame.event, onEvent)
                is CloudFrame.OpenUiDelta -> onEvent(CloudTurnEvent.OpenUiCardDelta(frame.program))
                is CloudFrame.ToolRequest -> {
                    onEvent(CloudTurnEvent.ToolCall(frame.tool))
                    handleDeviceToolRequest(appToken, sessionId, frame.requestId, frame.tool, frame.args, onEvent)
                }
                is CloudFrame.Done -> onEvent(
                    CloudTurnEvent.Done(
                        promptTokens = frame.promptTokens,
                        completionTokens = frame.completionTokens,
                        elapsedMs = frame.elapsedMs,
                        langVersion = frame.langVersion,
                    ),
                )
                is CloudFrame.Error -> onEvent(CloudTurnEvent.Error(frame.message))
            }
        }
    }

    /**
     * v2 路由缺失判定：HTTP 404/406 且响应体不含服务端业务 error 体——
     * 新服务端的业务 404（session_not_found 等）带 `{"error":...}` JSON，不属路由缺失，
     * 照常上抛（ChatViewModel 会话失效重建重试语义不变）。
     */
    private fun isAgUiRouteMissing(e: Throwable?): Boolean {
        val msg = e?.message ?: return false
        if (!msg.startsWith("HTTP 404") && !msg.startsWith("HTTP 406")) return false
        return !msg.contains("\"error\"")
    }

    /** 设备工具桥：端执行 + postToolResult 上行（v1 tool_request 帧 / v2 CUSTOM 帧共用）。 */
    private fun handleDeviceToolRequest(
        appToken: String,
        sessionId: String,
        requestId: String,
        tool: String,
        args: JSONObject,
        onEvent: (CloudTurnEvent) -> Unit,
    ) {
        toolScope.launch {
            val result = withTimeoutOrNull(CloudAgentToolContract.DEVICE_TOOL_TIMEOUT_MS) {
                deviceToolExecutor.execute(tool, args)
            } ?: CloudAgentToolContract.ERROR_DEVICE_TOOL_TIMEOUT
            // 产物拦截（注册制）：run_gallery_script 的图卡信封 → 本地 HTML 卡逐张
            // 直接上屏（复用 ChatViewModel 的 html_card 落库管线），上行只带 summary+stats——
            // HTML 不出端、不进 LLM 上下文（对齐 chat 链路产物拦截的省 token 语义）。
            val artifact = CloudAgentScriptTools.parseHtmlArtifact(result)
            if (artifact != null) {
                artifact.cards.forEach { (html, summary) ->
                    onEvent(CloudTurnEvent.HtmlCard(html, summary))
                }
            }
            api.postToolResult(
                appToken,
                sessionId,
                requestId,
                ok = !CloudAgentToolContract.isError(result),
                result = artifact?.let { parsed ->
                    JSONObject()
                        .put("html_card", "emitted")
                        .put("summary", parsed.cards.joinToString("；") { it.second })
                        .apply {
                            parsed.stats?.let { s ->
                                put("stats", runCatching { JSONObject(s) }.getOrElse { s })
                            }
                        }
                        .toString()
                } ?: result,
            ).onFailure { e -> Logger.w(TAG, "postToolResult failed: ${e.message}") }
        }
    }

    private fun handleEvent(event: JSONObject, onEvent: (CloudTurnEvent) -> Unit) {
        val payload = event.optJSONObject("payload") ?: return
        when (event.optString("type")) {
            // 助手答复（user 回声跳过——本地已先上屏）；
            // turn-native（openui）：assistant content = OpenUI 程序 → OpenUiCard 事件
            // 非程序形态（兜底包装理论上已被 server 兜住）按文本降级。
            // 门判纯按内容嗅探（跨线污染修复；A2UI 线退役后仍保留）：
            // LLM 可能模仿会话历史里的程序格式把 OpenUI 程序当纯文本输出——若放行文本路径，
            // 程序原文会经 AgentMarkdown 直接糊上屏（真机事故：调试页白气泡显示整颗程序源码）
            "message" -> if (event.optString("role") == "assistant") {
                val content = payload.optString("content")
                if (OpenUiProgramSummary.looksLikeProgram(content)) {
                    onEvent(
                        CloudTurnEvent.OpenUiCard(
                            program = content,
                            fallbackSummary = OpenUiProgramSummary.extractFallbackSummary(content),
                        ),
                    )
                } else {
                    onEvent(CloudTurnEvent.AssistantText(content))
                }
            }
            // render_html 产物卡（html 为空不上屏空卡）
            "html_card" -> {
                val html = payload.optString("html")
                if (html.isNotBlank()) {
                    onEvent(CloudTurnEvent.HtmlCard(html, payload.optString("summary")))
                }
            }
            "action" -> {
                // 步骤时间线：所有 action 帧先发 StepStarted（含发卡工具），再做卡解析
                onEvent(CloudTurnEvent.StepStarted(event.optLong("id"), payload.optString("tool")))
                if (payload.optString("tool") == CloudAgentToolContract.TOOL_RENDER_UI_OPENUI) {
                    // render_ui_openui 参数解析容错：坏帧记日志忽略，不拖垮整回合
                    runCatching {
                        val args = JSONObject(payload.optString("argsJson"))
                        CloudTurnEvent.OpenUiCard(
                            program = args.getString("program"),
                            fallbackSummary = args.optString("fallbackSummary"),
                        )
                    }.onSuccess { card -> onEvent(card) }
                        .onFailure { e -> Logger.w(TAG, "render_ui_openui action frame ignored: ${e.message}") }
                }
                // 其它工具的 action 帧不出卡（步骤事件已在上方发出；ToolCall 由 tool_request 帧驱动）
            }
            // observation → 步骤收尾；actionEventId=0 为渲染门控例行产生的孤儿帧，跳过
            "observation" -> {
                val actionEventId = payload.optLong("actionEventId")
                if (actionEventId != 0L) {
                    onEvent(
                        CloudTurnEvent.StepFinished(
                            actionEventId,
                            !payload.optString("content").startsWith("error"),
                        ),
                    )
                }
            }
            else -> Unit // finish/condensation 不上屏（ToolCall 由 tool_request 帧驱动）
        }
    }

    companion object {
        private const val TAG = "CloudAgent"
    }
}
