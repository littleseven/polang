package com.mamba.picme.domain.browser

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 内置浏览器协议（App 内 SSOT）：
 * Koog browser_* 工具 ↔ 内置 WebView 引擎（进程内，Android `core/browser/`）共用同一 JSON 形态，
 * 域名结果一律以 [BrowserActionResult.status] 承载（iOS 跟随时同契约）。
 */

/** 结构化状态闭集（错误分层）。 */
object BrowserStatus {
    const val OK = "ok"
    const val ACTION_FAILED = "action_failed"
    /** 引擎单会话模型下已有进行中会话（响应附现有 sessionId：先 browser_close 再重开）。 */
    const val SESSION_BUSY = "session_busy"
    const val SESSION_EXPIRED = "session_expired"
    /** 引擎不可用（无宿主 Activity 等）。 */
    const val BROWSER_UNAVAILABLE = "browser_unavailable"
}

/** 动作枚举（wire 值 = 工具名去 browser_ 前缀）。 */
object BrowserAction {
    const val NAVIGATE = "navigate"
    const val CLICK = "click"
    const val TYPE = "type"
    const val EXTRACT = "extract"
    const val SCREENSHOT = "screenshot"
}

/**
 * 动作请求 DTO（工具 → 引擎统一形态：click/type 三模式定位）。
 * 定位优先级：targetIndex（extract 返回的元素序号）> targetText（可见文本匹配）> selector（CSS，兜底）。
 * 不用字段传 null；App 侧 @Tool 参数的空串/-1 哨兵由能力层归一为 null。
 * 🔴 [targetIndex] wire 字段名为 `index`（引擎定位 JS 与 takeover 透传均读 `body.index`），
 * Kotlin 属性名保持 targetIndex 仅为可读性；golden 测试钉桩防漂移。
 */
@Serializable
data class BrowserActionRequest(
    val sessionId: String,
    val action: String,
    val url: String? = null,
    val selector: String? = null,
    val targetText: String? = null,
    @SerialName("index") val targetIndex: Int? = null,
    val text: String? = null,
    val wantFrame: Boolean = false,
)

/** extract 返回的交互元素（LLM 凭 index/text 回指，不用猜盲 selector）。 */
@Serializable
data class BrowserElement(
    val index: Int,
    val tag: String,
    val text: String? = null,
    val href: String? = null,
    val type: String? = null,
)

/**
 * open/action/close 统一响应（[textExtract]/[frameJpegBase64]/[elements] 按动作与 wantFrame 可选出现）。
 * close 响应额外携带 [closed] 字段（引擎返回 `{status:"ok",sessionId,closed,actionCount,lastGoodFrame}`）；
 * `session_busy` 时 [sessionId] 为现有会话 id。
 */
@Serializable
data class BrowserActionResult(
    val status: String,
    val sessionId: String? = null,
    val currentUrl: String? = null,
    val pageTitle: String? = null,
    val textExtract: String? = null,
    val frameJpegBase64: String? = null,
    val elements: List<BrowserElement>? = null,
    val actionMs: Long? = null,
    val actionCount: Int? = null,
    val closed: Boolean? = null,
    val errorCode: String? = null,
    val reason: String? = null,
    val lastGoodFrame: String? = null,
)

/** watch 模式取帧响应（引擎一次性截帧；1280×720，1 px/CSS px）。 */
@Serializable
data class BrowserFrameResult(
    val status: String,
    val sessionId: String? = null,
    val currentUrl: String? = null,
    val pageTitle: String? = null,
    val frameJpegBase64: String? = null,
    val errorCode: String? = null,
    val reason: String? = null,
)

/** 传输层异常（引擎不可用/动作超时）：能力层据此走 browser_unavailable 降级。 */
class BrowserUnavailableException(message: String, cause: Throwable? = null) : Exception(message, cause)
