package com.mamba.picme.agent.core.inference.remote

import ai.koog.agents.core.tools.ToolBase
import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.agents.core.tools.ToolRegistry
import com.mamba.picme.agent.core.facade.AgentConfigurator
import com.mamba.picme.agent.core.inference.remote.koog.KoogChatAgent
import com.mamba.picme.agent.core.inference.remote.prompt.ChatPromptRules
import com.mamba.picme.agent.core.inference.remote.react.AgentExecutionMetrics
import com.mamba.picme.agent.core.inference.remote.react.RemoteReActAgentConfig
import com.mamba.picme.agent.core.inference.remote.tool.ChatToolService
import com.mamba.picme.agent.core.inference.remote.tool.ToolInventory
import com.mamba.picme.agent.core.intent.ChatIntentContract
import com.mamba.picme.agent.core.intent.ChatRoutingPolicy
import com.mamba.picme.agent.core.intent.CompactChatState
import com.mamba.picme.agent.core.intent.IntentRouter
import com.mamba.picme.agent.core.intent.UiArtifact
import com.mamba.picme.agent.core.model.command.AgentCommand
import com.mamba.picme.agent.core.model.config.AssistantPersona
import com.mamba.picme.agent.core.model.config.personaPromptSegment
import com.mamba.picme.agent.core.model.context.AgentContext
import com.mamba.picme.agent.core.model.context.ReplyLanguage
import com.mamba.picme.agent.core.model.context.RenderEnvironment
import com.mamba.picme.agent.core.model.context.replyLanguageRuleSegment
import com.mamba.picme.agent.core.platform.logging.Logger
import com.mamba.picme.agent.core.remote.config.RemoteModelConfig
import com.mamba.picme.agent.core.skill.AgentSkillContract
import com.mamba.picme.agent.core.skill.SkillRepository
import com.mamba.picme.domain.chat.openui.OpenUiProgramSummary
import com.mamba.picme.domain.chat.openui.OpenUiTurnNativeContract
import kotlin.time.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 远程 chat 推理引擎。
 *
 * chat 远程 ReAct 链路：owns chat-agent 生命周期
 *（[getChatAgent] + chat system prompt + 缓存）与 chat 推理（[streamChat]/streamChatReAct/[processChatReAct]）。
 * 共享配置（userRemoteConfig / deviceId / memoryContextProvider / chatMemoryStore）经 [AgentConfigurator] 只读访问，
 * 与相机链路（CameraToolService / AgentOrchestrator.processCameraInput）严格隔离、无交叉。
 *
 * **Koog 驱动**：chat 链路由 [KoogChatAgent] 驱动（Koog AIAgent + ChatMemory
 * feature）。[processChatReAct] 直接 suspend 调 [KoogChatAgent.runChat]；多轮记忆由 Koog ChatMemory feature +
 * 组合根注入的 ChatMemoryStore（ADR-012 三不变式由 store 强制）承担；媒体处理留端侧、远程只发文本（ADR-008）。
 *
 * 工具集→ToolRegistry 的反射展开（`asToolsByClass`，Koog JVM-only API）在组合根（Android）完成，
 * [chatToolRegistry] 与 prompt 清单段用的 [ToolDescriptor] 列表同源注入。
 */
/** 单回合缺省超时（processChatReAct 原字面量 120_000）。 */
private const val DEFAULT_TURN_TIMEOUT_MS: Long = 120_000L

/** 路由决策缓存 TTL（HYBRID peek 与正式回合之间）。 */
private const val ROUTE_CACHE_TTL_MS: Long = 30_000L

