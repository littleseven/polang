package com.mamba.picme.agent.core.inference.remote.tool

import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.agents.core.tools.annotations.Tool
import com.mamba.picme.agent.core.model.command.AgentCommand
import com.mamba.picme.agent.core.model.command.EditParams
import com.mamba.picme.agent.core.model.context.AgentAction
import com.mamba.picme.agent.core.model.context.AgentContext
import com.mamba.picme.agent.core.model.context.AgentScene
import com.mamba.picme.agent.core.model.context.SearchIntent
import com.mamba.picme.agent.core.inference.remote.log.TraceIdAware
import com.mamba.picme.agent.core.inference.remote.log.TraceIdHolder
import com.mamba.picme.agent.core.platform.logging.Logger
import com.mamba.picme.agent.core.capability.extractWebSearchSources
import com.mamba.picme.agent.core.runtime.capability.CapabilityRegistry
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.agent.core.skill.AgentSkillContract
import com.mamba.picme.agent.core.runtime.capability.CommandExecutor
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.withTimeout

/**
 * chat 场景专用 ToolService（远程 ReAct，Koog 驱动）。
 *
 * 与 [RemoteControlToolService]（飞书远程控制 RPA：UI 操作 + 相机）区分：本类只暴露 **chat 场景可用**
 * 的能力命令（相册搜索/摘要、打标、AI 修图、设置、导航、JS 脚本），不含 UI 自动化与
 * 相机控制（相机 Capability 属 CAMERA 场景，chat 场景下 dispatch 不可用）。
 *
 * 每个 @Tool 是 [dispatchCommand] 的薄封装：命令统一进 [CapabilityRegistry]（scene=CHAT），
 * 复用既有 chat Capability（ChatSearchCapability/ChatGallerySummaryCapability/ChatRunScriptCapability 等）。
 *
 * 路由定位见 `docs/02-ARCHITECTURE/AGENT_ARCHITECTURE.md` §2.4（chat ReAct 入口）。与
 * [RemoteControlToolService] 同名但描述不同的工具（如 `run_gallery_script`）是按 agent 故意差异化，
 * 非漂移；逐字节相同的描述（如 `draw_chart`）抽到 [GalleryToolDocs] 共享。
 *
 * **Koog 工具表面**：用 Koog `@Tool(customName=...)`（保 LLM-facing 工具名，确定性）
 * + 方法级 `@LLMDescription`（工具描述）+ 每参数 `@LLMDescription`（参数描述）。组合根
 *（Android/JVM 侧）经 Koog 反射（`asToolsByClass()`，与 `reflect.ToolSet.asTools()` 同一
 * 扫描函数）直接派发 @Tool 方法——`reflect.ToolSet` 标记接口是 Koog 1.1.1 jvmCommonMain API，
 * commonMain 不可引用，故本类不实现它。**无需** langchain4j 期的
 * `callTool(toolName, argsJson)` 手写 when 分发。
 *
 * **并发模型（suspend 化）**：@Tool 方法为 suspend（Koog 1.1.1 支持 suspend
 * 工具函数），dispatch 从 `future{}.get(5s)` 阻塞桥改写为 `withTimeout` 结构化等待
 *（默认 20s（[DISPATCH_TIMEOUT_MS]，冷搜索预算）；browser_* 慢
 * 工具族（页面加载上限 15s）分级为 25s，与 registry 内层 CommandExecutor 25s 同源，见 [BROWSER_DISPATCH_TIMEOUT_MS]），
 * 超时抛 `TimeoutCancellationException`（语义对齐旧 `java.util.concurrent.TimeoutException` 分支）；
 * `adjust_image` 的 `runBlocking` 桥同步删除（handler 本就 suspend）。
 *
 * **隐私不变式（决策1 / ADR-008）**：本 ToolService 运行在远程 ReAct 链路上，但其 @Tool 执行的
 * 媒体处理（`ai_optimize`/`edit_image`/`adjust_image`/打标/人脸）均在**端侧** renderer/本地模型完成，
 * **图片/视频字节绝不作为多模态输入上传给远程 LLM**；返回给模型的是纯文本 observation
 * （如「图片已优化，结果已展示在聊天中」）。受 `RemoteInferenceNoMediaUploadGuardTest` 守卫保护。
 *
 * **重要**：@Tool 参数**不用 Kotlin 默认值**——Koog 经 Kotlin 反射派发，默认值会生成 DefaultConstructorMarker
 * 合成方法；为保 R8/反射稳健（与 [RemoteControlToolService] 一致），所有参数必填，可选语义用空串由
 * 调用方传入（@LLMDescription 描述说明）。
 */
class ChatToolService private constructor() : TraceIdAware {

    companion object {
        /**
         * dispatch 等待超时（毫秒）。取 20s 的依据：冷搜索（MediaStore 首查 + 索引冷启动）
         * 需 ~8s；大库冷语义搜索首查可达 13~16s（TagTranslator MT 回退 + 全库内容过滤），
         * 预算不足会误报「0 张」诱发 LLM 重试。20s 仍 < registry 内层 25s
         * （层叠不变式不破），由 `CommandTimeoutLayeringTest` 钉住。
         */
        internal const val DISPATCH_TIMEOUT_MS = 20_000L

        /**
         * browser_* 工具族的外层 dispatch 等待超时（毫秒）：与 registry 内层命令执行超时同源
         *（[CommandExecutor.REGISTRY_COMMAND_TIMEOUT_MS]，两处不漂移）。两层语义——
         * 外层（本类，browser 工具 25s / 其余工具 20s）+ 内层（registry CommandExecutor 25s）；
         * 25s > 引擎页面加载上限 15s，慢页面（domcontentloaded 5~15s 常见）
         * 不被客户端 withTimeout 级联取消必杀（那会酿成「远端 open 成功但卡不出现 + 会话泄漏 +
         * LLM 重试开重复会话」）。层叠不变式（内层 ≥ 本值）由 `CommandTimeoutLayeringTest` 钉住。
         */
        internal const val BROWSER_DISPATCH_TIMEOUT_MS = CommandExecutor.REGISTRY_COMMAND_TIMEOUT_MS

        /**
         * web_search 的外层 dispatch 等待超时（毫秒）：单次 HTTP 搜索（端 → 网关 → DeepSeek
         * Search API），正常 1~5s，留足慢网余量取 15s（< registry 内层 25s，层叠不变式不破）。
         */
        internal const val WEB_SEARCH_DISPATCH_TIMEOUT_MS = 15_000L

        /**
         * load_skill 的外层 dispatch 等待超时（毫秒）：缓存命中为内存/磁盘读（毫秒级），
         * 缓存未命中单点穿透一次 HTTP 拉取（同 web_search 量級取 15s，< registry 内层 25s）。
         */
        internal const val SKILL_DISPATCH_TIMEOUT_MS = 15_000L

        /**
         * AI 清理三工具（prepare_cleanup_plan / execute_cleanup_plan / get_storage_story）的外层 dispatch
         * 等待超时（毫秒）。大库冷读全量媒体行可到十几秒：取 24s，仍 < registry 内层 25s（层叠不变式，
         * `CommandTimeoutLayeringTest` 钉住）。方案生成另有自己的快路径预算，见 `ChatCleanupTools`。
         */
        internal const val CLEANUP_DISPATCH_TIMEOUT_MS = 24_000L

        // KMP commonMain 无 synchronized，lazy 默认 SYNCHRONIZED 模式保证同款线程安全单例语义
        private val singleton: ChatToolService by lazy { ChatToolService() }
        fun getInstance(): ChatToolService = singleton
    }

