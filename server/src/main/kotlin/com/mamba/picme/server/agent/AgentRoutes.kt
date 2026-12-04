package com.mamba.picme.server.agent

import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.agents.core.tools.reflect.asToolsByClass
import com.mamba.picme.agent.core.model.context.openUiReplyLanguageRuleSegment
import com.mamba.picme.agent.core.model.context.replyLanguageFromName
import com.mamba.picme.server.auth.AccountService
import com.mamba.picme.server.admin.SKILL_DEBUG_MODEL
import com.mamba.picme.server.llm.ChannelRegistry
import com.mamba.picme.server.routes.TokenHashKey
import com.mamba.picme.server.routes.isDebugQuotaBypass
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.response.respondTextWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.util.concurrent.atomic.AtomicBoolean

/** BYOK 透传头（ADR-018 决策 4：请求级透传，零留存）。 */
const val BYOK_API_KEY_HEADER = "X-User-Api-Key"

/**
 * App 界面语言头（2026-11-22 OpenUI 多语言批次）：端侧上报 shared `ReplyLanguage.name`，
 * 服务端据此给 system prompt 追加 OpenUI 语言规则段 + 终结兜底文案五语化；
 * 缺失/非法回落简中（向后兼容旧端）。值域解析收口 shared `replyLanguageFromName`。
 */
const val APP_LANGUAGE_HEADER = "X-App-Language"

/**
 * 单轮跑轮超时上限（M2.7 安全网）：15 分钟。
 *
 * 合法长轮上界 = 8 轮 LLM 迭代（maxIterations 24 步，2026-12-02 收紧）× (LLM 延迟 ~30s + 工具执行 ~15s) ≈ 6 分钟，15 分钟上限仍然宽裕。
 * Koog 1.3.0 EventHandler 同步钩子内 runBlocking 阻断协程取消传递，
 * 客户端断开后 loop 可能继续空转——此超时确保最坏情况下协程被取消、
 * finally 释放租约（2026-10-22 生产事故：368s 后轮租约仍占用，后续 409）。
 */
private const val ROUND_TIMEOUT_MS: Long = 15 * 60 * 1000L

/**
 * 409 round_in_flight 建议重试间隔（秒）。一轮典型时长 30s~2min（LLM 延迟 + 工具执行），
 * 15s 在「尽快重试」与「不给在跑轮添压」间折中；端侧据此延迟重发，而非立刻撞闸。
 */
private const val ROUND_RETRY_AFTER_S: Long = 15L

/**
 * 显式取消端点等待租约释放的上限（毫秒，M2.8）。取消在跑轮 Job 后，路由 finally 随即释放租约；
 * 正常路径毫秒级完成，5s 上限只兜「Koog 钩子 runBlocking 等非协作取消段」的收尾抖动——
 * 超时仍返回 released=false，客户端按既有 409 提示兜底，不无限挂起占连接。
 */
private const val CANCEL_RELEASE_WAIT_MS: Long = 5_000L