class RemoteChatEngine internal constructor(
    private val configurator: AgentConfigurator,
    private val chatToolDescriptors: List<ToolDescriptor>,
    private val chatToolRegistry: ToolRegistry,
    private val chatPromptBuilder: (List<ToolDescriptor>) -> String = ::buildChatSystemPrompt,
    private val chatTools: List<ToolBase<*, *>>? = null,
    /**
     * 端侧 skill 资产仓库（供端侧 load_skill 执行器；null = 平台未接线，
     * 技能工具仍注册但 load_skill 恒回 unknown_skill，prompt 无技能段——优雅降级）。
     * 非 null 时：每轮跑 agent 前 [SkillRepository.syncIfStale]（短超时包裹，慢网不阻塞），
     * 技能清单段经 config.skillPromptProvider 注入 system prompt 并入 AIAgent 重建键。
     */
    private val skillRepository: SkillRepository? = null,
    private val externalChatToolsProvider: () -> List<ToolBase<*, *>> = { emptyList() },
    private val externalToolSetVersionProvider: () -> Int = { 0 },
    private val externalChatToolSnapshotProvider: (() -> Pair<Int, List<ToolBase<*, *>>>)? = null,
) {

    private val tag = "RemoteChatEngine"

    companion object {
        /**
         * chat ReAct 专属 system prompt 组装（确定性）：强调用工具调度相册能力，含 run_gallery_script 用法。
         * 「可用工具」段由 [ToolInventory] 从 [ChatToolService] 的 @Tool 元数据（组合根反射展开为
         * [ToolDescriptor] 列表注入）确定性生成；行为规则段由 [ChatPromptRules] 按节拼装
         *（原一整块手写 raw string，已拆分为带稳定 id 的有序规则节，改动按节审查）。
         * public 供组合根一致性单测复用（无需实例化 engine）。
         */
        fun buildChatSystemPrompt(toolDescriptors: List<ToolDescriptor>): String =
            """
            你是 PoLang 相册 AI 助手，通过调用工具帮助用户管理、搜索、分析本地相册。
            """.trimIndent() +
                "\n" + ToolInventory.build(toolDescriptors) + "\n\n" +
                ChatPromptRules.render()

        /**
         * chat system prompt 的动态尾段：当前日期行 + 渲染环境段（[renderEnvironment] 非空时，
         * render_html 排版上下文）+ 性格段（按 persona + 回复语言选段）+ 语言规则段（按回复语言选段）。
         * 在 agent 构建期拼接（非 buildChatSystemPrompt 内），DEFAULT 不注入性格段——
         * 保证 `buildChatSystemPrompt` 输出与 golden 逐字节不变。
         * 语言规则段与性格无关、恒注入（含 DEFAULT）：显式对抗全中文 base prompt 与
         * 中文工具输出的引力，保证回复语言跟随界面语言。
         */
        fun buildPromptSuffix(
            persona: AssistantPersona,
            replyLanguage: ReplyLanguage,
            today: String,
            renderEnvironment: RenderEnvironment? = null
        ): String =
            "\n\n当前日期：$today。用户说「去年」「上个月」等相对时间时，据此计算具体日期范围。" +
                (renderEnvironment?.let { "\n\n${it.toPromptSegment()}" } ?: "") +
                (personaPromptSegment(persona, replyLanguage)?.let { "\n\n$it" } ?: "") +
                "\n\n${replyLanguageRuleSegment(replyLanguage)}"

        /**
         * 子集 prompt 追加的工具范围约束（M3 review 修订）：规则段 [ChatPromptRules] 恒全量渲染
         *（分节与工具族对应但暂不按子集过滤，保留前缀结构），其中引用了可能不在子集里的工具——
         * 显式声明本轮可用范围，防模型幻觉调用未提供 schema 的工具（报错浪费一轮）。
         */
        private const val SUBSET_TOOL_RANGE_NOTE =
            "\n\n【本轮工具范围】本轮仅提供上方清单所列工具；规则中提及但清单未列的工具本轮不可用，禁止调用。"

        /**
         * 技能同步超时（毫秒）：每轮跑 agent 前的 syncIfStale 上限。
         * skill 是低频变更资产且 stale 缓存可照常服务，慢网宁放弃本次同步不阻塞 chat。
         */
        private const val SKILL_SYNC_TIMEOUT_MS = 5_000L

        /**
         * 意图工具子集的纯计算部分（可单测）：契约子集 ∩ 平台可用工具名。
         *
         * 返回 null = 保守回退全量工具面，三种触发：
         * - 交集为空（契约全数腐烂的极端兜底，宁可全量不可无工具）；
         * - 除 finish/delay 外核心能力交集为空（平台未注入第一方动态工具时不可裁成空能力）；
         * - 不可用项超过半数（missing.size * 2 > toolNames.size）——
         *   平台工具面远窄于契约（如 iOS 手工清单无 finish/delay）时子集严重缩水，
         *   裁出的残缺的子集比全量更易困住模型，不如全量。
         *
         * 返回非 null 时 [ToolSubsetResolution.missing] 记录被丢弃的契约引用（正常应为空——
         * Android 由 ChatIntentContractToolNamesTest 编译期守卫，运行期出现即契约漂移信号）。
         */
        internal fun resolveToolSubset(
            available: Set<String>,
            toolNames: Set<String>,
        ): ToolSubsetResolution? {
            val hits = toolNames.intersect(available)
            if (hits.isEmpty()) return null
            val capabilityNames = toolNames - setOf("finish", "delay")
            if (capabilityNames.intersect(available).isEmpty()) return null
            // 技能是跨意图元能力：load_skill 恒并入子集（平台具备时）——
            // 技能匹配不依赖意图分类，任何分支都可能需要先加载技能指令。
            val withSkill = hits + (setOf(AgentSkillContract.TOOL_LOAD_SKILL) intersect available)
            val missing = toolNames - available
            if (missing.size * 2 > toolNames.size) return null
            return ToolSubsetResolution(
                names = withSkill,
                key = withSkill.sorted().joinToString(","),
                missing = missing,
            )
        }

        /** [resolveToolSubset] 命中结果：[key] 为排序后工具名串（子集身份，prompt 缓存与 AIAgent 重建键共用）。 */
        internal data class ToolSubsetResolution(
            val names: Set<String>,
            val key: String,
            val missing: Set<String>,
        )

        /**
         * OpenUI 回合原生终结输出兜底：[enabled]（= 设置开关 ∧ 本回合契约开关）时 summary 经
         * [OpenUiTurnNativeContract.ensureValidProgram] 兜底——非程序文本包成
         * `root = Markdown("…")` 程序（IM/飞书等无 onEvent 消费方同拿到兜底文本，
         * 与云端口径一致）。off 时原样返回（现行路径逐字节不变）——但无契约回合没有
         * 纠正器，模型若仍吐出程序形态文本，同样过兜底归一，不把未校验程序当文本落库。
         * internal 纯函数供 commonTest 直测（processChatReAct 有 agent 依赖不可直跑）。
         */
        internal fun wrapFinalOutput(summary: String, enabled: Boolean, language: ReplyLanguage): String =
            if (enabled || OpenUiProgramSummary.looksLikeProgram(summary)) {
                OpenUiTurnNativeContract.ensureValidProgram(summary, language)
            } else {
                summary
            }

        /**
         * 本回合 OpenUI 契约的 effective 口径 = 设置开关 ∧ 路由决策的逐回合开关。
         * [turn] = null（IM/飞书等非 chat 调用方不路由）视为开关随设置，完整 turn-native 行为不变。
         */
        internal fun effectiveOpenUiContract(settingOn: Boolean, turn: ChatRoutingPolicy.RouteDecision.FullAgentLoop?): Boolean =
            settingOn && (turn?.openUiContract ?: true)
    }

    // ── chat ReAct Agent（懒创建）────────────────────────────────────

    /** chat agent 缓存条目（五元组原子替换，避免 agent 与重建条件错配）。 */
    private class ChatAgentCache(
        val agent: KoogChatAgent,
        val config: RemoteModelConfig,
        val persona: AssistantPersona,
        val replyLanguage: ReplyLanguage,
        val openUiTurnNative: Boolean,
        val externalToolSetVersion: Int,
    )

    private var cachedChatAgent: ChatAgentCache? = null

    /** OpenUI 回合原生开关现值：provider 未注入 = off。 */
    private fun currentOpenUiTurnNative(): Boolean =
        configurator.getOpenUiTurnNativeProvider()?.invoke() ?: false

    /** chat system prompt（由组合根注入的工具描述元数据经注入的 prompt 组装器确定性组装，agent 构建期拼接当前日期）。 */
    private val chatSystemPrompt = chatPromptBuilder(chatToolDescriptors)

    /**
     * 意图子集 base prompt 缓存（key = 排序后工具名串）：同子集逐字节复用，保 prompt 前缀稳定。
     * orchestratorDispatcher 是线程池（Android 固定 2 线程 / iOS Dispatchers.Default），重叠回合
     * 可并发进入（runChat 的 running 互斥是 check-then-act），普通 HashMap 并发写有结构损坏
     * 风险——get/put 经 [toolSetPromptCacheLock] 串行化。
     */
    private val toolSetPromptCache = mutableMapOf<String, String>()
    private val toolSetPromptCacheLock = Mutex()

    /**
     * 流式自由聊天（chat 远程 ReAct）。流式期间经 [onEvent] 实时上报：
     * 模型逐 token 增量以 [ChatStreamEvent.TextSnapshot]（本轮累计全文）下发，
     * 进入工具调用轮时下发 [ChatStreamEvent.ToolCallStarted]；多轮记忆由 DataStoreChatMemory 承担。
     */
    suspend fun streamChat(
        input: String,
        agentContext: AgentContext,
        onEvent: (ChatStreamEvent) -> Unit,
        /**
         * HYBRID 本地段（spec《2026-12-03-hybrid-turn-control-plane-design》§11.1）：覆写意图路由给出的
         * LLM 轮数上限——1 轮预算让 Koog 在首个工具结果安全点抛步数硬顶，协调器据此移交云端。
         * 缺省 null = 路由决策原样生效（行为不变）。
         */
        maxLlmRoundsOverride: Int? = null,
        /** 每回合系统指令（恒最末、进重建键）：HYBRID 端侧段用它引导「先检索再移交」。缺省 null 行为不变。 */
        systemPromptSuffix: String? = null,
        /** HYBRID 端侧段：首个工具结果后经显式安全点边让出（抛 AgentHandoffRequestedException）。 */
        hybridHandoff: Boolean = false,
        /** `!hybrid ` 前缀：绕过意图预判强制进入协同路径。 */
        hybridForced: Boolean = false,
        /** 路由后回调本回合是否真的进入协同（预判结果）；协调器据此解释本地段超时（协同=移交，非协同=普通错误）。 */
        onHybridActive: ((Boolean) -> Unit)? = null,
    ): Result<StreamChatResult> {
        Logger.d(tag, "streamChat: input='$input'")
        // 意图路由：LLM 管意图、代码管策略。
        // 直执路径已随原生横滑卡退役——全意图回落 chat 远程 ReAct
        //（ADR-005 协议分离），路由产出契约工具子集 + 逐回合 prompt 预算（契约开关 / 轮数上限）
        // 供引擎裁剪：按子集裁 tool schema 与 prompt 清单段，按意图决定是否注入 OpenUI 契约段。
        val routed = routeTurn(input, agentContext)
        // HYBRID 预判（H4，代码管策略）：只有云端擅长的产出物（或 !hybrid 强制）才进入协同路径；
        // 其余走纯本地（意图子集 + 契约预算原样），零租约/移交开销
        val hybridActive = hybridHandoff &&
            (hybridForced || ChatIntentContract.isCloudFavoredDeliverable(routed.deliverables))
        onHybridActive?.invoke(hybridActive)
        val turn = if (hybridActive) {
            // 端侧段：工具面收窄为只读检索四件套（写操作 / load_skill 不进本地段）
            routed.copy(toolNames = ChatIntentContract.HYBRID_LOCAL_SEGMENT_TOOLS)
        } else {
            routed
        }
        Logger.i(
            tag,
            "streamChat routing to Chat ReAct (toolSet=${turn.toolNames?.size ?: "full"}, " +
                "openUiContract=${turn.openUiContract}, maxRounds=${turn.maxLlmRounds}, hybrid=$hybridActive)",
        )
        return streamChatReAct(
            input, agentContext, onEvent, turn,
            if (hybridActive) maxLlmRoundsOverride else null,
            if (hybridActive) systemPromptSuffix else null,
            hybridActive,
            timeoutMs = if (hybridActive) ChatIntentContract.HYBRID_LOCAL_SEGMENT_TIMEOUT_MS else null,
        )
    }

    /**
     * 意图路由入口：门控/pattern/LLM 闭集分类 → [ChatRoutingPolicy] 查表 → 本回合决策
     * （契约工具子集 + OpenUI 契约开关 + LLM 轮数上限）。
     *
     * 工具子集 null = 全量工具面：降级路径、secondary 双产出物等判定不可靠场景保守全量。
     * 契约开关按意图 `turnNativeProgram`，门控直通关、降级开；轮数上限按意图，兜底缺省。
     * 无直执路径——看照片/细化结果同样回落 agent loop，由 LLM 回合内 search_media 取数 + render_html 出图集卡。
     *
     * 路由器 executor 与 chat agent 同源（[getChatAgent] 缓存复用，含网关 header/协议分流）；
     * agent 构建失败（远程未配置等）时路由器内部降级为直通，不影响主链路。
     * 整体在 orchestratorDispatcher 执行（与 processChatReAct 同一线程上下文）。
     */
    /** 最近一次路由决策缓存（HYBRID 预判 peek + 正式回合复用，同输入 30s 内不重复调路由 LLM）。 */
    private var lastRoute: Triple<String, String, ChatRoutingPolicy.RouteDecision.FullAgentLoop>? = null
    private var lastRouteAt: Long = 0

    /**
     * HYBRID 预判（H4）：按意图决定本回合是否进入协同路径。复用 [routeTurn] 的 30s 缓存——协调器先 peek，
     * 真正跑回合时同一输入不再二次调路由 LLM。
     */
    suspend fun hybridAppliesTo(input: String, agentContext: AgentContext): Boolean =
        ChatIntentContract.isCloudFavoredDeliverable(routeTurn(input, agentContext).deliverables)

    private suspend fun routeTurn(
        input: String,
        agentContext: AgentContext,
    ): ChatRoutingPolicy.RouteDecision.FullAgentLoop = withContext(configurator.dispatcherProvider.orchestratorDispatcher) {
        val cached = lastRoute
        if (cached != null && cached.first == agentContext.memorySessionId && cached.second == input &&
            Clock.System.now().toEpochMilliseconds() - lastRouteAt < ROUTE_CACHE_TTL_MS
        ) {
            return@withContext cached.third
        }
        // 路由器实例无状态（审计口在 companion），按回合构造、provider 闭包捕获本轮配置
        val router = IntentRouter {
            getChatAgent(agentContext.persona, agentContext.replyLanguage)?.executorBundle
        }
        // 紧凑对话状态：搜索基数存在性 + 上轮 artifact
        //（横滑卡退役后 lastArtifact 语义 = 上轮出过图集卡，供 refine 指代判定）
        val hasSearchBase = agentContext.recentSearchResults.isNotEmpty()
        val state = CompactChatState(
            lastArtifact = if (hasSearchBase) UiArtifact.PHOTO_GRID else null,
            hasSearchBase = hasSearchBase,
        )
        val routing = router.route(
            query = input,
            state = state,
            today = today(),
            traceId = agentContext.traceId,
        )
        val decision = ChatRoutingPolicy.decide(routing)
        Logger.d(tag, "router decision: ${decision.reason} (toolSet=${decision.toolNames?.size ?: "full"})")
        lastRoute = Triple(agentContext.memorySessionId, input, decision)
        lastRouteAt = Clock.System.now().toEpochMilliseconds()
        decision
    }

    /** chat 远程 ReAct：调 [processChatReAct] 拿 summary，包成 TextReply 命令回 chat。 */
    private suspend fun streamChatReAct(
        input: String,
        agentContext: AgentContext,
        onEvent: (ChatStreamEvent) -> Unit,
        turn: ChatRoutingPolicy.RouteDecision.FullAgentLoop,
        maxLlmRoundsOverride: Int? = null,
        systemPromptSuffix: String? = null,
        hybridHandoff: Boolean = false,
        timeoutMs: Long? = null,
    ): Result<StreamChatResult> {
        val startTime = Clock.System.now().toEpochMilliseconds()
        return try {
            processChatReAct(
                input,
                agentContext.memorySessionId,
                timeoutMs = timeoutMs ?: DEFAULT_TURN_TIMEOUT_MS,
                persona = agentContext.persona,
                replyLanguage = agentContext.replyLanguage,
                onEvent = onEvent,
                turn = turn,
                maxLlmRoundsOverride = maxLlmRoundsOverride,
                systemPromptSuffix = systemPromptSuffix,
                hybridHandoff = hybridHandoff,
            ).fold(
                onSuccess = { (summary, metrics) ->
                    val latencyMs = Clock.System.now().toEpochMilliseconds() - startTime
                    val commands = if (summary.isNotBlank()) {
                        listOf(AgentCommand.TextReply(message = summary))
                    } else {
                        emptyList()
                    }
                    val base = StreamChatResult(
                        fullResponse = summary,
                        deliverables = turn.deliverables,
                        metrics = StreamMetrics(
                            latencyMs = latencyMs,
                            promptTokens = metrics?.promptTokens?.toLong(),
                            completionTokens = metrics?.completionTokens?.toLong()
                        )
                    )
                    Result.success(base.copy(commands = commands))
                },
                onFailure = { Result.failure(it) },
            )
        } catch (e: CancellationException) {
            // 用户主动停止：穿透给调用方静默收场（同 processChatReAct 的取消语义）
            throw e
        } catch (e: Exception) {
            Logger.e(tag, "streamChatReAct error", e)
            Result.failure(e)
        }
    }

    /**
     * chat 远程推理（Koog ReAct tool_calls 循环）。用 [getChatAgent]（ChatToolService，chat 场域能力工具）
     * 驱动 [KoogChatAgent.runChat] 执行多轮 tool 调用，完成后返回自然语言 summary。
     *
     * [onEvent] 非空时透传流式事件：模型逐 token 增量 → [ChatStreamEvent.TextSnapshot]，
     * 工具调用轮开始 → [ChatStreamEvent.ToolCallStarted]（飞书等不传 onEvent 的调用方行为不变）。
     *
     * Koog `agent.run()` 本身 suspend，故直接 `withTimeout { runChat(...) }`，删除旧 langchain4j 期的
     * suspendCoroutine/CountDownLatch 回调桥。取消经 withTimeout 的协程 cancel 级联（Koog 1.1.1 已正确响应取消）。
     *
     * [turn] 路由决策（工具子集 + 逐回合契约开关 + LLM 轮数上限）；null = 全量工具 +
     * 契约随设置 + 缺省轮数（IM/飞书等非 chat 调用方）。
     */
    internal suspend fun processChatReAct(
        input: String,
        sessionId: String,
        timeoutMs: Long = 120_000L,
        traceId: String? = null,
        persona: AssistantPersona = AssistantPersona.DEFAULT,
        replyLanguage: ReplyLanguage = ReplyLanguage.SIMPLIFIED_CHINESE,
        onEvent: ((ChatStreamEvent) -> Unit)? = null,
        turn: ChatRoutingPolicy.RouteDecision.FullAgentLoop? = null,
        maxLlmRoundsOverride: Int? = null,
        onToolResult: ((toolName: String, resultText: String) -> Unit)? = null,
        systemPromptSuffix: String? = null,
        hybridHandoff: Boolean = false,
    ): Result<Pair<String, AgentExecutionMetrics?>> = withContext(configurator.dispatcherProvider.orchestratorDispatcher) {
        val toolNames = turn?.toolNames
        Logger.d(
            tag,
            "processChatReAct: input='$input', sessionId='$sessionId', timeout=${timeoutMs}ms, " +
                "openUiContract=${turn?.openUiContract ?: true}, maxRounds=${turn?.maxLlmRounds ?: ChatIntentContract.DEFAULT_MAX_LLM_ROUNDS}",
        )

        // 本轮开关单点采样——getChatAgent 与终结兜底用同一值，
        // 兜底口径与 agent 实际跑的契约段/守卫配置同源（跑轮中途翻转不分裂）。
        val openUiTurnNative = currentOpenUiTurnNative()
        // 逐回合契约开关 = 设置 ∧ 路由决策（按意图）：契约段、终结程序守卫、终结兜底三者同源。
        val openUiContract = effectiveOpenUiContract(openUiTurnNative, turn)
        val agent = getChatAgent(persona, replyLanguage, openUiTurnNative) ?: return@withContext Result.failure(
            IllegalStateException("Chat ReAct Agent 初始化失败")
        )

        if (agent.isRunning()) {
            return@withContext Result.failure(IllegalStateException("Agent 正在执行其他任务"))
        }

        agent.setSessionId(sessionId)
        // recall_chat_history 的检索范围与 agent 记忆会话同源同步（单点，防两处 session 漂移）
        ChatToolService.getInstance().chatSessionId = sessionId
        // skill 资产同步：TTL 到期才打网，短超时包裹——慢网放弃本次同步、
        // 下轮再试，stale 缓存照常服务；同步完成后技能清单段经 AIAgent 重建键生效。
        skillRepository?.let { repo ->
            runCatching {
                withTimeoutOrNull(SKILL_SYNC_TIMEOUT_MS) { repo.syncIfStale() }
            }.onFailure { Logger.d(tag, "skill sync skipped: ${it.message}") }
        }
        // M3 意图级工具裁剪：路由契约子集 → 覆写 registry + prompt 清单段（同源过滤，零漂移）；
        // 未注入 chatTools（裁剪不可用的平台）或判定不可靠（null）时恒为全量默认。
        val toolSetOverride = resolveToolSetOverride(toolNames, persona, replyLanguage)

        return@withContext try {
            val (summary, metrics) = withTimeout(timeoutMs) {
                agent.runChat(
                    input = input,
                    traceId = traceId,
                    onPartialText = { snapshot ->
                        // 本轮累计全文快照 → UI 直接替换气泡内容
                        onEvent?.invoke(ChatStreamEvent.TextSnapshot(snapshot))
                    },
                    onToolCall = { toolName, args ->
                        Logger.d(tag, "Chat ReAct toolCall: $toolName(${args.take(100)})")
                        onEvent?.invoke(ChatStreamEvent.ToolCallStarted(toolName = toolName, args = args))
                    },
                    onRoundStarted = {
                        // 显式轮边界，turn 装配器替代快照差分猜测
                        onEvent?.invoke(ChatStreamEvent.RoundStarted)
                    },
                    // 值域终态 §6.1：思考链累计快照 → turn 装配器差分为 Reasoning 三段式
                    //（生产开关默认关：thinking=disabled，模型不产出 reasoning 帧）
                    onReasoning = { snapshot ->
                        onEvent?.invoke(ChatStreamEvent.ReasoningSnapshot(snapshot))
                    },
                    onToolResult = { toolName, resultText ->
                        onEvent?.invoke(ChatStreamEvent.ToolCallFinished(toolName, resultText))
                        onToolResult?.invoke(toolName, resultText)
                    },
                    toolSetOverride = toolSetOverride,
                    openUiContract = openUiContract,
                    maxLlmRounds = maxLlmRoundsOverride ?: turn?.maxLlmRounds ?: ChatIntentContract.DEFAULT_MAX_LLM_ROUNDS,
                    systemPromptSuffix = systemPromptSuffix,
                    hybridHandoff = hybridHandoff,
                )
            }
            // 契约 effective 时终结 summary 经契约兜底（非程序文本包成 Markdown 程序，
            // IM/飞书等无 onEvent 消费方同拿到兜底文本，云端口径）；off 时纯文本原样，
            // 程序形态文本仍归一（无契约回合没有纠正器，不能把未校验程序当文本落库）。
            Result.success(wrapFinalOutput(summary, openUiContract, replyLanguage) to metrics)
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            Logger.e(tag, "processChatReAct timeout after ${timeoutMs}ms")
            Result.failure(RuntimeException("处理超时（${timeoutMs / 1000}秒），请稍后重试"))
        } catch (e: CancellationException) {
            // 用户主动停止（外层协程取消）：取消必须穿透（Koog/Ktor 级联断流），不得折叠成错误结果
            throw e
        } catch (e: Exception) {
            Logger.e(tag, "processChatReAct error", e)
            Result.failure(e)
        }
    }

    /**
     * 路由契约工具子集 → 本轮覆写。
     *
     * 同源不变式：子集 registry 与 prompt 清单段都自同一份
     * [chatTools] 过滤派生，禁手写漂移；子集判定（交集 / 空交集与过半缺失回退）收口在纯函数
     * [resolveToolSubset]（commonTest 直接覆盖）。
     *
     * 返回 null 的场景（一律落全量默认）：未请求裁剪（[toolNames] = null）/ 平台未注入
     * [chatTools] / [resolveToolSubset] 判定保守全量（空交集或缺失过半，如 iOS 窄工具面）。
     *
     * 新鲜度语义：子集 prompt 的动态尾段冻结在「该 toolSetKey 对应 AIAgent 上次构建时」
     *（全量路径冻结在 KoogChatAgent 构建时）——同 key 内逐字节稳定（前缀缓存目标），
     * 跨午夜/语言旋转后不同 key 的日期行可不同，属可接受微差。
     */
    private suspend fun resolveToolSetOverride(
        toolNames: Set<String>?,
        persona: AssistantPersona,
        replyLanguage: ReplyLanguage,
    ): KoogChatAgent.ChatToolSetOverride? {
        if (toolNames == null) return null
        val all = (chatTools ?: emptyList()) + externalToolSnapshot().second
        if (all.isEmpty()) return null
        val available = all.mapTo(mutableSetOf()) { it.descriptor.name }
        val resolution = resolveToolSubset(available, toolNames)
        if (resolution == null) {
            Logger.w(
                tag,
                "tool subset fallback to full registry (requested=$toolNames, unavailable=${toolNames - available})",
            )
            return null
        }
        if (resolution.missing.isNotEmpty()) {
            // 契约漂移信号（Android 有编译期守卫，正常为空；iOS 窄工具面由过半阈值拦截，
            // 走到这的零星缺失按 key 低频出现，debug 级即可）
            Logger.d(tag, "tool subset dropped unavailable tools: ${resolution.missing}")
        }
        val filtered = all.filter { it.descriptor.name in resolution.names }
        val basePrompt = toolSetPromptCacheLock.withLock {
            toolSetPromptCache.getOrPut(resolution.key) {
                chatPromptBuilder(filtered.map { it.descriptor }) + SUBSET_TOOL_RANGE_NOTE
            }
        }
        return KoogChatAgent.ChatToolSetOverride(
            key = resolution.key,
            registry = ToolRegistry { tools(filtered) },
            systemPrompt = basePrompt + buildPromptSuffix(
                persona,
                replyLanguage,
                today(),
                renderEnvironment = configurator.getRenderEnvironmentProvider()?.invoke(),
            ),
        )
    }

    /**
     * 获取或创建 chat Koog Agent（ChatToolService，chat 场域能力工具，不含 UI/相机）。
     * 配置、persona/回复语言或 OpenUI 回合原生开关变更时自动重建。共享配置经
     * [configurator] 只读访问。
     *
     * KoogChatAgent 无 langchain4j 期的 initialize/shutdown 生命周期（AIAgent 在 [KoogChatAgent.agent]
     * 内按记忆快照新鲜度懒建/重建），故重建仅替换缓存条目；executor/memoryStore/historyProvider 复用，
     * 历史经 DataStore（chat_memory）跨重建留存。
     *
     * [openUiTurnNative]：本回合采样的开关现值，入缓存重建键并透传 config
     *（契约段/流式策略/终结守卫由 KoogChatAgent 按 config 自选，T5）。显式传参供
     * [processChatReAct] 单点采样（一轮一个开关值：兜底与 agent 实际跑的配置同源）；
     * 其余调用点用缺省现值。
     */
    private fun externalToolSnapshot(): Pair<Int, List<ToolBase<*, *>>> =
        externalChatToolSnapshotProvider?.invoke()
            ?: externalToolSetVersionProvider() to externalChatToolsProvider()

    internal fun getChatAgent(
        persona: AssistantPersona,
        replyLanguage: ReplyLanguage,
        openUiTurnNative: Boolean = currentOpenUiTurnNative(),
    ): KoogChatAgent? {
        val cache = cachedChatAgent
        val currentConfig = configurator.getUserRemoteConfig() ?: RemoteModelConfig.PICME_SERVER_DEFAULT
        val (externalVersion, externalTools) = externalToolSnapshot()
        if (cache != null) {
            val configChanged = cache.config.modelId != currentConfig.modelId
                || cache.config.baseUrl != currentConfig.baseUrl
                || cache.config.apiKey != currentConfig.apiKey
                || cache.config.gatewayToken != currentConfig.gatewayToken
                || cache.config.protocol != currentConfig.protocol
                || cache.config.providerId != currentConfig.providerId
                || cache.persona != persona
                || cache.replyLanguage != replyLanguage
                || cache.openUiTurnNative != openUiTurnNative
                || cache.externalToolSetVersion != externalVersion
            if (configChanged) {
                Logger.i(tag, "Remote config or persona/language/openUiTurnNative changed (model=${currentConfig.modelId}, persona=$persona, language=$replyLanguage, openUiTurnNative=$openUiTurnNative), rebuilding Chat Agent")
            } else {
                return cache.agent
            }
        }
        val effectiveToolRegistry = if (externalTools.isEmpty()) {
            chatToolRegistry
        } else if (chatTools != null) {
            ToolRegistry { tools(chatTools + externalTools) }
        } else {
            chatToolRegistry + ToolRegistry { tools(externalTools) }
        }
        val effectiveSystemPrompt = if (externalTools.isEmpty()) {
            chatSystemPrompt
        } else {
            chatPromptBuilder(chatToolDescriptors + externalTools.map { it.descriptor })
        }
        val memProvider = configurator.getMemoryContextProvider()
        val cfg = try {
            RemoteReActAgentConfig.Builder()
                .apiKey(currentConfig.apiKey)
                .baseUrl(currentConfig.baseUrl)
                .modelName(currentConfig.modelId)
                .gatewayToken(currentConfig.gatewayToken)
                .deviceId(configurator.getDeviceId())
                .protocol(currentConfig.protocol)
                .providerId(currentConfig.providerId)
                .systemPrompt(
                    effectiveSystemPrompt + buildPromptSuffix(
                        persona,
                        replyLanguage,
                        today(),
                        // render_html 排版上下文；未注入（iOS 跟随期）时无该段。
                        // 环境变化（如旋转）不触发重建——agent 缓存键不含此项，下次重建自然刷新。
                        renderEnvironment = configurator.getRenderEnvironmentProvider()?.invoke()
                    )
                )
                .apply { if (memProvider != null) memoryContextProvider(memProvider) }
                .apply {
                    // 技能清单段注入（非挂起读内存缓存；同步在 processChatReAct 跑轮前完成）
                    skillRepository?.let { repo -> skillPromptProvider { repo.cachedPromptSection() } }
                }
                // OpenUI 回合原生：开关现值 + 回复语言透传——契约段/流式策略/
                // 终结守卫由 KoogChatAgent 按 config 自选。streaming 不在此设：
                // chat 链路流式由策略配置决定（RPA 路径字段）。
                .openUiTurnNative(openUiTurnNative)
                .replyLanguage(replyLanguage)
                .build()
        } catch (e: Exception) {
            Logger.w(tag, "Failed to build ChatAgent config", e)
            return null
        }
        val chatToolService = ChatToolService.getInstance()
        val agent = KoogChatAgent(
            config = cfg,
            // reflect.ToolSet / asToolsByClass 是 Koog 1.1.1 JVM-only API；工具集→registry 的
            // 反射展开在组合根（Android）完成，与 prompt 清单段同源注入（逐字节等价）。
            toolRegistry = effectiveToolRegistry,
            memoryStore = configurator.chatMemoryStore,
        )
        // traceId 注入（原 KoogChatAgent init 内类型判断随迁出）：tool 执行带当轮 traceId。
        chatToolService.traceIdHolder = agent.traceIdHolder
        cachedChatAgent = ChatAgentCache(
            agent = agent,
            config = currentConfig,
            persona = persona,
            replyLanguage = replyLanguage,
            openUiTurnNative = openUiTurnNative,
            externalToolSetVersion = externalVersion,
        )
        Logger.i(tag, "Chat Koog Agent created: model=${cfg.modelName}, baseUrl=${currentConfig.baseUrl.take(40)}")
        return agent
    }
}

/** 当前日期（ISO yyyy-MM-dd，与旧 `java.time.LocalDate.now()` 输出格式一致）。 */
private fun today(): String =
    Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date.toString()
