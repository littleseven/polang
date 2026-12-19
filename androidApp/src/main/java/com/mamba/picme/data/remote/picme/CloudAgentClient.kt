package com.mamba.picme.data.remote.picme

import com.mamba.picme.core.common.Logger
import com.mamba.picme.data.remote.APP_CHANNEL_HEADER
import com.mamba.picme.data.remote.appChannelValue
import com.mamba.picme.domain.chat.streaming.AgUiFrame
import com.mamba.picme.domain.chat.streaming.AgUiSseParser
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/** 云端 Agent SSE 帧（event/done/error + tool_request）。 */
sealed interface CloudFrame {
    /** M1 事件帧：event 为 agent_event 行 JSON（id/type/source/role/payload/created_at）。 */
    data class Event(val event: JSONObject) : CloudFrame

    /** 工具桥下行帧（传输层信号，不落事件流）。 */
    data class ToolRequest(
        val requestId: String,
        val tool: String,
        val args: JSONObject,
        val timeoutMs: Long,
    ) : CloudFrame

    /** OpenUI program 流式预览帧（openui P2；瞬态传输信号，不落事件流，同 tool_request 口径）。 */
    data class OpenUiDelta(val program: String) : CloudFrame

    /** done 帧（带回合性能数据；服务端未下发这些字段 = null 容错）。 */
    data class Done(
        val sessionStatus: String,
        val promptTokens: Long? = null,
        val completionTokens: Long? = null,
        val elapsedMs: Long? = null,
        /** OpenUI 语言协议版本（版本协商用）：服务端无此字段 = null 不提示。 */
        val langVersion: Int? = null,
    ) : CloudFrame

    data class Error(val message: String) : CloudFrame
}

/** SSE block → CloudFrame 解析。纯逻辑，无法识别一律 null 容错跳过（ClaudeSseParser 先例）。 */
object CloudSseParser {
    fun parseBlock(block: String): CloudFrame? {
        val data = block.lines().firstOrNull { line -> line.startsWith("data:") }
            ?.removePrefix("data:")?.trim() ?: return null
        val json = try {
            JSONObject(data)
        } catch (_: Throwable) {
            return null
        }
        return when (json.optString("kind")) {
            "event" -> json.optJSONObject("event")?.let { event -> CloudFrame.Event(event) }
            "tool_request" -> json.optString("request_id").takeIf { rid -> rid.isNotBlank() }?.let { rid ->
                CloudFrame.ToolRequest(
                    requestId = rid,
                    tool = json.optString("tool"),
                    args = json.optJSONObject("args") ?: JSONObject(),
                    timeoutMs = json.optLong("timeout_ms", 120_000L),
                )
            }
            "done" -> {
                val usage = json.optJSONObject("usage")
                CloudFrame.Done(
                    sessionStatus = json.optString("session_status"),
                    promptTokens = usage?.takeIf { u -> u.has("prompt_tokens") }?.optLong("prompt_tokens"),
                    completionTokens = usage?.takeIf { u -> u.has("completion_tokens") }?.optLong("completion_tokens"),
                    elapsedMs = if (json.has("elapsed_ms")) json.optLong("elapsed_ms") else null,
                    langVersion = if (json.has("lang_version")) json.optInt("lang_version") else null,
                )
            }
            "error" -> CloudFrame.Error(json.optString("message"))
            // openui P2 流式预览帧；空前缀无意义直接忽略
            "openui_delta" -> json.optString("program").takeIf { it.isNotEmpty() }
                ?.let { CloudFrame.OpenUiDelta(it) }
            else -> null
        }
    }
}

/** 云端 Agent 客户端抽象（ViewModel 单测 fake 注入点）。 */
@Suppress("ComplexInterface") // 同一 /agent 会话域端点集（建会话/事件/跑轮/工具上行/取消），按域内聚不拆分（ChatMessageDao 先例）
interface CloudAgentApi {
    suspend fun createSession(token: String, channel: String, model: String, byokBaseUrl: String): Result<JSONObject>
    suspend fun getEvents(token: String, sessionId: String, after: Long = 0L, limit: Int = 500): Result<List<JSONObject>>