/**
 * 云端 Agent 路由面（ADR-018 决策 3：独立会话域；决策 4：BYOK 透传）。
 *
 * - `POST /agent/sessions`：建会话（channel=gateway|byok；byok 必须带 byok_base_url 与 model）；
 * - `GET /agent/sessions`：我的会话列表（最新在前）；
 * - `GET /agent/sessions/{id}/events?after=&limit=`：事件流分页回放（他人会话 404，不泄露存在性）；
 * - `POST /agent/sessions/{id}/messages`：SSE 流式跑一轮。帧协议：
 *   `data: {"kind":"event","event":{…}}`（每个落流事件一帧，序一致）→ 终结帧
 *   `{"kind":"done"}` 或 `{"kind":"error","message":…}`。HTTP 恒 200（错误经帧传递，
 *   与 SSE 语义一致）；前置失败（鉴权/配额/参数）仍为常规错误码。
 *   M2 起新增 `{"kind":"tool_request","request_id","tool","args","timeout_ms"}` 帧——
 *   设备工具调用经工具桥下发给端侧执行（传输层信号，不落事件流）；与 event/done/error
 *   帧共用同一 writer 天然保序。设备工具集每轮在路由层以当轮 writer 构造并合成进
 *   ToolRegistry（服务端工具 + 设备工具），[AgentRunner] 零改动。
 *   GenUI 唯一化（2026-11-06）：/agent 路由面恒走 OpenUI 回合原生（turn-native）——
 *   不再按 `X-GenUI-Format` 分流（旧头被忽略），不注册任何 GenUI 发卡工具
 *   （render_ui/render_ui_openui/render_html 全退役），system prompt 恒为
 *   [OpenUiTurnNative.SYSTEM_PROMPT]（响应即程序契约）。
 *   `{"kind":"openui_delta","program":"<已到达前缀>"}` 帧——响应 content 流式增量的
 *   program 前缀旁路（瞬态预览，不落事件流）；端侧新旧版本混跑安全（旧端忽略未知
 *   kind），正式消息帧仍是唯一权威负载。
 * - `POST /agent/v2/sessions/{id}/messages`：AG-UI 事件流端点（M1，spec
 *   《2026-11-28-ag-ui-migration-design》）。与 v1 同一 runTurn 实现（鉴权/会话/
 *   并发闸/配额/目标解析/超时安全网全单份），仅出站帧汇不同：RUN_STARTED 回合边界
 *   + 事件映射（ACTION→TOOL_CALL_*、OBSERVATION→TOOL_CALL_RESULT、终结 Message
 *   差分去重）+ 流式快照差分 TEXT_MESSAGE_* 真 delta + 设备工具桥 CUSTOM
 *   (device_tool_request) + RUN_FINISHED(metadata 携 done 帧全量数据)/RUN_ERROR。
 *   v1 端点逐字节保留，客户端探测 404 回落。
 * - `POST /agent/sessions/{id}/tool-results`：端侧工具结果上行（M2）。body
 *   `{"request_id","ok","result"}` → `200 {"accepted":true}` / `400 request_id_required` /
 *   `404 session_not_found`（他人会话同口径，不泄露存在性）/ `409 tool_request_not_pending`
 *   （requestId 未知或已完成——迟到上行安全）。ok=false 时云端以 `error: <result>` 作为
 *   工具返回值（Observation 照常落流）。连接关闭（正常/异常/端断线）经 `bridge.failAll`
 *   清理该会话挂起项，等待方以 error 文本闭环，防泄漏。
 * - `POST /agent/sessions/{id}/finish`：关闭会话（终态 FINISHED）。
 * - `POST /agent/round/cancel`：显式终止当前用户在跑轮（M2.8）。per-user（与并发闸同粒度），
 *   不带 session id——409 可能来自端侧已丢失映射的旧会话轮次。取消在跑轮承载 Job 并等待
 *   租约释放（上限 [CANCEL_RELEASE_WAIT_MS]）后返回 `{"cancelled":bool,"released":bool}`；
 *   无在跑轮 `cancelled=false`。端侧「停止」与 409 抢占重发均走此端点：停止只断本地 SSE，
 *   服务端轮次与租约并不随之终止（断线取消传递链不可靠，M2.7 事故形态）。
 *   取消不置会话 ERROR、不回退配额（与断线/超时同口径）。
 *
 * BYOK 零留存：X-User-Api-Key 仅在本请求内存中组装 [AgentLlmTarget]，不落库、不进日志、
 * 不消耗网关配额（守卫测试 AgentRoutesTest 钉死）。工具桥链路不接触 target/key。
 *
 * M2.6 起 per-user 跑轮并发=1（[AgentRoundGate]，messages 路由 try/finally 严格配对释放）：
 * 有在跑轮时回 409 `round_in_flight`（占位在配额扣减之前，拒绝不消耗配额）——
 * 原 M1 已知边界（同会话并发跑轮事件交错 + 连坐置 ERROR）由此消除。
 * M2.7 起单轮超时安全网（[ROUND_TIMEOUT_MS] = 15 分钟）：
 * Koog 1.3.0 EventHandler 同步钩子内 runBlocking 阻断取消传递，客户端断开后
 * loop 可能继续空转、finally 不执行、租约卡死（2026-10-22 生产事故）。
 * withTimeoutOrNull 确保最坏情况下协程被取消、finally 必然释放租约。
 * 超时/断线不置会话 ERROR（会话仍可用）、不回退配额（LLM 调用已发生）。
 * 云端 Agent 轮次不写 llm_call_log（审计数据源即事件流；用量指标经配额计数）。
 */
