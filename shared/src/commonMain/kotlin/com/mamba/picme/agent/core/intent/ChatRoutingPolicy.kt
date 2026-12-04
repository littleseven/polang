package com.mamba.picme.agent.core.intent

/**
 * 确定性路由策略层：意图 → 路由决策的**查表执行**，纯函数、可单测。
 *
 * 与 LLM 的分工（决策 D2）：[IntentRouter] 输出意图与槽位（语义理解），本层把意图
 * 映射为确定性决策（策略执行）——模型不在互斥规则里自由选工具。
 *
 * 无直执路径：看照片交付物由 LLM 回合内 search_media 取数 + render_html 出图集卡，
 * 全意图一律回落 [RouteDecision.FullAgentLoop] 携带契约工具子集（引擎层裁剪）。
 * 路由器永不拦截能力，混合长尾天然落回兜底。
 */
object ChatRoutingPolicy {

    /** 路由决策（策略层输出）。 */
    sealed interface RouteDecision {
        /**
         * 回落完整 agent loop（[reason] 进路由审计，供降级率/放行率统计）。
         *
         * [toolNames] = 意图级工具子集：契约表 allowedTools +
         * 通用工具（finish/delay），引擎层据此裁剪 tool schema 与 prompt 清单段（避免
         * 每轮全量携带 43 个 schema，成本治理）；null = 完整工具面（OPEN_QA / 降级路径 /
         * secondary 双产出物等判定不可靠场景一律保守全量，路由器永不拦截能力）。
         *
         * [openUiContract] = 本回合是否注入 OpenUI turn-native 契约段（≈12~14k token/次调用，
         * 单次请求最大的固定开销）：按意图 `turnNativeProgram` 下发；门控直通（无相册信号的
         * 闲聊）关、降级路径（判定不可靠，可能其实是看照片）保守开。引擎层 effective =
         * 设置开关 ∧ 本值；契约与终结程序守卫同开同关（守卫对非程序文本会白烧一次纠正轮）。
         * [maxLlmRounds] = 本回合 ReAct 的 LLM 轮数上限（缺省 = 兜底不收紧）。
         */
        data class FullAgentLoop(
            val reason: String,
            val toolNames: Set<String>? = null,
            val openUiContract: Boolean = true,
            val maxLlmRounds: Int = ChatIntentContract.DEFAULT_MAX_LLM_ROUNDS,
            /** 本回合产出物（主 + 次要）；非 LLM 判定路径为空。HYBRID 预判据决定是否走协同（[ChatIntentContract.isCloudFavoredDeliverable]）。 */
            val deliverables: Set<IntentId> = emptySet(),
        ) : RouteDecision
    }

    /**
     * 任何子集都保留的通用工具：finish（终止语义兜底——规则虽要求「不要调用 finish」，
     * 但裁掉 schema 后模型一旦旧习复发直接报未知工具错误，留它成本仅一条 schema）与 delay。
     */
    private val UNIVERSAL_TOOLS = setOf("finish", "delay")

    /**
     * 意图 → 工具子集（契约表 allowedTools 的消费点，原「M3 分支化时裁剪工具面的依据」落地）。
     * allowedTools 为空（OPEN_QA）→ null 保留完整工具面；forbiddenTools 由契约校验
     * （allowed∩forbidden=∅，ChatIntentContractTest）保证不会混入白名单。
     */
    internal fun toolSubsetFor(intent: IntentId): Set<String>? {
        val allowed = ChatIntentContract.of(intent).allowedTools
        if (allowed.isEmpty()) return null
        return allowed.toSet() + UNIVERSAL_TOOLS
    }

    /**
     * 查表分发：[RoutingResult] → [RouteDecision.FullAgentLoop]（唯一决策形态，
     * 直执路径已随横滑卡退役；返回具体类型免调用方 when 分派）。
     *
     * 非 LLM 判定路径（门控直通/降级）与 secondary 双产出物一律保守全量（toolNames=null）；
     * 单意图判定可靠时才携带契约工具子集（引擎层裁剪 schema）。逐回合 prompt 预算
     * （[RouteDecision.FullAgentLoop.openUiContract] / [RouteDecision.FullAgentLoop.maxLlmRounds]）
     * 与工具子集同源下发：契约按意图，门控直通关、降级开；轮数上限按意图，兜底缺省。
     */
    fun decide(result: RoutingResult): RouteDecision.FullAgentLoop {
        val output = result.output
        // 非 LLM 判定路径（门控直通/降级）一律回落完整 agent：全量工具 + 缺省轮数；
        // 契约只在门控直通时关（无相册信号 = 闲聊），超时/低置信等降级可能其实是看照片，保守开
        if (result.path != RoutePath.LLM_ROUTER &&
            result.path != RoutePath.PATTERN_SHORTCUT &&
            result.path != RoutePath.BROWSER_SHORTCUT
        ) {
            return RouteDecision.FullAgentLoop(
                reason = "path:${result.path}",
                openUiContract = result.path != RoutePath.GATED_PASSTHROUGH,
            )
        }
        // 双产出物（secondary 非空）回落全量 agent 顺序处理（判定不可靠场景保守全量 + 开契约）
        if (output.secondary != null) {
            return RouteDecision.FullAgentLoop("secondary:${output.secondary}", deliverables = setOfNotNull(output.deliverable, output.secondary))
        }
        // 全意图（含 VIEW_PHOTOS/REFINE_RESULTS）回落 agent loop，携带契约工具子集 +
        // 逐回合 prompt 预算；浏览器任务的 forbiddenTools 契约锚点见 ChatIntentContract.BROWSE_WEB。
        val def = ChatIntentContract.of(output.deliverable)
        return RouteDecision.FullAgentLoop(
            reason = "intent:${output.deliverable}",
            deliverables = setOf(output.deliverable),
            toolNames = toolSubsetFor(output.deliverable),
            openUiContract = def.turnNativeProgram,
            maxLlmRounds = def.maxLlmRounds,
        )
    }
}
