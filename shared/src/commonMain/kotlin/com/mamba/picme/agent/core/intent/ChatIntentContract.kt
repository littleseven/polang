package com.mamba.picme.agent.core.intent

/**
 * chat 意图契约表（Intent Contract，路由 SSOT）。
 *
 * 核心决策（D2）：**LLM 管语义理解（输出意图），代码管路由策略（查表执行）**。
 * 本表是「意图 → 工具白名单/黑名单/规则文案/UI 契约」的声明式纯数据，与
 * `CAPABILITY_REGISTRY.md`（命令路由 SSOT）同构，形成代码+文档双层 SSOT。
 *
 * 不变式由 commonTest `ChatIntentContractTest` 机器校验：
 * - allowedTools ∩ forbiddenTools = ∅（互斥在设计上不可能，L41/L62 类矛盾无法再发生）；
 * - 意图 id 与 UiArtifact 闭集完备；
 * - 组合型意图（compositional=true）的 allowedTools 必须覆盖其原料工具集。
 *
 * 混合意图原则：按「最终产出物（deliverable）」分类，不按动作清单分类；
 * 产出物 >2 或置信度不足 → OPEN_QA 走完整 agent（路由器永不拦截能力）。
 */

/** 意图闭集（路由器输出的 deliverable 只能取这些值）。 */
enum class IntentId {
    /** 看/找照片、图片（交付物 = 原生 PhotoGrid Artifact）。 */
    VIEW_PHOTOS,

    /** 在整个相册地图上按区域浏览照片。 */
    PHOTO_MAP,

    /** 在上一轮搜索结果上加条件窄化（"只要4月的""换成夜景"）。 */
    REFINE_RESULTS,

    /** 统计/盘点/数量类问题（交付物 = 文字结论）。 */
    ANALYZE_STATS,

    /** 明确要求画图/图表。 */
    DRAW_CHART,

    /** 修图/美颜/调色/优化图片。 */
    EDIT_IMAGE,

    /** 明确要求 HTML 卡片/可交互组件/报告页（组合型：执行器组装多原料）。 */
    RENDER_RICH_HTML,

    /** 记住/忘掉/回忆事实或人物关系。 */
    MEMORY,

    /** 打开/跳转页面（相机/相册/设置等）。 */
    NAVIGATE,

    /** 用浏览器打开/浏览网页或网站（交付物 = 浏览器直播卡 + 文字总结）。 */
    BROWSE_WEB,

    /** 改设置（主题/语言/开关/模型）。 */
    SETTINGS,

    /** 清理 / 整理相册、腾空间（交付物 = 端侧方案卡 + 文字引导；批准与执行在方案页）。 */
    CLEANUP_PHOTOS,

    /** 其它一切（闲聊/知识问答/不确定）——兜底，走完整 agent loop。 */
    OPEN_QA,
}

/** 意图的 UI 产出物契约（回合终态护栏据此校验「应产而未产」）。 */
enum class UiArtifact {
    CHART,
    EDITED_IMAGE,
    RICH_HTML_CARD,
    PHOTO_GRID,
    NAV_EFFECT,
    TEXT_ONLY,
}

/**
 * 单条意图契约。
 *
 * @property compositional 组合型意图（执行器职责即组装多原料，allowedTools 相应更宽）。
 * @property allowedTools 该意图分支的工具白名单（M3 分支化时裁剪工具面的依据）。
 * @property forbiddenTools 显式黑名单（如 VIEW_PHOTOS 禁 run_gallery_script——脚本路径
 *   历史上诱导「拿到 ids 谎称已展示」的事故链）。
 * @property ruleText 该意图的 prompt 规则文案要点（规则段的语义锚点，供审查/派生）。
 * @property turnNativeProgram turn-native 下本意图的终结回复是否为 OpenUI 程序：true =
 *   system prompt 注入 DSL 契约段 + 终结程序守卫纠正；false = 流式保留、契约与纠正器
 *   都不带、终稿按纯文本落库。不可从 [uiContract] 派生——ANALYZE_STATS 是 TEXT_ONLY
 *   但 turn-native 下产品要它出统计卡。契约段 ≈12~14k token/次调用，是单次请求最大的
 *   固定开销，按意图注入即按需付费。
 * @property maxLlmRounds 本意图 ReAct 的 LLM 轮数上限（Koog maxIterations 语义）。
 *   取值 = ruleText 描述的最短调用序列 + 1~2 轮余量；每次 LLM 轮全额重发固定开销，
 *   上限直接决定最坏回合成本。兜底 [IntentId.OPEN_QA] 与非 LLM 判定路径保持缺省。
 */