    private val tag = "ChatToolService"

    /** UI 事件流：dispatchCommand 执行后的原始 AgentAction 发到此 flow，ChatViewModel collect 渲染卡片/跳转。 */
    val uiActions = MutableSharedFlow<AgentAction>(extraBufferCapacity = 16)

    /**
     * [uiActions] 的只读视图：SKIE 不转换 MutableSharedFlow 属性，
     * 只读 SharedFlow 才会生成 Swift `AsyncSequence` 包装（`for await` 直消费）。
     * Swift 侧订阅一律用此属性；`uiActions` 保留为 Kotlin 内部发射口。
     */
    val uiActionsReadOnly: SharedFlow<AgentAction> get() = uiActions

    /**
     * web_search 结构化引用流（值域终态 source_url）：
     * [webSearch] @Tool 成功路径自 observation（服务端紧凑 JSON）抽取 ≤5 条 (url/title)
     * `MessagePart.SourceUrl` 发射；Android ChatViewModel collect 后喂
     * `TurnStreamEvent.SourcesAvailable` 挂当轮 assistant 消息（正文下方 chips 行，
     * 参照 ToolOutputAvailable 的能力执行点直喂先例，不经引擎事件流）。LLM observation
     * 原文不变——正文 markdown 图链行为不变（图=配图，chip=来源列表）。iOS 未接
     * web_search 工具，通道天然无发射。
     */
    val webSearchSources = MutableSharedFlow<List<MessagePart.SourceUrl>>(extraBufferCapacity = 4)

    /**
     * 当轮 traceId 持有器：由组合根自 [com.mamba.picme.agent.core.inference.remote.koog.KoogChatAgent]
     * 的 traceIdHolder 接线写入，dispatchCommand 读取后注入 AgentContext，
     * 使 chat 远程 ReAct 路径下的 tool（含 JS 脚本）执行也带 traceId，与 LLM 调用关联。
     */
    @Volatile
    override var traceIdHolder: TraceIdHolder? = null

    /**
     * 当前 chat 会话 ID 持有器（recall_chat_history 的检索范围）：由
     * [com.mamba.picme.agent.core.inference.remote.RemoteChatEngine.processChatReAct]
     * 与 `agent.setSessionId` 同步点写入（每轮），dispatchCommand 读取后注入
     * AgentContext.memorySessionId 下传 Capability 层。默认 "default" 对齐 Room
     * chat_messages 的 sessionId 缺省值；iOS 工具桥不接 recall_chat_history，不受影响。
     */
    @Volatile
    var chatSessionId: String = "default"

    /**
     * 指令驱动图片调整 handler（由 ChatViewModel 注入）。
     *
     * 参数：imageUri, brightness(-100~100), contrast(0~200, 默认50), saturation(0~200, 默认100), temperature(2000~8000, 默认5000)
     * 返回：结果描述（成功时含 file:// URI；失败时含错误信息）
     */
    var adjustImageHandler: (suspend (String, Float?, Float?, Float?, Float?) -> String)? = null

    // ── 相册 ──────────────────────────────────────────────────────

    @Tool(customName = "get_gallery_summary")
    @LLMDescription("获取本地相册摘要：照片/视频/媒体总数、含人脸数、人物聚类数、已/未打标数、语义向量数、扫描建议。结果尾部附数据句柄 handle: scan/<id>，OpenUI 程序绑定照片/视频展示时使用（句柄为全库媒体集，月度分布/相册概况卡绑定它）。")
    suspend fun getGallerySummary(): String =
        dispatchCommand(AgentCommand.GetGallerySummary(includeDetails = false))

