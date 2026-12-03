package com.mamba.picme.core.browser

import com.mamba.picme.domain.browser.BrowserActionResult
import com.mamba.picme.domain.browser.BrowserFrameResult
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/**
 * 内置浏览器引擎抽象：一个进程内浏览器（WebView）承载单会话，动作在主线程执行。
 * [BrowserEngine] 是 [com.mamba.picme.agent.core.capability.BrowserTransport] 背后的执行面，
 * JVM 单测注入 fake。
 */
internal interface BrowserEngine {
    suspend fun open(url: String?, wantFrame: Boolean): BrowserActionResult
    suspend fun act(sessionId: String, body: JSONObject): BrowserActionResult
    suspend fun frame(sessionId: String): BrowserFrameResult
    suspend fun close(sessionId: String): BrowserActionResult
}

/** 直播卡推帧事件（JPEG base64 + 元数据），语义对齐旧 WS 客户端。 */
data class BrowserFrameEvent(
    val sessionId: String,
    val frameJpegBase64: String,
    val seq: Int,
    val width: Int,
    val height: Int,
)

/** 连接/会话断开事件（供 UI 决定是否回退轮询）。 */
data class BrowserDisconnectEvent(
    val sessionId: String,
    val reason: String,
)

/**
 * 帧流出口：UI 侧 `connect` 开始推帧（观看中），`disconnect` 停止；[connectedSessions] 表示
 * 正在推帧的会话集合（页面静止时无新帧但连接健康——UI 据此区分「静止」与「断流」）。
 */
interface BrowserFrameStream {
    val frameEvents: SharedFlow<BrowserFrameEvent>
    val disconnectEvents: SharedFlow<BrowserDisconnectEvent>
    val connectedSessions: StateFlow<Set<String>>
    fun connect(sessionId: String)
    fun disconnect(sessionId: String)
    fun disconnectAll()
}