data class IntentDef(
    val id: IntentId,
    val uiContract: UiArtifact,
    val compositional: Boolean = false,
    val allowedTools: List<String>,
    val forbiddenTools: List<String> = emptyList(),
    val ruleText: String,
    val turnNativeProgram: Boolean,
    val maxLlmRounds: Int = ChatIntentContract.DEFAULT_MAX_LLM_ROUNDS,
)

/** 意图契约表：路由策略层（ChatRoutingPolicy）与 CI 一致性测试的唯一事实源。 */
object ChatIntentContract {

    const val PHOTO_MAP_TOOL = "mcp_polang__show_photo_map"
    val DYNAMIC_LOCAL_TOOLS = setOf(PHOTO_MAP_TOOL)

    val intents: List<IntentDef> = listOf(
        IntentDef(
            id = IntentId.VIEW_PHOTOS,
            uiContract = UiArtifact.PHOTO_GRID,
            allowedTools = listOf("search_media", "refine_media_search", "list_person_relations"),
            forbiddenTools = listOf("run_gallery_script", "render_html"),
            ruleText = "看/找照片：search_media 取数（人物/时间/人脸走 person/fromMs/toMs/hasFace 结构化参数；画面人数限定如「双人合照」走 faceCount='2'）" +
                "→ 端侧由有效结果句柄交付单个原生 PhotoGrid Artifact；禁止调用 render_html，禁止绕脚本路径拿 ids 假装已展示",
            // search(1) → [load_skill(2)] → [refine(3)] → 终稿(4)，+2 轮余量
            turnNativeProgram = true,
            maxLlmRounds = 6,
        ),
        IntentDef(
            id = IntentId.PHOTO_MAP,
            uiContract = UiArtifact.RICH_HTML_CARD,
            allowedTools = listOf(PHOTO_MAP_TOOL),
            ruleText = "在整个相册地图上浏览：只调用 mcp_polang__show_photo_map 出本地 MCP App，不走 search_media/render_html",
            turnNativeProgram = false,
            maxLlmRounds = 3,
        ),
        IntentDef(
            id = IntentId.REFINE_RESULTS,
            uiContract = UiArtifact.PHOTO_GRID,
            allowedTools = listOf("refine_media_search", "search_media"),
            forbiddenTools = listOf("render_html"),
            ruleText = "在上一轮结果内窄化用 refine_media_search 取交集（无基数改 search_media 重搜）" +
                "→ 端侧用最新有效句柄原位更新单个原生 PhotoGrid Artifact，禁止 render_html",
            // refine(1) → [search(2)] → 终稿(3)，+2 轮余量
            turnNativeProgram = true,
            maxLlmRounds = 5,
        ),
        IntentDef(
            id = IntentId.ANALYZE_STATS,
            uiContract = UiArtifact.TEXT_ONLY,
            allowedTools = listOf("run_gallery_script", "get_gallery_summary"),
            ruleText = "盘点/统计默认纯文字总结，不主动画图；脚本纯统计不要 return ids",
            // turn-native 下统计类出数据卡（v14 GOLDEN_ALBUM_STATS）——uiContract 不可派生的反例
            turnNativeProgram = true,
            // summary(1) → [script(2)] → 终稿(3)，+2 轮余量
            maxLlmRounds = 5,
        ),
        IntentDef(
            id = IntentId.DRAW_CHART,
            uiContract = UiArtifact.CHART,
            allowedTools = listOf("run_gallery_script", "draw_chart", "get_gallery_summary"),
            ruleText = "明确要求画图时：run_gallery_script 取数 1 次 → draw_chart 1 次 → 一句话总结",
            // 终稿一句话总结仍是程序（Markdown 卡）；画图回合少，契约保留保守
            turnNativeProgram = true,
            // script(1) → draw_chart(2) → 终稿(3)，+2 轮余量
            maxLlmRounds = 5,
        ),
        IntentDef(
            id = IntentId.EDIT_IMAGE,
            uiContract = UiArtifact.EDITED_IMAGE,
            allowedTools = listOf("adjust_image", "edit_image", "ai_optimize"),
            forbiddenTools = listOf("navigate_to"),
            ruleText = "修图/美颜在 chat 内完成（结果图发到聊天中），严禁跳转编辑页",
            // 交付物是 EditResult part + 短文本
            turnNativeProgram = false,
            // edit(1) → 终稿(2)，多轮相对调整留余量
            maxLlmRounds = 5,
        ),
        IntentDef(
            id = IntentId.RENDER_RICH_HTML,
            uiContract = UiArtifact.RICH_HTML_CARD,
            compositional = true,
            allowedTools = listOf("run_gallery_script", "render_html", "draw_chart", "search_media"),
            ruleText = "明确要求 HTML 卡片/可交互组件时用 render_html；数据先经脚本取数内联",
            turnNativeProgram = true,
            // 组合型：search(1) → script(2) → render(3) → 终稿(4)，+2 轮余量
            maxLlmRounds = 6,
        ),
        IntentDef(
            id = IntentId.MEMORY,
            uiContract = UiArtifact.TEXT_ONLY,
            allowedTools = listOf(
                "remember_fact", "forget_fact", "recall_memory",
                "remember_person_relation", "forget_person_relation", "list_person_relations",
                "recall_chat_history",
            ),
            ruleText = "记忆类读写走记忆工具，人物关系查询必须 list_person_relations 不凭印象",
            turnNativeProgram = false,
            // recall(1) → [remember(2)] → 终稿(3)，+2 轮余量
            maxLlmRounds = 5,
        ),
        IntentDef(
            id = IntentId.NAVIGATE,
            uiContract = UiArtifact.NAV_EFFECT,
            allowedTools = listOf("navigate_to", "go_back", "launch_app", "open_system_settings"),
            ruleText = "仅明确口令（去/回/打开 + 页面名）才导航，模糊表述拦截为文本提示",
            turnNativeProgram = false,
            // navigate(1) → 终稿(2)，+2 轮余量
            maxLlmRounds = 4,
        ),
        IntentDef(
            id = IntentId.BROWSE_WEB,
            uiContract = UiArtifact.TEXT_ONLY,
            allowedTools = listOf(
                "browser_open", "browser_navigate", "browser_click", "browser_type",
                "browser_extract", "browser_screenshot", "browser_close",
            ),
            // 防相册误路由的契约锚点：浏览器请求严禁落到相册搜索/脚本取数
            forbiddenTools = listOf("search_media", "refine_media_search", "run_gallery_script"),
            ruleText = "浏览器/网页任务一律 browser_open 起会话，严禁当作相册搜索",
            // 浏览器回合是循环最长（open→navigate→extract→[click→extract]→close→终稿）的
            // 非出卡流程，去掉契约段省得最多
            turnNativeProgram = false,
            maxLlmRounds = 8,
        ),
        IntentDef(
            id = IntentId.SETTINGS,
            uiContract = UiArtifact.TEXT_ONLY,
            allowedTools = listOf(
                "change_theme", "change_language", "toggle_setting",
                "download_model", "switch_face_engine",
            ),
            ruleText = "设置变更直接调对应设置工具，结果如实告知",
            turnNativeProgram = false,
            // toggle(1) → 终稿(2)，+2 轮余量
            maxLlmRounds = 4,
        ),
        IntentDef(
            id = IntentId.CLEANUP_PHOTOS,
            uiContract = UiArtifact.TEXT_ONLY,
            allowedTools = listOf("prepare_cleanup_plan", "execute_cleanup_plan", "get_storage_story"),
            ruleText = "清理相册 = prepare_cleanup_plan 出方案卡（端侧插卡，数字引擎算）→ 引导用户进方案页批准；" +
                "execute_cleanup_plan 只续跑已批准 / 被中断的方案，绝不代替用户批准",
            // 交付物是端侧方案卡（data_cleanup_plan part）+ 文字引导，不是 OpenUI 程序
            turnNativeProgram = false,
            // prepare(1) → 终稿(2)；续跑 execute(1) → 终稿(2)
            maxLlmRounds = 5,
        ),
        IntentDef(
            id = IntentId.OPEN_QA,
            uiContract = UiArtifact.TEXT_ONLY,
            allowedTools = emptyList(), // 兜底分支保留完整工具面（M3 再按使用率裁剪）
            ruleText = "开放语义走完整 agent loop 自由路由；路由器永不拦截能力",
            // LLM 判定为"其它"= 文字问答；门控直通/降级的契约开关由 ChatRoutingPolicy 按 path 定
            turnNativeProgram = false,
            // maxLlmRounds 走缺省：兜底范围未知不收紧
        ),
    )