    @Tool(customName = "search_media")
    @LLMDescription("搜索本地相册，返回命中总数与前 24 个媒体 id（命中 ≤24 时全量返回；需要更多 id 用 run_gallery_script 的 gallery.query 获取）。结果不再自动出卡——展示方式遵循系统提示词的展示规则：OpenUI 契约段在场时，终结程序直接用尾部数据句柄出 PhotoGrid 照片墙，不再调任何渲染工具收尾。结果尾部附数据句柄 handle: scan/<id>，OpenUI 程序绑定照片/视频展示时使用；media id 保留供写工具（收藏/删除等）与 render_html 非常规自定义展示。query 为自然语言搜索词，如'去年夏天海边的小孩'。人物精确查询用 person 传人物分组名或称谓（如'大宝''儿子'），并可与 fromMs/toMs 组合做「人物 ∩ 时间」精确交集（fromMs/toMs 为毫秒时间戳，据当前日期换算，如 2025-01-01 → 1735660800000；按时间筛选务必传毫秒数，不要传日期字符串）——不要把人物名只拼进 query（会丢人物维度，误回他人照片）。只要含人脸/人像的照片（'有人脸''有人的''人像''自拍/合照'类诉求）必须传 hasFace='true'——只把'人脸'写进 query 会丢人脸维度。画面人数限定（'双人合照''三人合影''两个人的照片'类诉求）必须传 faceCount='2'/'3'（恰好 N 个人，含未聚类成功的脸；单人照传 '1'；'多人/大合照'无人数不传）——只写进 query 会退化成全部含人脸照片。找视频时 mediaType 传 'video'，照片+视频传 'all'。")
    suspend fun searchMedia(
        @LLMDescription("自然语言搜索词") query: String,
        @LLMDescription("人物分组名或称谓（如'大宝''儿子'），无则空串") person: String,
        @LLMDescription("时间起点（毫秒，据当前日期算）；query 含时间词（如'去年夏天''3月'）时**必须**换算填入；空串=不限") fromMs: String,
        @LLMDescription("时间终点（毫秒）；query 含时间词时**必须**换算填入；空串=不限") toMs: String,
        @LLMDescription("true=只要含人脸的照片；空串=不限") hasFace: String,
        @LLMDescription("画面人数：'双人合照'→'2'、'三人合影'→'3'、单人照→'1'（恰好 N 个人）；无人数限定传空串") faceCount: String,
        @LLMDescription("媒体类型：'photo'=只搜照片（默认）；'video'=只搜视频（用户提到视频/录像/vlog 时必传）；'all'=照片+视频；空串=photo") mediaType: String
    ): String {
        val intent = structuredSearchIntent(query, person, fromMs, toMs, hasFace, faceCount)
        return dispatchCommand(
            AgentCommand.SearchMedia(
                query = query,
                intent = intent,
                mediaType = mediaType.ifBlank { "photo" },
            )
        )
    }

    @Tool(customName = "refine_media_search")
    @LLMDescription("在上一轮搜索结果内细化过滤，返回命中总数与前 24 个媒体 id（并更新搜索基数与尾部数据句柄；出卡展示方式同 search_media 遵循系统提示词展示规则）。结果尾部附数据句柄 handle: scan/<id>，OpenUI 程序绑定照片/视频展示时使用；media id 保留供写工具（收藏/删除等）与 render_html 非常规自定义展示。如'只要夜景''找找4月的'。constraint 为细化条件；时间窄化务必传 fromMs/toMs（毫秒，据当前日期算）做精确交集，留空串=不限。上一轮无搜索基数时会返回明确错误，此时改用 search_media 重新全局搜索。")
    suspend fun refineMediaSearch(
        @LLMDescription("细化条件") constraint: String,
        @LLMDescription("时间起点（毫秒），如某月起始；空串=不限") fromMs: String,
        @LLMDescription("时间终点（毫秒），如某月末；空串=不限") toMs: String
    ): String {
        val intent = refineTimeIntent(fromMs, toMs)
        return dispatchCommand(AgentCommand.RefineMediaSearch(constraint = constraint, intent = intent))
    }

    // 写操作确认两层策略·Tier B：顶层 @Tool 直调写操作不经应用内确认（区别于 JS
    // capability.dispatch 的 Tier A——后者经 CapabilityDispatchHandler + WriteConfirmationController
    // 带预览确认）。删除由系统 MediaStore 授权框兜底、ReAct 循环对用户透明。分级 SSOT 见 CommandRisk。
    @Tool(customName = "delete_media")
    @LLMDescription("删除媒体。mediaIds 为 id 列表逗号分隔，无则空串。")
    suspend fun deleteMedia(
        @LLMDescription("媒体 id 列表逗号分隔，无则空串") mediaIds: String
    ): String {
        val ids = mediaIds.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        return dispatchCommand(AgentCommand.DeleteMedia(mediaIds = ids))
    }

    @Tool(customName = "share_media")
    @LLMDescription("分享媒体。mediaIds 为 id 列表逗号分隔，无则空串。")
    suspend fun shareMedia(
        @LLMDescription("媒体 id 列表逗号分隔，无则空串") mediaIds: String
    ): String {
        val ids = mediaIds.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        return dispatchCommand(AgentCommand.ShareMedia(mediaIds = ids))
    }

    @Tool(customName = "select_media")
    @LLMDescription("选择/取消选择媒体。selected 为 true 选中 / false 取消。")
    suspend fun selectMedia(
        @LLMDescription("媒体 id") mediaId: String,
        @LLMDescription("true 选中 / false 取消") selected: Boolean
    ): String = dispatchCommand(AgentCommand.SelectMedia(mediaId = mediaId, selected = selected))

    @Tool(customName = "favorite_media")
    @LLMDescription("收藏/取消收藏媒体。favorite 为 true 收藏 / false 取消。")
    suspend fun favoriteMedia(
        @LLMDescription("媒体 id") mediaId: String,
        @LLMDescription("true 收藏 / false 取消") favorite: Boolean
    ): String = dispatchCommand(AgentCommand.FavoriteMedia(mediaId = mediaId, favorite = favorite))

    // 注：switch_view_mode 已移出 chat 工具面——CHAT 场景无执行体
    //（GalleryCapability 属 GALLERY 场景），dispatch 必落跨页队列回「正在切换页面」
    // 但页面不跳转，与 view_media 同类的工具陷阱；命令本身在 GalleryCapability 保留。

    // ── 打标 / 修图 ───────────────────────────────────────────────

    // 工具名由 start_tag_scan 更名 query_tag_scan_status：旧名说谎——
    // 实现硬编码 action="query"，永不启动扫描，LLM 按名理解会误导用户「扫描已开始」。
    // 命令层 AgentCommand.StartTagScan / ChatStartTagScanCapability 不动（命令本身
    // 支持 start|pause|resume|cancel|query，仅本工具面只暴露查询）。
    @Tool(customName = "query_tag_scan_status")
    @LLMDescription("查询 TAG 扫描状态（人脸/标签/语义索引进度）。只读查询，不会启动或控制扫描。无需参数。")
    suspend fun queryTagScanStatus(): String =
        dispatchCommand(AgentCommand.StartTagScan(action = "query", taskType = null, mode = null))

    @Tool(customName = "ai_optimize")
    @LLMDescription("AI 一键优化图片。imageUri 为图片 URI。")
    suspend fun aiOptimize(
        @LLMDescription("图片 URI") imageUri: String
    ): String = dispatchCommand(AgentCommand.AiOptimize(imageUri = imageUri))