    /** OpenUI 扫码预览取数（0.9.35）：会话最终 assistant 程序（session_id/model/program/created_at）。 */
    suspend fun getFinalProgram(token: String, sessionId: String): Result<JSONObject>
    suspend fun finish(token: String, sessionId: String): Result<Unit>
    suspend fun postMessage(
        token: String,
        sessionId: String,
        content: String,
        byokApiKey: String?,
        /** App 界面语言（shared `ReplyLanguage.name`）：经 X-App-Language 头上报。 */
        replyLanguage: String? = null,
        onFrame: (CloudFrame) -> Unit,
    ): Result<Unit>

    /**
     * AG-UI v2 回合：`POST /agent/v2/sessions/{id}/messages`，
     * SSE 帧经 shared `AgUiSseParser` 解析。老服务端无 v2 路由时返回 404/406（响应体
     * 无服务端 JSON error 体），调用方据此回落 [postMessage]。
     */
    suspend fun postMessageV2(
        token: String,
        sessionId: String,
        content: String,
        byokApiKey: String?,
        replyLanguage: String? = null,
        onFrame: (AgUiFrame) -> Unit,
    ): Result<Unit>

    /** v2 端点是否可用（进程内粘性；路由缺失回落后置 false，免每回合双发探测）。 */
    val agUiEndpointSupported: Boolean get() = true

    /** 记录 v2 路由缺失（404/406 回落发生时由调用方上报）。 */
    fun markAgUiEndpointUnsupported() {}

    suspend fun postToolResult(token: String, sessionId: String, requestId: String, ok: Boolean, result: String): Result<Unit>

    /**
     * 显式终止当前用户在跑的云端轮：`POST /agent/round/cancel`，per-user（与服务端跑轮闸同粒度）。
     * 服务端取消在跑轮并等待租约释放后返回；无在跑轮返回 cancelled=false。
     * 用途：① 停止/离页时本地断流 ≠ 服务端停轮，须显式通知；② 409 round_in_flight 时抢占旧轮后重发。
     * 缺省实现供单测 fake 零样板；老服务端无此路由（404）→ Result.failure，调用方按不支持显式取消降级。
     */
    suspend fun cancelRound(token: String): Result<Boolean> = Result.success(false)

    // ── HYBRID 回合控制面（H3-min，spec《2026-12-03-hybrid-turn-control-plane-design》§11）──
    // 缺省实现：租约类操作失败/无操作，fake 零样板；真实现见 CloudAgentClient。

    /** 开回合租约（`POST /agent/sessions/{id}/lease`，owner = RuntimeOwner.wire）。 */
    suspend fun openLease(token: String, sessionId: String, turnId: String, owner: String): Result<JSONObject> =
        Result.failure(UnsupportedOperationException("hybrid lease unsupported"))

    /** 当前 Owner 发起移交（`POST /agent/sessions/{id}/handoff`）；[checkpointJson] 为规范 JSON 文本。 */
    suspend fun requestHandoff(
        token: String,
        sessionId: String,
        turnId: String,
        target: String,
        reason: String,
        checkpointJson: String,
    ): Result<JSONObject> = Result.failure(UnsupportedOperationException("hybrid handoff unsupported"))

    /** 云端段续跑（`POST /agent/handoffs/{id}/start`，SSE AG-UI v2 帧）。 */
    suspend fun startHandoffSegment(
        token: String,
        sessionId: String,
        handoffId: String,
        byokApiKey: String?,
        replyLanguage: String?,
        onFrame: (AgUiFrame) -> Unit,
    ): Result<Unit> = Result.failure(UnsupportedOperationException("hybrid start unsupported"))

    /** 终结租约（服务端在云端段收尾已自关，端侧调用为幂等兜底）。 */
    suspend fun closeLease(token: String, sessionId: String, turnId: String, owner: String, epoch: Long): Result<JSONObject> =
        Result.success(JSONObject())
}

/**
 * 云端 Agent 客户端（ADR-018 决策 3/4）。OkHttp + X-App-Token + org.json（ClaudeChatClient 同款）。
 * BYOK 零留存锚点：[byokApiKey] 只在 [postMessage] 的 X-User-Api-Key 头出现——
 * 不进 URL、不进 body、不进日志；其余方法连参数都没有。
 *
 * [deviceIdProvider]：同步快照 provider（WebSearchClient 先例），未注册访客试用/调试页
 * 免登录双通道共用 X-Device-Id 头；未预热完成前返回 null 仅少带头，不影响已登录主链路。
 */