fun Route.agentRoute(
    runner: AgentRunner,
    bridge: AgentBridgeRegistry,
    deviceTimeoutMs: Long = DeviceToolService.DEFAULT_TIMEOUT_MS,
    roundGate: AgentRoundGate = AgentRoundGate(),
    skillCenter: SkillCenter? = null,
) {
    route("/agent") {
        // 显式终止当前用户在跑轮（M2.8）：端侧停止 / 409 抢占重发共用；详见 agentRoute KDoc
        post("/round/cancel") {
            val tokenHash = call.attributes.getOrNull(TokenHashKey)
                ?: return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "unauthorized"))
            val cancelled = roundGate.cancel(tokenHash)
            val released = roundGate.awaitReleased(tokenHash, CANCEL_RELEASE_WAIT_MS)
            call.respond(
                buildJsonObject {
                    put("cancelled", cancelled)
                    put("released", released)
                },
            )
        }
        post("/sessions") {
            val tokenHash = call.attributes.getOrNull(TokenHashKey)
                ?: return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "unauthorized"))
            val body = call.receive<JsonObject>()
            val model = (body["model"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val channel = (body["channel"] as? JsonPrimitive)?.contentOrNull ?: "gateway"
            val byokBaseUrl = (body["byok_base_url"] as? JsonPrimitive)?.contentOrNull.orEmpty()

            val kind = when (channel) {
                "gateway" -> AgentChannelKind.GATEWAY
                "byok" -> AgentChannelKind.BYOK
                else -> return@post call.respond(
                    HttpStatusCode.BadRequest,
                    mapOf("error" to "bad_request", "message" to "channel must be gateway|byok"),
                )
            }
            if (kind == AgentChannelKind.BYOK) {
                if (byokBaseUrl.isBlank()) {
                    return@post call.respond(
                        HttpStatusCode.BadRequest,
                        mapOf("error" to "byok_base_url_required"),
                    )
                }
                if (model.isBlank()) {
                    return@post call.respond(
                        HttpStatusCode.BadRequest,
                        mapOf("error" to "model_required", "message" to "byok channel requires explicit model"),
                    )
                }
            }

            val session = AgentSessionRepository.create(tokenHash, kind, model, byokBaseUrl)
            call.respond(
                buildJsonObject {
                    put("session_id", session.id)
                    put("status", session.status.wire)
                    put("channel", session.channelKind.wire)
                    put("model", session.model)
                },
            )
        }

        get("/sessions") {
            val tokenHash = call.attributes.getOrNull(TokenHashKey)
                ?: return@get call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "unauthorized"))
            val sessions = AgentSessionRepository.listByOwner(tokenHash)
            call.respond(
                buildJsonObject {
                    putJsonArray("sessions") {
                        sessions.forEach { s -> add(sessionJson(s)) }
                    }
                },
            )
        }

        get("/sessions/{id}/events") {
            val tokenHash = call.attributes.getOrNull(TokenHashKey)
                ?: return@get call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "unauthorized"))
            val session = findOwned(call.parameters["id"].orEmpty(), tokenHash)
                ?: return@get call.respond(HttpStatusCode.NotFound, mapOf("error" to "session_not_found"))
            val after = call.request.queryParameters["after"]?.toLongOrNull() ?: 0L
            val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 500) ?: 200
            val events = AgentEventRepository.listBySession(session.id, afterId = after, limit = limit)
            call.respond(
                buildJsonObject {
                    putJsonArray("events") {
                        events.forEach { e -> add(eventJson(e)) }
                    }
                },
            )
        }

        // OpenUI 二维码预览取数端点（0.9.35）：端侧调试页扫码后拉最终程序，用端上真实
        // 渲染器预览（Skill 调试产物 / Agent 直接输出同口径）。owner 会话同 /events 口径；
        // skill-debug 合成会话（owner 为合成 hash，永不匹配真实 token）对任意有效 token
        // 放行——返回物仅程序文本，照片投影句柄 id 跨设备本无意义。
        get("/sessions/{id}/final-program") {
            val tokenHash = call.attributes.getOrNull(TokenHashKey)
                ?: return@get call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "unauthorized"))
            val session = AgentSessionRepository.find(call.parameters["id"].orEmpty())
                ?: return@get call.respond(HttpStatusCode.NotFound, mapOf("error" to "session_not_found"))
            if (session.tokenHash != tokenHash && session.model != SKILL_DEBUG_MODEL) {
                // 他人会话同 404 口径，不泄露存在性
                return@get call.respond(HttpStatusCode.NotFound, mapOf("error" to "session_not_found"))
            }
            val events = AgentEventRepository.listBySession(session.id, afterId = 0, limit = 500)
            val finalMsg = events.lastOrNull {
                it.role == AgentEventRole.ASSISTANT && it.payload is AgentEventPayload.Message
            } ?: return@get call.respond(
                HttpStatusCode.NotFound,
                mapOf("error" to "no_final_program"),
            )
            call.respond(
                buildJsonObject {
                    put("session_id", session.id)
                    put("model", session.model)
                    put("program", (finalMsg.payload as AgentEventPayload.Message).content)
                    put("created_at", finalMsg.createdAt)
                },
            )
        }

        post("/sessions/{id}/finish") {
            val tokenHash = call.attributes.getOrNull(TokenHashKey)
                ?: return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "unauthorized"))
            val session = findOwned(call.parameters["id"].orEmpty(), tokenHash)
                ?: return@post call.respond(HttpStatusCode.NotFound, mapOf("error" to "session_not_found"))
            if (!session.status.isTerminal) {
                AgentSessionRepository.updateStatus(session.id, AgentSessionStatus.FINISHED)
            }
            call.respond(buildJsonObject { put("status", AgentSessionStatus.FINISHED.wire) })
        }

        post("/sessions/{id}/tool-results") {
            val tokenHash = call.attributes.getOrNull(TokenHashKey)
                ?: return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "unauthorized"))
            val session = findOwned(call.parameters["id"].orEmpty(), tokenHash)
                ?: return@post call.respond(HttpStatusCode.NotFound, mapOf("error" to "session_not_found"))
            val body = call.receive<JsonObject>()
            val requestId = (body["request_id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "request_id_required"))
            val ok = (body["ok"] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() ?: false
            val result = (body["result"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            // ok=false：端执行异常，result 为错误描述，云端以 "error: <描述>" 作为工具返回值（spec §3.2）
            // 协议契约：上行 result 可能已带 "error: " 前缀（DeviceToolExecutor 契约），服务端归一化为恰好一个
            val text = if (ok) result else "error: " + result.removePrefix("error: ")
            if (!bridge.complete(requestId, text)) {
                return@post call.respond(HttpStatusCode.Conflict, mapOf("error" to "tool_request_not_pending"))
            }
            call.respond(buildJsonObject { put("accepted", true) })
        }

        // AG-UI 迁移 M1（spec §3）：v1/v2 双端点共用同一回合实现，仅出站帧汇（sink）不同。
        // v1 逐字节保留（客户端 404 回落兜底）；v2 = AG-UI 事件流
        agentTurnMessages("/sessions/{id}/messages", runner, bridge, deviceTimeoutMs, roundGate, skillCenter) { writer, _ ->
            LegacyKindFrameSink(writer)
        }
        agentTurnMessages("/v2/sessions/{id}/messages", runner, bridge, deviceTimeoutMs, roundGate, skillCenter) { writer, sessionId ->
            AgUiFrameSink(writer, threadId = sessionId, runId = newRunId())
        }
    }
}

private fun newRunId(): String = "run-" + java.util.UUID.randomUUID().toString().replace("-", "").take(12)

private fun Route.agentTurnMessages(
    path: String,
    runner: AgentRunner,
    bridge: AgentBridgeRegistry,
    deviceTimeoutMs: Long,
    roundGate: AgentRoundGate,
    skillCenter: SkillCenter?,
    sinkFactory: (java.io.Writer, String) -> TurnFrameSink,
) {
        post(path) {
            val tokenHash = call.attributes.getOrNull(TokenHashKey)
                ?: return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "unauthorized"))
            val session = findOwned(call.parameters["id"].orEmpty(), tokenHash)
                ?: return@post call.respond(HttpStatusCode.NotFound, mapOf("error" to "session_not_found"))
            if (session.status.isTerminal) {
                return@post call.respond(
                    HttpStatusCode.Conflict,
                    mapOf("error" to "session_terminal", "status" to session.status.wire),
                )
            }
            val body = call.receive<JsonObject>()
            val content = (body["content"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "content_required"))
            // 界面语言（2026-11-22 OpenUI 多语言批次）：语言规则段追加进 system prompt 尾部
            // + 终结兜底文案五语化；旧端不带头回落简中，行为与历史一致
            val replyLanguage = replyLanguageFromName(call.request.headers[APP_LANGUAGE_HEADER])

            // per-user 跑轮并发闸（M2.6）：须在配额扣减之前占位，busy 拒绝不消耗配额。
            // 取消靶与释放点都钉在真正跑 runTurn 的 SSE body 协程（M2.8）：body 与 handler 可能
            // 分属不同协程（测试宿主异步写 body），附着 handler Job 既取消不到 loop 也会让租约提前释放
            val lease = roundGate.tryAcquire(tokenHash)
                ?: return@post call.respond(
                    HttpStatusCode.Conflict,
                    mapOf(
                        "error" to "round_in_flight",
                        "message" to "previous round still running",
                        // 建议重试间隔（秒）：端侧据此延迟重试而非立刻重发（409 UX 改进）
                        "retry_after" to ROUND_RETRY_AFTER_S.toString(),
                    ),
                )
            // 租约生命周期归属 SSE body：body 未启动的 early return 才由 handler finally 兜底释放；
            // body 与 handler 分属不同协程且 handler 可先返回，bodyStarted 竞态窗至多让 handler
            // 多调一次 release——remove(key, lease) 幂等无害
            val bodyStarted = AtomicBoolean(false)
            try {
                // 通道解析 + 配额（网关扣减；BYOK 零接触）
                var gatewayQuotaCharged = false
                val target = when (session.channelKind) {
                    AgentChannelKind.GATEWAY -> {
                        val channel = ChannelRegistry.active()
                            ?: return@post call.respond(
                                HttpStatusCode.ServiceUnavailable,
                                mapOf("error" to "no_active_channel"),
                            )
                        val t = AgentTargetResolver.fromChannel(channel, session.model)
                            ?: return@post call.respond(
                                HttpStatusCode.ServiceUnavailable,
                                mapOf("error" to "channel_unavailable", "channel" to channel.name),
                            )
                        // debug 包豁免（DEBUG_QUOTA_BYPASS + X-App-Channel: debug）：
                        // 跳过扣减；gatewayQuotaCharged 仅在真实扣减时置位，保证 revert 严格配对
                        val quotaBypass = call.isDebugQuotaBypass()
                        if (!quotaBypass && !AccountService.checkAndIncrementQuota(tokenHash)) {
                            return@post call.respond(
                                HttpStatusCode.Forbidden,
                                mapOf("error" to "quota_exceeded", "tier" to "account"),
                            )
                        }
                        gatewayQuotaCharged = !quotaBypass
                        t
                    }
                    AgentChannelKind.BYOK -> {
                        // 零留存：key 只在本请求内存存活，永不进入 Repository/日志调用链
                        val key = call.request.headers[BYOK_API_KEY_HEADER]?.takeIf { it.isNotBlank() }
                            ?: return@post call.respond(
                                HttpStatusCode.BadRequest,
                                mapOf("error" to "byok_key_required"),
                            )
                        AgentTargetResolver.byok(key, session.byokBaseUrl, session.model)
                    }
                }

                call.respondTextWriter(ContentType.Text.EventStream) {
                    // 取消靶附着到本协程（runTurn 的实际承载者）；取消意图先到时 attach 即补取消
                    bodyStarted.set(true)
                    lease.attach(currentCoroutineContext().job)
                    val sink = sinkFactory(this, session.id)
                    sink.onTurnStart()
                    val deviceTools = DeviceToolService(session.id, bridge, deviceTimeoutMs) { frame ->
                        sink.onToolRequest(frame)
                    }
                    // GenUI 唯一化（2026-11-06）：恒 turn-native，无发卡工具注册
                    // 分层 runtime M2：端侧工具集目录驱动（CloudAgentToolCatalog → CatalogBridgeTool）
                    // skill 加载（spike 2026-11-07）：load_skill 走 Koog 官方 Tool 扩展点
                    // （Koog 1.3.0 无框架级 Skill 抽象），skill 正文经 Observation 进上下文
                    val skillTools = skillCenter?.let { LoadSkillToolService(it).asToolsByClass() } ?: emptyList()
                    val toolRegistry = ToolRegistry {
                        tools(ServerToolService().asToolsByClass() + skillTools + deviceTools.tools())
                    }
                    try {
                        // 回合用量累计（done 帧性能数据源；见 AgentRunner.turnUsage KDoc）
                        val turnUsage = TurnUsage()
                        // M2.7 安全网：Koog 1.3.0 EventHandler 同步钩子内 runBlocking 阻断
                        // 协程取消传递——客户端断开后 loop 可能继续空转、finally 不执行，
                        // 导致租约永不释放（2026-10-22 生产事故）。withTimeoutOrNull 确保
                        // 最坏情况下协程被取消、finally 释放租约。15 分钟上限对合法长轮
                        // （8 轮 LLM 迭代 × ~45s）足够宽裕。
                        val finishEvent = withTimeoutOrNull(ROUND_TIMEOUT_MS) {
                            runner.runTurn(
                                turnUsage = turnUsage,
                                session = session,
                                userMessage = content,
                                target = target,
                                // skill 清单段（spike）：渐进披露——只注 name+description，
                                // 正文经 load_skill 按需加载；空清单 = 空串，prompt 零变化
                                systemPrompt = OpenUiTurnNative.SYSTEM_PROMPT +
                                    (skillCenter?.promptSection() ?: "") +
                                    "\n\n" + openUiReplyLanguageRuleSegment(replyLanguage),
                                replyLanguage = replyLanguage,
                                toolRegistry = toolRegistry,
                                // openui 流式预览：program 前缀瞬态帧（不落事件流，与
                                // event/done/error 共用同一 writer 保序；旧端忽略未知 kind）
                                onOpenUiProgramDelta = { prefix ->
                                    sink.onProgramDelta(prefix)
                                },
                                onEvent = { event ->
                                    sink.onAgentEvent(event)
                                },
                            )
                        }
                        if (finishEvent != null) {
                            sink.onDone(turnUsage)
                        } else {
                            // 超时取消：会话仍可用（不置 ERROR），配额已消耗（LLM 调用已发生，不回退）
                            sink.onError("round_timeout", "round_timeout")
                        }
                    } catch (e: Throwable) {
                        // 端断线/取消：不置 ERROR（会话仍可用）、不回退配额（LLM 调用已发生）
                        if (e !is CancellationException) {
                            AgentSessionRepository.updateStatus(session.id, AgentSessionStatus.ERROR)
                            if (gatewayQuotaCharged) AccountService.revertQuota(tokenHash)
                        }
                        try {
                            sink.onError(e.message?.take(200) ?: "internal error", "internal_error")
                        } catch (_: Throwable) {
                            // 通道已关闭（端断线），无法写入错误帧——静默吞掉
                        }
                    } finally {
                        // 连接关闭（正常结束/异常/端断线）清理该会话桥挂起项，防泄漏
                        bridge.failAll(session.id, "connection_closed")
                        // 租约释放在 SSE body 收尾（本轮真正结束），handler 侧另有幂等兜底
                        roundGate.release(tokenHash, lease)
                    }
                }
            } finally {
                // body 未启动才兜底释放；body 已启动则归 body finally（release 幂等，重复调用无害）
                if (!bodyStarted.get()) roundGate.release(tokenHash, lease)
            }
        }
}

internal suspend fun findOwned(id: String, tokenHash: String): AgentSession? =
    AgentSessionRepository.find(id)?.takeIf { it.tokenHash == tokenHash }

private fun sessionJson(s: AgentSession) = buildJsonObject {
    put("session_id", s.id)
    put("status", s.status.wire)
    put("channel", s.channelKind.wire)
    put("model", s.model)
    put("created_at", s.createdAt)
    put("updated_at", s.updatedAt)
    s.finishedAt?.let { put("finished_at", it) }
}