    @Tool(customName = "adjust_image")
    @LLMDescription("按显式参数调整图片亮度/对比度/饱和度/色温，返回调整后的图片。用户说「调亮」「增加对比度」「提高饱和度」等指令时使用。brightness: -100(暗)~100(亮)，0=不变。contrast: 0~200，50=默认。saturation: 0~200，100=默认。temperature: 2000(冷蓝)~8000(暖黄)，5000=默认。未指定的参数留空串表示不调整。")
    suspend fun adjustImage(
        @LLMDescription("图片 URI") imageUri: String,
        @LLMDescription("亮度 -100~100，0=不变，留空=不调") brightness: String,
        @LLMDescription("对比度 0~200，50=默认，留空=不调") contrast: String,
        @LLMDescription("饱和度 0~200，100=默认，留空=不调") saturation: String,
        @LLMDescription("色温 2000(冷)~8000(暖)，5000=默认，留空=不调") temperature: String
    ): String {
        val handler = adjustImageHandler ?: return "Error: 图片调整暂不可用"
        val b = brightness.toFloatOrNull()
        val c = contrast.toFloatOrNull()
        val s = saturation.toFloatOrNull()
        val t = temperature.toFloatOrNull()
        // suspend 化：handler 本就 suspend，旧 runBlocking 桥随删。
        return handler.invoke(imageUri, b, c, s, t)
    }

    @Tool(customName = "edit_image")
    @LLMDescription("对话式图片编辑（美颜/滤镜/调色），后台完成并把结果图发到聊天中，**绝不跳转到编辑页**。用户说「磨皮 30」「瘦脸」「美白一点」「换胶片风」「再亮一点」等编辑意图时使用（含 adjust_image 覆盖不了的场景）。edits 为 JSON 字符串，字段（均可选，只传要改的）：smoothing/whitening/big_eyes/lip_color/blush（美颜 0~100）、slim_face（-50~50）、brightness/exposure（-100~100）、contrast/saturation（0~200，100 为原图）、temperature（色温开尔文 2000~8000，5000 为原图，越大越暖）、tint（-100~100）、filter_name（滤镜枚举，如 FILM_GOLD/COOL）、filter_intensity（0~100）、style_name（风格枚举）。**模糊/相对调整（「美白一点」「再亮一点」）必须用 *_delta 字段且幅度要小**：美颜 ±10 以内、亮度/曝光 ±15 以内、对比度/饱和度 ±15 以内、色温 ±500 以内、tint ±15 以内、slim_face ±5 以内（超出会被截断）；如 {\"brightness_delta\":10} 表示再亮一点。只有用户明确给出数值（「磨皮 50」）才用绝对值字段。不支持的编辑（消除物体/局部美颜）不要编造参数，在 explanation 返回 [unsupported:erase] 或 [unsupported:local_beauty]。")
    suspend fun editImage(
        @LLMDescription("目标图片 URI，留空串表示用最近发送的图片") imageUri: String,
        @LLMDescription("编辑参数 JSON 字符串，如 {\"smoothing\":30,\"filter_name\":\"FILM_GOLD\",\"filter_intensity\":70}") edits: String,
        @LLMDescription("给用户的一句话说明；未支持请求填 [unsupported:erase] 或 [unsupported:local_beauty]，无则留空串") explanation: String
    ): String {
        val params = try {
            EditParams.fromJson(edits.ifBlank { "{}" })
        } catch (e: Exception) {
            return "Error: edits JSON 解析失败: ${e.message}"
        }
        return dispatchCommand(
            AgentCommand.EditImage(
                params = params,
                imageUri = imageUri,
                explanation = explanation.ifBlank { null }
            )
        )
    }

    // 描述瘦身：完整 handler 目录/写操作清单/示例抽到 gallery-script
    // skill（server/skills/gallery-script，端云经 load_skill 按需加载），此处只留
    // 硬约束与指针——渐进披露，常驻 prompt 每轮省约 1.5k 字符。
    @Tool(customName = "run_gallery_script")
    @LLMDescription("在端侧沙箱执行 JavaScript 做相册盘点/统计分析（取数只读、数据不出端；删除/收藏等写操作走 capability.dispatch，会弹窗经用户确认）。**调用前必须先 load_skill('gallery-script') 获取 handler 清单与调用约定，未加载不得凭空编造 handler 名**。硬约束：所有 handler 均为异步，必须用 await bridge.callAsync(name, args) 调用（bridge.call 已禁用，调用会报错）；return 结果对象回传给你总结；纯统计/盘点脚本 return 只回统计摘要——需要给用户看图集时遵循系统提示词的展示规则（OpenUI 契约段在场时用 search_media 拿数据句柄出 PhotoGrid，本脚本不产句柄；media id 只许来自本脚本 gallery.query 或 search_media 结果，禁止虚构）。")
    suspend fun runGalleryScript(
        @LLMDescription("JS 源码；handler 清单与示例见 gallery-script 技能（先 load_skill），return 结果对象") code: String
    ): String = dispatchCommand(AgentCommand.ExecuteScript(code = code))

    @Tool(customName = "draw_chart")
    @LLMDescription(GalleryToolDocs.DRAW_CHART)
    suspend fun drawChart(
        @LLMDescription("图表类型：bar(柱状)/line(折线)/pie(饼图)") type: String,
        @LLMDescription("图表标题") title: String,
        @LLMDescription("分类/x 轴标签，英文逗号分隔，如 '1月,2月,3月' 或 '人像,风景,美食'") labels: String,
        @LLMDescription("每个标签对应的数值，英文逗号分隔，与 labels 等长，如 '12,8,21'") values: String,
        @LLMDescription("数值单位，如 '张'；无则空串") unit: String
    ): String {
        val labelList = labels.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val valueList = values.split(",").mapNotNull { it.trim().toDoubleOrNull() }
        return dispatchCommand(
            AgentCommand.DrawChart(
                type = type,
                title = title,
                labels = labelList,
                values = valueList,
                unit = unit.ifBlank { null }
            )
        )
    }

