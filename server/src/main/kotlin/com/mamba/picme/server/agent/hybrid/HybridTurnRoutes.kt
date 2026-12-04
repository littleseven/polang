package com.mamba.picme.server.agent.hybrid

import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.agents.core.tools.reflect.asToolsByClass
import com.mamba.picme.agent.core.model.context.openUiReplyLanguageRuleSegment
import com.mamba.picme.agent.core.model.context.replyLanguageFromName
import com.mamba.picme.domain.chat.hybrid.OwnershipArbiter.Transition
import com.mamba.picme.domain.chat.hybrid.RuntimeOwner
import com.mamba.picme.server.agent.APP_LANGUAGE_HEADER
import com.mamba.picme.server.agent.AgentBridgeRegistry
import com.mamba.picme.server.agent.AgentChannelKind
import com.mamba.picme.server.agent.AgentRoundGate
import com.mamba.picme.server.agent.AgentRunner
import com.mamba.picme.server.agent.AgentSessionRepository
import com.mamba.picme.server.agent.AgentSessionStatus
import com.mamba.picme.server.agent.AgentTargetResolver
import com.mamba.picme.server.agent.BYOK_API_KEY_HEADER
import com.mamba.picme.server.agent.AgUiFrameSink
import com.mamba.picme.server.agent.DeviceToolService
import com.mamba.picme.server.agent.LoadSkillToolService
import com.mamba.picme.server.agent.OpenUiTurnNative
import com.mamba.picme.server.agent.ServerToolService
import com.mamba.picme.server.agent.SkillCenter
import com.mamba.picme.server.agent.TurnUsage
import com.mamba.picme.server.agent.findOwned
import com.mamba.picme.server.auth.AccountService
import com.mamba.picme.server.llm.ChannelRegistry
import com.mamba.picme.server.routes.TokenHashKey
import com.mamba.picme.server.routes.isDebugQuotaBypass
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.response.respondTextWriter
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/** 续跑输入（spec §11.3 第 4 条）：Koog `run` 需要 input，作为 USER 事件落流；无输入续跑留待 H1 可恢复 Segment。 */
const val HYBRID_CONTINUATION_NOTE = "[handoff] 端侧运行时已移交控制权，请基于以上上下文继续完成用户任务"

/**
 * 检查点已含端侧工具结果时的续跑输入（场景「本地检索 → 云端规划出卡」，2026-12-04）：
 * 明确要求云端复用端侧发现（句柄可直接绑定）、不重复调用相同工具、直接规划出卡——云端桥调用次数是本场景的核心收益指标。
 */
const val HYBRID_CONTINUATION_NOTE_WITH_RESULTS =
    "[handoff] 端侧运行时已移交控制权。上方「[端侧工具结果] …」是端侧已在用户设备上执行的检索结果" +
        "（含可直接绑定的数据句柄 handle: scan/<id>）：请直接复用，不要重复调用相同工具；基于以上上下文完成规划并输出最终程序（卡片）。"

private const val HYBRID_ROUND_TIMEOUT_MS: Long = 15 * 60 * 1000L

/**
 * HYBRID 云端段续跑（spec §11.3）：`POST /agent/handoffs/{handoffId}/start`（SSE，AG-UI v2）。
 * 服务端即新 Owner——确认恢复（epoch+1）→ 检查点种子落流 → 以 [HYBRID_CONTINUATION_NOTE] 续跑 Koog loop，
 * 出站帧 `runId = lease.runId`（`turnId:epoch`，端侧据此做 epoch fencing）；终结后服务端自关租约。
 * 通道/配额/并发闸/超时安全网与 `messages` 路由同口径；设备工具桥同款（端侧执行工具）。
 */