class CloudAgentClient(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val deviceIdProvider: () -> String? = { null },
) : CloudAgentApi {

    private val sseClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS) // SSE 长连接不超时（服务端 120s 工具超时兜底）
        .addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    .addHeader("X-Platform", "android")
                    .addHeader(APP_CHANNEL_HEADER, appChannelValue)
                    .apply { deviceIdProvider()?.let { id -> addHeader("X-Device-Id", id) } }
                    .build(),
            )
        }
        .build()
    private val apiClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    .addHeader("X-Platform", "android")
                    .addHeader(APP_CHANNEL_HEADER, appChannelValue)
                    .apply { deviceIdProvider()?.let { id -> addHeader("X-Device-Id", id) } }
                    .build(),
            )
        }
        .build()
    private val jsonMedia = "application/json".toMediaType()

    /** v2 路由缺失粘性标记（老服务端无 /agent/v2 路由时置位，后续回合直接走 v1）。 */
    @Volatile
    private var agUiRouteMissing = false

    override val agUiEndpointSupported: Boolean get() = !agUiRouteMissing

    override fun markAgUiEndpointUnsupported() {
        agUiRouteMissing = true
    }

    override suspend fun createSession(token: String, channel: String, model: String, byokBaseUrl: String): Result<JSONObject> =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = JSONObject()
                    .put("channel", channel)
                    .put("model", model)
                    .put("byok_base_url", byokBaseUrl)
                    .toString()
                val text = post("$baseUrl/agent/sessions", token, body)
                JSONObject(text)
            }
        }

    override suspend fun getEvents(token: String, sessionId: String, after: Long, limit: Int): Result<List<JSONObject>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("$baseUrl/agent/sessions/$sessionId/events?after=$after&limit=$limit")
                    .header("X-App-Token", token)
                    .get()
                    .build()
                val text = apiClient.newCall(req).execute().use { resp ->
                    val t = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}: $t")
                    t
                }
                val arr = JSONObject(text).getJSONArray("events")
                (0 until arr.length()).map { idx -> arr.getJSONObject(idx) }
            }
        }

    override suspend fun getFinalProgram(token: String, sessionId: String): Result<JSONObject> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("$baseUrl/agent/sessions/$sessionId/final-program")
                    .header("X-App-Token", token)
                    .get()
                    .build()
                val text = apiClient.newCall(req).execute().use { resp ->
                    val t = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}: $t")
                    t
                }
                JSONObject(text)
            }
        }

    override suspend fun finish(token: String, sessionId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                post("$baseUrl/agent/sessions/$sessionId/finish", token, "{}")
                Unit
            }
        }

    override suspend fun postMessage(
        token: String,
        sessionId: String,
        content: String,
        byokApiKey: String?,
        replyLanguage: String?,
        onFrame: (CloudFrame) -> Unit,
    ): Result<Unit> = postSse(
        url = "$baseUrl/agent/sessions/$sessionId/messages",
        token = token,
        content = content,
        byokApiKey = byokApiKey,
        replyLanguage = replyLanguage,
        parseBlock = CloudSseParser::parseBlock,
        onFrame = onFrame,
    )

    override suspend fun postMessageV2(
        token: String,
        sessionId: String,
        content: String,
        byokApiKey: String?,
        replyLanguage: String?,
        onFrame: (AgUiFrame) -> Unit,
    ): Result<Unit> = postSse(
        url = "$baseUrl/agent/v2/sessions/$sessionId/messages",
        token = token,
        content = content,
        byokApiKey = byokApiKey,
        replyLanguage = replyLanguage,
        parseBlock = AgUiSseParser::parseBlock,
        onFrame = onFrame,
    )

    /**
     * SSE 回合共用骨架（v1 kind 帧 / v2 AG-UI 帧仅 URL 与解析器不同）：
     * POST content → 逐 block 解析回调。不用 runCatching：协程取消必须穿透
     * （停止按钮语义，ClaudeChatClient.chat 先例）。
     */
    private suspend fun <T> postSse(
        url: String,
        token: String,
        content: String,
        byokApiKey: String?,
        replyLanguage: String?,
        parseBlock: (String) -> T?,
        onFrame: (T) -> Unit,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val body = JSONObject().put("content", content).toString()
            Logger.d("CloudAgent", "postSse ${url.substringAfter(baseUrl)}")
            val req = Request.Builder()
                .url(url)
                .header("X-App-Token", token)
                .apply { if (!byokApiKey.isNullOrBlank()) header("X-User-Api-Key", byokApiKey) }
                // 界面语言头（OpenUI 多语言）：服务端据此追加语言规则段 + 兜底文案五语化
                .apply { if (!replyLanguage.isNullOrBlank()) header("X-App-Language", replyLanguage) }
                .post(body.toRequestBody(jsonMedia))
                .build()
            val call = sseClient.newCall(req)
            coroutineScope {
                // readTimeout=0 的 SSE 阻塞读不响应协程取消：作用域被取消时由旁路协程立刻 call.cancel()
                // 打断 source.read()。不能用 invokeOnCompletion——它要等作业完成才触发，而完成又依赖读返回。
                val cancelWatch = launch(Dispatchers.Unconfined) {
                    try {
                        awaitCancellation()
                    } finally {
                        call.cancel()
                    }
                }
                try {
                    call.execute().use { resp ->
                        if (!resp.isSuccessful) {
                            throw RuntimeException("HTTP ${resp.code}: ${resp.body?.string().orEmpty()}")
                        }
                        val source = resp.body?.byteStream() ?: throw RuntimeException("empty body")
                        val sb = StringBuilder()
                        val buf = ByteArray(8 * 1024)
                        while (true) {
                            val n = source.read(buf)
                            if (n == -1) break
                            sb.append(String(buf, 0, n))
                            while (true) {
                                val idx = sb.indexOf("\n\n")
                                if (idx == -1) break
                                val block = sb.substring(0, idx)
                                sb.delete(0, idx + 2)
                                parseBlock(block)?.let(onFrame)
                            }
                        }
                    }
                } finally {
                    cancelWatch.cancel()
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    override suspend fun postToolResult(token: String, sessionId: String, requestId: String, ok: Boolean, result: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = JSONObject()
                    .put("request_id", requestId)
                    .put("ok", ok)
                    .put("result", result)
                    .toString()
                post("$baseUrl/agent/sessions/$sessionId/tool-results", token, body)
                Unit
            }
        }

    override suspend fun openLease(token: String, sessionId: String, turnId: String, owner: String): Result<JSONObject> =
        withContext(Dispatchers.IO) {
            runCatching {
                JSONObject(post("$baseUrl/agent/sessions/$sessionId/lease", token, JSONObject().put("turn_id", turnId).put("owner", owner).toString()))
            }
        }

    override suspend fun requestHandoff(
        token: String,
        sessionId: String,
        turnId: String,
        target: String,
        reason: String,
        checkpointJson: String,
    ): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            // 检查点 JSON 原样内嵌（不经 JSONObject 重序列化：保留 null 字段与键序）
            val body = """{"turn_id":${JSONObject.quote(turnId)},"target":${JSONObject.quote(target)},""" +
                """"reason":${JSONObject.quote(reason)},"checkpoint":$checkpointJson}"""
            JSONObject(post("$baseUrl/agent/sessions/$sessionId/handoff", token, body))
        }
    }

    override suspend fun startHandoffSegment(
        token: String,
        sessionId: String,
        handoffId: String,
        byokApiKey: String?,
        replyLanguage: String?,
        onFrame: (AgUiFrame) -> Unit,
    ): Result<Unit> = postSse(
        url = "$baseUrl/agent/handoffs/$handoffId/start",
        token = token,
        content = "",
        byokApiKey = byokApiKey,
        replyLanguage = replyLanguage,
        parseBlock = AgUiSseParser::parseBlock,
        onFrame = onFrame,
    )

    override suspend fun closeLease(token: String, sessionId: String, turnId: String, owner: String, epoch: Long): Result<JSONObject> =
        withContext(Dispatchers.IO) {
            runCatching {
                val payload = JSONObject()
                    .put("turn_id", turnId)
                    .put("owner", owner)
                    .put("epoch", epoch)
                    .toString()
                JSONObject(post("$baseUrl/agent/sessions/$sessionId/lease/close", token, payload))
            }
        }

    override suspend fun cancelRound(token: String): Result<Boolean> =
        withContext(Dispatchers.IO) {
            runCatching {
                JSONObject(post("$baseUrl/agent/round/cancel", token, "{}")).optBoolean("cancelled", false)
            }
        }

    private fun post(url: String, token: String, jsonBody: String): String {
        val req = Request.Builder()
            .url(url)
            .header("X-App-Token", token)
            .post(jsonBody.toRequestBody(jsonMedia))
            .build()
        return apiClient.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}: $text")
            text
        }
    }

    companion object {
        private const val DEFAULT_BASE_URL = "https://api.polang.net"
    }
}