    @Tool(customName = "render_html")
    @LLMDescription(
        "渲染一个 HTML 组件卡片插入聊天（端侧 WebView 渲染，支持内联 CSS/JS 动画与交互）。" +
            "仅当用户明确要求更丰富的展示或交互组件（如可交互图表、动画演示、自定义布局卡片）时才调用；" +
            "柱/折/饼统计图一律仍用 draw_chart，不要用本工具替代。" +
            "html 的 CSS/JS 一律内联；远程 script、iframe/object/embed/form、meta refresh 会被清洗剔除，" +
            "fetch/XHR 也不可用（离线沙箱）。" +
            "鼓励引用远程富媒体提升表现力：<img> 网络图片、<video>/<audio> 远程媒体、远程 CSS 样式、" +
            "<a> 外链均可使用（a 外链用户点击后在全屏落地页打开）；" +
            "URL 务必用确定可访问的真实地址（优先官方/权威站点素材），不要编造域名。" +
            "引用用户相册本地图片/视频：图片用 <img src=\"media://媒体id\">、视频用 <video src=\"media://媒体id\">（id 只能来自 run_gallery_script 取数" +
            "（gallery.query/media.meta 等）或 search_media 的结果，禁止虚构 id；" +
            "禁止 file://、content:// 路径——端侧会把 media:// 重写为白名单通道注入）。" +
            "取数脚本 return 只回统计摘要——ids 只用于拼接 media:// 引用内联进 html。" +
            "宽度自适应容器（width:100%，不写死超过卡片宽度的固定 px）；总大小不超过 100KB。" +
            "卡片有两种展示形态（display 参数）：inline（默认）在聊天流内完全撑开、卡内直接交互，" +
            "内容高度建议不超过【HTML 卡片渲染环境】段的建议值；" +
            "fullpage 在聊天流内只显示固定高上半部预览（底部渐隐），用户点击后进全屏查看器交互——" +
            "长报告/多屏图文/为全屏设计的交互页必须传 display=\"fullpage\"，" +
            "并把标题/导航/关键交互设计在内容顶部（用户先看到的是上半部预览）；" +
            "未声明 fullpage 但内容超过一屏的卡会被端侧强制转为预览形态。" +
            "风格要求：简洁专业（白/浅灰底 + 中性深灰文字 + 单一强调色，系统字体栈，留白充足，" +
            "圆角 8~12px 配细边框/浅阴影，图表细线少网格，不用 emoji 当图标、不用花哨渐变）。" +
            "summary 填你对卡片内容的一句话文字总结（会回传给你组织回复，并用作全屏查看器标题）。"
    )
    suspend fun renderHtml(
        @LLMDescription("HTML 源码：CSS/JS 内联；可用远程 <img>/<video>/<audio>/CSS 与 <a> 外链；禁远程 script/iframe/fetch/XHR") html: String,
        @LLMDescription("对卡片内容的一句话文字总结") summary: String,
        @LLMDescription("展示形态：inline（默认，聊天内完全撑开直接交互，内容高度建议 ≤2/3 屏）或 fullpage（长报告/多屏图文/为全屏设计的交互页，聊天内显示固定高预览、点击进全屏）；空串 = inline") display: String
    ): String = dispatchCommand(
        AgentCommand.RenderHtml(
            html = html,
            summary = summary.ifBlank { null },
            display = display.trim().lowercase().ifBlank { null }
        )
    )

    // ── 内置浏览器（App 内 WebView 引擎，直播卡） ─────────────

    @Tool(customName = "browser_open")
    @LLMDescription("打开手机内置浏览器会话并导航到指定 URL（App 内执行，过程画面会以直播卡展示给用户）。返回 sessionId 供后续 browser_* 动作复用。需要浏览网页获取实时信息时使用；任务完成必须调 browser_close。内置浏览器不可用时返回 [browser_unavailable]，此时改纯文本回答。")
    suspend fun browserOpen(
        @LLMDescription("要打开的完整 URL（http/https）")
        url: String,
    ): String =
        dispatchCommand(AgentCommand.BrowserOpen(url = url), timeoutMillis = BROWSER_DISPATCH_TIMEOUT_MS)

    @Tool(customName = "browser_navigate")
    @LLMDescription("内置浏览器会话内导航到新 URL。")
    suspend fun browserNavigate(
        @LLMDescription("browser_open 返回的会话 id")
        sessionId: String,
        @LLMDescription("目标完整 URL（http/https）")
        url: String,
    ): String =
        dispatchCommand(AgentCommand.BrowserNavigate(sessionId = sessionId, url = url), timeoutMillis = BROWSER_DISPATCH_TIMEOUT_MS)

    @Tool(customName = "browser_click")
    @LLMDescription("点击内置浏览器当前页面中的元素。三种定位方式按优先级选用：targetIndex（browser_extract 返回的元素序号，最可靠）> targetText（元素可见文本）> selector（CSS 选择器，兜底）。三者至少给一个，多余传空串/-1。")
    suspend fun browserClick(
        @LLMDescription("browser_open 返回的会话 id")
        sessionId: String,
        @LLMDescription("browser_extract 返回的元素序号；未使用传 -1")
        targetIndex: Int,
        @LLMDescription("元素可见文本（如 'Sign in'）；未使用传空串")
        targetText: String,
        @LLMDescription("CSS 选择器（如 'button.submit'）；未使用传空串")
        selector: String,
    ): String =
        dispatchCommand(AgentCommand.BrowserClick(sessionId = sessionId, targetIndex = targetIndex, targetText = targetText, selector = selector), timeoutMillis = BROWSER_DISPATCH_TIMEOUT_MS)

    @Tool(customName = "browser_type")
    @LLMDescription("向内置浏览器当前页面中的输入框键入文本。定位方式同 browser_click（优先 targetIndex）。")
    suspend fun browserType(
        @LLMDescription("browser_open 返回的会话 id")
        sessionId: String,
        @LLMDescription("browser_extract 返回的元素序号；未使用传 -1")
        targetIndex: Int,
        @LLMDescription("输入框可见文本/占位符；未使用传空串")
        targetText: String,
        @LLMDescription("CSS 选择器；未使用传空串")
        selector: String,
        @LLMDescription("要键入的文本")
        text: String,
    ): String =
        dispatchCommand(AgentCommand.BrowserType(sessionId = sessionId, targetIndex = targetIndex, targetText = targetText, selector = selector, text = text), timeoutMillis = BROWSER_DISPATCH_TIMEOUT_MS)