    /**
     * ReAct 轮数缺省上限（镜像 `RemoteReActAgentConfig.maxIterations` 缺省，两处必须同值）。
     * Koog `maxIterations` 数的是 plan step，引擎按 ×3 换算；兜底意图与非 LLM 判定路径不收紧。
     */
    const val DEFAULT_MAX_LLM_ROUNDS: Int = 10

    /**
     * HYBRID 端侧段的工具面（spec《2026-12-03-hybrid-turn-control-plane-design》§11.7）：只读检索四件套，
     * 覆盖意图路由给出的子集——本地段只负责「检索」，写操作与 load_skill 不进（技能正文含 local:// 进不了
     * 检查点，云端有自己的 skill；2026-12-04 真机 load_skill 在本地段挂起过，工具面收窄同时规避）。
     * 名字与各 IntentDef.allowedTools 字面量同源。
     */
    val HYBRID_LOCAL_SEGMENT_TOOLS: Set<String> =
        setOf("search_media", "refine_media_search", "get_gallery_summary", "run_gallery_script")

    /**
     * HYBRID 预判（H4 第一刀，spec §11.8）：只有云端擅长的产出物才进入协同路径——富卡片/图表需要云端 skill 与
     * 规划；简单浏览（VIEW_PHOTOS/REFINE）本地 OpenUI 直接出 PhotoGrid，走纯本地零租约开销（代码管策略，ADR-015）。
     * `!hybrid ` 前缀可强制绕过预判。
     */
    val CLOUD_FAVORED_DELIVERABLES: Set<IntentId> = setOf(IntentId.RENDER_RICH_HTML, IntentId.DRAW_CHART)