fun Route.hybridTurnRoute(
    registry: HybridLeaseRegistry,
    runner: AgentRunner,
    bridge: AgentBridgeRegistry,
    roundGate: AgentRoundGate = AgentRoundGate(),
    skillCenter: SkillCenter? = null,
    deviceTimeoutMs: Long = DeviceToolService.DEFAULT_TIMEOUT_MS,
) {
    route("/agent") {
        post("/handoffs/{handoffId}/start") {
            val tokenHash = call.attributes.getOrNull(TokenHashKey)
                ?: return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "unauthorized"))
            val handoffId = call.parameters["handoffId"].orEmpty()
            val sessionId = registry.sessionOf(handoffId)
                ?: return@post call.respond(HttpStatusCode.NotFound, mapOf("error" to "handoff_not_found"))
            val session = findOwned(sessionId, tokenHash)
                ?: return@post call.respond(HttpStatusCode.NotFound, mapOf("error" to "session_not_found"))
            if (session.status.isTerminal) return@post call.respond(HttpStatusCode.Conflict, mapOf("error" to "session_terminal"))
            val checkpoint = registry.pendingCheckpoint(sessionId)
                ?: return@post call.respond(HttpStatusCode.NotFound, mapOf("error" to "handoff_not_found"))
            val replyLanguage = replyLanguageFromName(call.request.headers[APP_LANGUAGE_HEADER])

            // 通道 + 配额先行（与 messages 路由同口径）：确认恢复/种子落流失败时回退配额，不留「已扣费但无回合」
            var gatewayQuotaCharged = false
            val target = when (session.channelKind) {
                AgentChannelKind.GATEWAY -> {
                    val channel = ChannelRegistry.active()
                        ?: return@post call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "no_active_channel"))
                    val t = AgentTargetResolver.fromChannel(channel, session.model)
                        ?: return@post call.respond(
                            HttpStatusCode.ServiceUnavailable,
                            mapOf("error" to "channel_unavailable", "channel" to channel.name),
                        )
                    val quotaBypass = call.isDebugQuotaBypass()
                    if (!quotaBypass && !AccountService.checkAndIncrementQuota(tokenHash)) {
                        return@post call.respond(HttpStatusCode.Forbidden, mapOf("error" to "quota_exceeded", "tier" to "account"))
                    }
                    gatewayQuotaCharged = !quotaBypass
                    t
                }
                AgentChannelKind.BYOK -> {
                    val key = call.request.headers[BYOK_API_KEY_HEADER]?.takeIf { it.isNotBlank() }
                        ?: return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "byok_key_required"))
                    AgentTargetResolver.byok(key, session.byokBaseUrl, session.model)
                }
            }

            // 服务端即新 Owner：确认恢复（CAS TRANSFERRING → ACTIVE(CLOUD, epoch+1)），再种子落流
            val ready = registry.confirmReady(handoffId, checkpoint.hash())
            if (ready !is Transition.Applied) {
                if (gatewayQuotaCharged) AccountService.revertQuota(tokenHash)
                return@post call.respondTransition(ready)
            }
            val lease = ready.lease
            HandoffSeeder.seed(sessionId, checkpoint)
            // 续跑输入自适应：端侧段已有检索结果 → 要求云端复用、不重取（场景「本地检索 → 云端规划出卡」）
            val continuationNote = if (checkpoint.modelMessages.any { it.role == com.mamba.picme.domain.chat.hybrid.CheckpointRole.TOOL }) {
                HYBRID_CONTINUATION_NOTE_WITH_RESULTS
            } else {
                HYBRID_CONTINUATION_NOTE
            }

            val roundLease = roundGate.tryAcquire(tokenHash)
            if (roundLease == null) {
                if (gatewayQuotaCharged) AccountService.revertQuota(tokenHash)
                return@post call.respond(
                    HttpStatusCode.Conflict,
                    mapOf("error" to "round_in_flight", "message" to "previous round still running"),
                )
            }
            val bodyStarted = AtomicBoolean(false)
            try {
                call.respondTextWriter(ContentType.Text.EventStream) {
                    bodyStarted.set(true)
                    roundLease.attach(currentCoroutineContext().job)
                    val sink = AgUiFrameSink(this, threadId = sessionId, runId = lease.runId)
                    sink.onTurnStart()
                    val deviceTools = DeviceToolService(session.id, bridge, deviceTimeoutMs) { frame -> sink.onToolRequest(frame) }
                    val skillTools = skillCenter?.let { LoadSkillToolService(it).asToolsByClass() } ?: emptyList()
                    val toolRegistry = ToolRegistry { tools(ServerToolService().asToolsByClass() + skillTools + deviceTools.tools()) }
                    try {
                        val turnUsage = TurnUsage()
                        val finish = withTimeoutOrNull(HYBRID_ROUND_TIMEOUT_MS) {
                            runner.runTurn(
                                session = session,
                                userMessage = continuationNote,
                                target = target,
                                systemPrompt = OpenUiTurnNative.SYSTEM_PROMPT +
                                    (skillCenter?.promptSection() ?: "") +
                                    "\n\n" + openUiReplyLanguageRuleSegment(replyLanguage),
                                toolRegistry = toolRegistry,
                                turnUsage = turnUsage,
                                replyLanguage = replyLanguage,
                                onOpenUiProgramDelta = { prefix -> sink.onProgramDelta(prefix) },
                                onEvent = { event -> sink.onAgentEvent(event) },
                            )
                        }
                        if (finish != null) sink.onDone(turnUsage) else sink.onError("round_timeout", "round_timeout")
                        registry.close(sessionId, RuntimeOwner.CLOUD, lease.epoch, if (finish != null) "finished" else "round_timeout")
                    } catch (e: Throwable) {
                        if (e !is CancellationException) {
                            AgentSessionRepository.updateStatus(session.id, AgentSessionStatus.ERROR)
                            if (gatewayQuotaCharged) AccountService.revertQuota(tokenHash)
                            registry.close(sessionId, RuntimeOwner.CLOUD, lease.epoch, "failed")
                        }
                        try {
                            sink.onError(e.message?.take(200) ?: "internal error", "internal_error")
                        } catch (_: Throwable) {
                            // 通道已关闭（端断线），无法写入错误帧——静默吞掉
                        }
                    } finally {
                        bridge.failAll(session.id, "connection_closed")
                        roundGate.release(tokenHash, roundLease)
                    }
                }
            } finally {
                if (!bodyStarted.get()) roundGate.release(tokenHash, roundLease)
            }
        }
    }
}