    @Tool(customName = "browser_extract")
    @LLMDescription("提取内置浏览器当前页面的正文文本（截断 4000 字符）与可交互元素清单（每个元素带 index/tag/text/href）。阅读页面内容用它，不要用 browser_screenshot 读内容；后续 click/type 优先用清单里的 index 定位。")
    suspend fun browserExtract(
        @LLMDescription("browser_open 返回的会话 id")
        sessionId: String,
    ): String =
        dispatchCommand(AgentCommand.BrowserExtract(sessionId = sessionId), timeoutMillis = BROWSER_DISPATCH_TIMEOUT_MS)

    @Tool(customName = "browser_screenshot")
    @LLMDescription("抓内置浏览器当前页一帧画面。仅当用户明确要截图时使用；常规动作的过程画面已自动回传。")
    suspend fun browserScreenshot(
        @LLMDescription("browser_open 返回的会话 id")
        sessionId: String,
    ): String =
        dispatchCommand(AgentCommand.BrowserScreenshot(sessionId = sessionId), timeoutMillis = BROWSER_DISPATCH_TIMEOUT_MS)

    @Tool(customName = "browser_close")
    @LLMDescription("关闭内置浏览器会话。浏览任务结束后必须调用（单会话：不关闭会让下一次 browser_open 返回 session_busy；2 分钟空闲也会自动回收）。")
    suspend fun browserClose(
        @LLMDescription("browser_open 返回的会话 id")
        sessionId: String,
    ): String =
        dispatchCommand(AgentCommand.BrowserClose(sessionId = sessionId), timeoutMillis = BROWSER_DISPATCH_TIMEOUT_MS)

    // ── 网页搜索（DeepSeek Search，经 picme-server /v1/web-search） ──

    @Tool(customName = "web_search")
    @LLMDescription("搜索互联网获取实时信息与网页资源（新闻/攻略/教程/配图等）。返回结构化结果（标题/链接/摘要/配图URL列表）。回答涉及时效性、最新信息或用户想看网络图片时使用；结果中的配图 URL 可直接以 Markdown 图片语法嵌入回复（![描述](图片URL)，只用结果里给出的真实 URL，禁止编造）。需要打开并深度阅读某个网页时改用 browser_open 工具链。")
    suspend fun webSearch(
        @LLMDescription("搜索词，1~128 字符，可带 site:/lang: 等搜索语法")
        query: String,
    ): String {
        val observation = dispatchCommand(AgentCommand.WebSearch(query = query), timeoutMillis = WEB_SEARCH_DISPATCH_TIMEOUT_MS)
        // source 抽取（值域终态 §6.2）：成功路径 observation = 服务端紧凑 JSON；降级文本
        //（[WEB_SEARCH_*] 前缀）解析失败自然得空列表不发。observation 原文照返 LLM 不变。
        extractWebSearchSources(observation).takeIf { it.isNotEmpty() }?.let(webSearchSources::tryEmit)
        return observation
    }

    // ── 技能（Skill 中心，经 picme-server /v1/skills 同步本地缓存） ──

    @Tool(customName = AgentSkillContract.TOOL_LOAD_SKILL)
    @LLMDescription(AgentSkillContract.DESC_LOAD_SKILL)
    suspend fun loadSkill(
        @LLMDescription(AgentSkillContract.DESC_PARAM_SKILL_NAME)
        name: String,
    ): String =
        dispatchCommand(AgentCommand.LoadSkill(name = name), timeoutMillis = SKILL_DISPATCH_TIMEOUT_MS)

    // ── AI 清理 ────────────────────────────────────

    @Tool(customName = "prepare_cleanup_plan")
    @LLMDescription("按当前相册生成 AI 清理方案（重复照片、过期截图、社交 App 转存、大文件照片），端侧会把方案卡插入聊天。用户想清理/整理相册、腾出空间、删除重复或旧截图时调用。不会删除任何照片——清理只会在用户于方案页亲自批准后执行。无需参数。")
    suspend fun prepareCleanupPlan(): String =
        dispatchCommand(AgentCommand.PrepareCleanupPlan(), timeoutMillis = CLEANUP_DISPATCH_TIMEOUT_MS)

    @Tool(customName = "execute_cleanup_plan")
    @LLMDescription("执行一份清理方案：只对用户已在方案页批准、或被中断/停止的方案续跑；方案未批准时不会删除任何内容并返回引导。用户说「执行/继续/开始清理」且已有方案时调用。planId 传 prepare_cleanup_plan 返回的方案 id，空串 = 最近一份未结束的方案；被停止的方案要先向用户确认，确认后带 planId。")
    suspend fun executeCleanupPlan(
        @LLMDescription("方案 id（prepare_cleanup_plan 返回的 planId）；空串 = 最近一份未结束的方案；被停止的方案要先向用户确认，确认后带 planId") planId: String
    ): String = dispatchCommand(
        AgentCommand.ExecuteCleanupPlan(planId = planId),
        timeoutMillis = CLEANUP_DISPATCH_TIMEOUT_MS
    )

    @Tool(customName = "get_storage_story")
    @LLMDescription("查询存储空间叙事：照片/视频/截图各占多少、一年以上旧截图数量、占用最多的来源 App、AI 清理口径的预计可释放空间。用户问空间不够、存储被什么占了、空间去哪了时调用；只问空间情况时用它，不要生成清理方案。无需参数。")
    suspend fun getStorageStory(): String =
        dispatchCommand(AgentCommand.GetStorageStory(), timeoutMillis = CLEANUP_DISPATCH_TIMEOUT_MS)

    // ── 记忆（人物关系 + 事实） ─────────────────────────────────────

    @Tool(customName = "remember_person_relation")
    @LLMDescription("记住人物与「我」的关系，如用户说「小宝是我女儿」「大宝是我发小」。name 为已命名人物名（须已在相册人物分组命名，未命名会返回引导提示），relation 为关系谓词（spouse/partner/son/daughter/child/father/mother/parent/elder_brother/elder_sister/younger_brother/younger_sister/sibling/grandfather/grandmother/grandparent/other_family/friend/classmate/colleague/other）、中文称谓（女儿/老公/对象等）或任意自定义称呼原话（发小/闺蜜等，按原话记住）。重复声明自动覆盖旧关系。")
    suspend fun rememberPersonRelation(
        @LLMDescription("已命名人物名") name: String,
        @LLMDescription("关系谓词或中文称谓") relation: String
    ): String = dispatchCommand(AgentCommand.RememberPersonRelation(name = name, relation = relation))