    fun isCloudFavoredDeliverable(deliverables: Set<IntentId>): Boolean = deliverables.any { it in CLOUD_FAVORED_DELIVERABLES }

    /** 协同本地段硬超时（引擎 processChatReAct 的 timeoutMs）：正常一轮 LLM + 检索 ≤ 15s；超时由协调器按移交处理。 */
    const val HYBRID_LOCAL_SEGMENT_TIMEOUT_MS: Long = 25_000L

    private val byId: Map<IntentId, IntentDef> = intents.associateBy { it.id }

    fun of(id: IntentId): IntentDef = requireNotNull(byId[id]) { "契约表缺意图 $id" }

    /** 结构化校验（CI 测试调用）：返回违例描述列表，空表 = 契约自洽。[defs] 缺省为本表，测试可注入违例。 */
    fun validate(defs: List<IntentDef> = intents): List<String> {
        val violations = mutableListOf<String>()
        defs.forEach { def ->
            val overlap = def.allowedTools intersect def.forbiddenTools.toSet()
            if (overlap.isNotEmpty()) {
                violations += "${def.id}: allowedTools 与 forbiddenTools 互斥失败：$overlap"
            }
            if (def.compositional && def.allowedTools.size < 2) {
                violations += "${def.id}: 组合型意图的原料工具集过窄（${def.allowedTools}）"
            }
            if (def.maxLlmRounds !in 1..DEFAULT_MAX_LLM_ROUNDS) {
                violations += "${def.id}: maxLlmRounds=${def.maxLlmRounds} 越界（1..$DEFAULT_MAX_LLM_ROUNDS）"
            }
        }
        if (defs.map { it.id }.toSet().size != defs.size) {
            violations += "意图 id 重复"
        }
        return violations
    }
}
