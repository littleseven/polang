package com.mamba.picme.core.browser

import com.mamba.picme.agent.core.capability.BrowserTransport
import com.mamba.picme.domain.browser.BrowserActionRequest
import com.mamba.picme.domain.browser.BrowserActionResult
import com.mamba.picme.domain.browser.BrowserFrameResult
import kotlinx.serialization.json.Json
import org.json.JSONObject

/**
 * 内置浏览器传输层（shared [BrowserTransport] 的 Android 实现）：进程内直连 [BrowserEngine]，
 * 零网络、零配置。域名结果由引擎的 JSON status 承载（ok / action_failed / session_busy /
 * session_expired / browser_unavailable），能力层据此走降级文案。
 */
internal class InAppBrowserTransport(
    val engine: BrowserEngine,
) : BrowserTransport {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun open(url: String, wantFrame: Boolean): BrowserActionResult = engine.open(url, wantFrame)

    override suspend fun action(request: BrowserActionRequest): BrowserActionResult =
        engine.act(request.sessionId, JSONObject(json.encodeToString(BrowserActionRequest.serializer(), request)))

    /** takeover 动作原文透传（clickAt/typeText/scroll/drag/key——携带 x/y/dx/dy 等 DTO 外字段）。 */
    suspend fun rawAction(sessionId: String, actionJson: JSONObject): BrowserActionResult =
        engine.act(sessionId, actionJson.put("sessionId", sessionId))

    override suspend fun frame(sessionId: String): BrowserFrameResult = engine.frame(sessionId)

    override suspend fun close(sessionId: String): BrowserActionResult = engine.close(sessionId)
}