    @Tool(customName = "forget_person_relation")
    @LLMDescription("忘记与某人物的全部关系，如用户说「忘掉小宝的关系」。name 为人物名。")
    suspend fun forgetPersonRelation(
        @LLMDescription("人物名") name: String
    ): String = dispatchCommand(AgentCommand.ForgetPersonRelation(name = name))

    @Tool(customName = "list_person_relations")
    @LLMDescription("查询已记住的人物关系。用户问「看一下我的人物关系」「我女儿是谁」「小宝和我什么关系」「我记住了哪些关系」「谁是我的家人」时调用本工具，不要凭印象回答。name 留空返回全部指向「我」的关系；指定人物名只查该人物。返回关系列表（含自定义称呼）。")
    suspend fun listPersonRelations(
        @LLMDescription("人物名，指定则只查该人物与「我」的关系；留空查全部") name: String
    ): String = dispatchCommand(AgentCommand.QueryPersonRelation(name = name.ifBlank { null }))

    @Tool(customName = "remember_fact")
    @LLMDescription("记住一条事实，如用户说「帮我记住小宝对花粉过敏」「记住我喜欢低饱和度滤镜」。content 为原子化事实内容（一条一个事实），category 为可选分类（如 健康/偏好），无则空串。")
    suspend fun rememberFact(
        @LLMDescription("事实内容") content: String,
        @LLMDescription("可选分类，无则空串") category: String
    ): String = dispatchCommand(
        AgentCommand.RememberFact(
            content = content,
            category = category.ifBlank { null },
            source = "CHAT_TOOL"
        )
    )

    @Tool(customName = "forget_fact")
    @LLMDescription("忘记一条事实，如用户说「忘掉花粉过敏那条」。factId 优先（先用 recall_memory 拿到），无则空串；query 为内容模糊匹配（恰好一条才删，多条返回候选）。")
    suspend fun forgetFact(
        @LLMDescription("事实 id，无则空串") factId: String,
        @LLMDescription("内容模糊匹配，无则空串") query: String
    ): String = dispatchCommand(
        AgentCommand.ForgetFact(
            factId = factId.toLongOrNull(),
            query = query.ifBlank { null }
        )
    )

    @Tool(customName = "recall_memory")
    @LLMDescription("system prompt【关于用户】段已含常见记忆，优先直接引用；本工具仅在该段未列全（被截断）或需拿 factId 删除时调用。query 为模糊匹配关键词，空串返回全部。返回列表含 factId，供 forget_fact 精确删除。")
    suspend fun recallMemory(
        @LLMDescription("模糊匹配关键词，空串返回全部") query: String
    ): String = dispatchCommand(AgentCommand.RecallMemory(query = query))

    @Tool(customName = "recall_chat_history")
    @LLMDescription("召回当前会话更早的聊天历史原文（对话长了之后早期内容会被压缩摘要，摘要没细节时用它找回原文）。query 为关键词（在历史消息正文里匹配），空串=不限关键词、直接取最近的历史；limit 建议传 20。返回按时间正序的 user/agent 消息文本，只用于你自己回顾，不要原样刷屏给用户。")
    suspend fun recallChatHistory(
        @LLMDescription("关键词，在历史消息正文里模糊匹配；空串=不限") query: String,
        @LLMDescription("召回条数上限，默认建议 20，最大 50") limit: Int
    ): String = dispatchCommand(
        AgentCommand.RecallChatHistory(
            query = query,
            limit = ChatHistoryRecall.clampLimit(limit),
        )
    )

    // ── 设置 ──────────────────────────────────────────────────────

    @Tool(customName = "change_theme")
    @LLMDescription("切换主题。theme: system/light/dark。")
    suspend fun changeTheme(
        @LLMDescription("system/light/dark") theme: String
    ): String = dispatchCommand(AgentCommand.ChangeTheme(theme = theme))

    @Tool(customName = "change_language")
    @LLMDescription("切换语言。language: zh/zh-tw/en/es/fr/system。")
    suspend fun changeLanguage(
        @LLMDescription("zh/zh-tw/en/es/fr/system") language: String
    ): String = dispatchCommand(AgentCommand.ChangeLanguage(language = language))

    @Tool(customName = "toggle_setting")
    @LLMDescription("切换开关型设置。key 为设置键，enabled 为开/关。")
    suspend fun toggleSetting(
        @LLMDescription("设置键") key: String,
        @LLMDescription("true/false") enabled: Boolean
    ): String = dispatchCommand(AgentCommand.ToggleSetting(settingKey = key, enabled = enabled))

    @Tool(customName = "download_model")
    @LLMDescription("下载模型。modelId 为模型标识。")
    suspend fun downloadModel(
        @LLMDescription("模型 id") modelId: String
    ): String = dispatchCommand(AgentCommand.DownloadModel(modelId = modelId))

    @Tool(customName = "switch_face_engine")
    @LLMDescription("切换人脸检测引擎。engine: mediapipe/mnn/mlkit。")
    suspend fun switchFaceEngine(
        @LLMDescription("引擎名") engine: String
    ): String = dispatchCommand(AgentCommand.SwitchFaceEngine(engine = engine))

    // ── 导航 / 系统 ───────────────────────────────────────────────

    @Tool(customName = "navigate_to")
    @LLMDescription("导航到页面。destination: camera/gallery/settings/debug。")
    suspend fun navigateTo(
        @LLMDescription("camera/gallery/settings/debug") destination: String
    ): String = dispatchCommand(AgentCommand.NavigateTo(destination = destination))

    @Tool(customName = "go_back")
    @LLMDescription("返回上一页。")
    suspend fun goBack(): String = dispatchCommand(AgentCommand.GoBack())

    @Tool(customName = "launch_app")
    @LLMDescription("打开外部应用。packageName 或 appName 至少给一个，另一个空串。")
    suspend fun launchApp(
        @LLMDescription("包名，无则空串") packageName: String,
        @LLMDescription("应用名，无则空串") appName: String
    ): String = dispatchCommand(
        AgentCommand.LaunchApp(
            packageName = packageName.ifBlank { null },
            appName = appName.ifBlank { null },
            activityClass = null
        )
    )

    @Tool(customName = "open_system_settings")
    @LLMDescription("打开系统设置页。setting: wifi/bluetooth/location 等。")
    suspend fun openSystemSettings(
        @LLMDescription("设置项") setting: String
    ): String = dispatchCommand(AgentCommand.OpenSystemSettings(setting = setting))

    // ── 通用 ──────────────────────────────────────────────────────

    @Tool(customName = "delay")
    @LLMDescription("等待指定毫秒。delayMs 1~300000。")
    suspend fun delay(
        @LLMDescription("延迟毫秒") delayMs: Long
    ): String = dispatchCommand(
        AgentCommand.Delay(delayMs = delayMs.coerceIn(1, 300000))
    )

    @Tool(customName = "finish")
    @LLMDescription("任务完成时调用，提供完成摘要给用户。")
    fun finish(
        @LLMDescription("给用户的完成摘要") summary: String
    ): String = summary

    // ── 内部：命令分发（复用 RemoteControlToolService.dispatchCommand 范式，scene=CHAT）────

    private suspend fun dispatchCommand(
        command: AgentCommand,
        timeoutMillis: Long = DISPATCH_TIMEOUT_MS,
    ): String =
        dispatchCommandWithTrace(command, traceIdHolder?.value, timeoutMillis)

    /**
     * 带显式 traceId 的命令分发入口（internal）：供 iosMain 工具桥等需要当轮 traceId
     * 串联审计的调用方复用同一条「dispatch → uiActions 发射 → observation 文本 → 超时等待」链路。
     */
    internal suspend fun dispatchCommandWithTrace(
        command: AgentCommand,
        traceId: String?,
        timeoutMillis: Long = DISPATCH_TIMEOUT_MS,
    ): String =
        dispatchCommandDetailed(command, traceId, timeoutMillis).observation

    /** 结构化分发结果：[action] 为 null 表示 dispatch 失败/超时（observation 为 Error 文本）。 */
    internal data class DetailedDispatch(val observation: String, val action: AgentAction?)

    /**
     * [dispatchCommandWithTrace] 的结构化变体：除 observation 外返回真实 [AgentAction]。
     * [timeoutMillis] 默认 20s（[DISPATCH_TIMEOUT_MS]，冷搜索预算）；browser_* 慢工具族显式传 [BROWSER_DISPATCH_TIMEOUT_MS]
     *（外层 25s ≤ registry 内层 CommandExecutor 25s，层叠关系见 CommandTimeoutLayeringTest）。
     */
    internal suspend fun dispatchCommandDetailed(
        command: AgentCommand,
        traceId: String?,
        timeoutMillis: Long = DISPATCH_TIMEOUT_MS,
    ): DetailedDispatch {
        return try {
            // 结构化等待（替代 future{}.get(5s) 阻塞桥）：超时经协程取消级联终止底层 dispatch。
            val result = withTimeout(timeoutMillis) {
                CapabilityRegistry.getInstance()
                    .dispatch(
                        command,
                        AgentContext(
                            scene = AgentScene.CHAT,
                            traceId = traceId,
                            // recall_chat_history 的检索范围（会话隔离）：引擎每轮同步的
                            // chatSessionId（见属性 KDoc）；其余 Capability 不消费该字段。
                            memorySessionId = chatSessionId,
                        ),
                        null,
                    )
            }
            result.fold(
                onSuccess = { action ->
                    // UI 通道：把原始 AgentAction 发给 ChatViewModel 渲染（修图结果图/跳转等）
                    uiActions.tryEmit(action)
                    // LLM observation：基于真实执行结果生成（而非 "OK"）。
                    // ⚠️ 该文本是模型侧观测（硬编码中文模板），绝不可直达用户气泡（I18N）。
                    DetailedDispatch(
                        observation = when (action) {
                            is AgentAction.TextReply -> action.message
                            is AgentAction.Success -> when (action.command) {
                                is AgentCommand.AiOptimize -> "图片已优化，结果已展示在聊天中"
                                is AgentCommand.EditImage -> "图片已编辑完成，结果图已发到聊天中"
                                else -> "OK"
                            }
                            is AgentAction.Error -> "Error: ${action.message}"
                            else -> "OK: ${action::class.simpleName}"
                        },
                        action = action,
                    )
                },
                onFailure = { DetailedDispatch("Error: ${it.message}", null) },
            )
        } catch (e: TimeoutCancellationException) {
            // 等待 dispatch 超时（语义对齐旧 java.util.concurrent.TimeoutException 分支）：
            // withTimeout 已级联取消底层 dispatch 协程，无协程裸跑。
            // 记调用方视角的等待超时，二者可经 traceId 关联。
            Logger.w(tag, "dispatchCommand wait timed out: ${command::class.simpleName}")
            CommandExecutor.recordDispatchEvent(
                capability = "(chat_tool)",
                commandType = AgentCommand.getMethodName(command),
                success = false,
                errorCode = CommandExecutor.ERROR_CODE_TIMEOUT,
                errorMessage = "dispatch wait timed out after ${timeoutMillis}ms",
                traceId = traceId
            )
            DetailedDispatch("Error: ${e.message}", null)
        } catch (e: CancellationException) {
            // 外部取消（agent cancel）：结构化并发要求透传，不吞为错误字符串。
            throw e
        } catch (e: Exception) {
            Logger.w(tag, "dispatchCommand failed: ${command::class.simpleName}: ${e.message}")
            DetailedDispatch("Error: ${e.message}", null)
        }
    }

    /**
     * 把 search_media 的 person/fromMs/toMs/hasFace 组装成 [SearchIntent]。
     * 实现为 [GallerySearchIntents]（端云各链路同源 SSOT）；本包装保留给
     * iosMain `IosCloudAgentToolBridge` 同模块 internal 复用。
     */
    internal fun structuredSearchIntent(
        query: String,
        person: String,
        fromMs: String,
        toMs: String,
        hasFace: String,
        faceCount: String = ""
    ): SearchIntent? = GallerySearchIntents.structuredSearchIntent(query, person, fromMs, toMs, hasFace, faceCount = faceCount)

    /**
     * 把 refine_media_search 的 fromMs/toMs 解析成 [SearchIntent]（timeRange）。
     * 实现已收口 [GallerySearchIntents]；internal 包装缘起同 [structuredSearchIntent]。
     */
    internal fun refineTimeIntent(fromMs: String, toMs: String): SearchIntent? =
        GallerySearchIntents.refineTimeIntent(fromMs, toMs)
}
