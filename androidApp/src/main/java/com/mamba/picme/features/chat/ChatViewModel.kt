package com.mamba.picme.features.chat

import com.mamba.picme.domain.chat.ClaudeAgentState
import com.mamba.picme.domain.chat.ClaudeDeliverUi
import com.mamba.picme.domain.chat.EngineerTaskResolution
import com.mamba.picme.domain.chat.EngineerTaskState
import com.mamba.picme.domain.chat.EngineerTaskStatus
import com.mamba.picme.domain.chat.HtmlCardDisplayMode
import com.mamba.picme.domain.chat.HtmlCardMeta
import com.mamba.picme.domain.chat.LlmPerformance
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.ModelInputRole
import com.mamba.picme.domain.chat.OptimizeCandidateGroup
import com.mamba.picme.domain.chat.PartState
import com.mamba.picme.domain.chat.browserSessionIdOrNull
import com.mamba.picme.domain.chat.overlayLiveBrowserState
import com.mamba.picme.domain.chat.overlayLiveTaskState
import com.mamba.picme.domain.chat.primaryPartOf
import com.mamba.picme.domain.chat.projectChatRow
import com.mamba.picme.domain.chat.roleOf
import com.mamba.picme.domain.chat.toToolPartState
import com.mamba.picme.domain.chat.openui.OpenUiProgramSummary
import com.mamba.picme.domain.turn.TurnContext
import com.mamba.picme.domain.turn.TurnOrigin
import com.mamba.picme.domain.task.TaskAction
import com.mamba.picme.domain.turn.TurnPresentation
import com.mamba.picme.domain.turn.TurnRuntimeOwner

import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import androidx.annotation.StringRes
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mamba.picme.PoLangApplication
import com.mamba.picme.R
import com.mamba.picme.agent.core.intent.ChatLocalOnlyRequests
import com.mamba.picme.agent.core.model.command.AgentCommand
import com.mamba.picme.agent.core.model.context.AgentAction
import com.mamba.picme.agent.core.model.context.AgentContext
import com.mamba.picme.agent.core.model.context.AgentScene
import com.mamba.picme.agent.core.model.context.MediaAsset
import com.mamba.picme.agent.core.model.context.MediaType
import com.mamba.picme.agent.core.model.context.SearchIntent
import com.mamba.picme.agent.core.model.context.SearchResultSnapshot
import com.mamba.picme.agent.core.intent.IntentId
import com.mamba.picme.agent.core.model.context.toReplyLanguage
import com.mamba.picme.agent.core.model.config.AiAgentPrivacyLevel
import com.mamba.picme.agent.core.facade.AgentOrchestrator
import com.mamba.picme.agent.core.capability.BrowserSessionCapability
import com.mamba.picme.agent.core.inference.remote.ChatStreamEvent
import com.mamba.picme.agent.core.inference.remote.koog.AgentHandoffRequestedException
import com.mamba.picme.agent.core.inference.remote.koog.AgentLoopStuckException
import com.mamba.picme.domain.chat.hybrid.CloudContextProjectionGate
import com.mamba.picme.domain.chat.hybrid.HandoffCheckpointCodec
import com.mamba.picme.domain.chat.hybrid.HandoffCheckpointFactory
import com.mamba.picme.domain.chat.hybrid.RuntimeOwner
import com.mamba.picme.domain.chat.ModelInputItem
import com.mamba.picme.domain.chat.toModelInput
import com.mamba.picme.agent.core.intent.IntentGuard
import com.mamba.picme.agent.core.remote.config.AgentRuntimeModelTarget
import com.mamba.picme.agent.core.remote.config.RemoteModelConfig
import com.mamba.picme.agent.core.remote.config.RemoteModelConfigs
import com.mamba.picme.agent.core.inference.local.llm.LlmGenerationMetrics
import com.mamba.picme.agent.AndroidAgentComposition
import com.mamba.picme.agent.core.inference.local.llm.LlmModelNotFoundException
import com.mamba.picme.agent.core.inference.local.llm.LocalLlmEngine
import com.mamba.picme.agent.core.runtime.execution.InferenceResult
import com.mamba.picme.core.agenttools.AppTool
import com.mamba.picme.core.agenttools.AppToolExecutor
import com.mamba.picme.core.agenttools.RuntimeStateProvider
import com.mamba.picme.core.agenttools.toHistoryPair
import com.mamba.picme.core.common.Logger
import com.mamba.picme.core.diag.CrashTraceStore
import com.mamba.picme.core.image.BitmapSampling
import com.mamba.picme.BuildConfig
import android.os.Build
import com.mamba.picme.data.local.ChatMessageDao
import com.mamba.picme.data.local.decodeParts
import com.mamba.picme.data.local.toModelInputItems
import com.mamba.picme.data.remote.picme.ClaudeEvent
import com.mamba.picme.data.remote.picme.ClaudeUnauthorizedException
import com.mamba.picme.data.remote.picme.CloudAgentApi
import com.mamba.picme.data.local.ChatMessageEntity
import com.mamba.picme.data.local.ChatSessionEntity
import com.mamba.picme.domain.repository.UserSettingsRepository
import com.mamba.picme.domain.tag.ImageDescriptionStrategyResolver
import com.mamba.picme.domain.tag.TaggerModelSelector
import com.mamba.picme.domain.model.AppLanguage
import com.mamba.picme.domain.usecase.StartTagScanResult
import com.mamba.picme.service.tag.TagGenerationService
import android.util.Log
import com.mamba.picme.agent.core.js.JsRuntime
import com.mamba.picme.agent.core.js.JsValue
import com.mamba.picme.agent.core.inference.remote.tool.ChatToolService
import com.mamba.picme.agent.core.model.context.GallerySummary
import com.mamba.picme.agent.core.runtime.capability.CapabilityRegistry
import com.mamba.picme.domain.repository.AndroidMediaRepository
import com.mamba.picme.features.chat.browser.BrowserLiveSessionController
import com.mamba.picme.features.chat.capability.ChatGallerySummaryCapability
import com.mamba.picme.features.chat.capability.ChatMediaWriteCapability
import com.mamba.picme.features.chat.capability.ChatRunScriptCapability
import com.mamba.picme.features.chat.capability.ChatSearchCapability
import com.mamba.picme.features.chat.capability.ChatStartTagScanCapability
import com.mamba.picme.features.chat.capability.SearchOutcome
import com.mamba.picme.features.chat.engineer.EngineerTaskReducer
import com.mamba.picme.features.chat.engineer.EngineerTaskSid
import com.mamba.picme.features.chat.engineer.EngineerTaskSmokeSamples
import com.mamba.picme.domain.chat.taskcenter.TaskCenterPartition
import com.mamba.picme.features.chat.js.CapabilityDispatchHandler
import com.mamba.picme.features.chat.js.loadChartBootstrapJs
import com.mamba.picme.features.chat.js.QuickJsEngine
import com.mamba.picme.features.chat.js.registerGalleryHandlers
import com.mamba.picme.domain.chat.ChatMessageType
import com.mamba.picme.domain.chat.streaming.ChatStreamTurnAdapter
import com.mamba.picme.domain.chat.streaming.StreamingPacingController
import com.mamba.picme.domain.chat.streaming.TurnPartsReducer
import com.mamba.picme.domain.chat.streaming.TurnStreamEvent
import com.mamba.picme.features.cloudagent.CloudAgentChannelChoice
import com.mamba.picme.features.cloudagent.CloudAgentChannelResolver
import com.mamba.picme.features.cloudagent.CloudAgentTurnRunner
import com.mamba.picme.domain.chat.cloud.CloudTurnErrorKind
import com.mamba.picme.domain.chat.cloud.CloudTurnEvent
import com.mamba.picme.domain.chat.cloud.CloudTurnReducer
import com.mamba.picme.domain.chat.cloud.CloudTurnState
import com.mamba.picme.domain.chat.cloud.projectTurn
import com.mamba.picme.domain.chat.cloud.cloudTurnErrorKind
import com.mamba.picme.features.chat.artifacts.ArtifactDraftFactories
import com.mamba.picme.features.cloudagent.agentStepLabelRes
import com.mamba.picme.features.gallery.MediaViewModel
import com.mamba.picme.features.gallery.components.shareMediaAssets
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

private const val TAG = "ChatViewModel"
private const val MAX_MESSAGES = 500

/** OpenUI 流式预览合成瞬态消息 id（openui P2）：ChatScreen 据此分流到只读预览渲染。 */
internal const val OPENUI_STREAM_PREVIEW_ID = "openui_stream_preview_msg"
/** 短期记忆轨冷启动重建时从 Room 长期轨投影的最近消息条数（save 侧 8000 token/10 条裁剪兜底）。 */
private const val MEMORY_REBUILD_MESSAGE_LIMIT = 50
/** 任务卡 live 态 overlay 节流（SSE 高频事件不直接驱动全列表重组）。 */
private const val ENGINEER_TASK_OVERLAY_THROTTLE_MS = 500L
/** 直播卡工具族：动作进度由直播卡表达，不再出非卡片工具状态 chip。 */
private val BROWSER_CARD_TOOL_NAMES = setOf(
    "browser_open", "browser_navigate", "browser_click", "browser_type",
    "browser_extract", "browser_screenshot", "browser_close",
)
private const val GUEST_REGISTER_NUDGE_THRESHOLD = 20
private const val MAX_PREVIEW_LENGTH = 60
private const val CHAT_IMAGE_MAX_PX = 1024

/** cause chain 上是否存在工具循环熔断/迭代硬顶异常——Koog 英文原文不上屏的判定依据（映射到本地化文案）。 */
private fun Throwable?.containsAgentLoopStuck(): Boolean =
    generateSequence(this) { it.cause }.any { it is AgentLoopStuckException }

/** HYBRID 显式触发前缀（spec §11.1）：零步移交，不调本地 LLM，用于确定性测试控制面与云端续跑。 */
private const val HYBRID_FORCE_PREFIX = "!hybrid "

/** HYBRID「移交云端继续」合成步骤（CloudTurnReducer 步骤时间线；标签见 agentStepLabelRes）。 */
private const val HYBRID_HANDOFF_TOOL = "hybrid_handoff"
private const val HYBRID_HANDOFF_STEP_ID = 10_000L
private const val CLOUD_ERROR_PREVIEW_MAX_LENGTH = 80

/** 协同本地段超时（引擎 processChatReAct timeoutMs 到点的失败形态）；仅当本回合确实进入协同时才按移交处理。 */
private fun isHybridLocalSegmentTimeout(error: Throwable?): Boolean =
    generateSequence(error) { it.cause }.any {
        it is RuntimeException && it.message?.startsWith("处理超时") == true
    }

/** HYBRID 端侧段每回合系统指令（经 `streamChat(systemPromptSuffix)` 恒最末注入）：把本地段稳定成「检索段」。 */
private const val HYBRID_LOCAL_SEGMENT_PROMPT =
    "【端云协同 · 端侧段】本回合你只负责本地检索：先用可用的检索工具（search_media / get_gallery_summary）" +
        "完成对用户诉求的检索，不要直接给出最终答复，也不要生成卡片程序；检索完成后系统会把结果连同对话交给云端助手继续完成。" +
        "只调用检索类工具，不调用写操作类工具。"

/**
 * HYBRID 安全点判定（spec §11.1）：本地段以 `maxLlmRounds = 1` 运行，Koog 在首个工具结果写回后、
 * 下一次 LLM 调用前抛步数硬顶（runChat 折叠为 `AgentLoopStuckException("max iterations reached…")`）——
 * 此刻 tool_call 全部有 result、无流式 LLM 在途，正是检查点不变式要求的安全点；HYBRID 协调器据此移交而非报错。
 */
private fun isHandoffSafePoint(error: Throwable?): Boolean =
    generateSequence(error) { it.cause }.any {
        // 显式安全点边（首选）：首个工具结果后携哨兵落终点
        it is AgentHandoffRequestedException ||
            // 兜底：旧路径的步数硬顶形态（流式变体下硬顶可能抢在边之前——预算已放宽到 2 轮，正常不会走到）
            (it is AgentLoopStuckException && it.message?.startsWith("max iterations reached") == true)
    }

/** 网关 sid 格式：uuid4().hex[:12]（12 位小写 hex）；claude init 的 session_id 是带连字符 UUID，不匹配。 */
private val GATEWAY_SID_PATTERN = EngineerTaskSid.GATEWAY_PATTERN

/** 只读 JS 脚本 eval 超时。 */
private const val DEFAULT_EVAL_TIMEOUT_MS = 5_000L

/** 含 capability.dispatch 的脚本 eval 超时（挂起等用户确认 + 系统授权提示）。 */
private const val WRITE_EVAL_TIMEOUT_MS = 180_000L

/** tagGenerationScheduler 未注入（单测）时图像理解的兜底模型，与 AgentConfigurator 默认一致。 */
private const val FALLBACK_IMAGE_MODEL_KEY = "qwen3_vl_2b"

/** Chat 选图后的用户意图。EDIT 在 UI 层直接跳 PhotoEditor，不会进入 VM 的 sendImageWithIntent。 */
enum class ImageIntent { UNDERSTAND, FIND_SIMILAR, EDIT }

/**
 * chat 远程模型来源（chat 已移除本地 LLM、仅远程；用户配了自配 Key 时可「默认服务器/自配 Key」切换）。
 */
enum class RemoteModelSource(@StringRes val labelRes: Int) {
    DEFAULT(R.string.chat_model_official),
    USER_KEY(R.string.chat_model_user_key)
}

/**
 * 流式生成期间的占位文案资源。
 *
 * L2 协议下本地/远程输出恒为 JSON 指令（如 search_media / text_reply），不可直接展示原始 token；
 * 且远程推理为同步一次性返回（onToken 只回调一次），流式期间无可增量展示的文本。
 * 因此生成阶段统一展示该友好提示，待解析完成后再替换为最终文本/卡片消息。
 */
private const val STREAMING_THINKING_HINT_RES = R.string.chat_thinking

/** 云端 Agent 回合落库消息的 modelUsed 标签（ADR-018 实验线）。 */
private const val CLOUD_MODEL_LABEL = "cloud"

/**
 * Chat 首页 ViewModel — 管理聊天状态与数据流
 *
 * 职责：
 * - 维护消息列表（从 Room 加载）
 * - 处理用户发送消息，通过 LLM 推理获取真实回复
 * - 管理模型切换状态（本地/远程）
 * - 提供处理中状态（isProcessing）
 * - 管理会话列表和当前会话切换
 *
 * 🔴 膨胀冻结（架构健康审计 P1）：
 * 本类 + 26 字段依赖容器已到达 God class 临界点，**冻结膨胀**——
 * 新增能力禁止在本类增加字段/依赖/方法，一律走独立 delegate（既有先例
 * `WriteConfirmationController`）；向 `ChatViewModelDependencies` 加字段视同破坏冻结。
 * 允许的修改仅两类：既有行为修复、向 delegate 迁出（browser 接缝已拆
 * `browser/BrowserLiveSessionController`，streaming/cloud 按审计排期推进）。
 * `ChatScreen.kt`（3191 行）同样冻结：新 UI 区块一律进 `components/` 独立文件。
 */
@Suppress("TooManyFunctions", "LargeClass") // 膨胀冻结中：delegate 拆分排期见架构健康审计快照 P1
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ChatViewModel(
    dependencies: ChatViewModelDependencies
) : ViewModel(),
    ChatSearchCapability.Delegate,
    ChatGallerySummaryCapability.Delegate,
    ChatRunScriptCapability.Delegate,
    ChatStartTagScanCapability.Delegate,
    ChatMediaWriteCapability.Delegate {

    private val context = dependencies.context.applicationContext

    /**
     * 用户可见文案的解析 Context：按 App 语言设置取词，而非 applicationContext 的系统语言。
     *
     * 背景：MainActivity 只对 Activity context 做语言覆盖（attachBaseContext →
     * createConfigurationContext），applicationContext 的 Resources 始终跟随系统语言——
     * 「系统中文 + App 内选 English」时 ViewModel 里 context.getString 会错出中文
     *（如流式「正在调用工具…」状态文案）。
     *
     * SYSTEM 档直接返回 applicationContext（与系统语言天然一致，也避开
     * MainActivity.updateLocale 对 Locale.setDefault 的污染问题）；
     * 非 SYSTEM 档按目标 locale 包 createConfigurationContext，并按语言缓存
     *（语言切换极少发生；@Volatile Pair 原子换引用足够，调用线程不固定）。
     */
    @Volatile
    private var cachedStringContext: Pair<AppLanguage, Context>? = null

    private fun stringContext(): Context {
        val language = userSettingsRepository.getAppLanguageBlocking()
        if (language == AppLanguage.SYSTEM) return context
        val cached = cachedStringContext
        if (cached != null && cached.first == language) return cached.second
        val locale = when (language) {
            AppLanguage.ENGLISH -> Locale.ENGLISH
            AppLanguage.CHINESE -> Locale.SIMPLIFIED_CHINESE
            AppLanguage.TRADITIONAL_CHINESE -> Locale.TRADITIONAL_CHINESE
            AppLanguage.SPANISH -> Locale("es")
            AppLanguage.FRENCH -> Locale.FRENCH
            AppLanguage.SYSTEM -> Locale.getDefault() // 不可达（上方已 return），when 穷尽所需
        }
        val config = Configuration(context.resources.configuration)
        config.setLocale(locale)
        return context.createConfigurationContext(config).also { localized ->
            cachedStringContext = language to localized
        }
    }

    private val chatMessageDao = dependencies.chatMessageDao
    private val chatSessionDao = dependencies.chatSessionDao
    private val userSettingsRepository = dependencies.userSettingsRepository
    private val mediaSearchEngine = dependencies.mediaSearchEngine
    private val getGallerySummaryUseCase = dependencies.getGallerySummaryUseCase
    private val queryGalleryMediaUseCase = dependencies.queryGalleryMediaUseCase
    private val personDao = dependencies.personDao
    private val controlledVocab = dependencies.controlledVocab
    private val startTagScanUseCase = dependencies.startTagScanUseCase
    private val chatImageRenderer = dependencies.chatImageRenderer
    private val mediaRepository = dependencies.mediaRepository
    private val chatEditStateHolder = dependencies.chatEditStateHolder
    private val chatEditProcessor = dependencies.chatEditProcessor
    private val chatImageStore = dependencies.chatImageStore
    private val saveChatEditResultUseCase = dependencies.saveChatEditResultUseCase
    private val optimizeGachaController = dependencies.optimizeGachaController
    private val tagGenerationScheduler = dependencies.tagGenerationScheduler
    private val messageDecodeDispatcher = dependencies.messageDecodeDispatcher
    private val browserFrameStream = dependencies.browserFrameStream
    private val cloudAgentApi = dependencies.cloudAgentApi
    private val deviceToolExecutor = dependencies.deviceToolExecutor
    private val conversationStore = dependencies.conversationStore
    private val legacyArtifactMigration = dependencies.legacyArtifactMigration
    private val turnCoordinator = ChatTurnCoordinator(
        conversationStore = conversationStore,
        turnArtifactContext = dependencies.turnArtifactContext,
        mcpAppArtifactRepository = dependencies.mcpAppArtifactRepository,
        scope = viewModelScope,
    )

    /** 正在推帧（观看中）的浏览器会话集合（无帧流时恒空集，UI 侧按未连接降级展示）。 */
    val browserStreamConnected: StateFlow<Set<String>> =
        browserFrameStream?.connectedSessions ?: MutableStateFlow(emptySet())

    private val authClient = dependencies.picMeAuthClient

    private val _currentSessionId = MutableStateFlow("default")
    val currentSessionId: StateFlow<String> = _currentSessionId.asStateFlow()

    /**
     * 浏览器直播卡会话控制器（P1-3b 拆出，实现见 [BrowserLiveSessionController]）。
     * 冻结期新规：新能力一律照此模式走独立 delegate，回本类加字段视同破坏冻结。
     */
    private val browserLiveController = BrowserLiveSessionController(
        scope = viewModelScope,
        browserFrameStream = browserFrameStream,
        capabilityProvider = ::browserSessionCapability,
        delivery = dependencies.taskArtifactDelivery,
        currentSessionId = _currentSessionId,
        stringContext = ::stringContext,
        isTurnInFlight = { activeChatJob != null },
        stopGeneration = ::stopGeneration,
        feedToolOutput = ::feedToolOutput,
        feedToolError = ::feedToolError,
    )

    /** 本条回复是否走了 JS 动态沙箱（onRunScript 被调过）；每次 sendMessage 重置。 */
    @Volatile
    private var replyUsedSandbox = false

    /** 持久化 JS Runtime（懒加载，复用避免 QuickJsEngine 重复创建开销）。 */
    @Volatile
    private var persistentJsRuntime: JsRuntime? = null

    /** JS eval 互斥锁（QuickJS 非线程安全，需串行化 eval）。 */
    private val jsEvalMutex = Mutex()

    // ── capability.dispatch（JS → CapabilityRegistry 写通路）─────────────────

    /**
     * 写确认状态管理（纯 Kotlin，可单测）：维护「脚本已死，确认不再生效」不变式。
     * pending 弹窗 StateFlow 直接透传给 UI。
     */
    private val writeConfirmationController = WriteConfirmationController()
    val pendingWriteConfirmation: StateFlow<PendingWriteConfirmation?> =
        writeConfirmationController.pending

    /** 系统删除授权请求（复用 [MediaViewModel.DeleteAuthRequest] 与 ChatScreen 既有 launcher）。 */
    private val _deleteAuthRequest = MutableStateFlow<MediaViewModel.DeleteAuthRequest?>(null)
    val deleteAuthRequest: StateFlow<MediaViewModel.DeleteAuthRequest?> = _deleteAuthRequest.asStateFlow()

    /** chat 会话级收藏集合（App 尚无持久化收藏路径，与 Gallery favorite 先例一致）。 */
    private val _favoriteMediaIds = MutableStateFlow<Set<String>>(emptySet())
    val favoriteMediaIds: StateFlow<Set<String>> = _favoriteMediaIds.asStateFlow()

    /** chat 会话级选中集合。 */
    private val _selectedMediaIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedMediaIds: StateFlow<Set<String>> = _selectedMediaIds.asStateFlow()

    /** 卡条选中状态（messageId → 选中卡 index），「就用这张」可用性由 UI 依据该值判断。 */
    private val _gachaSelections = MutableStateFlow<Map<String, Int>>(emptyMap())
    val gachaSelections: StateFlow<Map<String, Int>> = _gachaSelections.asStateFlow()

    /** 正在换一组的卡条消息 id 集合（局部 loading + 防抖）。 */
    private val _gachaRerolling = MutableStateFlow<Set<String>>(emptySet())
    val gachaRerolling: StateFlow<Set<String>> = _gachaRerolling.asStateFlow()

    /** capability.dispatch handler：确认交互走 [WriteConfirmationController]，dispatch 走 CHAT 场景注册表。 */
    private val capabilityDispatchHandler = CapabilityDispatchHandler(
        dispatch = { command ->
            CapabilityRegistry.getInstance()
                .dispatch(command, AgentContext(scene = AgentScene.CHAT), null)
        },
        requestConfirmation = { method, risk, targetCount, previewIds ->
            writeConfirmationController.request(
                method = method,
                risk = risk,
                targetCount = targetCount,
                previewUris = resolvePreviewUris(previewIds),
            )
        },
    )

    /** UI 确认/拒绝入口（ChatScreen 确认框按钮回调）。 */
    fun resolveWriteConfirmation(confirmed: Boolean) =
        writeConfirmationController.resolve(confirmed)

    // ── claude-tunnel chat（AI 工程师 toggle → /v1/claude-chat SSE 流式）──

    private val claudeChatClient = dependencies.claudeChatClient

    /** app_tool_request 采集执行器；null = 未接线，收到请求直接忽略。 */
    private val appToolExecutor = dependencies.appToolExecutor

    /** claude-tunnel sid 持久化；null = 未接线（单测默认），退化为原内存态行为。 */
    private val claudeSidStore = dependencies.claudeSidStore

    /**
     * renderer 跨线程串行化：SSE onEvent 回调线程与 handleAppToolRequest 的 IO 协程会并发
     * renderer.apply。SSE 回调是非 suspend 主流，用 tryLock（失败则直接 apply，回到原竞态水平）；
     * tool result 合成事件持锁短暂，在 IO 协程里 withLock。
     */
    private val rendererMutex = Mutex()

    /** 任务卡落库串行化：SSE 事件串行到达 + 本 Mutex 保证 upsert 顺序与事件顺序一致（防乱序回写）。 */
    private val engineerTaskPersistMutex = Mutex()

    private val _claudeMode = MutableStateFlow(false)
    val claudeMode: StateFlow<Boolean> = _claudeMode.asStateFlow()

    /** AI 工程师模式当前账号是否有代码交付权限（ai_engineer_whitelist）。 */
    private val _canDeliverClaude = MutableStateFlow(false)
    val canDeliverClaude: StateFlow<Boolean> = _canDeliverClaude.asStateFlow()

    /** 网关 session id（多轮 --resume 用；网关 session 事件回填）。@Volatile：IO 线程回调写。 */
    @Volatile
    private var claudeSid: String? = null

    /** [claudeSid] 所属 chat 会话（跨会话守卫：他会话残留 sid 不得串用于本会话 resume/deliver）。 */
    @Volatile
    private var claudeSidOwner: String? = null

    /** msgId → 交付按钮状态（内存态；Room 消息经 loadMessages 重放时按 id 回填）。 */
    private val claudeDeliverOverrides = mutableMapOf<String, ClaudeDeliverUi>()

    /** 工程师任务卡内存态：taskId → 最新状态（Room 为持久层，此处为流式期间的 live 覆盖）。 */
    private val _engineerTasks = MutableStateFlow<Map<String, EngineerTaskState>>(emptyMap())
    val engineerTasks: StateFlow<Map<String, EngineerTaskState>> = _engineerTasks.asStateFlow()

    /** 任务卡动作（交付/继续/重试）在途的 taskId 集合（双击防护；UI 据此禁用审批按钮）。 */
    private val _engineerActionInFlight = MutableStateFlow<Set<String>>(emptySet())
    val engineerActionInFlight: StateFlow<Set<String>> = _engineerActionInFlight.asStateFlow()

    /**
     * 组合根注册的云端浏览器能力单例（capability 未注册时 null → 直播卡链路整体静默降级）。
     */
    private fun browserSessionCapability(): BrowserSessionCapability? =
        orchestrator.getCapabilityRegistry().get("browser_session") as? BrowserSessionCapability

    /** 跨会话活动任务计数（任务中心顶栏角标数据源；Room 驱动，进行中判据同 [TaskCenterPartition.isActive]）。 */
    val activeEngineerTaskCount: StateFlow<Int> =
        chatMessageDao.getTaskCardMessages()
            .map { messages ->
                messages.count { entity ->
                    parseEngineerTaskState(entity.metadata)
                        ?.let { task -> TaskCenterPartition.isActive(task) } == true
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    /** 当前回合活动任务（sendClaudeMessage 提交时置位，回合结束清空）。 */
    @Volatile
    private var activeEngineerTaskId: String? = null

    /** 当前 claude 回合协程（任务卡「停止」取消对象；finally compare-and-clear 同 [activeEngineerTaskId]）。 */
    @Volatile
    private var activeClaudeJob: Job? = null

    /** 当前主聊天回合协程（输入区「停止生成」取消对象；finally compare-and-clear 同 [activeClaudeJob]）。 */
    @Volatile
    private var activeChatJob: Job? = null

    /** 登记可停止的主聊天回合协程：sendMessage / sendImageWithIntent / sendImageMessage 共用。 */
    private fun launchChatRound(block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) {
        // 新回合开始：flush 上个 turn 结束留下的宽限期 close（立即判定，防桥接单会话
        // 席位被宽限期会话占住导致本回合 browser_open 撞 session_busy）
        browserLiveController.flushBrowserSettleCloses()
        activeChatJob = viewModelScope.launch {
            val selfJob = coroutineContext[Job]
            try {
                block()
            } finally {
                if (activeChatJob === selfJob) activeChatJob = null
            }
        }
    }

    /**
     * 输入区「停止生成」：取消当前进行中的生成回合。主聊天（含图片理解/以图搜图）取消
     * [activeChatJob]（取消经协程级联中断底层 HTTP 流）；claude 工程师回合委托任务卡
     * 既有停止语义（裁决 ABANDONED + 断 SSE），无任务 ID 时兜底取消 [activeClaudeJob]。
     * 点击后立即释放输入处理态；退出工程师模式复用本入口。
     */
    fun stopGeneration() {
        val claudeTaskId = activeEngineerTaskId
        when {
            activeChatJob != null -> activeChatJob?.cancel()
            claudeTaskId != null -> stopEngineerTask(claudeTaskId)
            activeClaudeJob != null -> activeClaudeJob?.cancel()
        }
        _isProcessing.value = false
    }

    /**
     * 进入 AI 工程师模式：有持久化上下文且所属 chat 会话仍在 → 切回该会话并恢复 sid
     * （transcript + agent 上下文双连续）；否则新建独立会话（claude-tunnel 上下文独立）。
     */
    fun enterClaudeMode() {
        if (_claudeMode.value) return
        _claudeMode.value = true
        _serverAuthToken.value.takeIf { it.isNotBlank() }?.let { refreshClaudeAvailability(it) }
        claudeDeliverOverrides.clear()
        val saved = claudeSidStore?.load()
        if (saved == null) {
            claudeSid = null
            claudeSidOwner = null
            newSession()
            return
        }
        val (chatSessionId, sid) = saved
        viewModelScope.launch {
            if (chatSessionDao.getSession(chatSessionId) != null) {
                claudeSid = sid
                claudeSidOwner = chatSessionId
                switchSession(chatSessionId)
            } else {
                // 所属会话已被删除：清残留记录，按全新会话处理
                claudeSidStore?.clear()
                claudeSid = null
                claudeSidOwner = null
                newSession()
            }
        }
    }

    fun exitClaudeMode() {
        stopGeneration()
        _claudeMode.value = false
    }

    /**
     * claude 模式下的用户消息：走 [ClaudeChatClient.chat] SSE 流式。
     * 事件经 [ClaudeAgentRenderer] 折叠成 agent 气泡（文本流式 + 步骤 + 文件改动）；
     * done 后落 Room（metadata 带 claude_agent_state，跨重载保留）；交付审批由 TASK_CARD 任务卡承载。
     * @param actionInFlightTaskId 任务卡动作（继续/重试）来源卡 id：回合结束（finally）释放其在途标记。
     * @param resumeSid 任务中心跨会话动作传入的卡片 sid（经网关 pattern 校验后才采纳）：
     *   VM 级 claudeSid 属于其他会话时的显式 resume 通道，防串会话续跑。
     */
    fun sendClaudeMessage(text: String, actionInFlightTaskId: String? = null, resumeSid: String? = null) {
        if (text.isBlank()) {
            // 携带在途标记的空调用：立即释放（正常路径由回合 finally 释放）
            actionInFlightTaskId?.let { id ->
                _engineerActionInFlight.update { inFlight -> inFlight - id }
            }
            return
        }
        activeClaudeJob = viewModelScope.launch {
            val selfJob = coroutineContext[Job]
            val sessionId = _currentSessionId.value
            // 提升到 try 外：finally 做 compare-and-clear，防旧回合误清新回合的活动卡
            var taskId: String? = null
            try {
                ensureSessionExists(sessionId)
                conversationStore.appendUser(sessionId, text)
                chatSessionDao.touchSession(sessionId)

                val token = _serverAuthToken.value
                if (token.isBlank()) {
                    insertAgentMessage(sessionId, stringContext().getString(R.string.claude_login_required), "error")
                    _showRegistrationSheet.value = true
                    return@launch
                }

                _isProcessing.value = true
                // 提交即登记任务卡（spec：每次 claude-chat 提交 = 一张任务卡）
                val roundTaskId = "task_" + UUID.randomUUID().toString()
                taskId = roundTaskId
                val initialTask = EngineerTaskReducer.initial(roundTaskId, text, System.currentTimeMillis())
                activeEngineerTaskId = roundTaskId
                _engineerTasks.update { tasks -> tasks + (roundTaskId to initialTask) }
                engineerTaskPersistMutex.withLock { persistEngineerTask(sessionId, initialTask) }
                val renderer = ClaudeAgentRenderer()
                val streamingId = "claude_streaming_${System.currentTimeMillis()}"
                _streamingMessage.value = ChatMessageUi(
                    id = streamingId,
                    type = ChatMessageType.TEXT,
                    role = ModelInputRole.ASSISTANT,
                    content = "",
                    modelUsed = currentModelLabel(),
                    isStreaming = true,
                    isThinking = true,
                    claudeAgent = ClaudeAgentState(),
                )
                // sid 归属守卫：内存 sid 仅当属于本次发送会话才可用（切会话/任务中心跨会话动作后
                // 防串会话 --resume）；否则按 store 单槽恢复（仅当记录属于当前会话），
                // 再回落显式 resumeSid（任务中心跨会话动作传卡片 sid）。
                if (claudeSidOwner != sessionId) {
                    claudeSid = null
                    claudeSidOwner = null
                }
                if (claudeSid == null) {
                    claudeSid = claudeSidStore?.load()?.takeIf { it.first == sessionId }?.second
                    if (claudeSid != null) claudeSidOwner = sessionId
                }
                if (claudeSid == null && resumeSid != null && EngineerTaskSid.isGatewaySid(resumeSid)) {
                    // 网关有效 resume 不下发 session 事件（见下方 Session 分支注释），本地先登记归属
                    claudeSid = resumeSid
                    claudeSidOwner = sessionId
                    claudeSidStore?.save(sessionId, resumeSid)
                }
                // SSE 回调是非 suspend 主流：tryLock 与 IO 协程的合成 ToolResult 串行，
                // 拿不到锁则直接 apply（事件不能丢，竞态概率极低）
                fun applyToRenderer(ev: ClaudeEvent) {
                    val locked = rendererMutex.tryLock()
                    try {
                        renderer.apply(ev)
                        _streamingMessage.update { cur ->
                            cur?.copy(claudeAgent = renderer.state, isThinking = false)
                        }
                    } finally {
                        if (locked) rendererMutex.unlock()
                    }
                }
                val result = claudeChatClient.chat(token, text, claudeSid) { event ->
                    onClaudeEventForTask(sessionId, event, renderer.state.text)
                    when (event) {
                        is ClaudeEvent.Session -> Logger.i(TAG, "claude evt: Session sid=${event.sid}")
                        is ClaudeEvent.ToolUse -> Logger.i(
                            TAG,
                            "claude evt: ToolUse tool=${event.tool} detail=${ClaudeAgentRenderer.briefInput(event.tool, event.input)}",
                        )
                        is ClaudeEvent.FileChange -> Logger.i(TAG, "claude evt: FileChange ${event.action} ${event.path}")
                        is ClaudeEvent.ToolResult -> Logger.i(TAG, "claude evt: ToolResult ok=${event.ok}")
                        is ClaudeEvent.Error -> Logger.i(TAG, "claude evt: Error ${event.message}")
                        is ClaudeEvent.Done -> Logger.i(TAG, "claude evt: Done")
                        is ClaudeEvent.Cost -> Logger.i(TAG, "claude evt: Cost turns=${event.turns}")
                        is ClaudeEvent.AssistantText -> Unit
                        is ClaudeEvent.AppToolRequest -> Unit
                    }
                    when (event) {
                        // 网关 sid = 12 位 hex（workdir/deliver key，uuid4().hex[:12]）；
                        // claude stream-json init 也带一条 session（带连字符 UUID，仅网关内部 --resume 用），忽略。
                        // 有效 resume 时网关不下发 session 事件，该判断天然跳过；
                        // 网关侧轮换（workdir 被清后重新签发）时新 sid 直接覆盖并持久化，自愈失忆。
                        is ClaudeEvent.Session -> if (event.sid.matches(GATEWAY_SID_PATTERN)) {
                            claudeSid = event.sid
                            claudeSidOwner = sessionId
                            claudeSidStore?.save(sessionId, event.sid)
                        }
                        is ClaudeEvent.Done, is ClaudeEvent.Cost -> Unit
                        // App 数据采集请求。合成 ToolUse 步骤（复用步骤气泡折叠），
                        // 后台执行采集 + postToolResult 回传，完成后合成 ToolResult 收尾。
                        is ClaudeEvent.AppToolRequest -> {
                            applyToRenderer(ClaudeEvent.ToolUse(event.tool, event.args))
                            handleAppToolRequest(event.requestId, event.tool, event.args, renderer)
                        }
                        else -> applyToRenderer(event)
                    }
                }
                _streamingMessage.value = null
                result.fold(
                    onSuccess = { persistClaudeBubble(sessionId, renderer.state) },
                    onFailure = { e ->
                        // 401 = token 被其他设备登录轮换/账号停用：引导重新登录（对齐空 token 分支），
                        // 不再裸报「推理出错：HTTP 401」
                        val unauthorized = e is ClaudeUnauthorizedException
                        val failureText = if (unauthorized) {
                            stringContext().getString(R.string.chat_session_expired_relogin)
                        } else {
                            stringContext().getString(
                                R.string.chat_inference_error,
                                e.message ?: stringContext().getString(R.string.chat_unknown_error),
                            )
                        }
                        markActiveEngineerTaskFailed(sessionId, if (unauthorized) failureText else e.message)
                        if (unauthorized) _showRegistrationSheet.value = true
                        insertAgentMessage(sessionId, failureText, "error")
                    },
                )
            } catch (e: CancellationException) {
                // 主动停止（stopEngineerTask 取消本回合）：静默收场不产「推理失败」气泡；
                // 任务卡已由 stop 侧裁决 ABANDONED，markActiveEngineerTaskFailed 的 RUNNING 守卫亦不覆盖
                _streamingMessage.value = null
                throw e
            } catch (e: Exception) {
                Logger.e(TAG, "sendClaudeMessage failed", e)
                markActiveEngineerTaskFailed(sessionId, e.message)
                _streamingMessage.value = null
            } finally {
                _isProcessing.value = false
                if (activeEngineerTaskId == taskId) activeEngineerTaskId = null
                if (activeClaudeJob === selfJob) activeClaudeJob = null
                actionInFlightTaskId?.let { id ->
                    _engineerActionInFlight.update { inFlight -> inFlight - id }
                }
            }
        }
    }

    /** 执行 App 数据采集并回传；过程经合成 ToolUse/ToolResult 事件入气泡。 */
    @VisibleForTesting
    internal fun handleAppToolRequest(
        requestId: String,
        tool: String,
        args: JSONObject,
        renderer: ClaudeAgentRenderer,
    ) {
        val executor = appToolExecutor ?: return
        val token = _serverAuthToken.value
        viewModelScope.launch(Dispatchers.IO) {
            var ok = true
            val summary = try {
                val appTool = AppTool.fromName(tool)
                    ?: throw IllegalArgumentException("unknown app tool: $tool")
                val payload = executor.execute(appTool, args)
                if (token.isNotBlank()) {
                    claudeChatClient.postToolResult(token, requestId, payload)
                }
                if (payload.optBoolean("empty")) {
                    stringContext().getString(R.string.chat_claude_tool_no_data, payload.optString("reason"))
                } else if (payload.optBoolean("truncated")) {
                    stringContext().getString(R.string.chat_claude_tool_uploaded_truncated, payload.toString().length)
                } else {
                    stringContext().getString(R.string.chat_claude_tool_uploaded, payload.toString().length)
                }
            } catch (e: Exception) {
                ok = false
                Logger.e(TAG, "handleAppToolRequest failed", e)
                if (token.isNotBlank()) {
                    runCatching {
                        claudeChatClient.postToolResult(
                            token, requestId, JSONObject().put("error", e.message ?: "collect failed"),
                        )
                    }
                }
                stringContext().getString(R.string.chat_claude_tool_collect_failed, e.message ?: stringContext().getString(R.string.chat_unknown_error))
            }
            // 与 SSE 回调线程串行（见 applyToRenderer）：合成 ToolResult 持锁短暂
            rendererMutex.withLock {
                renderer.apply(ClaudeEvent.ToolResult(ok = ok, summary = summary))
                _streamingMessage.update { cur -> cur?.copy(claudeAgent = renderer.state) }
            }
        }
    }

    /**
     * 把折叠后的 agent 气泡落 Room（parts-first：Text part + metadata 附加键 claude_agent_state）。
     * loadMessages 重放时由 [parseClaudeAgentState] 还原 [ChatMessageUi.claudeAgent]。
     */
    private suspend fun persistClaudeBubble(sessionId: String, state: ClaudeAgentState) {
        val sid = claudeSid
        Logger.i(
            TAG,
            "persistClaudeBubble: hasFileChange=${state.hasFileChange} claudeSid=$sid steps=${state.steps.size} stepTools=${state.steps.map { it.tool }}",
        )
        val msgId = UUID.randomUUID().toString()
        // 任务卡时代：交付审批收口到 TASK_CARD（审批唯一入口），
        // 新气泡不再登记 claudeDeliverOverrides；confirmClaudeDeliver 仅供 legacy 内存 override 使用。
        conversationStore.commitTurn(
            TurnPresentation(
                turnId = msgId,
                sessionId = sessionId,
                parts = listOf(MessagePart.Text(partId = "p0", markdown = state.text)),
                performance = null,
                metadata = mapOf("claude_agent_state" to state.toJson().toString()),
            ),
            emptyList(),
        )
    }

    /** 任务卡 upsert（REPLACE 同 id 重插，对齐 gacha metadata 覆写先例）；timestamp 恒为 startedAtMs，卡片锚定提交位置。 */
    private suspend fun persistEngineerTask(sessionId: String, state: EngineerTaskState) {
        // 展示层 overlay 的持久化失败不应中止推理（launch 内异常直接崩溃，故就地吞掉只记日志）
        runCatching {
            conversationStore.commitTurn(
                TurnPresentation(
                    turnId = state.taskId,
                    sessionId = sessionId,
                    parts = listOf(
                        MessagePart.TaskCard(
                            partId = "p0",
                            toolCallId = state.taskId,
                            state = state.status.toToolPartState(),
                            task = state,
                        ),
                    ),
                    performance = null,
                    timestamp = state.startedAtMs,
                ),
                emptyList(),
            )
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Logger.e(TAG, "persistEngineerTask failed taskId=${state.taskId}", e)
        }
    }

    /** SSE 事件 → 任务卡状态机；结构性事件才落库（文本 delta 不触发 Room churn）。 */
    private fun onClaudeEventForTask(sessionId: String, event: ClaudeEvent, finalText: String) {
        val taskId = activeEngineerTaskId ?: return
        val current = _engineerTasks.value[taskId] ?: return
        var next = EngineerTaskReducer.reduce(current, event, canDeliverClaude.value, System.currentTimeMillis())
        if (event is ClaudeEvent.Done && !event.truncated) {
            next = next.copy(resultSummary = EngineerTaskReducer.summarize(finalText))
        }
        if (next == current) return
        _engineerTasks.update { tasks -> tasks + (taskId to next) }
        if (EngineerTaskReducer.isStructural(event)) {
            viewModelScope.launch { engineerTaskPersistMutex.withLock { persistEngineerTask(sessionId, next) } }
        }
    }

    /** SSE 断连/失败：任务卡 terminal 化（P1 在场态 = FAILED；P3 回联时改「后台运行中」）。 */
    private fun markActiveEngineerTaskFailed(sessionId: String, message: String?) {
        val taskId = activeEngineerTaskId ?: return
        val current = _engineerTasks.value[taskId] ?: return
        // 断连语义只裁决「还在跑」的卡：COMPLETED/AWAITING_CONTINUE/FAILED 不被二次裁决
        // （否则 catch 路径会把 AWAITING_CONTINUE 打成 FAILED，吞掉「继续」affordance）
        if (current.status != EngineerTaskStatus.RUNNING) return
        val next = EngineerTaskReducer.reduce(
            current,
            ClaudeEvent.Error(message ?: "connection lost"),
            canDeliver = false,
            nowMs = System.currentTimeMillis(),
        )
        _engineerTasks.update { tasks -> tasks + (taskId to next) }
        viewModelScope.launch { engineerTaskPersistMutex.withLock { persistEngineerTask(sessionId, next) } }
    }

    /**
     * 截断后「继续」：用当前 session 的 sid 发"继续"（[sendClaudeMessage] 复用 --resume）。
     * 注：继续的是本会话最新 sid，与具体气泡无关（一会话一 sid）。
     */
    fun continueClaude() {
        sendClaudeMessage(stringContext().getString(R.string.chat_claude_continue))
    }

    /** 审批动作回填 + 落库（US-9：同一决策点只审批一次，reducer 内幂等）。sessionId 由调用方在动作入口捕获，防异步回包时用户已切会话。 */
    private fun resolveEngineerTask(
        sessionId: String,
        taskId: String,
        resolution: EngineerTaskResolution,
        deliverBranch: String? = null,
    ) {
        val current = _engineerTasks.value[taskId] ?: return
        val next = EngineerTaskReducer.resolved(current, resolution, System.currentTimeMillis(), deliverBranch)
        if (next == current) return
        _engineerTasks.update { tasks -> tasks + (taskId to next) }
        viewModelScope.launch {
            engineerTaskPersistMutex.withLock { persistEngineerTask(sessionId, next) }
        }
    }

    /** 任务卡「继续」：旧卡回填已继续 + 同 sid 续跑（新回合新卡，语义同气泡按钮）。resumeSid 见 [sendClaudeMessage]。 */
    fun continueEngineerTask(taskId: String, resumeSid: String? = null) {
        if (_isProcessing.value) return
        // 双击防护：在途标记跨帧存活（sendClaudeMessage 的 launch 异步置位 _isProcessing，
        // 同帧 try/finally 移除会留空窗），由新回合 finally 释放
        if (taskId in _engineerActionInFlight.value) return
        resolveEngineerTask(_currentSessionId.value, taskId, EngineerTaskResolution.CONTINUED)
        _engineerActionInFlight.update { inFlight -> inFlight + taskId }
        sendClaudeMessage(
            stringContext().getString(R.string.chat_claude_continue),
            actionInFlightTaskId = taskId,
            resumeSid = resumeSid,
        )
    }

    /** 任务卡「到此为止」。sessionId 显式传入时按该会话落库（任务中心跨会话动作），缺省取当前会话。 */
    fun abandonEngineerTask(taskId: String, sessionId: String? = null) {
        if (_isProcessing.value) return
        resolveEngineerTask(sessionId ?: _currentSessionId.value, taskId, EngineerTaskResolution.ABANDONED)
    }

    /** 任务卡「暂不」交付。sessionId 语义同 [abandonEngineerTask]。 */
    fun skipEngineerDeliver(taskId: String, sessionId: String? = null) {
        if (_isProcessing.value) return
        resolveEngineerTask(sessionId ?: _currentSessionId.value, taskId, EngineerTaskResolution.DELIVER_SKIPPED)
    }

    /** 任务卡「重试」：重发原消息（新任务卡，不覆盖旧卡，US-11）。resumeSid 见 [sendClaudeMessage]。 */
    fun retryEngineerTask(taskId: String, resumeSid: String? = null) {
        if (_isProcessing.value) return
        val source = _engineerTasks.value[taskId]?.sourceText?.takeIf { text -> text.isNotBlank() } ?: return
        // 双击防护同 continueEngineerTask：在途标记由新回合 finally 释放
        if (taskId in _engineerActionInFlight.value) return
        _engineerActionInFlight.update { inFlight -> inFlight + taskId }
        sendClaudeMessage(source, actionInFlightTaskId = taskId, resumeSid = resumeSid)
    }

    /**
     * 任务卡「停止任务」（仅 RUNNING 态可停）。
     * 裁决 ABANDONED 后取消本回合 SSE 协程——[ClaudeChatClient.chat] 已挂 invokeOnCompletion{call.cancel}，
     * 取消即断流；取消经重抛的 CancellationException 穿透到 sendClaudeMessage 的静默分支，
     * 不产「推理失败」气泡。既知 P1 语义：本地取消，网关侧运行成孤儿；停止时半截流式气泡丢弃不落库。
     */
    fun stopEngineerTask(taskId: String) {
        val task = _engineerTasks.value[taskId] ?: return
        if (task.status != EngineerTaskStatus.RUNNING) return
        resolveEngineerTask(_currentSessionId.value, taskId, EngineerTaskResolution.ABANDONED)
        if (activeEngineerTaskId == taskId) {
            activeClaudeJob?.cancel()
            _isProcessing.value = false
        }
    }

    /** 任务卡「交付 push」：复用 ClaudeChatClient.deliver；失败保持 AWAITING_DELIVER 可重试。sessionId 语义同 [abandonEngineerTask]。 */
    fun deliverEngineerTask(taskId: String, sessionId: String? = null) {
        if (_isProcessing.value) return
        val targetSessionId = sessionId ?: _currentSessionId.value
        // 状态门控：仅 AWAITING_DELIVER 可交付，防 COMPLETED 卡被代码层重复交付
        val task = _engineerTasks.value[taskId]
            ?.takeIf { candidate -> candidate.status == EngineerTaskStatus.AWAITING_DELIVER }
            ?: return
        // 消费端校验+归属守卫（reducer 冻结面不动）：claude init 的 UUID session 事件每回合都会
        // 经 reducer last-wins 覆盖 task.sid，而网关 /deliver 只认 12-hex sid；
        // 回落 VM 级 claudeSid 仅当其归属目标会话（跨会话残留 sid 不得串用）。
        val sid = EngineerTaskSid.chooseActionSid(
            taskSid = task.sid,
            vmSid = claudeSid,
            vmSidOwner = claudeSidOwner,
            targetSessionId = targetSessionId,
        ) ?: run {
            // 无法定位 sid（跨会话且卡片 sid 被 UUID 覆盖）：错误摘要上卡、保持待审批，
            // 引导回原会话交付（防静默失败，按钮失灵零反馈）
            markEngineerTaskDeliverError(
                targetSessionId,
                taskId,
                stringContext().getString(R.string.chat_task_deliver_sid_unavailable),
            )
            return
        }
        // 双击防护：taskId 级 in-flight，回包/早退必移除（finally 覆盖 token 缺失路径）
        if (taskId in _engineerActionInFlight.value) return
        _engineerActionInFlight.update { inFlight -> inFlight + taskId }
        viewModelScope.launch {
            try {
                val token = _serverAuthToken.value
                if (token.isBlank()) return@launch
                claudeChatClient.deliver(token, sid, "push").fold(
                    onSuccess = { json ->
                        val branch = json.optString("branch")
                        if (json.optBoolean("ok", false) && branch.isNotBlank()) {
                            resolveEngineerTask(targetSessionId, taskId, EngineerTaskResolution.DELIVERED, branch)
                        } else {
                            markEngineerTaskDeliverError(targetSessionId, taskId, json.optString("error"))
                        }
                    },
                    onFailure = { error ->
                        val detail = if (error is ClaudeUnauthorizedException) {
                            stringContext().getString(R.string.chat_session_expired_relogin)
                        } else {
                            error.message
                        }
                        markEngineerTaskDeliverError(targetSessionId, taskId, detail)
                    },
                )
            } finally {
                _engineerActionInFlight.update { inFlight -> inFlight - taskId }
            }
        }
    }

    /** 交付失败：保持待审批态，错误摘要上卡（可重试，对齐 confirmClaudeDeliver pending 恢复语义）。 */
    private fun markEngineerTaskDeliverError(sessionId: String, taskId: String, message: String?) {
        val current = _engineerTasks.value[taskId] ?: return
        // 晚到的失败回包不写已裁决卡（与 resolved 幂等对称）
        if (current.resolution != null) return
        val next = current.copy(
            errorSummary = stringContext().getString(R.string.claude_deliver_failed, message ?: ""),
            updatedAtMs = System.currentTimeMillis(),
        )
        _engineerTasks.update { tasks -> tasks + (taskId to next) }
        viewModelScope.launch {
            engineerTaskPersistMutex.withLock { persistEngineerTask(sessionId, next) }
        }
    }

    /**
     * 任务中心跨会话动作前置：内存态无该卡时从 Room 补种（suspend，调用方须 await 后再动作），
     * 防跨会话操作时 resolve/retry 因 map 未加载而空转。已存在（含 live 覆盖）时不触碰。
     */
    private suspend fun primeEngineerTask(taskId: String) {
        if (_engineerTasks.value.containsKey(taskId)) return
        val entity = chatMessageDao.getMessageById(taskId) ?: return
        val task = parseEngineerTaskState(entity.metadata) ?: return
        _engineerTasks.update { tasks ->
            if (tasks.containsKey(taskId)) tasks else tasks + (taskId to task)
        }
    }

    /** 任务中心「交付 push」：跨会话安全（prime 补种 + 显式 sessionId 落库），页内完成不跳转。 */
    fun deliverEngineerTaskFromCenter(sessionId: String, taskId: String) {
        viewModelScope.launch {
            primeEngineerTask(taskId)
            deliverEngineerTask(taskId, sessionId)
        }
    }

    /** 任务中心「暂不」交付：跨会话安全，页内完成不跳转。 */
    fun skipEngineerDeliverFromCenter(sessionId: String, taskId: String) {
        viewModelScope.launch {
            primeEngineerTask(taskId)
            skipEngineerDeliver(taskId, sessionId)
        }
    }

    /** 任务中心「到此为止」：跨会话安全，页内完成不跳转。 */
    fun abandonEngineerTaskFromCenter(sessionId: String, taskId: String) {
        viewModelScope.launch {
            primeEngineerTask(taskId)
            abandonEngineerTask(taskId, sessionId)
        }
    }

    /**
     * 任务中心「继续」：切到任务所属会话后同 sid 续跑（新回合新卡）。
     * 发送依赖当前会话上下文，故跨会话时先 switchSession；卡片自带合规 sid 经 resumeSid 显式续跑
     * （VM 级 claudeSid 属于其他会话时不得串用）；UI 层随后应返回 chat 观察新回合。
     */
    fun continueEngineerTaskFromCenter(sessionId: String, taskId: String) {
        viewModelScope.launch {
            primeEngineerTask(taskId)
            val cardSid = _engineerTasks.value[taskId]?.sid
            if (_currentSessionId.value != sessionId) switchSession(sessionId)
            continueEngineerTask(taskId, resumeSid = cardSid)
        }
    }

    /** 任务中心「重试」：切到任务所属会话后重发原消息（新卡，不覆盖旧卡，US-11）；resumeSid 语义同 [continueEngineerTaskFromCenter]；UI 层随后应返回 chat。 */
    fun retryEngineerTaskFromCenter(sessionId: String, taskId: String) {
        viewModelScope.launch {
            primeEngineerTask(taskId)
            val cardSid = _engineerTasks.value[taskId]?.sid
            if (_currentSessionId.value != sessionId) switchSession(sessionId)
            retryEngineerTask(taskId, resumeSid = cardSid)
        }
    }

    /**
     * 交付当前气泡对应 session 的改动：POST /v1/claude-deliver → 网关 push claude-chat/<sid>。
     * 结果回填气泡；gateway MVP 仅 push（pr/auto 二期）。
     */
    fun confirmClaudeDeliver(messageId: String, mode: String = "push") {
        val ov = claudeDeliverOverrides[messageId]
        Logger.i(TAG, "confirmClaudeDeliver: msgId=$messageId mode=$mode ov=${ov?.sid}/${ov?.pending}")
        if (ov == null) return
        val sid = ov.sid
        claudeDeliverOverrides[messageId] = ov.copy(pending = false)
        _messages.update { msgs ->
            msgs.map { m -> if (m.id == messageId) m.copy(claudeDeliver = ov.copy(pending = false)) else m }
        }
        viewModelScope.launch {
            val token = _serverAuthToken.value
            if (token.isBlank()) {
                Logger.w(TAG, "confirmClaudeDeliver: token blank, abort")
                return@launch
            }
            val t0 = System.currentTimeMillis()
            Logger.i(TAG, "confirmClaudeDeliver: calling deliver sid=$sid ...")
            val result = claudeChatClient.deliver(token, sid, mode)
            Logger.i(TAG, "confirmClaudeDeliver: deliver returned in ${System.currentTimeMillis() - t0}ms isSuccess=${result.isSuccess}")
            val extra = result.fold(
                onSuccess = { json ->
                    Logger.i(TAG, "confirmClaudeDeliver: response=$json")
                    val branch = json.optString("branch")
                    if (json.optBoolean("ok", false) && branch.isNotBlank()) {
                        stringContext().getString(R.string.claude_deliver_done, branch)
                    } else {
                        stringContext().getString(R.string.claude_deliver_failed, json.optString("error"))
                    }
                },
                onFailure = { e ->
                    Logger.w(TAG, "confirmClaudeDeliver: failure ${e.javaClass.simpleName}: ${e.message}")
                    val detail = if (e is ClaudeUnauthorizedException) {
                        stringContext().getString(R.string.chat_session_expired_relogin)
                    } else {
                        e.message ?: ""
                    }
                    stringContext().getString(R.string.claude_deliver_failed, detail)
                },
            )
            // 成功（ok+branch）才隐藏交付按钮；失败则恢复 pending=true，允许重试
            // （之前点一次失败按钮就永久消失，无法重试）。
            val delivered = result.isSuccess &&
                result.getOrNull()?.optBoolean("ok", false) == true &&
                !result.getOrNull()?.optString("branch").isNullOrBlank()
            claudeDeliverOverrides[messageId] = ov.copy(pending = !delivered)
            _messages.update { msgs ->
                val updated = msgs.map { m ->
                    if (m.id == messageId) {
                        val st = m.claudeAgent
                        val merged = if (st == null) ClaudeAgentState(text = extra) else st.copy(text = st.text + "\n" + extra)
                        m.copy(claudeAgent = merged, claudeDeliver = ov.copy(pending = !delivered))
                    } else {
                        m
                    }
                }
                Logger.i(TAG, "confirmClaudeDeliver: delivered=$delivered pending=${!delivered} extra='$extra'")
                updated
            }
        }
    }

    fun consumeDeleteAuthRequest() {
        _deleteAuthRequest.value = null
    }

    /**
     * 把确认预览的媒体 id 解析为缩略图 URI（供确认框网格展示）。
     * 解析失败（id 失效/媒体已删）返回空列表，确认框退化为纯文本。
     */
    private suspend fun resolvePreviewUris(previewIds: List<String>): List<String> {
        val idSet = previewIds.mapNotNull { it.toLongOrNull() }.toSet()
        if (idSet.isEmpty()) return emptyList()
        // 统一 id→uri 真源（DAO + 合成回退），不再全库加载过滤
        return idSet.mapNotNull { id ->
            runCatching { mediaRepository.resolveMediaUri(id) }
                .getOrElse { if (it is CancellationException) throw it else null }
        }
    }

    /** session -> 上一轮搜索全量命中（供 in-set 细化）。 */
    private val lastResultAssets = mutableMapOf<String, List<MediaAsset>>()

    /** session -> 最近搜索快照（多轮对话指代用）。 */
    private val sessionSearchSnapshots = mutableMapOf<String, MutableList<SearchResultSnapshot>>()

    /** 当前会话最近一条用户图片消息的持久化 URI，供 ai_optimize 指代「这张照片】。 */
    private val _lastUserImageUri = MutableStateFlow<String?>(null)

    private val orchestrator = AgentOrchestrator.getInstance()

    private val _messages = MutableStateFlow<List<ChatMessageUi>>(emptyList())
    val messages: StateFlow<List<ChatMessageUi>> = _messages.asStateFlow()

    /**
     * 当前正在流式生成的 AI 消息（未落库），用于实时展示 token。
     */
    private val _streamingMessage = MutableStateFlow<ChatMessageUi?>(null)
    val streamingMessage: StateFlow<ChatMessageUi?> = _streamingMessage.asStateFlow()

    /**
     * OpenUI 流式预览：服务端 openui_delta 帧的 program 前缀。瞬态内存轨（不落 Room），StateFlow 天然
     * conflate 防帧积压；正式 OpenUiCard 帧落库后/回合终止时清空。
     */
    private val _openUiStreamProgram = MutableStateFlow<String?>(null)
    val openUiStreamProgram: StateFlow<String?> = _openUiStreamProgram.asStateFlow()

    /**
     * 轮内预览轨 latch——本轮 TextSnapshot 已改道程序
     * 预览后，后续快照同路（防前缀误判/中段抖动来回切）；RoundStarted / ToolCallStarted
     * 复位。快照仅随 RoundStarted 之后到达（Koog onLLMStreamingStarting 每轮先发），
     * 上一轮残留 latch 必先经复位消费，无需回合级防御清零。
     */
    private var openUiPreviewRound = false

    /**
     * 本地程序预览写入节流器：镜像 server OpenUiContentStreamTracker
     * 48 字符/80ms 粒度压低 TextSnapshot 帧直写预览轨的频率（低端机流式预览 OOM 修复）；
     * 收尾 flushTail 保尾帧（判定/清空针对最新完整文本）。
     * 冻结违反登记：本批次第 2 个字段（同 openUiPreviewRound 批次，任务卡指令优先；
     * _pendingNonCardTool 为批次前存量）。
     * 遗留 streaming delegate 拆分时收编。
     */
    private val openUiPreviewThrottle = OpenUiPreviewStreamThrottle()

    private val pacingController = StreamingPacingController(
        scope = viewModelScope,
        onPaced = { text, cursor ->
            _streamingMessage.update { current ->
                current?.copy(content = text, showCursor = cursor)
            }
        }
    )

    /** 引擎事件 → 块级三段式事件的翻译器（一次 sendMessage = 一个 turn，流式起点 reset）。 */
    private val turnAdapter = ChatStreamTurnAdapter()

    /** turn parts 快照装配器（占位契约 / 原位填充 / DONE 不可变，语义见类注释）。 */
    private val turnReducer = TurnPartsReducer()

    /**
     * 流式 turn 内进行中的**非卡片**工具名（draw_chart/render_html 有类型化占位 part
     * 承载进度，非卡片工具无 part 承载，由本状态合成工具状态 item 渲染，拍平展示）。
     * 生命周期：ToolCallStarted 置位（卡片工具归 null 让位占位 part）→ 下一个 TextSnapshot
     * 或流式结束（sendMessage finally）清除。瞬态，不落库。
     */
    private val _pendingNonCardTool = MutableStateFlow<String?>(null)
    val pendingNonCardTool: StateFlow<String?> = _pendingNonCardTool.asStateFlow()

    /**
     * M2 turn 装配入口：引擎事件经 [turnAdapter] 翻译为块级三段式事件，由 [turnReducer]
     * 拼装 parts 快照并挂到流式占位消息。瞬态内存轨——M2 期 UI 渲染仍读 legacy content
     * （占位 parts 不可见），本管线为 M4 渲染切换打底；流式消息不落 Room。
     *
     * 线程收口（M2 审查修复）：onEvent 实际运行在 orchestrator 调度器，adapter/reducer
     * 是单线程契约——全部访问漏斗到 Main.immediate（launch 保 FIFO 事件序）。
     */
    private fun feedTurn(event: ChatStreamEvent) {
        viewModelScope.launch(Dispatchers.Main.immediate) {
            turnAdapter.onEvent(event).forEach { turnEvent -> turnReducer.apply(turnEvent) }
            _streamingMessage.update { current -> current?.copy(parts = turnReducer.parts) }
        }
    }

    /**
     * M2 工具产物回填：能力执行点（图卡/HTML 卡落库处）把最终 part 喂给装配器——
     * 同名 in-flight 占位则原位填充（位置锚定）；无同名 pending 时降级关联任意在途调用
     * （脚本直出图卡：run_gallery_script 的产物本无占位，reducer 走 append 分支落尾部）；
     * 无任何在途调用（非流式回合，如 /chart 冒烟直出）则跳过。
     * 产物 partId 与关联的 toolCallId 一致（占位原位替换契约，见 [TurnPartsReducer]）。
     * 线程收口同 [feedTurn]（调用方在 Dispatchers.Default，先切 Main 再触 reducer）。
     */
    private suspend fun feedToolOutput(toolName: String, output: (toolCallId: String) -> MessagePart) {
        withContext(Dispatchers.Main.immediate) {
            val toolCallId = turnReducer.oldestPendingToolCallId(toolName)
                ?: turnReducer.oldestPendingToolCallId()
                ?: return@withContext
            turnReducer.apply(TurnStreamEvent.ToolOutputAvailable(toolCallId, output(toolCallId)))
            _streamingMessage.update { current -> current?.copy(parts = turnReducer.parts) }
        }
    }

    /**
     * 工具失败回填（错误进文档）：占位 part 标 OUTPUT_ERROR + errorText 入
     * [TurnPartsReducer.toolErrors]——**瞬态轨不落库**（持久化错误以 TaskCard 路径为准）。
     * 关联语义与 [feedToolOutput] 相同（同名优先，降级任意在途）；无在途调用则跳过。
     */
    private suspend fun feedToolError(toolName: String, errorText: String) {
        withContext(Dispatchers.Main.immediate) {
            val toolCallId = turnReducer.oldestPendingToolCallId(toolName)
                ?: turnReducer.oldestPendingToolCallId()
                ?: return@withContext
            turnReducer.apply(TurnStreamEvent.ToolOutputError(toolCallId, errorText))
            _streamingMessage.update { current -> current?.copy(parts = turnReducer.parts) }
        }
    }

    /**
     * AI 优化命令触发后需要导航到编辑器的目标 URI。
     */
    private val _pendingAiOptimizeNavigation = MutableStateFlow<String?>(null)
    val pendingAiOptimizeNavigation: StateFlow<String?> = _pendingAiOptimizeNavigation.asStateFlow()

    fun consumeAiOptimizeNavigation() {
        _pendingAiOptimizeNavigation.value = null
    }

    /**
     * 任务卡 live 态的节流视图（ADR-016）：SSE 高频事件不直接驱动全列表重组。
     * onStart 首值直通——裸 sample 的首帧要等首个周期 tick（~500ms），会拖白首次进
     * chat 页的列表（M2 审查回归修复）；首值之后的高频更新仍按周期节流。
     * 终态/审批态不豁免节流：结构性事件本就落库，_messages（未节流）同步驱动重算。
     */
    @VisibleForTesting
    internal val throttledEngineerTasks: Flow<Map<String, EngineerTaskState>> =
        _engineerTasks.sample(ENGINEER_TASK_OVERLAY_THROTTLE_MS).onStart { emit(_engineerTasks.value) }

    /**
     * 直播卡 live 态的节流视图：实现已迁 [BrowserLiveSessionController.throttledLiveSessions]，
     * 此为首值直通 + 周期节流语义的转发（UI 调用面不变）。
     */
    @VisibleForTesting
    internal val throttledBrowserLiveSessions: Flow<Map<String, MessagePart.BrowserLive>>
        get() = browserLiveController.throttledLiveSessions

    /**
     * UI 实际展示的消息列表：已持久化消息 + 流式临时消息；TASK_CARD 叠加工程师任务 live 态，
     * BrowserLive part 叠加浏览器直播卡 live 态（同 sessionId 原位覆写，partId 保留占位值）。
     *
     * M2.7 断锚修复：running 直播卡的唯一锚点是流式占位消息（turn 结束即清除），而定格卡要
     * 等兜底 close（宽限 90s）才落库——窗口期内卡片从列表消失、用户无法进卡接管（真机实测）。
     * 为「有 live 态但列表无锚点」的会话合成瞬态占位消息挂列表尾部；Room 定格卡到达后
     * sessionId 进入 anchoredIds，合成消息自动让位（无双显）。
     */
    val displayMessages: StateFlow<List<ChatMessageUi>> =
        combine(
            _messages,
            _streamingMessage,
            throttledEngineerTasks,
            throttledBrowserLiveSessions,
            _openUiStreamProgram,
        ) { messages, streaming, liveTasks, liveBrowser, openUiPreview ->
            val base = if (streaming != null) messages + streaming else messages
            val overlaid = if (liveTasks.isEmpty() && liveBrowser.isEmpty()) {
                base
            } else {
                // ADR-016：live 态挂载迁入 parts overlay——TaskCard part 同 id 原位覆写 +
                // legacy engineerTask 字段自 part 投影（M4 渲染切换前 UI 仍读 legacy，二者同源
                // 防漂移）；非任务卡/无变化消息引用相等原样返回（零分配）。
                base.map { msg -> msg.overlayLiveTaskState(liveTasks).overlayLiveBrowserState(liveBrowser) }
            }
            val anchored = if (liveBrowser.isEmpty()) {
                overlaid
            } else {
                val anchoredIds = overlaid.asSequence()
                    .flatMap { it.parts.asSequence() }
                    .mapNotNull { it.browserSessionIdOrNull() }
                    .toSet()
                overlaid + liveBrowser.values
                    .filter { it.sessionId.isNotBlank() && it.sessionId !in anchoredIds }
                    .map { part ->
                        ChatMessageUi(
                            id = "browser_live_anchor_${part.sessionId}",
                            type = ChatMessageType.TEXT,
                            role = ModelInputRole.ASSISTANT,
                            content = "",
                            parts = listOf(part),
                        )
                    }
            }
            // openui P2 流式预览：合成瞬态消息挂列表尾部（browser_live_anchor 同款先例），
            // ChatScreen 按 OPENUI_STREAM_PREVIEW_ID 分流到 OpenUiStreamingCard 只读预览；
            // 正式卡落库后本预览清空让位（无双显）
            if (openUiPreview.isNullOrBlank()) {
                anchored
            } else {
                anchored + ChatMessageUi(
                    id = OPENUI_STREAM_PREVIEW_ID,
                    type = ChatMessageType.TEXT,
                    role = ModelInputRole.ASSISTANT,
                    content = "",
                    parts = listOf(
                        MessagePart.OpenUiCard(
                            partId = "openui_stream_preview",
                            program = openUiPreview,
                            fallbackSummary = "",
                        ),
                    ),
                )
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _isProcessing = MutableStateFlow(false)
    val isProcessing: StateFlow<Boolean> = _isProcessing.asStateFlow()

    private val _currentModel = MutableStateFlow<ChatModelOption>(ChatModelOption.Remote)
    val currentModel: StateFlow<ChatModelOption> = _currentModel.asStateFlow()

    /** chat 可选远程模型项（官方 / 用户自配）。 */
    data class ChatRemoteModel(val id: String, val displayName: String, val remoteConfig: RemoteModelConfig)

    private val officialModel = ChatRemoteModel(
        "official",
        stringContext().getString(R.string.chat_model_official),
        RemoteModelConfig.PICME_SERVER_DEFAULT
    )

    /** 可选模型列表：官方 + 用户自配（已配置 apiKey 的）。 */
    private val _availableModels = MutableStateFlow<List<ChatRemoteModel>>(listOf(officialModel))
    val availableModels: StateFlow<List<ChatRemoteModel>> = _availableModels.asStateFlow()

    /** 当前选中模型 id（默认官方）。 */
    private val _selectedModelId = MutableStateFlow(officialModel.id)
    val selectedModelId: StateFlow<String> = _selectedModelId.asStateFlow()

    /** 当前选中模型。 */
    val selectedModel: ChatRemoteModel
        get() = _availableModels.value.find { it.id == _selectedModelId.value } ?: officialModel

    /**
     * 官方模型注入账户 token（gatewayToken → X-App-Token，走 PoLang Server 账户额度）；
     * 用户自配模型用其 apiKey 直连，无需注入。
     */
    private fun effectiveRemoteConfig(model: ChatRemoteModel): RemoteModelConfig =
        if (model.id == officialModel.id) {
            model.remoteConfig.copy(gatewayToken = _serverAuthToken.value)
        } else {
            model.remoteConfig
        }

    /** 用户是否配了自配 Key（决定是否显示模型切换胶囊）。从设置中心 flow 实时更新。 */
    private val _hasUserKey = MutableStateFlow(false)
    val hasUserKey: StateFlow<Boolean> = _hasUserKey.asStateFlow()

    // ── 访客模式与注册引导 ──────────────────────────────────
    private val _serverAuthToken = MutableStateFlow("")

    /** 访客消息累计数（DataStore 持久，跨会话），驱动渐进式注册引导。 */
    private val _guestMessageCount = MutableStateFlow(0)
    val guestMessageCount: StateFlow<Int> = _guestMessageCount.asStateFlow()

    /** 常驻引导 banner 的会话内关闭标记（不持久化，重启 App 复现以保留提醒）。 */
    private val _guestBannerDismissed = MutableStateFlow(false)

    init {
        dependencies.engineerTaskActionDispatcher?.register { sessionId, task, action ->
            when (action) {
                TaskAction.CONTINUE -> continueEngineerTaskFromCenter(sessionId, task.taskId)
                TaskAction.DELIVER -> deliverEngineerTaskFromCenter(sessionId, task.taskId)
                TaskAction.ABANDON -> abandonEngineerTaskFromCenter(sessionId, task.taskId)
                TaskAction.SKIP_DELIVER -> skipEngineerDeliverFromCenter(sessionId, task.taskId)
                TaskAction.RETRY -> retryEngineerTaskFromCenter(sessionId, task.taskId)
                TaskAction.PAUSE,
                TaskAction.RESUME,
                TaskAction.CANCEL,
                -> Unit
            }
        }
        viewModelScope.launch {
            userSettingsRepository.serverAuthTokenFlow.collect { token ->
                _serverAuthToken.value = token
                if (token.isBlank()) {
                    _canDeliverClaude.value = false
                } else if (_claudeMode.value) {
                    refreshClaudeAvailability(token)
                }
            }
        }
        viewModelScope.launch {
            userSettingsRepository.guestChatMessageCountFlow.collect { count ->
                _guestMessageCount.value = count
            }
        }
        // browser-vnc 直播卡：会话事件出口 + WS 帧/断连事件收集已拆 BrowserLiveSessionController（P1-3b）
        browserLiveController.start()
    }

    private fun refreshClaudeAvailability(token: String) {
        viewModelScope.launch {
            claudeChatClient.engineerAvailability(token)
                .onSuccess { _canDeliverClaude.value = it }
                .onFailure { _canDeliverClaude.value = false }
        }
    }

    /**
     * 按需刷新工程师白名单态（任务中心门控：工程师 Tab 仅白名单可见）。
     * 常态下 [refreshClaudeAvailability] 只在进入工程师模式时触发；任务中心等入口
     * 需要在未进入工程师模式时也拿到白名单位。无 token（访客/未登录）时 no-op，保持隐藏。
     */
    fun ensureClaudeAvailabilityRefreshed() {
        _serverAuthToken.value.takeIf { it.isNotBlank() }?.let { refreshClaudeAvailability(it) }
    }

    /** 远程模式且未注册（无 server token）→ 访客试用，由服务端设备级额度放行。 */
    val isGuestMode: StateFlow<Boolean> = combine(_currentModel, _serverAuthToken) { model, token ->
        model is ChatModelOption.Remote && token.isBlank()
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** 累计达阈值后常驻的可关闭引导 banner（仅 guest 模式）。 */
    val showGuestBanner: StateFlow<Boolean> =
        combine(isGuestMode, _guestMessageCount, _guestBannerDismissed) { guest, count, dismissed ->
            guest && count >= GUEST_REGISTER_NUDGE_THRESHOLD && !dismissed
        }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun dismissGuestBanner() {
        _guestBannerDismissed.value = true
    }

    private val _showRegistrationSheet = MutableStateFlow(false)
    val showRegistrationSheet: StateFlow<Boolean> = _showRegistrationSheet.asStateFlow()

    fun openRegistrationSheet() {
        _showRegistrationSheet.value = true
    }

    fun dismissRegistrationSheet() {
        _showRegistrationSheet.value = false
    }

    fun sendVerificationCode(email: String, onResult: (Result<Unit>) -> Unit) {
        viewModelScope.launch { authClient.sendVerificationCode(email).also(onResult) }
    }

    fun verifyCode(email: String, code: String, onResult: (Result<*>) -> Unit) {
        viewModelScope.launch {
            val result = authClient.verifyCode(email, code)
            result.onSuccess { auth ->
                userSettingsRepository.updateServerAuth(auth.token, email)
                _showRegistrationSheet.value = false
            }
            onResult(result)
        }
    }

    private val _threads = MutableStateFlow<List<ChatThreadUi>>(emptyList())
    val threads: StateFlow<List<ChatThreadUi>> = _threads.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    /**
     * 过滤后的线程列表
     */
    val filteredThreads: StateFlow<List<ChatThreadUi>> = combine(
        _threads,
        _searchQuery
    ) { threads, query ->
        if (query.isBlank()) threads
        else threads.filter {
            it.title.contains(query, ignoreCase = true) ||
                it.lastMessagePreview.contains(query, ignoreCase = true)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        // 冷启对账：修复缺失/孤儿文件、prune 终态行、重新约束 LRU 容量
        viewModelScope.launch { runCatching { chatImageStore.reconcileColdStart() } }
        // chat ReAct tool 双通道：collect ChatToolService.uiActions → AiOptimize/EditImage
        // 结果图进聊天（横滑卡透出已退役删除）
        viewModelScope.launch {
            ChatToolService.getInstance().uiActions.collect { action ->
                if (action is AgentAction.Success) {
                    when (action.command) {
                        is AgentCommand.AiOptimize -> {
                            handleAgentAction(action, _currentSessionId.value, currentModelLabel())
                        }
                        is AgentCommand.EditImage -> {
                            handleAgentAction(action, _currentSessionId.value, currentModelLabel())
                        }
                        else -> {}
                    }
                }
            }
        }
        // 值域终态 §6.2：web_search 引用 → 当轮 assistant 消息 SourceUrl parts（正文下方
        // chips 行）。通道同 uiActions 先例（ChatToolService 单例流），装配参照
        // ToolOutputAvailable 的直喂 reducer 形态（不经引擎事件流）；source 排序立法
        //（chips 恒在正文下方）由 TurnPartsReducer 保证。viewModelScope = Main.immediate，
        // 与 feedTurn 的 reducer 单线程契约同线。
        viewModelScope.launch {
            ChatToolService.getInstance().webSearchSources.collect { sources ->
                turnReducer.apply(TurnStreamEvent.SourcesAvailable(sources))
                _streamingMessage.update { current -> current?.copy(parts = turnReducer.parts) }
            }
        }
        // adjust_image handler：ChatToolService → ChatImageRenderer.adjustImage → chat 内渲染
        ChatToolService.getInstance().adjustImageHandler = { uri, brightness, contrast, saturation, temperature ->
            val renderer = chatImageRenderer
            if (renderer == null) {
                stringContext().getString(R.string.chat_optimize_unavailable)
            } else {
                val sid = _currentSessionId.value
                val outcome = renderer.adjustImage(uri, brightness, contrast, saturation, temperature, sid)
                Logger.i(TAG, "adjustImage outcome: imageUri=${outcome.imageUri}, explanation=${outcome.explanation}")
                if (outcome.imageUri != null) {
                    insertAgentImageMessage(
                        sessionId = sid,
                        imageUri = outcome.imageUri,
                        modelUsed = currentModelLabel()
                    )
                    outcome.explanation
                } else {
                    outcome.explanation
                }
            }
        }
        // chat 页仅远程：模型选择固定为 Remote（端侧文本 LLM 已移除）
        _currentModel.value = ChatModelOption.Remote
        // 实时监听用户自配 Key：决定是否显示「默认服务器/自配 Key」切换（配 key 后即时刷新）
        viewModelScope.launch {
            // 首次加载时跟随设置中心的选中模型：否则 chat 恒默认官方源，
            // 用户在设置里选了自配 Key 也不会生效（chat 选择是页内独立状态）。
            var restoredFromSettings = false
            try {
                userSettingsRepository.aiAgentRemoteModelConfigsFlow.collect { json ->
                    val userConfigs = RemoteModelConfigs.fromJson(json).configs.filter { cfg -> cfg.isConfigured }
                    val userModels = userConfigs.map { cfg -> ChatRemoteModel(cfg.uniqueKey, cfg.modelId, cfg) }
                    _availableModels.value = listOf(officialModel) + userModels
                    _hasUserKey.value = userModels.isNotEmpty()
                    if (!restoredFromSettings) {
                        restoredFromSettings = true
                        val settingsSelected = userSettingsRepository.aiAgentSelectedRemoteModelFlow.first()
                        if (userModels.any { it.id == settingsSelected }) {
                            _selectedModelId.value = settingsSelected
                            Logger.i(TAG, "chat model restored from settings: $settingsSelected")
                        }
                    }
                    Logger.i(
                        TAG,
                        "availableModels: official + ${userModels.size} user = ${userModels.map { it.displayName }}"
                    )
                }
            } catch (e: Exception) {
                Logger.e(TAG, "Failed to observe remote model configs", e)
            }
        }
        // 从 DataStore 恢复上次选中的会话 ID；校验该会话是否仍存在，不存在则回退 default
        restoreLastSessionId()
        loadMessages()
        loadThreads()
    }

    private fun restoreLastSessionId() {
        viewModelScope.launch {
            try {
                val savedId = userSettingsRepository.chatCurrentSessionIdFlow.first()
                if (savedId.isNotBlank() && savedId != "default") {
                    // 校验会话是否仍存在于数据库（可能已被删除）
                    val exists = chatSessionDao.getSession(savedId) != null
                    val target = if (exists) savedId else "default"
                    if (!exists) {
                        // 会话已被删除，同步修正 DataStore
                        userSettingsRepository.updateChatCurrentSessionId("default")
                    }
                    _currentSessionId.value = target
                    Logger.i(TAG, "Restored last session: $target (saved=$savedId, exists=$exists)")
                }
            } catch (e: Exception) {
                Logger.e(TAG, "Failed to restore last session id", e)
            }
        }
    }

    private fun loadMessages() {
        viewModelScope.launch {
            try {
                legacyArtifactMigration?.migrateBatch()
                _currentSessionId
                    .flatMapLatest { sessionId ->
                        chatMessageDao.getMessagesBySession(sessionId)
                    }
                    .collect { entities ->
                        // toUiModel 每条必经 decodeParts（kotlinx
                        // decode），Room invalidation（任务卡 SSE 高频/测高回写/图卡落库）会触发
                        // 全列表（上限 500）重 decode——挪出主线程防掉帧。仅纯 decode 段下移；
                        // 共享态（claudeDeliverOverrides 普通 mutableMap / engineerTasks /
                        // gacha controller）仍在主线程读写，防数据竞争。
                        // 调度器经 dependencies 显式注入（单测传测试调度器保 runTest 确定性）
                        val decoded = withContext(messageDecodeDispatcher) {
                            entities.map { e -> e.toUiModel() }
                        }
                        val uiMessages = decoded.map { ui ->
                            val deliver = claudeDeliverOverrides[ui.id]
                            if (deliver != null) ui.copy(claudeDeliver = deliver) else ui
                        }
                        _messages.value = uiMessages
                        // 合并语义（非整体重置）：Room 表级 invalidation 重发不能冲掉活动任务的
                        // live entry——同 taskId 取 updatedAtMs 较大者，内存独有 entry 保留。
                        val loadedTasks = uiMessages
                            .mapNotNull { msg -> msg.engineerTask?.let { task -> task.taskId to task } }
                            .toMap()
                        _engineerTasks.update { current ->
                            val merged = loadedTasks.toMutableMap()
                            current.forEach { (taskId, live) ->
                                val fromRoom = merged[taskId]
                                if (fromRoom == null || live.updatedAtMs >= fromRoom.updatedAtMs) {
                                    merged[taskId] = live
                                }
                            }
                            merged
                        }
                        // 回填仍处 pending 的卡条选中态（controller 内存态存活于 ViewModel 重建，选中态不存活）
                        val restored = entities
                            .filter { it.type == OptimizeCandidateGroup.MESSAGE_TYPE }
                            .filter { optimizeGachaController?.hasPending(it.id) == true }
                            .mapNotNull { entity ->
                                OptimizeCandidateGroup.fromJson(entity.metadata)?.let { entity.id to it.recommendedIndex }
                            }
                            .toMap()
                        if (restored.isNotEmpty()) {
                            _gachaSelections.value = _gachaSelections.value + restored
                        }
                    }
            } catch (e: Exception) {
                Logger.e(TAG, "Failed to load messages", e)
            }
        }
    }

    private fun loadThreads() {
        viewModelScope.launch {
            try {
                chatSessionDao.getAllSessions()
                    .collect { sessions ->
                        val threads = sessions.map { session ->
                            val lastMessage = chatMessageDao.getLastMessageForSession(session.sessionId)
                            ChatThreadUi(
                                sessionId = session.sessionId,
                                title = resolveThreadTitle(session),
                                lastMessagePreview = lastMessage?.content?.take(MAX_PREVIEW_LENGTH) ?: "",
                                updatedAt = session.updatedAt,
                                isSelected = session.sessionId == _currentSessionId.value
                            )
                        }
                        _threads.value = threads
                    }
            } catch (e: Exception) {
                Logger.e(TAG, "Failed to load threads", e)
            }
        }
    }

    private fun resolveThreadTitle(session: ChatSessionEntity): String {
        return when {
            session.sessionId == "default" && session.title == "default" -> stringContext().getString(R.string.new_chat)
            session.sessionId == "feishu" -> stringContext().getString(R.string.chat_thread_feishu)
            session.title.isBlank() -> stringContext().getString(R.string.new_chat)
            else -> session.title
        }
    }

    /**
     * 切换当前会话
     */
    fun switchSession(sessionId: String) {
        // 先按旧会话废弃 pending 卡条：launch 体在 _currentSessionId 更新后才可能执行，
        // 必须先把旧 id 捕获下来，否则会误废弃新会话的卡条
        val previousSessionId = _currentSessionId.value
        viewModelScope.launch { discardPendingOptimizeGacha(previousSessionId) }
        _currentSessionId.value = sessionId
        Logger.i(TAG, "Switched to session: $sessionId")
        viewModelScope.launch {
            userSettingsRepository.updateChatCurrentSessionId(sessionId)
        }
    }

    /**
     * 创建新会话并切换过去
     */
    fun newSession() {
        val sessionId = UUID.randomUUID().toString()
        viewModelScope.launch {
            discardPendingOptimizeGacha()
            try {
                chatSessionDao.insertSession(
                    ChatSessionEntity(
                        sessionId = sessionId,
                        title = "New Chat"
                    )
                )
                _currentSessionId.value = sessionId
                Logger.i(TAG, "Created new session: $sessionId")
                userSettingsRepository.updateChatCurrentSessionId(sessionId)
            } catch (e: Exception) {
                Logger.e(TAG, "Failed to create session", e)
            }
        }
    }

    /**
     * 重命名会话
     */
    fun renameSession(sessionId: String, newTitle: String) {
        if (newTitle.isBlank()) return
        viewModelScope.launch {
            try {
                val trimmed = newTitle.trim()
                chatSessionDao.updateTitle(sessionId, trimmed)
                Logger.i(TAG, "Renamed session $sessionId to: $trimmed")
            } catch (e: Exception) {
                Logger.e(TAG, "Failed to rename session", e)
            }
        }
    }

    /**
     * 删除会话及其消息；如果删除的是当前会话，切回 default
     */
    fun deleteSession(sessionId: String) {
        viewModelScope.launch {
            try {
                optimizeGachaController?.discardPending(sessionId)
                chatImageStore.evictForSession(sessionId)
                (context as? PoLangApplication)?.container?.mcpAppArtifactRepository?.deleteSession(sessionId)
                chatMessageDao.deleteAllMessagesBySession(sessionId)
                chatSessionDao.deleteSession(sessionId)
                // 分层记忆 M4 删除传播：Room 长期轨已删，短期轨（Koog 记忆）同步清除，防已删会话记忆泄漏
                runCatching { orchestrator.clearChatMemory(sessionId) }
                    .onFailure { error -> Logger.w(TAG, "Failed to clear session memory: ${error.message}") }
                // 会话级内存缓存同步清理，避免已删会话的搜索结果/快照残留
                lastResultAssets.remove(sessionId)
                sessionSearchSnapshots.remove(sessionId)
                // 云端会话终结传播（会话卫生）：本地会话删除即通知服务端 close
                finishCloudSession(sessionId)
                // 选中态是纯 UI 内存态，会话删除后整体清理，回退到推荐卡高亮即可
                _gachaSelections.value = emptyMap()
                // 删除的是工程师上下文所属会话 → 清掉持久化记录，避免 prefs 残留
                if (claudeSidStore?.load()?.first == sessionId) claudeSidStore?.clear()
                if (claudeSidOwner == sessionId) {
                    claudeSid = null
                    claudeSidOwner = null
                }
                if (_currentSessionId.value == sessionId) {
                    _currentSessionId.value = "default"
                    userSettingsRepository.updateChatCurrentSessionId("default")
                }
                Logger.i(TAG, "Deleted session: $sessionId")
            } catch (e: Exception) {
                Logger.e(TAG, "Failed to delete session", e)
            }
        }
    }

    /**
     * 把指定编辑/优化结果消息保存进相册。成功后消息 imageUri 重指向 content://，UI 经 Flow 自动刷新。
     * @param onResult 成功/失败回调，供 UI 切换按钮状态 / 提示。
     */
    fun saveEditResult(messageId: String, onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val res = saveChatEditResultUseCase.execute(messageId)
            if (res.isFailure) Logger.w(TAG, "saveEditResult failed: ${res.exceptionOrNull()}")
            onResult(res.isSuccess)
        }
    }

    /** 打开编辑结果预览时刷新 LRU recency（仅对私有 file:// 路径有意义）。 */
    fun touchEditImage(imageUri: String?) {
        if (imageUri == null || !imageUri.startsWith("file://")) return
        val path = imageUri.removePrefix("file://")
        viewModelScope.launch { runCatching { chatImageStore.touch(path) } }
    }

    /**
     * 更新搜索关键字（在内存中过滤线程列表）
     */
    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    /**
     * 发送用户消息，通过 Agent 编排器执行命令或返回闲聊回复
     *
     * 流程：
     * 1. 保存用户消息到 Room
     * 2. 触发处理状态
     * 3. 创建流式占位消息，实时展示 token
     * 4. 获取相册摘要
     * 5. 构建 Agent 上下文
     * 6. 调用 [AgentOrchestrator.streamChat] 流式推理
     * 7. 推理完成后保存完整结果到 Room
     */
    @Suppress("LongMethod", "CyclomaticComplexMethod") // 待重构：sendMessage 按阶段拆分为 send/parse/persist
    fun sendMessage(text: String, imageUri: String? = null) {
        if (text.isBlank()) return

        // [DEV_ONLY] 调试指令：/html 注入 HTML 卡片冒烟测试集（样本清单见 HtmlCardSmokeSamples
        // KDoc，恶意用例故意绕过清洗器直插以专测 WebView 锁死层；含双形态用例——超一屏长文卡
        // 应自动转预览形态、display=fullpage 声明卡应直接预览形态），不走 LLM
        if (BuildConfig.DEBUG && text.trim() == "/html") {
            viewModelScope.launch {
                ensureSessionExists(_currentSessionId.value)
                // LOCAL_MEDIA 样本的 id 占位符替换为本机首张照片的真实 chat 媒体 id
                //（相册为空 → -1，走兜底文案；只取 PHOTO——视频 id 喂给 <img> 渲染不出）
                val localMediaId: Long = runCatching {
                    mediaRepository.allMedia.first()
                        .firstOrNull { asset -> asset.type == MediaType.PHOTO }?.id
                }.getOrNull() ?: -1L
                HtmlCardSmokeSamples.all.forEach { sample ->
                    val html = sample.html.replace(
                        HtmlCardSmokeSamples.LOCAL_MEDIA_ID_PLACEHOLDER,
                        localMediaId.toString()
                    )
                    publishHtmlArtifact(html, summary = sample.summary, display = sample.display)
                }
            }
            return
        }

        // [DEV_ONLY] 调试指令：/task 注入任务卡五态冒烟集，不走 LLM
        if (BuildConfig.DEBUG && text.trim() == "/task") {
            viewModelScope.launch {
                val sessionId = _currentSessionId.value
                ensureSessionExists(sessionId)
                EngineerTaskSmokeSamples.all(System.currentTimeMillis()).forEach { sample ->
                    _engineerTasks.update { tasks -> tasks + (sample.taskId to sample) }
                    engineerTaskPersistMutex.withLock { persistEngineerTask(sessionId, sample) }
                }
            }
            return
        }

        launchChatRound {
            val sessionId = _currentSessionId.value
            replyUsedSandbox = false
            turnCoordinator.beginTurn(
                context = TurnContext(
                    turnId = java.util.UUID.randomUUID().toString(),
                    sessionId = sessionId,
                    origin = TurnOrigin.TEXT,
                    intent = IntentId.OPEN_QA,
                    runtimeOwner = TurnRuntimeOwner.LOCAL,
                    traceId = null,
                    replyLanguage = userSettingsRepository.appLanguageFlow.first()
                        .toReplyLanguage(Locale.getDefault().toLanguageTag()),
                ),
                query = text,
            )
            // 用户发新消息即放弃未确认的抽卡（落库 dismiss）
            discardPendingOptimizeGacha()
            try {
                // 0. 确保会话元数据存在
                ensureSessionExists(sessionId)

                // 携带图片时，把图片 uri 作为上下文并写入 metadata，供 UI 图文混排展示
                if (imageUri != null) {
                    _lastUserImageUri.value = imageUri
                }

                // 1. 保存用户消息（parts-first：纯文本 / 图文双 part 图上文下）
                val userParts = if (imageUri != null) {
                    listOf(
                        MessagePart.Image(partId = "p0", ref = imageUri),
                        MessagePart.Text(partId = "p1", markdown = text),
                    )
                } else {
                    listOf(MessagePart.Text(partId = "p0", markdown = text))
                }
                conversationStore.appendUserParts(sessionId, userParts)
                chatSessionDao.touchSession(sessionId)

                // 1.2 访客渐进引导：仅未注册时计数；恰好跨阈值当次插入提示消息并弹出双选项引导（>阈值不再弹）
                if (isGuestMode.value) {
                    val guestCount = userSettingsRepository.incrementGuestChatMessageCount()
                    _guestMessageCount.value = guestCount
                    if (guestCount == GUEST_REGISTER_NUDGE_THRESHOLD) {
                        insertAgentMessage(
                            sessionId = sessionId,
                            content = stringContext().getString(
                                R.string.chat_guest_threshold_message,
                                GUEST_REGISTER_NUDGE_THRESHOLD
                            ),
                            modelUsed = currentModelLabel(),
                        )
                        _showRegistrationSheet.value = true
                    }
                }

                // 1.5 自动命名：根据用户的第一条消息生成会话标题
                val messageCount = chatMessageDao.getMessageCount(sessionId)
                if (messageCount == 1) {
                    updateSessionTitleIfDefault(sessionId, generateAutoTitle(userParts))
                }

                // 2. 触发处理状态
                _isProcessing.value = true

                // 3. 创建流式占位消息（立即展示「思考中」提示，避免空气泡）
                val streamingId = "streaming_${System.currentTimeMillis()}"
                // ADR-016：一次 sendMessage = 一个 turn，起点重置装配器（防上一回合残留）
                turnAdapter.reset()
                turnReducer.reset()
                _pendingNonCardTool.value = null
                _streamingMessage.value = ChatMessageUi(
                    id = streamingId,
                    type = ChatMessageType.TEXT,
                    role = ModelInputRole.ASSISTANT,
                    content = stringContext().getString(STREAMING_THINKING_HINT_RES),
                    modelUsed = currentModelLabel(),
                    isStreaming = true,
                    isThinking = true
                )

                // 云端 Agent 实验分支（设置页开关，ADR-018）：复用上方用户消息落库与占位消息，
                // 跳过本地编排（pacing/记忆/ReAct/能力分发）；带图消息降级为纯文本（开关副文案已声明）。
                // 云端回合真的可能发生（开关开着、依赖齐全）才往下判要不要让给本地；开关关着时连会话都不查。
                val cloudTurnReady = cloudAgentApi != null && deviceToolExecutor != null &&
                    userSettingsRepository.cloudAgentEnabledFlow.first()
                // HYBRID 意图预判（H4）：开关开着或 `!hybrid ` 前缀只是「允许协同」；是否真进协同在 agentContext 建好后
                // 由引擎按路由产出物判定（云端擅长才协同，简单浏览走正常本地流程、卡片照常落库）
                val hybridWanted = text.startsWith(HYBRID_FORCE_PREFIX) ||
                    (cloudTurnReady && userSettingsRepository.hybridTurnEnabledFlow.first())
                if (cloudTurnReady && !hybridWanted) {
                    // 例外：AI 清理是端侧能力（云端会话没有清理设备工具），清理类请求一律留在本地循环，见 ChatLocalOnlyRequests；
                    // 清理对话里的接续指令（「执行吧」「继续」这类短句）也一样——但只在本会话已有清理方案卡 / 战报卡时才算
                    //（没有那张卡，「继续」可能在说别的事，照常上云）。只在像是接续指令时才查会话，普通消息不多一次数据库读。
                    val sessionHasCleanupCards = ChatLocalOnlyRequests.isFollowUp(text) &&
                        chatMessageDao.hasCleanupCards(sessionId)
                    if (!ChatLocalOnlyRequests.staysLocal(text, sessionHasCleanupCards)) {
                        runCloudTurn(sessionId, text)
                        return@launchChatRound
                    }
                }

                pacingController.start()

                // 3.5 获取相册摘要并注入上下文
                val gallerySummary = getGallerySummaryUseCase(includeDetails = false)

                // 4. 构建 Agent 上下文（性格/回复语言每次发消息时读取，设置变更下条消息即生效）
                val assistantPersona = userSettingsRepository.assistantPersonaFlow.first()
                val replyLanguage = userSettingsRepository.appLanguageFlow.first()
                    .toReplyLanguage(Locale.getDefault().toLanguageTag())
                // 回滚闸：本地回合 OpenUI 流式预览开关（一次性读取，设置变更下条消息
                // 即生效——insertAssistantFinalMessage 落卡开关同一范式）
                val localTurnOpenUiEnabled = userSettingsRepository.localTurnOpenUiEnabledFlow.first()
                val agentContext = AgentContext(
                    scene = AgentScene.CHAT,
                    memorySessionId = sessionId,
                    recentSearchResults = sessionSearchSnapshots[sessionId].orEmpty(),
                    lastUserImageUri = _lastUserImageUri.value,
                    gallerySummary = gallerySummary,
                    traceId = java.util.UUID.randomUUID().toString(),
                    persona = assistantPersona,
                    replyLanguage = replyLanguage
                )

                // 5. 调用流式推理
                //
                // 流式期间占位消息内容实时更新（只走 _streamingMessage 内存轨，不落 Room）：
                // - TextSnapshot：模型本轮累计全文快照，直接整体替换气泡内容
                //   （AGENT_TEXT 经 AgentMarkdown 渲染，天然支持增量 Markdown）。
                // - ToolCallStarted：进入工具调用轮，气泡切换为"正在调用工具"状态文案；
                //   新一轮首个 delta 到达时快照从空重新累计，自动覆盖状态文案。
                // chat 推理前同步配置 remoteConfig：确保用当前选中模型（selectedModel）对应的远程源，
                // 避免其他场景（AiAgentUseCase/PoLangApplication）注入的 userRemoteConfig 残留导致走错服务器。
                orchestrator.updateRemoteRuntimeConfig(
                    remoteConfig = userSettingsRepository.resolveAgentModel(AgentRuntimeModelTarget.LOCAL)
                        ?: effectiveRemoteConfig(selectedModel),
                    privacyLevel = AiAgentPrivacyLevel.STRICT
                )
                Logger.i(
                    TAG,
                    "chat inference: model=${selectedModel.displayName}, baseUrl=${selectedModel.remoteConfig.baseUrl}"
                )
                // 分层记忆 M4 冷启动重建：备份恢复/缓存被清后短期轨（Koog 记忆）为空时，
                // 从 Room 长期轨投影最近历史兜底，防「屏幕上可见历史、模型完全失忆」断裂；
                // 失败仅记日志，绝不阻断对话
                runCatching {
                    orchestrator.rebuildChatMemoryIfEmpty(sessionId) { sid ->
                        chatMessageDao.getRecentMessages(sid, MEMORY_REBUILD_MESSAGE_LIMIT)
                            .asReversed()
                            .flatMap { entity -> entity.toModelInputItems() }
                    }
                }.onFailure { error ->
                    Logger.w(TAG, "Failed to rebuild session memory: ${error.message}")
                }
                // 用户选了图片时，把 URI 注入 input 让 ReAct LLM 知道（ai_optimize 需 image_uri）
                val effectiveInput = if (imageUri != null) {
                    "[用户选择了图片：$imageUri，请基于这张图片处理] $text"
                } else {
                    text
                }
                // HYBRID 预判落点（agentContext 建好后）：强制前缀或路由判定云端擅长 → 协同回合；
                // 否则继续正常本地流程（引擎路由缓存 30s 内复用，不二次调路由 LLM）
                if (hybridWanted) {
                    val forced = text.startsWith(HYBRID_FORCE_PREFIX)
                    val applies = forced ||
                        (!ChatLocalOnlyRequests.staysLocal(text, false) &&
                            orchestrator.remoteChatEngine.hybridAppliesTo(effectiveInput, agentContext))
                    if (applies) {
                        // 本地流程已 start 的节奏器在此收尾，防 paceLoop 空转到下回合
                        pacingController.finish()
                        runHybridTurn(sessionId, text)
                        return@launchChatRound
                    }
                }
                val result = orchestrator.remoteChatEngine.streamChat(
                    input = effectiveInput,
                    agentContext = agentContext,
                    onEvent = { event ->
                        // 程序前缀快照改道 OpenUI 流式预览轨（渲染层既有合成管线零改动），
                        // 不喂 pacingController/turnAdapter（本轮无文本气泡）；轮内 latch
                        // 命中后后续快照同路，防抖动来回切
                        var programPreviewPath = false
                        when (event) {
                            // 工具结果文本面：本地路径不消费（HYBRID 协调器在 runHybridTurn 直读）
                            is ChatStreamEvent.ToolCallFinished ->
                                turnCoordinator.onToolResult(event.toolName, event.resultText)
                            is ChatStreamEvent.TextSnapshot -> {
                                if (localTurnOpenUiEnabled &&
                                    (openUiPreviewRound || OpenUiProgramSummary.looksLikeProgramPrefix(event.text))
                                ) {
                                    openUiPreviewRound = true
                                    programPreviewPath = true
                                    // 命中帧经节流器写入（48 字符/80ms 粒度压帧，
                                    // 首帧/非连续帧直通保改道可观测）；不发射 → 不写
                                    openUiPreviewThrottle.onTextSnapshot(event.text)?.let { throttled ->
                                        _openUiStreamProgram.value = throttled
                                    }
                                    // 非卡片工具 chip 让位（原路径文本快照同款语义，
                                    // 否则工具轮的 chip 与占位
                                    // 气泡状态文案悬挂至回合收尾）
                                    _pendingNonCardTool.value = null
                                } else {
                                    pacingController.onTextSnapshot(event.text)
                                    // 新一轮文本到达：非卡片工具状态让位（对齐 legacy 状态文案被快照覆盖）
                                    _pendingNonCardTool.value = null
                                    if (_streamingMessage.value?.isThinking == true) {
                                        _streamingMessage.value = _streamingMessage.value?.copy(isThinking = false)
                                    }
                                }
                            }
                            is ChatStreamEvent.ToolCallStarted -> {
                                // 工具轮打断程序轮——latch 复位 + 预览清空让位工具状态
                                openUiPreviewRound = false
                                _openUiStreamProgram.value = null
                                openUiPreviewThrottle.reset()
                                pacingController.reset()
                                _streamingMessage.value = _streamingMessage.value?.copy(
                                    content = stringContext().getString(R.string.chat_calling_tool),
                                    showCursor = false,
                                    isThinking = false
                                )
                                // M4：非卡片工具无占位 part 承载进度，登记合成状态 item；
                                // 卡片工具（draw_chart/render_html）归 null 让位类型化占位 part；
                                // browser_* 工具族同理（动作进度已由直播卡表达，不再出状态 chip）
                                _pendingNonCardTool.value = event.toolName.takeIf { name ->
                                    name != TurnPartsReducer.TOOL_DRAW_CHART &&
                                        name != TurnPartsReducer.TOOL_RENDER_HTML &&
                                        name !in BROWSER_CARD_TOOL_NAMES
                                }
                            }
                            // M4 显式轮边界：气泡态无需响应（文本快照/工具事件已驱动），
                            // 仅经 feedTurn 喂装配器闭合上一轮文本块；
                            // 新一轮预览从空累计（对齐云端 onRoundStart）
                            is ChatStreamEvent.RoundStarted -> {
                                openUiPreviewRound = false
                                _openUiStreamProgram.value = null
                                openUiPreviewThrottle.reset()
                            }
                            // 值域终态 §6.1：思考链快照不进气泡 content 轨（正文仍由
                            // TextSnapshot 驱动），parts 轨经 feedTurn 装配 reasoning 折叠块；
                            // 生产开关默认关（thinking=disabled，事件不产出）；
                            // 程序轮 reasoning 照喂不误（turnReasoning 收集不能破）
                            is ChatStreamEvent.ReasoningSnapshot -> Unit
                        }
                        // ADR-016：同一事件喂 turn 装配器（parts 快照挂流式消息，渲染切换打底）；
                        // 改道预览轨的快照不喂（本轮无文本气泡）
                        if (!programPreviewPath) {
                            feedTurn(event)
                        }
                    }
                )

                // 流式已结束（streamChat 返回 = onCompleteResponse 已触发）：节奏器追平收尾
                pacingController.finish()

                // 值域终态 §6.1/§6.2：本回合 reasoning/source parts 随终稿文本一并落库
                //（流式瞬态轨收编持久化——reasoning 可回放、chips 不随流式消息清除消失）。
                // reasoning 落库前统一置 DONE（流式中断未闭合的块收口）；tool 卡 parts 不
                // 随行（图卡/HTML 卡各有独立产物行，emitChart/emitHtmlCard 落库）。
                // 读 reducer 在 Main 线程（与 feedTurn 的 Main.immediate 漏斗同线，
                // streamChat 返回前的 feedTurn launch 均已出队）。
                val turnReasoning = turnReducer.parts.filterIsInstance<MessagePart.Reasoning>()
                    .map { if (it.state == PartState.DONE) it else it.copy(state = PartState.DONE) }
                val turnSources = turnReducer.parts.filterIsInstance<MessagePart.SourceUrl>().toList()

                // 6. 处理结果
                result.fold(
                    onSuccess = { streamResult ->
                        // 清除流式占位
                        _streamingMessage.value = null
                        // 保尾帧：清空动作针对最新完整文本（节流滞后不丢尾）
                        openUiPreviewThrottle.flushTail()?.let { tail ->
                            _openUiStreamProgram.value = tail
                        }
                        // 终稿已落卡（insertAssistantFinalMessage），流式预览让位
                        _openUiStreamProgram.value = null
                        openUiPreviewThrottle.reset()

                        // 性能数据统一在此计算并透传给所有回复路径（文本/命令），
                        // 让 remote(DeepSeek) 响应气泡也展示 prompt/decode tokens、延迟、速度。
                        // 此前仅纯文本路径填 performance，命令路径（remote ReAct 常走）传 null。
                        val performance = streamResult.metrics?.let { metrics ->
                            LlmPerformance(
                                promptLen = metrics.promptTokens ?: 0,
                                decodeLen = metrics.completionTokens ?: 0,
                                prefillTimeMs = 0,
                                decodeTimeMs = metrics.latencyMs,
                                prefillSpeed = 0f,
                                decodeSpeed = if (metrics.latencyMs > 0 && (metrics.completionTokens ?: 0) > 0)
                                    (metrics.completionTokens!!.toFloat() / metrics.latencyMs * 1000) else 0f,
                                usedSandbox = replyUsedSandbox
                            )
                        }

                        if (streamResult.commands.isNotEmpty()) {
                            // 有命令需要执行：通过 CapabilityRegistry 分发
                            Logger.i(TAG, "Executing ${streamResult.commands.size} commands from streaming response")
                            // 聊天页拦截模糊跳转：只有明确说"去相机/去相册/去设置/返回"等口令时才放行
                            val commands = IntentGuard.sanitizeNavigationCommands(
                                streamResult.commands,
                                text,
                                blockedMessage = stringContext().getString(R.string.chat_nav_blocked_in_chat)
                            )
                            val finalCommand = if (commands.size > 1) {
                                AgentCommand.BatchExecute(commands = commands)
                            } else {
                                commands.first()
                            }
                            val action = orchestrator.getCapabilityRegistry()
                                .dispatch(finalCommand, agentContext)
                            val actionValue = action.getOrNull()
                            if (actionValue is AgentAction.Error) {
                                // 聊天页命令分发失败时，优先展示模型原始回复，避免把"暂不支持此操作"抛给用户
                                Logger.w(TAG, "Capability dispatch failed in chat, falling back to full response. error=${actionValue.message}, detail=${actionValue.detail}")
                                insertAssistantFinalMessage(
                                    streamResult.fullResponse.ifBlank { actionValue.message },
                                    currentModelLabel(), performance, turnReasoning, turnSources,
                                    streamResult.deliverables,
                                )
                            } else {
                                handleAgentAction(
                                    actionValue, sessionId, currentModelLabel(), performance, turnReasoning, turnSources,
                                    streamResult.deliverables,
                                )
                            }
                        } else {
                            // 纯文本回复：保存到 Room（REMOTE 场景或 LOCAL 的 text_reply）——
                            // 统一嗅探落卡（开关 on 且程序文本 → OpenUiCard；否则原文本路径）
                            insertAssistantFinalMessage(
                                text = streamResult.fullResponse,
                                modelUsed = currentModelLabel(),
                                performance = performance,
                                reasoningParts = turnReasoning,
                                sourceParts = turnSources,
                                deliverables = streamResult.deliverables,
                            )
                        }
                    },
                    onFailure = { error ->
                        // 清除流式占位
                        _streamingMessage.value = null
                        // 保尾帧：清空动作针对最新完整文本（节流滞后不丢尾）
                        openUiPreviewThrottle.flushTail()?.let { tail ->
                            _openUiStreamProgram.value = tail
                        }
                        // 回合失败收尾清流式预览（半截程序不上屏）
                        _openUiStreamProgram.value = null
                        openUiPreviewThrottle.reset()
                        // langchain4j 异常 message = HTTP 响应体（OkHttpClient→HttpException→AuthenticationException 全程透传，状态码不进 message）。
                        // guest 配额耗尽时 server 返回 403 body={"error":"quota_exceeded",...}（见 LlmRoute），据此识别。
                        val errorBody = error.message.orEmpty()
                        val isGuestQuota = isGuestMode.value &&
                            errorBody.contains("quota_exceeded", ignoreCase = true)
                        when {
                            handleInvalidTokenIfNeeded(sessionId, errorBody) -> Unit
                            isGuestQuota -> {
                                // 访客试用额度用完 → 友好提示 + 打开注册引导（软引导，非硬阻断）
                                insertAgentMessage(
                                    sessionId = sessionId,
                                    content = stringContext().getString(R.string.chat_guest_quota_used_up),
                                    modelUsed = currentModelLabel(),
                                )
                                _showRegistrationSheet.value = true
                            }
                            error.containsAgentLoopStuck() -> {
                                // 工具循环熔断 / Koog 步数硬顶：本地化文案，不再透传 Koog 英文原文
                                insertAgentMessage(
                                    sessionId = sessionId,
                                    content = stringContext().getString(R.string.chat_agent_loop_stuck),
                                    modelUsed = "error",
                                )
                            }
                            else -> {
                                insertAgentMessage(
                                    sessionId = sessionId,
                                    content = stringContext().getString(
                                        R.string.chat_inference_error,
                                        error.message ?: stringContext().getString(R.string.chat_unknown_error),
                                    ),
                                    modelUsed = "error",
                                )
                            }
                        }
                    }
                )

                // 7. 清理超限消息
                cleanupIfNeeded(sessionId)
            } catch (e: CancellationException) {
                // 用户主动停止（stopGeneration 取消本回合）：节奏器追平已缓冲全文，
                // 有真实生成内容（非思考中/工具状态文案）则保留半截回复落库，
                // 静默收场不产「推理失败」气泡（对齐 sendClaudeMessage 停止语义）。
                // 程序预览在场（本轮已改道 OpenUI 预览轨）→ 半截不是合法产出，
                // 整体丢弃不落库；判定先于下方清预览取样。
                // 判定须在 finish() 之前取样：finish 会把 showCursor 归 false。
                // 保尾帧：判定前 flush 尾帧——判定读到的预览反映最新流进度
                // （预览非空=半截），节流滞后不得使判定误走无预览分支。
                openUiPreviewThrottle.flushTail()?.let { tail ->
                    _openUiStreamProgram.value = tail
                }
                val partial = _streamingMessage.value
                val keepPartial = partial != null && !partial.isThinking && partial.showCursor &&
                    _openUiStreamProgram.value == null
                pacingController.finish()
                val finalText = _streamingMessage.value?.content.orEmpty()
                _streamingMessage.value = null
                // 取消收尾清流式预览（半截丢弃口径已在 keepPartial 判定）
                _openUiStreamProgram.value = null
                openUiPreviewThrottle.reset()
                if (keepPartial && finalText.isNotBlank()) {
                    withContext(NonCancellable) {
                        insertAgentMessage(sessionId, finalText, currentModelLabel())
                    }
                }
                throw e
            } catch (e: Exception) {
                Logger.e(TAG, "Failed to send message", e)
                _streamingMessage.value = null
                // 收尾补丁：第四收尾点——异常自未预期路径
                // 冒出（未经 onSuccess/onFailure/Cancel 清理）时收掉预览残留 + 节流器归零；
                // 节奏器同点收尾（对齐 Cancellation 分支——此前漏 finish 使 paceLoop
                // 空转至下回合，新测试覆盖此路径时实证暴露）
                pacingController.finish()
                _openUiStreamProgram.value = null
                openUiPreviewThrottle.reset()
                // 保存错误提示；工具循环熔断/迭代硬顶走本地化文案，不透传 Koog 英文原文
                val errorContent = if (e.containsAgentLoopStuck()) {
                    stringContext().getString(R.string.chat_agent_loop_stuck)
                } else {
                    stringContext().getString(
                        R.string.chat_inference_error,
                        e.message ?: stringContext().getString(R.string.chat_unknown_error),
                    )
                }
                insertAgentMessage(sessionId, errorContent, "error")
                chatSessionDao.touchSession(sessionId)
            } finally {
                turnCoordinator.clearTransientState()
                _isProcessing.value = false
                _pendingNonCardTool.value = null
                // browser 直播卡 turn 结束兜底：非终态会话 close + 定格落库，随后清空 live 态
                browserLiveController.settleBrowserSessionsAtTurnEnd()
            }
        }
    }

    private fun currentModelLabel(): String {
        return when (_currentModel.value) {
            is ChatModelOption.Remote -> "remote_deepseek"
        }
    }

    // ── 云端 Agent 实验分支（ADR-018；设置页开关开启后 sendMessage 拦截至此） ─────────────

    /** 本地会话 → 云端会话映射（内存态：重启/失效即重建；历史回放属 M3）。 */
    private data class CloudSession(
        val sessionId: String,
        val channel: String,
        val model: String,
        val baseUrl: String,
        val byokApiKey: String,
    )

    private val cloudSessions = mutableMapOf<String, CloudSession>()

    /**
     * 云端回合状态机（瞬态，跟随 VM 生命周期，每回合开头 reset）。
     * SSE reader 与 HTML Rejected 的 Main 回调以本实例为锁串行调用，状态快照只读。
     */
    private val cloudTurnReducer = CloudTurnReducer(
        stepLabel = { tool ->
            agentStepLabelRes(tool)?.let { stringContext().getString(it) }
        },
    )

    /**
     * 云端编排回合：占位消息以整条消息粒度实时更新（云端无 token 流式），SSE 收尾后统一落 Room。
     * 取消经 launchChatRound Job 穿透断流——runTurn 抛 CancellationException 时本函数不执行收尾，
     * 半截文本由 sendMessage 外层 catch(CancellationException) 按既有语义保留。
     */
    private suspend fun runCloudTurn(sessionId: String, text: String) {
        val prepared = prepareCloudTurn(sessionId) ?: return
        // 界面语言（OpenUI 多语言）：每次发消息现读（设置变更下条消息即生效），
        // 与本地远程链路 AgentContext.replyLanguage 同一解析规则
        val replyLanguage = userSettingsRepository.appLanguageFlow.first()
            .toReplyLanguage(Locale.getDefault().toLanguageTag()).name

        try {
            val reducer = cloudTurnReducer
            synchronized(reducer) { reducer.reset() }
            _openUiStreamProgram.value = null // 防上回合异常残留（openui P2 流式预览）
            var result = runCloudTurnOnce(prepared.runner, prepared.token, prepared.session, text, reducer, replyLanguage)
            // 重试前的回合级复位（会话失效重建 / 409 抢占共用）；局部挂起 lambda，不新增类成员
            val resetAttempt: suspend () -> Unit = {
                synchronized(reducer) { reducer.reset() }
                _openUiStreamProgram.value = null
                _streamingMessage.value = _streamingMessage.value?.copy(
                    content = stringContext().getString(STREAMING_THINKING_HINT_RES),
                    isThinking = true,
                    showCursor = false,
                    agentSteps = emptyList(),
                )
            }
            // 会话失效（服务端过期/重启丢映射 / 终态 session_terminal）→ 丢弃映射、重建一次重试
            if (result.isFailure && isCloudSessionInvalid(result.exceptionOrNull())) {
                Logger.w(TAG, "Cloud session ${prepared.session.sessionId} invalid, recreating")
                cloudSessions.remove(sessionId)
                resetAttempt()
                val fresh = ensureCloudSession(prepared.api, prepared.token, sessionId, prepared.choice)
                if (fresh != null) {
                    result = runCloudTurnOnce(prepared.runner, prepared.token, fresh, text, reducer, replyLanguage)
                }
            }
            // per-user 跑轮占用：服务端仍持上一轮租约（停止只断本地流、进程重启丢映射等形态）。
            // 发新消息即作废旧轮——显式取消（服务端等租约释放后返回）并同会话重发一次；
            // 仍 409 才由 finishCloudTurn 上屏等待提示，不无限重试
            if (result.isFailure && isCloudRoundInFlight(result.exceptionOrNull())) {
                Logger.w(TAG, "Cloud round in flight; cancelling stale round and retrying once")
                prepared.api.cancelRound(prepared.token)
                resetAttempt()
                result = runCloudTurnOnce(prepared.runner, prepared.token, prepared.session, text, reducer, replyLanguage)
            }

            _streamingMessage.value = null
            val state = synchronized(reducer) { reducer.state }
            persistCloudTurnMessages(
                state = state,
                includeTrailingText = result.isSuccess && state.serverError == null,
            )
            finishCloudTurn(sessionId, result, state.serverError)
        } catch (e: CancellationException) {
            // 停止/离页/会话切换：本地断流 ≠ 服务端停轮（per-user 租约仍占），显式通知取消。
            // 独立协程（finishSessionBestEffort 先例）：不拖住本 Job 收尾——activeChatJob 立即清空，
            // 输入区才能立刻回到可发送态（NonCancellable 内联会把 UI 卡在停止态一个网络往返）
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                prepared.api.cancelRound(prepared.token)
            }
            throw e
        } catch (e: Exception) {
            _streamingMessage.value = null
            handleCloudTurnException(sessionId, e)
        } finally {
            _openUiStreamProgram.value = null // 取消/异常路径兜底（openui P2）
        }
    }

    /** 云端回合前置产物（runCloudTurn 拆出，detekt LongMethod/Cyclomatic 收口）。 */
    private class CloudTurnPrepared(
        val api: CloudAgentApi,
        val runner: CloudAgentTurnRunner,
        val token: String,
        val session: CloudSession,
        val choice: CloudAgentChannelChoice,
    )


    /**
     * 云端回合前置准备：依赖/登录态（/agent 会话需服务端账号 token，访客设备级额度仅覆盖
     * /llm 链路）/通道解析（网关 / BYOK / 未授权引导，与调试页 prepare() 同一套规则）/会话懒建。
     * 任一闸不过则就地报错上屏并返回 null。
     */
    private suspend fun prepareCloudTurn(sessionId: String): CloudTurnPrepared? {
        val api = cloudAgentApi ?: return null
        val executor = deviceToolExecutor ?: return null

        val token = userSettingsRepository.serverAuthTokenFlow.first()
        if (token.isBlank()) {
            _streamingMessage.value = null
            insertAgentMessage(
                sessionId,
                stringContext().getString(R.string.cloud_agent_login_required),
                CLOUD_MODEL_LABEL
            )
            return null
        }

        val config = userSettingsRepository.resolveAgentModel(AgentRuntimeModelTarget.CLOUD)
        val consent = userSettingsRepository.cloudAgentByokConsentFlow.first()
        val choice = CloudAgentChannelResolver.resolve(config, consent)
        if (choice is CloudAgentChannelChoice.NeedConsent) {
            _streamingMessage.value = null
            insertAgentMessage(
                sessionId,
                stringContext().getString(R.string.cloud_agent_consent_required),
                CLOUD_MODEL_LABEL
            )
            return null
        }

        val runner = CloudAgentTurnRunner(api, executor, viewModelScope)
        val session = ensureCloudSession(api, token, sessionId, choice)
        if (session == null) {
            _streamingMessage.value = null
            // 建会话即被 401 invalid_token 拒（死 token）→ 清登录态 + 重登引导，不再报「未知错误」
            if (!handleInvalidTokenIfNeeded(sessionId, lastCloudSessionCreateError?.message)) {
                insertAgentMessage(
                    sessionId,
                    stringContext().getString(
                        R.string.chat_inference_error,
                        stringContext().getString(R.string.chat_unknown_error)
                    ),
                    "error"
                )
            }
            return null
        }
        return CloudTurnPrepared(api, runner, token, session, choice)
    }

    /** SSE 结束后按序持久化 shared Reducer 产出的 Text/OpenUI Parts。 */
    private suspend fun persistCloudTurnMessages(
        state: CloudTurnState,
        includeTrailingText: Boolean,
        /** HYBRID 留痕：端侧段步数挂回合末条消息（性能 metadata），null = 非协同回合。 */
        hybridLocalSteps: Int? = null,
    ) {
        val activeContext = turnCoordinator.activeContextOrNull()
        if (activeContext != null) {
            val projected = state.projectTurn(
                context = activeContext.copy(runtimeOwner = TurnRuntimeOwner.CLOUD),
                includeTrailingText = includeTrailingText,
                hybridLocalSteps = hybridLocalSteps,
            )
            if (projected.presentation.parts.isNotEmpty()) {
                conversationStore.commitTurn(projected.presentation, projected.drafts)
            }
            _openUiStreamProgram.value = null
            return
        }
        _openUiStreamProgram.value = null
    }

    /**
     * 401 invalid_token（token 被同设备重登替换/账号注销或删除；2026-12-04 服务端多设备改造后
     * 死 token 不再落访客通道）→ 清本地登录态（设置页回落未登录）、上屏重登引导并弹注册层。
     * 本地 Koog 错误体（"Status code: 401 Error body: {...}"）与云端 RuntimeException("HTTP 401: {...}"）
     * 均含 "invalid_token" 服务端稳定错误码。访客（无登录态）不适用，返回 false。
     * @return true = 已按登录失效处理，调用方不再上屏通用错误
     */
    private suspend fun handleInvalidTokenIfNeeded(sessionId: String, message: String?): Boolean {
        if (message?.contains("invalid_token", ignoreCase = true) != true) return false
        if (userSettingsRepository.serverAuthTokenFlow.first().isBlank()) return false
        Logger.w(TAG, "invalid_token from server: clearing auth and prompting re-login")
        userSettingsRepository.clearServerAuth()
        insertAgentMessage(
            sessionId,
            stringContext().getString(R.string.chat_session_expired_relogin),
            "error",
        )
        _showRegistrationSheet.value = true
        return true
    }

    /** 云端回合终态错误收尾；成功正文已由 shared Projection 持久化。 */
    private suspend fun finishCloudTurn(
        sessionId: String,
        result: Result<Unit>,
        serverError: String?,
    ) {
        when {
            result.isFailure && isCloudRoundInFlight(result.exceptionOrNull()) -> insertAgentMessage(
                sessionId,
                stringContext().getString(R.string.cloud_agent_round_in_flight),
                "error"
            )
            result.isFailure && handleInvalidTokenIfNeeded(sessionId, result.exceptionOrNull()?.message) -> Unit
            result.isFailure -> insertAgentMessage(
                sessionId,
                stringContext().getString(
                    R.string.chat_inference_error,
                    result.exceptionOrNull()?.message
                        ?: stringContext().getString(R.string.chat_unknown_error)
                ),
                "error"
            )
            serverError != null -> insertAgentMessage(
                sessionId,
                // 工具循环熔断 / 步数硬顶（服务端稳定原因码）→ 与本地路径同一条五语文案；其它服务端错误原样
                if (cloudTurnErrorKind(serverError) == CloudTurnErrorKind.LOOP_STUCK) {
                    stringContext().getString(R.string.chat_agent_loop_stuck)
                } else {
                    serverError
                },
                "error",
            )
        }
    }

    /** 云端回合异常兜底上屏（CloudAgentClient 非 2xx 直抛路径）。 */
    private suspend fun handleCloudTurnException(sessionId: String, error: Exception) {
        if (handleInvalidTokenIfNeeded(sessionId, error.message)) {
            return
        }
        if (isCloudRoundInFlight(error)) {
            insertAgentMessage(
                sessionId,
                stringContext().getString(R.string.cloud_agent_round_in_flight),
                "error"
            )
        } else {
            insertAgentMessage(
                sessionId,
                stringContext().getString(
                    R.string.chat_inference_error,
                    error.message ?: stringContext().getString(R.string.chat_unknown_error)
                ),
                "error"
            )
        }
    }

    /** 单趟云端回合：事件经 shared Reducer 折叠，原生侧只处理 UI 与 HTML 副作用。 */
    private suspend fun runCloudTurnOnce(
        runner: CloudAgentTurnRunner,
        token: String,
        session: CloudSession,
        text: String,
        reducer: CloudTurnReducer,
        replyLanguage: String,
        /** HYBRID 云端段：非空时走 `/handoffs/{id}/start` 续跑端点（spec §11.3），译码/设备工具桥同 v2。 */
        handoffId: String? = null,
    ): Result<Unit> {
        val onEvent: (CloudTurnEvent) -> Unit = { event ->
        when (event) {
            is CloudTurnEvent.AssistantText -> synchronized(reducer) {
                reducer.onEvent(event)
                _streamingMessage.value = _streamingMessage.value?.copy(
                    content = reducer.state.answer,
                    isThinking = false,
                    showCursor = true,
                )
            }
            is CloudTurnEvent.OpenUiCardDelta -> synchronized(reducer) {
                reducer.onEvent(event)
                _openUiStreamProgram.value = reducer.openUiPreviewOrNull
            }
            is CloudTurnEvent.StepStarted,
            is CloudTurnEvent.StepFinished,
            -> synchronized(reducer) {
                reducer.onEvent(event)
                if (event is CloudTurnEvent.StepStarted &&
                    agentStepLabelRes(event.tool) == null && event.tool != "server_time"
                ) {
                    Logger.w(TAG, "cloud step: unknown tool ${event.tool}, skipped")
                }
                if (event is CloudTurnEvent.StepFinished) {
                    reducer.state.steps.firstOrNull { it.stepId == event.stepId }?.let { step ->
                        Logger.d(TAG, "cloud step: ${step.label} -> ${step.status}")
                    }
                }
                val steps = reducer.state.steps
                _streamingMessage.update { msg ->
                    msg?.copy(
                        content = reducer.state.answer,
                        agentSteps = steps,
                        isThinking = false,
                    )
                }
            }
            else -> {
                synchronized(reducer) { reducer.onEvent(event) }
                if (event is CloudTurnEvent.HtmlCard) {
                    viewModelScope.launch {
                        when (val sanitized = HtmlCardSanitizer.sanitize(event.html)) {
                            is HtmlCardSanitizer.Result.Ok ->
                                publishHtmlArtifact(
                                    sanitized.html,
                                    summary = event.summary.ifBlank { null },
                                )
                            is HtmlCardSanitizer.Result.Rejected -> {
                                Logger.w(TAG, "Cloud html_card rejected: ${sanitized.reason}")
                                if (event.summary.isNotBlank()) {
                                    synchronized(reducer) {
                                        reducer.onEvent(CloudTurnEvent.AssistantText(event.summary))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        }
        return if (handoffId != null) {
            runner.runHandoffSegment(token, session.sessionId, handoffId, session.byokApiKey, replyLanguage, onEvent)
        } else {
            runner.runTurn(
                token,
                session.sessionId,
                text,
                session.byokApiKey,
                replyLanguage,
                agUiEnabled = userSettingsRepository.cloudAgUiEnabledFlow.first(),
                onEvent,
            )
        }
    }

    /**
     * HYBRID 回合（H3-min，spec §11.4）：端侧段以 1 轮 LLM 预算运行 → Koog 在首个工具结果安全点抛步数硬顶
     * （[isHandoffSafePoint]）→ 构造检查点移交云端 → 云端段经 AG-UI v2 续跑并由端侧执行设备工具；
     * 本地段一轮内直接答复 = 回合在本地正常结束（简单任务不上云）。`!hybrid ` 前缀 = 零步移交（确定性测试路径）。
     * 本地段不单独落库，最终权威 parts 由云端投影落 Room（与纯云端回合同口径）；租约由服务端在云端段收尾自关，
     * 端侧仅在未移交的退出路径上显式关租约。
     */
    private suspend fun runHybridTurn(sessionId: String, text: String) {
        val context = prepareHybridTurnContext(sessionId, text) ?: return
        try {
            if (runHybridLocalSegment(context) == HybridLocalSegmentOutcome.TURN_FINISHED) return
            val handoffId = requestHybridHandoff(context) ?: return
            runHybridCloudSegment(context, handoffId)
        } catch (e: CancellationException) {
            // 停止/离页/会话切换：同 runCloudTurn——本地断流 ≠ 服务端停轮（per-user 租约仍占），
            // 独立协程通知取消，不拖住本 Job 收尾
            _streamingMessage.value = null
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                context.prepared.api.cancelRound(context.prepared.token)
            }
            throw e
        } catch (e: Exception) {
            Logger.e(TAG, "runHybridTurn failed", e)
            _streamingMessage.value = null
            handleCloudTurnException(sessionId, e)
        } finally {
            _openUiStreamProgram.value = null
        }
    }

    private class HybridTurnContext(
        val sessionId: String,
        val prepared: CloudTurnPrepared,
        val forceHandoff: Boolean,
        val input: String,
        val turnId: String,
        val reducer: CloudTurnReducer,
    ) {
        val cloudSessionId: String = prepared.session.sessionId
        val toolCalls = mutableListOf<HandoffCheckpointFactory.LocalToolCall>()
        val startedAt: Long = System.currentTimeMillis()
        var stepsUsed: Int = 0

        suspend fun closeLocalLease() {
            prepared.api.closeLease(
                prepared.token,
                cloudSessionId,
                turnId,
                RuntimeOwner.LOCAL.wire,
                1,
            )
        }
    }

    private enum class HybridLocalSegmentOutcome {
        HANDOFF,
        TURN_FINISHED,
    }

    /** 开本地租约；云端会话失效时原样重建一次，失败上屏后由调用方结束回合。 */
    private suspend fun prepareHybridTurnContext(sessionId: String, text: String): HybridTurnContext? {
        var prepared = prepareCloudTurn(sessionId) ?: return null
        val forceHandoff = text.startsWith(HYBRID_FORCE_PREFIX)
        val input = if (forceHandoff) text.removePrefix(HYBRID_FORCE_PREFIX).trim() else text
        val turnId = "hyb-${java.util.UUID.randomUUID().toString().take(12)}"
        // 云端会话失效自愈：上一回合云端段熔断/异常把会话打成终态（409 session_terminal）或映射过期
        // （404 session_not_found）→ 丢弃映射、重建云端会话、重开租约一次；仍失败才上屏错误（带服务端 error 码）
        var leaseFailure = prepared.api.openLease(
            prepared.token,
            prepared.session.sessionId,
            turnId,
            RuntimeOwner.LOCAL.wire,
        ).exceptionOrNull()
        if (leaseFailure != null && isCloudSessionInvalid(leaseFailure)) {
            Logger.w(
                TAG,
                "Hybrid cloud session ${prepared.session.sessionId} unusable " +
                    "(${serverErrorCode(leaseFailure)}), recreating",
            )
            cloudSessions.remove(sessionId)
            val fresh = ensureCloudSession(prepared.api, prepared.token, sessionId, prepared.choice)
            if (fresh != null) {
                prepared = CloudTurnPrepared(prepared.api, prepared.runner, prepared.token, fresh, prepared.choice)
                leaseFailure = prepared.api.openLease(
                    prepared.token,
                    fresh.sessionId,
                    turnId,
                    RuntimeOwner.LOCAL.wire,
                ).exceptionOrNull()
            }
        }
        if (leaseFailure != null) {
            _streamingMessage.value = null
            insertAgentMessage(
                sessionId,
                stringContext().getString(
                    R.string.chat_inference_error,
                    "hybrid: open lease failed (${serverErrorCode(leaseFailure)})",
                ),
                "error",
            )
            return null
        }
        val reducer = cloudTurnReducer
        synchronized(reducer) { reducer.reset() }
        _openUiStreamProgram.value = null
        return HybridTurnContext(sessionId, prepared, forceHandoff, input, turnId, reducer)
    }

    /** 本地段直接答复或失败时结束回合；安全点/超时则保留现场并请求云端移交。 */
    private suspend fun runHybridLocalSegment(context: HybridTurnContext): HybridLocalSegmentOutcome {
        if (context.forceHandoff) return HybridLocalSegmentOutcome.HANDOFF
        val agentContext = buildHybridAgentContext(context)
        // 预判结果由引擎路由后回调（简单浏览不进协同 → 走纯本地，零移交）；
        // 协同本地段的硬超时在引擎层（processChatReAct timeoutMs=25s），超时按移交处理（引擎层“处理超时”失败 + hybridActive）
        var hybridActive = false
        val result = orchestrator.remoteChatEngine.streamChat(
            input = context.input,
            agentContext = agentContext,
            // 预算 2 轮：移交时机由显式安全点边决定（首个工具结果后），而非步数硬顶；
            // 流式 LLM 节点多吃一次迭代计数，1 轮预算（=3 步）会让硬顶抢在边之前触发
            maxLlmRoundsOverride = 2,
            hybridHandoff = true,
            systemPromptSuffix = HYBRID_LOCAL_SEGMENT_PROMPT,
            onEvent = { event -> onHybridLocalStreamEvent(context, event) },
            hybridForced = context.forceHandoff,
            onHybridActive = { active -> hybridActive = active },
        )
        if (result.isSuccess) {
            completeHybridLocalDirectAnswer(context, result.getOrNull()?.fullResponse)
            return HybridLocalSegmentOutcome.TURN_FINISHED
        }
        val error = result.exceptionOrNull()
        val localSegmentTimedOut = hybridActive && isHybridLocalSegmentTimeout(error)
        if (localSegmentTimedOut) {
            Logger.w(
                TAG,
                "Hybrid local segment timed out; handing off with ${context.toolCalls.size} collected call(s)",
            )
        }
        if (!isHandoffSafePoint(error) && !localSegmentTimedOut) {
            failHybridLocalSegment(context, error)
            return HybridLocalSegmentOutcome.TURN_FINISHED
        }
        context.stepsUsed = 3
        return HybridLocalSegmentOutcome.HANDOFF
    }

    private fun onHybridLocalStreamEvent(context: HybridTurnContext, event: ChatStreamEvent) {
        when (event) {
            is ChatStreamEvent.ToolCallStarted -> {
                val callId = "lc-${context.toolCalls.size + 1}"
                context.toolCalls += HandoffCheckpointFactory.LocalToolCall(callId, event.toolName, event.args)
                synchronized(context.reducer) {
                    context.reducer.onEvent(
                        CloudTurnEvent.StepStarted(context.toolCalls.size.toLong(), event.toolName),
                    )
                    context.reducer.onEvent(CloudTurnEvent.StepFinished(context.toolCalls.size.toLong(), true))
                }
                _streamingMessage.update { message ->
                    message?.copy(
                        agentSteps = synchronized(context.reducer) { context.reducer.state.steps },
                        isThinking = false,
                    )
                }
            }
            is ChatStreamEvent.ToolCallFinished -> {
                // 真实结果回填到同名的最后一个未回填调用（按出现顺序配对）；工厂侧再经出端闸清洗
                val index = context.toolCalls.indexOfLast { call ->
                    call.name == event.toolName && call.resultText == null
                }
                if (index >= 0) {
                    context.toolCalls[index] = context.toolCalls[index].copy(resultText = event.resultText)
                }
            }
            is ChatStreamEvent.TextSnapshot -> _streamingMessage.update { message ->
                message?.copy(content = event.text, isThinking = false)
            }
            else -> Unit
        }
    }

    private suspend fun buildHybridAgentContext(context: HybridTurnContext): AgentContext {
        val gallerySummary = getGallerySummaryUseCase(includeDetails = false)
        return AgentContext(
            scene = AgentScene.CHAT,
            memorySessionId = context.sessionId,
            recentSearchResults = sessionSearchSnapshots[context.sessionId].orEmpty(),
            lastUserImageUri = _lastUserImageUri.value,
            gallerySummary = gallerySummary,
            traceId = java.util.UUID.randomUUID().toString(),
            persona = userSettingsRepository.assistantPersonaFlow.first(),
            replyLanguage = userSettingsRepository.appLanguageFlow.first()
                .toReplyLanguage(Locale.getDefault().toLanguageTag()),
        )
    }

    private suspend fun completeHybridLocalDirectAnswer(context: HybridTurnContext, fullResponse: String?) {
        // 简单任务本地结束：不走云端，租约自关，按本地回合收尾
        context.closeLocalLease()
        val finalText = fullResponse?.ifBlank { null } ?: _streamingMessage.value?.content.orEmpty()
        _streamingMessage.value = null
        // 走本地流程同一落库口径：OpenUI 程序落卡（data part），不把含 local:// 的程序文本漏进文本历史
        if (finalText.isNotBlank()) {
            insertAssistantFinalMessage(finalText, currentModelLabel(), null, emptyList(), emptyList())
        }
    }

    private suspend fun failHybridLocalSegment(context: HybridTurnContext, error: Throwable?) {
        context.closeLocalLease()
        _streamingMessage.value = null
        insertAgentMessage(
            context.sessionId,
            stringContext().getString(
                R.string.chat_inference_error,
                error?.message ?: stringContext().getString(R.string.chat_unknown_error),
            ),
            "error",
        )
    }

    /** 构造并投递检查点；出端闸或服务端拒绝时关本地租约、上屏并返回 null。 */
    private suspend fun requestHybridHandoff(context: HybridTurnContext): String? {
        // 安全点：构造检查点（Room 历史 + 本回合输入 + 本地段工具调用），出端闸 fail-closed
        val history = _messages.value.orEmpty().flatMap { message -> message.toModelInput() }
            .let { all ->
                if ((all.lastOrNull() as? ModelInputItem.TextMessage)?.text == context.input) {
                    all.dropLast(1)
                } else {
                    all
                }
            }
        val checkpoint = HandoffCheckpointFactory.build(
            sessionId = context.cloudSessionId,
            turnId = context.turnId,
            history = history,
            userInput = context.input,
            toolCalls = context.toolCalls,
            stepsUsed = context.stepsUsed,
            elapsedMs = System.currentTimeMillis() - context.startedAt,
        )
        if (CloudContextProjectionGate.evaluate(checkpoint) is CloudContextProjectionGate.Verdict.Blocked) {
            context.closeLocalLease()
            _streamingMessage.value = null
            insertAgentMessage(
                context.sessionId,
                stringContext().getString(R.string.chat_inference_error, "hybrid: projection_blocked"),
                "error",
            )
            return null
        }
        val handoff = context.prepared.api.requestHandoff(
            context.prepared.token,
            context.cloudSessionId,
            context.turnId,
            RuntimeOwner.CLOUD.wire,
            "ESCALATE_COMPLEXITY",
            HandoffCheckpointCodec.encode(checkpoint),
        ).getOrNull()
        val handoffId = handoff?.optString("handoff_id")?.takeIf { id -> id.isNotBlank() }
        if (handoffId == null) {
            context.closeLocalLease()
            _streamingMessage.value = null
            insertAgentMessage(
                context.sessionId,
                stringContext().getString(
                    R.string.chat_inference_error,
                    "hybrid: handoff rejected (${handoff?.optString("error") ?: "request failed"})",
                ),
                "error",
            )
        }
        return handoffId
    }

    private suspend fun runHybridCloudSegment(context: HybridTurnContext, handoffId: String) {
        synchronized(context.reducer) {
            context.reducer.onEvent(CloudTurnEvent.StepStarted(HYBRID_HANDOFF_STEP_ID, HYBRID_HANDOFF_TOOL))
            context.reducer.onEvent(CloudTurnEvent.StepFinished(HYBRID_HANDOFF_STEP_ID, true))
        }
        _streamingMessage.update { message ->
            message?.copy(
                content = stringContext().getString(STREAMING_THINKING_HINT_RES),
                isThinking = true,
                showCursor = false,
                agentSteps = synchronized(context.reducer) { context.reducer.state.steps },
            )
        }
        val replyLanguage = userSettingsRepository.appLanguageFlow.first()
            .toReplyLanguage(Locale.getDefault().toLanguageTag()).name
        val cloud = runCloudTurnOnce(
            context.prepared.runner,
            context.prepared.token,
            context.prepared.session,
            context.input,
            context.reducer,
            replyLanguage,
            handoffId,
        )
        _streamingMessage.value = null
        val state = synchronized(context.reducer) { context.reducer.state }
        persistCloudTurnMessages(
            state,
            includeTrailingText = cloud.isSuccess && state.serverError == null,
            hybridLocalSteps = context.toolCalls.size,
        )
        finishCloudTurn(context.sessionId, cloud, state.serverError)
    }

    /** 懒建并缓存云端会话（每本地 sessionId 一条）；建会话失败返回 null 由调用方报错。 */
    private suspend fun ensureCloudSession(
        api: CloudAgentApi,
        token: String,
        localSessionId: String,
        choice: CloudAgentChannelChoice,
    ): CloudSession? {
        val channel: String
        val model: String
        val baseUrl: String
        val key: String
        when (choice) {
            CloudAgentChannelChoice.Gateway -> {
                channel = "gateway"; model = ""; baseUrl = ""; key = ""
            }
            is CloudAgentChannelChoice.Byok -> {
                channel = "byok"; model = choice.model; baseUrl = choice.baseUrl; key = choice.apiKey
            }
            CloudAgentChannelChoice.NeedConsent -> return null // 调用方已拦截，防御兜底
        }
        cloudSessions[localSessionId]?.let { current ->
            val channelMatches = current.channel == channel && current.model == model
            val endpointMatches = current.baseUrl == baseUrl && current.byokApiKey == key
            if (channelMatches && endpointMatches) {
                return current
            }
            finishCloudSession(localSessionId)
        }
        val createResult = api.createSession(token, channel, model, baseUrl)
        val sessionId = createResult.getOrNull()
            ?.optString("session_id")?.takeIf { it.isNotBlank() }
        if (sessionId == null) {
            // 记录原始失败供调用方识别 401 invalid_token（其余原因走调用方通用文案）
            lastCloudSessionCreateError = createResult.exceptionOrNull()
            return null
        }
        lastCloudSessionCreateError = null
        return CloudSession(sessionId, channel, model, baseUrl, key).also { cloudSessions[localSessionId] = it }
    }

    /** ensureCloudSession 最近一次建会话失败的原始异常（瞬态；供 401 invalid_token 识别）。 */
    private var lastCloudSessionCreateError: Throwable? = null

    /**
     * 终结本地会话对应的云端会话（若有）并从缓存摘除（会话卫生）：
     * 尽力而为通知服务端 close，防 agent_session 表 running 僵尸堆积；失败仅记日志不阻断本地流程。
     * 进程重启后云端 sessionId 随内存缓存丢失，遗留会话由服务端 stalled 语义兜底。
     */
    private suspend fun finishCloudSession(localSessionId: String) {
        val cloud = cloudSessions.remove(localSessionId) ?: return
        val api = cloudAgentApi ?: return
        val token = userSettingsRepository.serverAuthTokenFlow.first()
        if (token.isBlank()) return
        runCatching { api.finish(token, cloud.sessionId) }
            .onFailure { error -> Logger.w(TAG, "Failed to finish cloud session: ${error.message}") }
    }

    /**
     * 会话失效判定：HTTP 404 / session_not_found（服务端过期/重启丢映射），或 409 session_terminal
     * （上一回合非取消异常——含云端段熔断——已把会话置终态 error，ADR-018 终态不可续用）——两者同走丢弃映射、重建重试。
     * 403 配额类不重试；409 round_in_flight 另走取消旧轮重发（[isCloudRoundInFlight]）。
     */
    private fun isCloudSessionInvalid(error: Throwable?): Boolean {
        val message = error?.message.orEmpty()
        return message.contains("HTTP 404") ||
            message.contains("session_not_found", ignoreCase = true) ||
            message.contains("session_terminal")
    }

    /** 从 CloudAgentClient 非 2xx 异常文本（`HTTP <code>: {json}`）提取服务端 error 码，供上屏与日志。 */
    private fun serverErrorCode(error: Throwable): String =
        Regex("\"error\":\"([a-z_]+)\"").find(error.message.orEmpty())?.groupValues?.get(1)
            ?: error.message?.take(CLOUD_ERROR_PREVIEW_MAX_LENGTH) ?: "unknown"

    /** 409 round_in_flight 判定：服务端 per-user 跑轮互斥闸（双特征匹配防误判）。 */
    private fun isCloudRoundInFlight(error: Throwable?): Boolean {
        val message = error?.message.orEmpty()
        return message.contains("HTTP 409") && message.contains("round_in_flight")
    }

    /**
     * 将 AgentAction 渲染为聊天消息
     */
    @Suppress("LongMethod", "NestedBlockDepth") // 待重构：handleAgentAction 按 Action 类型分发
    private suspend fun handleAgentAction(
        action: AgentAction?,
        sessionId: String,
        modelLabel: String,
        performance: LlmPerformance? = null,
        reasoningParts: List<MessagePart.Reasoning> = emptyList(),
        sourceParts: List<MessagePart.SourceUrl> = emptyList(),
        deliverables: Set<IntentId> = emptySet(),
    ) {
        when (action) {
            is AgentAction.TextReply -> {
                // 流式 turn 终稿（remote ReAct 恒走此分支）：reasoning/source 随行落库——
                // 统一嗅探落卡（开关 on 且程序文本 → OpenUiCard；否则原文本路径）
                insertAssistantFinalMessage(
                    action.message, modelLabel, performance, reasoningParts, sourceParts, deliverables,
                )
            }
            is AgentAction.Success -> {
                when (val cmd = action.command) {
                    is AgentCommand.AiOptimize -> {
                        val targetUri = cmd.imageUri.takeIf { it.isNotBlank() }
                            ?: _lastUserImageUri.value
                        if (targetUri.isNullOrBlank()) {
                            insertAgentMessage(
                                sessionId,
                                stringContext().getString(R.string.chat_ai_optimize_need_image),
                                currentModelLabel(),
                                performance
                            )
                        } else {
                            handleAiOptimize(sessionId, targetUri, currentModelLabel(), performance)
                        }
                    }
                    is AgentCommand.EditImage -> {
                        val outputUri = cmd.imageUri
                        val explanation = cmd.explanation
                            ?: stringContext().getString(R.string.chat_edit_result_default)
                        insertEditResultMessage(sessionId, outputUri, explanation, currentModelLabel(), performance)
                    }
                    else -> {
                        insertAgentMessage(sessionId, describeCommandResult(cmd), "command", performance)
                    }
                }
            }
            is AgentAction.Error -> {
                insertAgentMessage(sessionId, "❌ ${action.message}", "error", performance)
            }
            is AgentAction.BatchResult -> {
                // 取词 context 提到循环外复用：逐命令重读语言设置会在主线程累积 runBlocking 开销
                val strings = stringContext()
                val summary = action.results.joinToString("\n") { subAction ->
                    when (subAction) {
                        is AgentAction.Success -> describeCommandResult(subAction.command, strings)
                        is AgentAction.Error -> "❌ ${subAction.message}"
                        is AgentAction.TextReply -> subAction.message
                        else -> ""
                    }
                }
                insertAgentMessage(sessionId, summary.ifBlank { strings.getString(R.string.chat_batch_done) }, "command", performance)
            }
            null -> {
                insertAgentMessage(sessionId, stringContext().getString(R.string.chat_no_execution_result), "error", performance)
            }
        }
    }

    /**
     * AI 优化：抽卡闭环（候选卡组消息）；控制器未注入时退回旧单发路径。
     */
    private suspend fun handleAiOptimize(
        sessionId: String,
        targetUri: String,
        modelUsed: String,
        performance: LlmPerformance?
    ) {
        val controller = optimizeGachaController
        if (controller == null) {
            legacyAiOptimize(sessionId, targetUri, modelUsed, performance)
            return
        }
        val messageId = turnCoordinator.takeIf { it.hasActiveTurn() }?.currentMessageId()
            ?: UUID.randomUUID().toString()
        when (val outcome = controller.draw(messageId, targetUri, sessionId)) {
            is ChatOptimizeGachaController.DrawOutcome.Candidates -> {
                insertOptimizeCandidatesMessage(
                    sessionId = sessionId,
                    messageId = messageId,
                    group = outcome.group,
                    modelUsed = modelUsed
                )
            }
            is ChatOptimizeGachaController.DrawOutcome.Fallback -> {
                if (outcome.imageUri != null) {
                    insertAgentImageMessage(
                        sessionId = sessionId,
                        imageUri = outcome.imageUri,
                        modelUsed = modelUsed,
                        performance = performance
                    )
                } else {
                    insertAgentMessage(sessionId, outcome.explanation, modelUsed, performance)
                }
            }
        }
    }

    /** 抽卡控制器未注入时的旧单发路径（与抽卡接入前行为一致）。 */
    private suspend fun legacyAiOptimize(
        sessionId: String,
        targetUri: String,
        modelUsed: String,
        performance: LlmPerformance?
    ) {
        val renderer = chatImageRenderer
        if (renderer == null) {
            insertAgentMessage(sessionId, stringContext().getString(R.string.chat_optimize_unavailable), modelUsed, performance)
            return
        }
        val outcome = renderer.aiOptimize(targetUri, sessionId)
        Logger.i(TAG, "AiOptimize outcome (legacy): imageUri=${outcome.imageUri}, explanation=${outcome.explanation}")
        if (outcome.imageUri != null) {
            insertAgentImageMessage(sessionId, outcome.imageUri, modelUsed, performance)
        } else {
            insertAgentMessage(sessionId, outcome.explanation, modelUsed, performance)
        }
    }

    /**
     * 把命令执行结果转成用户友好的自然语言。
     *
     * [strings] 取词 context（默认按当前 App 语言解析）；批量场景（BatchResult 逐命令汇总）
     * 由调用方提到循环外复用，避免每条命令重复 runBlocking 读语言设置。
     */
    private fun describeCommandResult(command: AgentCommand, strings: Context = stringContext()): String {
        return when (command) {
            is AgentCommand.NavigateTo -> strings.getString(R.string.chat_result_navigated_to, command.destination)
            is AgentCommand.GoBack -> strings.getString(R.string.chat_result_went_back)
            is AgentCommand.LaunchApp -> {
                val target = command.appName ?: command.packageName
                    ?: strings.getString(R.string.chat_result_app_fallback)
                strings.getString(R.string.chat_result_opened_app, target)
            }
            is AgentCommand.OpenSystemSettings -> strings.getString(R.string.chat_result_opened_settings, command.setting)
            is AgentCommand.AiOptimize -> command.explanation?.let { explanation -> "✅ $explanation" }
                ?: strings.getString(R.string.chat_result_ai_optimize_done)
            is AgentCommand.StartTagScan -> strings.getString(R.string.chat_result_tag_scan_done)
            is AgentCommand.BatchExecute -> strings.getString(R.string.chat_result_batch_executed)
            else -> strings.getString(R.string.chat_result_executed, AgentCommand.getMethodName(command))
        }
    }

    // ── ChatSearchCapability.Delegate：相册搜索执行 ────────────────

    override suspend fun onSearchMedia(query: String, intent: SearchIntent?): SearchOutcome {
        val sessionId = _currentSessionId.value
        val start = System.currentTimeMillis()
        val result = runCatching {
            if (intent != null) {
                val filter = ChatGallerySearch.structuredFilterOf(intent, query)
                mediaSearchEngine.search(filter = filter)
            } else {
                mediaSearchEngine.search(query)
            }
        }.getOrElse {
            Logger.w(TAG, "onSearchMedia failed for '$query'", it)
            return SearchOutcome(query, emptyList(), 0, isRefinement = false)
        }
        Logger.i(TAG, "onSearchMedia query='$query' intent=$intent total=${result.media.size} time=${System.currentTimeMillis() - start}ms")
        val photos = result.media.filter { it.type == MediaType.PHOTO }
        lastResultAssets[sessionId] = photos
        recordSearchSnapshot(sessionId, query, photos.size, isRefinement = false)
        return SearchOutcome(query, photos.map { it.id }, photos.size, isRefinement = false)
    }

    override suspend fun onRefineMediaSearch(constraint: String, intent: SearchIntent?): SearchOutcome {
        val sessionId = _currentSessionId.value
        val prior = lastResultAssets[sessionId].orEmpty()
        // 回合护栏 c：无搜索基数时返回明确错误引导模型改用 search_media，
        // 不再静默退化为全局重搜（那会用与既有约束无关的新结果覆盖会话搜索状态，
        // 且观测文本与真实行为脱节，诱发幻觉链）。
        if (prior.isEmpty()) {
            Logger.w(TAG, "onRefineMediaSearch without base results, asking model to search fresh")
            return SearchOutcome(
                constraint, emptyList(), 0, isRefinement = true,
                errorMessage = "没有上一轮搜索结果可细化：请改用 search_media 重新全局搜索" +
                    "（人物/时间用 person/fromMs/toMs 结构化参数）"
            )
        }

        val start = System.currentTimeMillis()
        val priorIds = prior.map { asset -> asset.id }.toSet()
        val result = runCatching {
            if (intent != null) {
                // LLM 已给出标准化意图：直接在 prior 内执行结构化过滤
                val filter = ChatGallerySearch.structuredFilterOf(intent, constraint)
                mediaSearchEngine.search(filter = filter, limitToIds = priorIds).media
            } else {
                // 兜底：字符串解析 + in-set 过滤
                val cleaned = ChatGallerySearch.cleanConstraint(constraint)
                val searchHits = mediaSearchEngine.search(cleaned, limitToIds = priorIds).media
                ChatGallerySearch.resolveRefine(prior, searchHits, cleaned)
            }
        }.getOrElse {
            Logger.w(TAG, "onRefineMediaSearch failed for '$constraint'", it)
            return SearchOutcome(constraint, emptyList(), 0, isRefinement = true)
        }

        val refined = result
        val faceInPrior = prior.count { a -> a.hasFace }
        Logger.i(
            TAG,
            "onRefineMediaSearch prior=${prior.size} hasFaceInPrior=$faceInPrior " +
                "constraint='$constraint' intent=$intent refined=${refined.size} " +
                "time=${System.currentTimeMillis() - start}ms"
        )
        // in-set 空 → 保留上一轮结果集不变，返回空细化结果。不再全局重搜 constraint：
        // 那会用与既有条件无关的新结果覆盖状态，破坏多轮收敛（用户会看到无关照片）。
        if (refined.isEmpty()) {
            return SearchOutcome(constraint, emptyList(), 0, isRefinement = true)
        }
        lastResultAssets[sessionId] = refined
        recordSearchSnapshot(sessionId, constraint, refined.size, isRefinement = true)
        return SearchOutcome(constraint, refined.map { it.id }, refined.size, isRefinement = true)
    }

    private fun recordSearchSnapshot(
        sessionId: String,
        query: String,
        totalCount: Int,
        isRefinement: Boolean
    ) {
        val assets = lastResultAssets[sessionId].orEmpty().take(SearchSnapshotBuilder.MAX_ITEMS)
        if (assets.isEmpty()) return
        val snapshot = SearchSnapshotBuilder.build(assets, query, totalCount, isRefinement)
        val list = sessionSearchSnapshots.getOrPut(sessionId) { mutableListOf() }
        list.add(snapshot)
        if (list.size > SearchSnapshotBuilder.MAX_ROUNDS) {
            list.removeAt(0)
        }
    }

    // ── ChatGallerySummaryCapability.Delegate：相册摘要 ─────────────

    override suspend fun onGetGallerySummary(includeDetails: Boolean): GallerySummary? {
        return getGallerySummaryUseCase(includeDetails)
    }

    // ── ChatRunScriptCapability.Delegate：执行 JS 脚本（端侧沙箱）─────────────

    override suspend fun onRunScript(code: String, traceId: String?): String {
        replyUsedSandbox = true
        return withContext(Dispatchers.Default) {
            val rt = getOrCreateJsRuntime()
            jsEvalMutex.withLock {
                // 含 capability.dispatch 的脚本会挂起等用户确认（最长 180s），放宽 eval 超时
                val evalTimeoutMs =
                    if (code.contains("capability.dispatch")) WRITE_EVAL_TIMEOUT_MS else DEFAULT_EVAL_TIMEOUT_MS
                // evalAsync 按「async 函数体」语义执行：顶层 return/await 合法；
                // 返回的 Promise 由引擎两段式 eval 解包（dokar3 不会自动解包顶层 Promise），
                // resolved value 作为结果，rejected 则抛出真实 JS 错误回传 LLM。
                writeConfirmationController.onScriptStarted()
                val result = try {
                    rt.evalAsync(code, evalTimeoutMs, traceId)
                } catch (e: Exception) {
                    // ADR-016：脚本失败闭环 turn 占位（瞬态 OUTPUT_ERROR，不落库）；
                    // 异常继续上抛走既有「错误回传 LLM」路径。取消是回合拆除，不算工具失败。
                    if (e is CancellationException) throw e
                    feedToolError(TurnPartsReducer.TOOL_RUN_GALLERY_SCRIPT, e.message ?: "script eval failed")
                    throw e
                } finally {
                    // 脚本结束（正常/超时/取消）：在途写确认一律拒绝——
                    // 「脚本已死，确认不再生效」，防孤儿确认在 SCRIPT_TIMEOUT 后仍执行写操作
                    writeConfirmationController.onScriptEnded()
                }
                // 产物拦截：脚本 return Chart.x({...}) → {chart:<svg>, summary:<text>}；
                // return {html:<自包含HTML>, summary:<text>} → HTML 组件卡片。
                // 渲染产物直接渲染成卡片（不喂回 LLM），summary 回传 LLM 做文字总结（省 token）。
                val obj = result as? JsValue.Obj
                val chart = obj?.entries?.get("chart") as? JsValue.Str
                val htmlCard = obj?.entries?.get("html") as? JsValue.Str
                when {
                    chart != null -> {
                        publishChartArtifact(chart.value)
                        (obj.entries["summary"] as? JsValue.Str)?.value
                            ?: stringContext().getString(R.string.chat_chart_generated)
                    }
                    htmlCard != null -> {
                        when (val sanitized = HtmlCardSanitizer.sanitize(htmlCard.value)) {
                            is HtmlCardSanitizer.Result.Ok -> {
                                // summary 一并落库（metadata html_card.summary：查看器标题/兜底封面文案）
                                val summary = (obj.entries["summary"] as? JsValue.Str)?.value
                                publishHtmlArtifact(sanitized.html, summary = summary)
                                summary ?: stringContext().getString(R.string.chat_html_card_generated)
                            }
                            is HtmlCardSanitizer.Result.Rejected -> {
                                // ADR-016：清洗拒绝闭环 turn 占位（瞬态 OUTPUT_ERROR，不落库）
                                feedToolError(TurnPartsReducer.TOOL_RENDER_HTML, sanitized.reason)
                                sanitized.reason
                            }
                        }
                    }
                    else -> {
                        result.toJson()
                    }
                }
            }
        }
    }

    /** 将图表交给当前 Turn 的 Artifact 缓冲区；无活动 Turn 时使用独立任务交付 Turn。 */
    private suspend fun publishChartArtifact(svg: String) {
        if (turnCoordinator.hasActiveTurn() == true) {
            turnCoordinator.publishChart(svg)
            return
        }
        val context = detachedTurn(_currentSessionId.value, IntentId.DRAW_CHART)
        turnCoordinator.publishDetached(context, ArtifactDraftFactories.chart(context, svg))
        // ADR-016：产物回填 turn 装配器（占位原位填充；无待关联调用时 no-op）
        feedToolOutput(TurnPartsReducer.TOOL_DRAW_CHART) { toolCallId ->
            MessagePart.Chart(partId = toolCallId, svg = svg)
        }
    }

    /** 将清洗后的 HTML 交给当前 Turn；展示形态与测高写入 Artifact metadata。 */
    private suspend fun publishHtmlArtifact(html: String, summary: String? = null, display: String? = null) {
        if (turnCoordinator.hasActiveTurn() == true) {
            turnCoordinator.publishHtml(html, summary, display)
            return
        }
        val meta = HtmlCardMeta(
            display = display?.trim()?.lowercase()?.ifBlank { null },
            summary = summary?.ifBlank { null }
        )
        val context = detachedTurn(_currentSessionId.value, IntentId.RENDER_RICH_HTML)
        turnCoordinator.publishDetached(context, ArtifactDraftFactories.html(context, html, summary, display))
        // ADR-016：产物回填 turn 装配器（同 publishChartArtifact）
        feedToolOutput(TurnPartsReducer.TOOL_RENDER_HTML) { toolCallId ->
            MessagePart.HtmlCard(partId = toolCallId, html = html, meta = meta)
        }
    }

    /** 将 HTML 的展示形态和测高写入 Artifact metadata，重启后沿用同一判定。 */
    fun persistHtmlCardDisplayMode(messageId: String, mode: HtmlCardDisplayMode, measuredHeightPx: Int?) {
        viewModelScope.launch(Dispatchers.Default) {
            val ref = chatMessageDao.getMessageById(messageId)?.decodeParts()
                ?.filterIsInstance<MessagePart.ArtifactRef>()?.firstOrNull() ?: return@launch
            conversationStore.updateArtifactMetadata(
                messageId,
                ref.artifactId,
                buildMap {
                    put("displayMode", mode.name)
                    measuredHeightPx?.takeIf { it > 0 }?.let { put("measuredHeightPx", it.toString()) }
                },
            )
        }
    }

    /**
     * draw_chart 工具落点：用端侧 Chart 生成器把 [labels]/[values] 画成 [type] 图，
     * 渲染结果插入聊天；返回 summary（回传 LLM 做文字总结）。
     */
    override suspend fun onDrawChart(
        type: String,
        title: String,
        labels: List<String>,
        values: List<Double>,
        unit: String?,
        traceId: String?
    ): String = withContext(Dispatchers.Default) {
        val rt = getOrCreateJsRuntime()
        jsEvalMutex.withLock {
            val fn = when (type.lowercase().trim()) {
                "line" -> "line"
                "pie" -> "pie"
                else -> "bar"
            }
            val args = JSONObject()
                .put("title", title)
                .put("labels", JSONArray(labels))
                .put("values", JSONArray(values))
                .apply { if (!unit.isNullOrBlank()) put("unit", unit) }
                .toString()
            val result = try {
                rt.eval("Chart." + fn + "(" + args + ")", traceId)
            } catch (e: Exception) {
                // ADR-016：eval 失败闭环 turn 占位（瞬态 OUTPUT_ERROR，不落库）；
                // 异常继续上抛走既有「错误回传 LLM」路径。取消不算工具失败。
                if (e is CancellationException) throw e
                feedToolError(TurnPartsReducer.TOOL_DRAW_CHART, e.message ?: "chart eval failed")
                throw e
            }
            val obj = result as? JsValue.Obj
            val chart = obj?.entries?.get("chart") as? JsValue.Str
            if (chart != null) publishChartArtifact(chart.value)
            (obj?.entries?.get("summary") as? JsValue.Str)?.value
                ?: stringContext().getString(R.string.chat_chart_generated)
        }
    }

    /**
     * render_html 工具落点：[html] 清洗（[HtmlCardSanitizer]）后作为 HTML_CARD 消息落库，
     * 由 HtmlCard 离线 WebView 渲染；[display] 为 LLM 声明的展示形态（inline/fullpage，
     * 落库 metadata，端侧测高兜底终判）；返回 summary（回传 LLM 做文字总结）。
     * 清洗拒绝（超限等）时不落库，原因直接回传 LLM 引导重新生成。
     */
    override suspend fun onRenderHtml(
        html: String,
        summary: String?,
        display: String?,
        traceId: String?
    ): String = withContext(Dispatchers.Default) {
        if (turnCoordinator.shouldRejectHtml() == true) {
            return@withContext "普通照片浏览不调用 render_html；请结束回合，由端侧交付原生 PhotoGrid"
        }
        when (val result = HtmlCardSanitizer.sanitize(html)) {
            is HtmlCardSanitizer.Result.Ok -> {
                publishHtmlArtifact(result.html, summary = summary, display = display)
                summary?.takeIf { it.isNotBlank() }
                    ?: stringContext().getString(R.string.chat_html_card_generated)
            }
            is HtmlCardSanitizer.Result.Rejected -> {
                Logger.w(TAG, "render_html rejected: ${result.reason}")
                // ADR-016：清洗拒绝闭环 turn 占位（瞬态 OUTPUT_ERROR，不落库）
                feedToolError(TurnPartsReducer.TOOL_RENDER_HTML, result.reason)
                result.reason
            }
        }
    }

    /**
     * 获取或创建持久化 JsRuntime，注册全部 gallery/media handler（只注册一次）。
     */
    private fun getOrCreateJsRuntime(): JsRuntime {
        persistentJsRuntime?.let { return it }
        return synchronized(this) {
            persistentJsRuntime?.let { return it }
            val rt = JsRuntime(
                engine = QuickJsEngine(
                    onLog = { msg -> Log.i("PoLang:Js", msg) },
                    evalTimeoutMs = 5_000,
                ),
                scope = viewModelScope,
                source = "chat",
            )
            // 注入 Chart 图表生成器（bar/line/pie → SVG）。失败仅告警，不阻断脚本能力。
            runCatching { rt.eval(loadChartBootstrapJs(context)) }
                .onFailure { Logger.w(TAG, "Chart bootstrap failed", it) }
            // gallery.*/media.* 只读 handler（唯一注册点，与 Debug 演示共用）
            registerGalleryHandlers(
                rt, getGallerySummaryUseCase, queryGalleryMediaUseCase, personDao, controlledVocab,
                scanProgressProvider = { TagGenerationService.sessionProgress.value },
            )
            // capability.dispatch：JS → CapabilityRegistry 写通路（写操作经用户确认；仅 chat 链路注册）
            rt.register(capabilityDispatchHandler.asNativeHandler())
            Log.i(TAG, "Persistent JsRuntime created with ${rt.handlerNames()} handlers")
            persistentJsRuntime = rt
            rt
        }
    }

    override fun onCleared() {
        super.onCleared()
        persistentJsRuntime?.close()
        persistentJsRuntime = null
        // adjustImageHandler 闭包捕获 this：ViewModel 销毁后必须摘除，否则进程级单例 ChatToolService 长期持有
        ChatToolService.getInstance().adjustImageHandler = null
        // browser 直播卡 delegate 反注册 + WS 全断（P1-3b 迁入 controller）
        browserLiveController.shutdown()
    }

    // ── 浏览器直播卡（P1-3b 拆出，实现见 BrowserLiveSessionController；以下为 UI/turn 调用面转发）──

    fun watchBrowserSession(sessionId: String) = browserLiveController.watchBrowserSession(sessionId)

    fun unwatchBrowserSession(sessionId: String) = browserLiveController.unwatchBrowserSession(sessionId)

    fun sendBrowserAction(sessionId: String, action: String, params: JSONObject) =
        browserLiveController.sendBrowserAction(sessionId, action, params)

    fun takeControlBrowserSession(sessionId: String) = browserLiveController.takeControlBrowserSession(sessionId)

    fun releaseBrowserSessionControl(sessionId: String) = browserLiveController.releaseBrowserSessionControl(sessionId)

    fun stopBrowserSession(sessionId: String) = browserLiveController.stopBrowserSession(sessionId)

    // ── ChatStartTagScanCapability.Delegate：TAG 扫描控制 ─────────────

    override suspend fun onStartTagScan(
        action: String,
        taskType: String?,
        mode: String?
    ): StartTagScanResult {
        return startTagScanUseCase(action = action, taskType = taskType, mode = mode)
    }

    // ── ChatMediaWriteCapability.Delegate：媒体写操作（删除/收藏/选中）─────────

    /**
     * 删除：复用 [AndroidMediaRepository] 删除路径；API 29/30+ 需系统授权时，
     * 通过 [deleteAuthRequest] 交给 ChatScreen 既有 launcher 弹系统授权框。
     */
    override suspend fun onDeleteMedia(mediaIds: List<String>): String {
        val ids = mediaIds.mapNotNull { it.toLongOrNull() }
        if (ids.isEmpty()) return stringContext().getString(R.string.chat_write_no_valid_ids)
        mediaRepository.deleteMediaByIds(ids)

        mediaRepository.getPendingRecoverableIntentSender()?.let { sender ->
            _deleteAuthRequest.value = MediaViewModel.DeleteAuthRequest.Api29(sender)
            return stringContext().getString(R.string.chat_delete_started_pending, ids.size)
        }
        val pendingUris = mediaRepository.getPendingDeleteUris().map { uriString -> Uri.parse(uriString) }
        if (pendingUris.isNotEmpty()) {
            _deleteAuthRequest.value = MediaViewModel.DeleteAuthRequest.Api30(pendingUris)
            return stringContext().getString(R.string.chat_delete_started_pending, ids.size)
        }
        return stringContext().getString(R.string.chat_deleted_n, ids.size)
    }

    override suspend fun onFavoriteMedia(mediaId: String, favorite: Boolean): String {
        _favoriteMediaIds.value =
            if (favorite) _favoriteMediaIds.value + mediaId else _favoriteMediaIds.value - mediaId
        Logger.d(TAG, "Favorite media $mediaId = $favorite (session level)")
        return if (favorite) {
            stringContext().getString(R.string.chat_favorited_one)
        } else {
            stringContext().getString(R.string.chat_unfavorited_one)
        }
    }

    override suspend fun onSelectMedia(mediaId: String, selected: Boolean): String {
        _selectedMediaIds.value =
            if (selected) _selectedMediaIds.value + mediaId else _selectedMediaIds.value - mediaId
        Logger.d(TAG, "Select media $mediaId = $selected (session level)")
        return if (selected) {
            stringContext().getString(R.string.chat_selected_one)
        } else {
            stringContext().getString(R.string.chat_unselected_one)
        }
    }

    /** 分享：解析 id → MediaAsset 后直接拉系统分享面板（无需相册页在场）。 */
    override suspend fun onShareMedia(mediaIds: List<String>): String {
        val ids = mediaIds.mapNotNull { it.toLongOrNull() }
        // 批量 DAO 直查优先（不触发 getMediaById 的 allMedia 全库反查），回退只补缺口
        val byId = runCatching { mediaRepository.getMediaByIds(ids) }
            .getOrElse { if (it is CancellationException) throw it else emptyList() }
            .associateBy { it.id }
        val assets = ids.mapNotNull { id ->
            byId[id] ?: runCatching { mediaRepository.resolveMediaUri(id) }
                .getOrElse { if (it is CancellationException) throw it else null }
                ?.let { uri ->
                    MediaAsset(
                        id = id,
                        uri = uri,
                        type = if (uri.contains("/video/")) MediaType.VIDEO else MediaType.PHOTO,
                        captureDate = 0L,
                        fileName = uri.substringAfterLast('/'),
                    )
                }
        }
        if (assets.isEmpty()) return stringContext().getString(R.string.chat_write_no_valid_ids)
        shareMediaAssets(context, assets)
        return stringContext().getString(R.string.chat_share_opened_n, assets.size)
    }

    /**
     * 本地回合终稿统一落库：回滚闸 on 且终稿嗅探为
     * OpenUI 程序 → 落 `data_genui_program` part（与云端 shared CloudTurnProjection 同款
     * part 构造，端侧语言版本恒为 [OpenUiContract.LANG_VERSION]）；reasoning/source
     * parts 随行在卡前（排序立法同 [insertAgentMessage]）。
     * 开关 off（回滚位）或非程序文本（防御不可达——engine 层 ensureValidProgram 已兜底
     * 包程序，T6）→ 原 [insertAgentMessage] 文本路径，行为逐字节不变。
     */
    private suspend fun detachedTurn(sessionId: String, intent: IntentId): TurnContext = TurnContext(
        turnId = UUID.randomUUID().toString(),
        sessionId = sessionId,
        origin = TurnOrigin.TASK,
        intent = intent,
        runtimeOwner = TurnRuntimeOwner.LOCAL,
        traceId = null,
        replyLanguage = userSettingsRepository.appLanguageFlow.first()
            .toReplyLanguage(Locale.getDefault().toLanguageTag()),
    )

    private suspend fun insertAssistantFinalMessage(
        text: String,
        modelUsed: String,
        performance: LlmPerformance?,
        reasoningParts: List<MessagePart.Reasoning>,
        sourceParts: List<MessagePart.SourceUrl>,
        deliverables: Set<IntentId> = emptySet(),
    ) {
        turnCoordinator.finish(
            text = text,
            deliverables = deliverables,
            reasoning = reasoningParts,
            sources = sourceParts,
            performance = performance,
            allowGenUi = userSettingsRepository.localTurnOpenUiEnabledFlow.first(),
            modelUsed = modelUsed,
        )
    }

    /** OpenUI 卡交互态持久化（US-7 对偶，openui P2）：同 part id 覆写，重建时作初始 state。 */
    suspend fun persistOpenUiViewState(messageId: String, viewState: String) {
        val entity = chatMessageDao.getMessageById(messageId) ?: return
        val ref = entity.decodeParts().filterIsInstance<MessagePart.ArtifactRef>().firstOrNull() ?: return
        conversationStore.updateArtifactMetadata(messageId, ref.artifactId, mapOf("viewState" to viewState))
    }

    /** 非挂起包装：组合作用域随页面离开即取消会丢选择态，统一改由 viewModelScope 承载。 */
    fun persistOpenUiViewStateAsync(messageId: String, viewState: String) {
        viewModelScope.launch { persistOpenUiViewState(messageId, viewState) }
    }

    private suspend fun ensureSessionExists(sessionId: String) {
        val existing = chatSessionDao.getSession(sessionId)
        if (existing == null) {
            chatSessionDao.insertSession(
                ChatSessionEntity(
                    sessionId = sessionId,
                    title = if (sessionId == "default") "New Chat" else "Chat"
                )
            )
        }
    }

    /**
     * 根据用户的第一条消息自动生成会话标题（parts-first：经 [projectChatRow] 取首条
     * 用户消息的投影口径——图主导取固定图片标题，文本取投影正文）。
     */
    private fun generateAutoTitle(firstUserParts: List<MessagePart>): String {
        val projection = projectChatRow(firstUserParts, ModelInputRole.USER)
        return ChatTitleGenerator.generateTitle(
            firstUserMessageType = projection.type,
            textContent = projection.content,
            imageTitle = stringContext().getString(R.string.chat_title_image_first),
            fallbackTitle = stringContext().getString(R.string.new_chat)
        )
    }

    /**
     * 如果当前标题仍是系统默认值，则将其更新为自动生成的标题。
     *
     * 保护用户手动重命名的标题不被覆盖。
     */
    private suspend fun updateSessionTitleIfDefault(
        sessionId: String,
        candidateTitle: String
    ) {
        val session = chatSessionDao.getSession(sessionId) ?: return
        if (!isDefaultTitle(session.title)) return
        chatSessionDao.updateTitle(sessionId, candidateTitle)
        Logger.i(TAG, "Auto-updated session title to: $candidateTitle")
    }

    /**
     * 判断标题是否为系统默认标题。
     */
    private fun isDefaultTitle(title: String): Boolean {
        if (title.isBlank()) return true
        if (title == "New Chat" || title == "Chat") return true
        if (title == stringContext().getString(R.string.new_chat)) return true
        return false
    }

    /**
     * 插入 AI 回复/命令结果到 Room（parts-first：Text part 直建，performance 走附加 metadata）。
     * [reasoningParts]/[sourceParts]（值域终态 §6.1/§6.2）：流式 turn 的思考链与 web_search
     * 引用随终稿文本一并落库（终态 parts = reasoning… + Text + source…，排序立法同
     * TurnPartsReducer）；缺省空 = 纯文本行（既有全部非流式调用点行为不变）。
     */
    private suspend fun insertAgentMessage(
        sessionId: String,
        content: String,
        modelUsed: String,
        performance: LlmPerformance? = null,
        reasoningParts: List<MessagePart.Reasoning> = emptyList(),
        sourceParts: List<MessagePart.SourceUrl> = emptyList(),
    ) {
        turnCoordinator.appendText(
            sessionId = sessionId,
            text = content,
            modelUsed = modelUsed,
            performance = performance,
            reasoning = reasoningParts,
            sources = sourceParts,
        )
    }

    /**
     * 插入一条带结果图的 AI 消息（parts-first：agent Image part 直建，ref/saved 由 part
     * 承载；原 content 列 caption 从未上屏——isImage 气泡只显图，不再落列）。
     */
    private suspend fun insertAgentImageMessage(
        sessionId: String,
        imageUri: String,
        modelUsed: String,
        performance: LlmPerformance? = null
    ) {
        if (turnCoordinator.hasActiveTurn() == true) {
            turnCoordinator.publishMedia(imageUri, saved = false, modelUsed = modelUsed, performance = performance)
            return
        }
        val context = detachedTurn(sessionId, IntentId.EDIT_IMAGE)
        turnCoordinator.publishDetached(
            context,
            ArtifactDraftFactories.media(context, imageUri, saved = false),
            modelUsed = modelUsed,
            performance = performance,
        )
    }

    /**
     * 插入对话式图片编辑结果消息（parts-first：EditResult part 直建——description 即
     * 气泡说明、ref 即结果图、suggestions 为可继续执行的推荐话术）。
     */
    @VisibleForTesting
    internal suspend fun insertEditResultMessage(
        sessionId: String,
        imageUri: String,
        explanation: String,
        modelUsed: String,
        performance: LlmPerformance? = null
    ) {
        val suggestions = listOf(
            stringContext().getString(R.string.chat_edit_suggestion_brighter),
            stringContext().getString(R.string.chat_edit_suggestion_fine_tune),
        )
        if (turnCoordinator.hasActiveTurn() == true) {
            turnCoordinator.publishEditResult(
                imageUri,
                explanation,
                suggestions,
                modelUsed = modelUsed,
                performance = performance,
            )
            return
        }
        val context = detachedTurn(sessionId, IntentId.EDIT_IMAGE)
        turnCoordinator.publishDetached(
            context,
            ArtifactDraftFactories.editResult(context, imageUri, explanation, suggestions),
            modelUsed = modelUsed,
            performance = performance,
        )
    }

    /** 插入候选卡组消息（parts-first：OptimizeCandidates part 直建），并按推荐卡初始化选中态。 */
    @VisibleForTesting
    internal suspend fun insertOptimizeCandidatesMessage(
        sessionId: String,
        messageId: String,
        group: OptimizeCandidateGroup,
        modelUsed: String
    ) {
        if (turnCoordinator.hasActiveTurn() == true) {
            val committedMessageId = turnCoordinator.publishOptimize(messageId, group, modelUsed)
            optimizeGachaController?.rekeyPending(messageId, committedMessageId)
            _gachaSelections.value = _gachaSelections.value + (committedMessageId to group.recommendedIndex)
            return
        }
        val context = detachedTurn(sessionId, IntentId.EDIT_IMAGE)
        val committedMessageId = turnCoordinator.publishDetached(
            context,
            ArtifactDraftFactories.optimize(context, messageId, group),
            modelUsed = modelUsed,
        )
        optimizeGachaController?.rekeyPending(messageId, committedMessageId)
        _gachaSelections.value = _gachaSelections.value + (committedMessageId to group.recommendedIndex)
    }

    /** 点选候选卡（同时触发全屏预览，由 UI 侧处理）。 */
    fun onOptimizeGachaSelection(messageId: String, index: Int) {
        _gachaSelections.value = _gachaSelections.value + (messageId to index)
    }

    /**
     * 换一组：重抽并覆写该条消息。
     *
     * @param onResult true=成功；false=不可用（UI toast，卡条保持）
     */
    fun onOptimizeGachaReroll(messageId: String, onResult: (Boolean) -> Unit) {
        val controller = optimizeGachaController ?: return
        if (messageId in _gachaRerolling.value) return // 防抖：换一组期间忽略重复点击
        _gachaRerolling.value = _gachaRerolling.value + messageId
        viewModelScope.launch {
            try {
                when (val outcome = controller.reroll(messageId)) {
                    is ChatOptimizeGachaController.RerollOutcome.Rerolled -> {
                        turnCoordinator.replaceOptimize(
                            messageId = messageId,
                            sessionId = _currentSessionId.value,
                            group = outcome.group,
                            language = userSettingsRepository.appLanguageFlow.first()
                                .toReplyLanguage(Locale.getDefault().toLanguageTag()),
                        )
                        _gachaSelections.value = _gachaSelections.value + (messageId to outcome.group.recommendedIndex)
                        onResult(true)
                    }
                    ChatOptimizeGachaController.RerollOutcome.Expired,
                    ChatOptimizeGachaController.RerollOutcome.Unavailable -> onResult(false)
                }
            } finally {
                _gachaRerolling.value = _gachaRerolling.value - messageId
            }
        }
    }

    /**
     * 就用这张：全尺寸渲染 → 该条消息 parts 整体改写为 agent Image 结果消息
     * （[replacePartsMessage] 同 id 覆写，复用 insert-replace 模式）。
     *
     * @param onResult true=成功；false=失败（UI toast，卡条保持可重试）
     */
    fun onOptimizeGachaConfirm(messageId: String, candidateIndex: Int, onResult: (Boolean) -> Unit) {
        val controller = optimizeGachaController ?: return
        viewModelScope.launch {
            val result = controller.confirm(messageId, candidateIndex)
            if (result == null) {
                onResult(false)
                return@launch
            }
            conversationStore.readArtifact(messageId)?.let { artifact ->
                conversationStore.replaceArtifact(
                    messageId,
                    artifact.copy(
                        kind = com.mamba.picme.domain.artifact.ArtifactKind.MEDIA,
                        slot = "media",
                        revisionId = "r-${UUID.randomUUID()}",
                        content = com.mamba.picme.domain.artifact.ArtifactContent.Reference(
                            result.imageUri,
                            "image/*",
                        ),
                        rendererHint = com.mamba.picme.domain.artifact.RendererHint.NATIVE_MEDIA,
                        metadata = artifact.metadata + ("saved" to "false"),
                    ),
                )
            }
            _gachaSelections.value = _gachaSelections.value - messageId
            onResult(true)
        }
    }

    /** 废弃会话的 pending 卡条（落库 dismiss）；在用户发新消息/切会话等打断点调用。 */
    private suspend fun discardPendingOptimizeGacha(sessionId: String = _currentSessionId.value) {
        optimizeGachaController?.discardPending(sessionId)
    }

    /**
     * 仅暂存图片：复制到内部存储 + 设 [_lastUserImageUri]，**不**插入消息、**不**触发推理。
     * 返回持久化后的路径字符串；失败返回 null。供 Chat 输入框「缩略图预览」用。
     */
    fun stageImage(uri: Uri): String? {
        val persisted = persistImage(uri) ?: return null
        _lastUserImageUri.value = persisted
        return persisted
    }

    /**
     * 按 [intent] 发送「图 + 意图/文字」。`uri` 为已通过 [stageImage] 持久化的内部存储路径。
     * - 文字非空：作为 Agent 指令，图片经 [_lastUserImageUri] 作为上下文（[sendMessage]）。
     * - [ImageIntent.FIND_SIMILAR]：以图搜图，命中集写入搜索基数后触发 LLM 回合出图集卡，否则提示无结果。
     * - [ImageIntent.UNDERSTAND]（默认）：复用 [sendImageMessage] 的图像理解链路。
     * 注意：[ImageIntent.EDIT] 由 UI 直接跳 PhotoEditor，不应进入本方法。
     */
    fun sendImageWithIntent(uri: String, intent: ImageIntent, text: String?) {
        launchChatRound {
            val sessionId = _currentSessionId.value
            try {
                ensureSessionExists(sessionId)
                when {
                    !text.isNullOrBlank() -> sendMessage(text, uri)
                    intent == ImageIntent.FIND_SIMILAR -> {
                        // 横滑卡退役改道：不再端侧直插横滑卡；命中集写入搜索基数
                        //（lastResultAssets + 快照，ids 经 recentSearchResults 进模型上下文），
                        // 随后触发正常 LLM 回合，由模型经 render_html 出图集卡（media://{id}）。
                        _isProcessing.value = true
                        val bitmap = BitmapSampling.decodeFile(uri, CHAT_IMAGE_MAX_PX)
                        val assets = if (bitmap != null) {
                            mediaSearchEngine.searchByImage(bitmap)
                        } else {
                            emptyList()
                        }
                        _isProcessing.value = false
                        if (assets.isNotEmpty()) {
                            lastResultAssets[sessionId] = assets
                            val query = stringContext().getString(R.string.chat_intent_find_similar)
                            recordSearchSnapshot(sessionId, query, assets.size, isRefinement = false)
                            sendMessage(query, uri)
                        } else {
                            insertAgentMessage(
                                sessionId,
                                stringContext().getString(R.string.gallery_search_no_results),
                                "gallery_search"
                            )
                        }
                    }
                    else -> sendImageMessage(Uri.fromFile(java.io.File(uri)))
                }
                chatSessionDao.touchSession(sessionId)
            } catch (e: CancellationException) {
                // 主动停止（stopGeneration）：静默收场，内部状态由各子路径自行复位
                _isProcessing.value = false
                throw e
            } catch (e: Exception) {
                Logger.e(TAG, "sendImageWithIntent failed", e)
                _isProcessing.value = false
            }
        }
    }

    /**
     * 发送图片消息，通过端侧 VLM 进行图像理解。
     *
     * 引擎跟随设置页「打标模型」选择（与打标同源，见 [TaggerModelSelector]）：
     * Florence-2 走 ONNX caption 管线，qwen3_vl_2b 走 MNN imageInference。
     */
    fun sendImageMessage(imageUri: Uri) {
        launchChatRound {
            val sessionId = _currentSessionId.value
            try {
                ensureSessionExists(sessionId)
                _isProcessing.value = true

                // 0. 将图片复制到内部存储（content:// URI 权限在进程重启后失效）
                val persistedUri = persistImage(imageUri)
                if (persistedUri == null) {
                    insertAgentMessage(sessionId, stringContext().getString(R.string.chat_image_save_failed), "error")
                    return@launchChatRound
                }

                // 1. 保存用户图片消息到 Room（parts-first：user 纯图单 Image part，ref = 内部存储路径）
                val userParts = listOf(MessagePart.Image(partId = "p0", ref = persistedUri))
                conversationStore.appendUserParts(sessionId, userParts)
                _lastUserImageUri.value = persistedUri
                chatSessionDao.touchSession(sessionId)

                // 1.5 自动命名：根据用户的第一条消息生成会话标题
                val messageCount = chatMessageDao.getMessageCount(sessionId)
                if (messageCount == 1) {
                    updateSessionTitleIfDefault(sessionId, generateAutoTitle(userParts))
                }

                // 1.6 按设置页打标模型解析图像理解引擎（与打标同源，AUTO 由 TaggerModelSelector 兜底）
                val scheduler = tagGenerationScheduler
                val modelKey = withContext(Dispatchers.IO) {
                    scheduler?.currentTaggerModelKey()
                } ?: FALLBACK_IMAGE_MODEL_KEY

                // 2. 创建流式占位
                val streamingId = "streaming_${System.currentTimeMillis()}"
                _streamingMessage.value = ChatMessageUi(
                    id = streamingId,
                    type = ChatMessageType.TEXT,
                    role = ModelInputRole.ASSISTANT,
                    content = stringContext().getString(R.string.chat_analyzing_image),
                    modelUsed = modelKey,
                    isStreaming = true,
                    isThinking = true
                )

                // 3. 加载 Bitmap
                val bitmap = BitmapSampling.decodeStream(
                    { context.contentResolver.openInputStream(imageUri) },
                    CHAT_IMAGE_MAX_PX
                )
                if (bitmap == null) {
                    _streamingMessage.value = null
                    insertAgentMessage(sessionId, stringContext().getString(R.string.chat_image_load_failed), "error")
                    return@launchChatRound
                }

                // 4. 按解析出的模型执行图像理解：Florence-2 走 ONNX caption 管线，其余走 MNN imageInference
                if (modelKey == TaggerModelSelector.defaultKey) {
                    // Florence-2（ONNX，不走 MNN）：复用 scheduler 的 caption + en→zh 翻译管线
                    val description = scheduler?.describeImage(bitmap)
                    _streamingMessage.value = null
                    if (description.isNullOrBlank()) {
                        insertAgentMessage(
                            sessionId,
                            stringContext().getString(R.string.chat_model_not_loaded_guide, modelKey),
                            "error"
                        )
                        return@launchChatRound
                    }
                    insertAgentMessage(sessionId = sessionId, content = description, modelUsed = modelKey)
                    // 将图片分析结果保存到 MemoryManager，使后续文本消息能引用图片上下文
                    orchestrator.appendConversation(
                        sessionId = sessionId,
                        userInput = "请描述这张图片",
                        assistantResponse = description
                    )
                    cleanupIfNeeded(sessionId)
                    return@launchChatRound
                }

                // MNN VLM（qwen3_vl_2b）：显式传 modelId 跟随设置，提示词按 UI 语言直出
                if (!orchestrator.localModelService.isModelLoaded) {
                    _streamingMessage.value = ChatMessageUi(
                        id = streamingId,
                        type = ChatMessageType.TEXT,
                        role = ModelInputRole.ASSISTANT,
                        content = stringContext().getString(R.string.chat_loading_model),
                        modelUsed = modelKey
                    )
                }
                val strategy = withContext(Dispatchers.IO) {
                    ImageDescriptionStrategyResolver.resolve(modelKey, userSettingsRepository.getAppLanguageBlocking())
                }
                val inferenceResult = orchestrator.localModelService.withModelLoaded(
                    modelId = modelKey,
                    caller = "ChatViewModel:imageInference"
                ) { engine ->
                    // 接口视图只有 ByteArray 入参；Bitmap 便捷重载是 LocalLlmEngine 的
                    // Android 专有 API，组合根保证实际类型（同一单例）。
                    (engine as LocalLlmEngine).imageInference(
                        systemPrompt = strategy.systemPrompt,
                        userPrompt = strategy.userPrompt,
                        bitmap = bitmap,
                        maxTokens = 256
                    )
                }

                if (inferenceResult.isFailure) {
                    _streamingMessage.value = null
                    val error = inferenceResult.exceptionOrNull()
                    val unknown = stringContext().getString(R.string.chat_unknown_error)
                    val message = if (error is LlmModelNotFoundException || error?.message?.contains("模型") == true) {
                        stringContext().getString(R.string.chat_model_not_loaded, error?.message ?: unknown)
                    } else {
                        stringContext().getString(R.string.chat_image_process_error, error?.message ?: unknown)
                    }
                    insertAgentMessage(sessionId, message, "error")
                    return@launchChatRound
                }
                val response = inferenceResult.getOrThrow()

                // 清除流式占位
                _streamingMessage.value = null

                if (response.isBlank()) {
                    insertAgentMessage(sessionId, stringContext().getString(R.string.chat_model_empty_response), "error")
                } else {
                    insertAgentMessage(
                        sessionId = sessionId,
                        content = response,
                        modelUsed = modelKey,
                        // LlmGenerationMetrics 是 Android actual 类型（shared androidMain），
                        // commonMain 的 LocalModelService 不再透出；经组合根取同一引擎实例读取。
                        performance = AndroidAgentComposition.localLlmEngine.lastGenerationMetrics?.toLlmPerformance()
                    )
                    // 将图片分析结果保存到 MemoryManager，使后续文本消息能引用图片上下文
                    orchestrator.appendConversation(
                        sessionId = sessionId,
                        userInput = strategy.userPrompt,
                        assistantResponse = response
                    )
                }

                cleanupIfNeeded(sessionId)
            } catch (e: CancellationException) {
                // 主动停止（stopGeneration）：清占位静默收场（端侧 VLM 无半截流式可保留），
                // isProcessing 由 finally 复位
                _streamingMessage.value = null
                throw e
            } catch (e: Exception) {
                Logger.e(TAG, "Failed to send image message", e)
                _streamingMessage.value = null
                insertAgentMessage(
                    sessionId,
                    stringContext().getString(
                        R.string.chat_image_process_error,
                        e.message ?: stringContext().getString(R.string.chat_unknown_error),
                    ),
                    "error"
                )
            } finally {
                _isProcessing.value = false
            }
        }
    }

    /**
     * 切换当前模型（chat 页仅远程：Remote 为唯一选项，同步远程配置到 AgentOrchestrator）。
     */
    fun switchModel(model: ChatModelOption) {
        _currentModel.value = model
        viewModelScope.launch {
            try {
                // 同步到 AgentOrchestrator（复用已有的远程配置）
                val existingRemoteConfig = orchestrator.getUserRemoteConfig()
                orchestrator.updateRemoteRuntimeConfig(
                    remoteConfig = existingRemoteConfig,
                    privacyLevel = AiAgentPrivacyLevel.STRICT
                )
                Logger.i(TAG, "Model switched to: ${model.labelRes}")
            } catch (e: Exception) {
                Logger.e(TAG, "Failed to sync model switch", e)
            }
        }
    }

    /**
     * 切换 chat 远程模型（官方 / 用户自配某项）。chat 仅远程：配置 orchestrator 用对应 RemoteModelConfig。
     */
    fun switchModel(modelId: String) {
        val model = _availableModels.value.find { it.id == modelId } ?: return
        _selectedModelId.value = modelId
        viewModelScope.launch {
            try {
                userSettingsRepository.updateAiAgentSelectedRemoteModel(modelId)
                orchestrator.updateRemoteRuntimeConfig(
                    remoteConfig = effectiveRemoteConfig(model),
                    privacyLevel = AiAgentPrivacyLevel.STRICT
                )
                Logger.i(TAG, "chat model switched: ${model.displayName} (${model.remoteConfig.baseUrl})")
            } catch (e: Exception) {
                Logger.e(TAG, "Failed to switch chat model", e)
            }
        }
    }

    /**
     * 清空当前会话
     */
    fun clearChat() {
        viewModelScope.launch {
            try {
                val sessionId = _currentSessionId.value
                optimizeGachaController?.discardPending(sessionId)
                (context as? PoLangApplication)?.container?.mcpAppArtifactRepository?.deleteSession(sessionId)
                chatMessageDao.deleteAllMessagesBySession(sessionId)
                chatSessionDao.updateTitle(sessionId, "New Chat")
                // 分层记忆 M4 删除传播：短期轨（Koog 记忆）同步清除，下次推理从零窗口起步
                runCatching { orchestrator.clearChatMemory(sessionId) }
                    .onFailure { error -> Logger.w(TAG, "Failed to clear session memory: ${error.message}") }
                _messages.value = emptyList()
                // 选中态是纯 UI 内存态，消息删光后整体清理，回退到推荐卡高亮即可
                _gachaSelections.value = emptyMap()
                // 搜索/路由状态同步清理：消息已删，旧搜索基数不应再驱动 refine（路由层
                // hasSearchBase 派生自 recentSearchResults）
                lastResultAssets.remove(sessionId)
                sessionSearchSnapshots.remove(sessionId)
                // 云端会话终结传播（会话卫生）：清空 = 语境重置，云端会话同步终结
                // （服务端事件流仍持旧上下文），下回合经 ensureCloudSession 懒建新会话
                finishCloudSession(sessionId)
                Logger.i(TAG, "Chat cleared for session: $sessionId")
            } catch (e: Exception) {
                Logger.e(TAG, "Failed to clear chat", e)
            }
        }
    }

    /**
     * 如果消息数超过上限，删除最早的消息
     */
    private suspend fun cleanupIfNeeded(sessionId: String) {
        try {
            val count = chatMessageDao.getMessageCount(sessionId)
            if (count > MAX_MESSAGES) {
                val excess = count - MAX_MESSAGES
                chatMessageDao.deleteOldestMessages(sessionId, excess)
                Logger.i(TAG, "Cleaned up $excess old messages for session $sessionId")
            }
        } catch (e: Exception) {
            Logger.w(TAG, "Failed to cleanup messages", e)
        }
    }

    @Suppress("CyclomaticComplexMethod") // 待重构：toUiModel 按消息类型映射抽表
    private fun ChatMessageEntity.toUiModel(): ChatMessageUi {
        // ADR-016：parts 优先投影——primary part 定 [ChatMessageType]
        // （纯 kind 枚举，D2a 9 值；role 由消息级 role 列独立承载，type 不再有
        // USER_/AGENT_ 前缀变体）；平铺字段（chartSvg/htmlContent/…/engineerTask）
        // 一律自 parts 提取，不再按 type 字符串守卫；performance/claudeAgent 仍从
        // metadata 解析（现状不变）。
        val parts = decodeParts()
        // 判型锚单点立法（值域终态 🟡2）：primaryPartOf 排除 reasoning/source/tombstone，
        // 与写侧投影 projectChatRow 同源——防 [Reasoning, Chart] 形态行读侧判型落 TEXT
        val primary = primaryPartOf(parts)
        val role = roleOf(this.role)
        return ChatMessageUi(
            id = id,
            type = when (primary) {
                is MessagePart.Text -> ChatMessageType.TEXT
                is MessagePart.Image -> if (role == ModelInputRole.USER && parts.any { it is MessagePart.Text }) {
                    ChatMessageType.IMAGE_TEXT
                } else {
                    ChatMessageType.IMAGE
                }
                is MessagePart.Chart -> ChatMessageType.CHART
                is MessagePart.HtmlCard -> ChatMessageType.HTML_CARD
                is MessagePart.InteractiveApp -> ChatMessageType.TEXT
                is MessagePart.TaskCard -> ChatMessageType.TASK_CARD
                is MessagePart.EditResult -> ChatMessageType.EDIT_RESULT
                is MessagePart.OptimizeCandidates -> ChatMessageType.OPTIMIZE_CANDIDATES
                is MessagePart.OpenUiCard -> ChatMessageType.OPENUI_CARD
                is MessagePart.ArtifactRef -> ChatMessageType.TEXT
                // BrowserLive 直播卡不由此处主导消息 kind（由 BrowserLiveOverlay 原位覆写），判型防御性落文本
                is MessagePart.BrowserLive -> ChatMessageType.TEXT
                // reasoning/source 均不主导消息 kind（reasoning 折叠块 / source chips 由拍平 item 渲染），
                // 判型防御性落文本（两者均由 TurnPartsReducer 产出，分支可达）
                is MessagePart.Reasoning,
                is MessagePart.SourceUrl,
                is MessagePart.SourceDocument,
                -> ChatMessageType.TEXT
                // 前向兼容/退役兜底（未知/损坏 part）：整消息判型防御性落文本，
                // 实际渲染走拍平 item（TYPE_TOMBSTONE 占位卡）
                is MessagePart.Tombstone -> ChatMessageType.TEXT
                // AI 清理回联战报（data part；ChatMessageType 不加值）：整消息判型落文本，
                // 实际渲染走拍平 item（TYPE_CLEANUP_REPORT 原生战报卡）
                is MessagePart.CleanupReport -> ChatMessageType.TEXT
                // AI 清理方案摘要卡（data part；ChatMessageType 不加值）：整消息判型落文本，
                // 实际渲染走拍平 item（TYPE_CLEANUP_PLAN 原生方案卡）
                is MessagePart.CleanupPlan -> ChatMessageType.TEXT
                is MessagePart.CleanupReminder -> ChatMessageType.TEXT
                null -> ChatMessageType.TEXT
            },
            role = role,
            content = content,
            chartSvg = (primary as? MessagePart.Chart)?.svg,
            htmlContent = (primary as? MessagePart.HtmlCard)?.html,
            htmlCardMeta = (primary as? MessagePart.HtmlCard)?.meta,
            imageUri = (primary as? MessagePart.Image)?.ref
                ?: (primary as? MessagePart.EditResult)?.ref,
            imageSaved = when (primary) {
                is MessagePart.Image -> primary.saved
                is MessagePart.EditResult -> primary.saved
                else -> false
            },
            modelUsed = modelUsed,
            timestamp = timestamp,
            performance = metadata?.let { parsePerformanceMetadata(it) },
            claudeAgent = parseClaudeAgentState(metadata),
            optimizeCandidates = (primary as? MessagePart.OptimizeCandidates)?.group,
            gachaInteractive = (
                primary is MessagePart.OptimizeCandidates ||
                    (primary is MessagePart.ArtifactRef && primary.presentationHint == "OPTIMIZE_CANDIDATES")
                ) && optimizeGachaController?.hasPending(id) == true,
            engineerTask = (primary as? MessagePart.TaskCard)?.task,
            // ADR-016：全量恢复填充（decodeParts：partsJson 权威直读，损坏行
            // 降级原文 Text part）——UI 渲染源切到 parts（flattenChatItems 拍平），每条消息
            // 都需要 parts 在场；M2 期仅 TASK_CARD 填充是「无消费方省 decode」的过渡口径。
            parts = parts,
        )
    }

    /** 从 metadata.claude_agent_state 还原 agent 气泡（跨重载/重启保留）。 */
    private fun parseClaudeAgentState(metadata: String?): ClaudeAgentState? {
        if (metadata.isNullOrBlank()) return null
        return runCatching {
            JSONObject(metadata).optJSONObject("claude_agent_state")?.let { ClaudeAgentState.fromJson(it) }
        }.getOrNull()
    }

    /** 从 metadata JSON 解析本地 LLM 性能指标。 */
    private fun parsePerformanceMetadata(metadata: String): LlmPerformance? {
        return try {
            val json = JSONObject(metadata)
            // metadata 不含任何性能字段（典型：AI 工程师 claude 气泡只写 claude_agent_state，
            // 网关 SSE 不下发 input/output tokens）时，视为"无性能数据"返回 null，而非用
            // optLong 默认值拼出一个全 0 的 LlmPerformance——否则 UI 会因 performance 非 null
            // 而在气泡底部渲染一堆无意义的 0。本地/REMOTE chat 落库时必带这些字段，正常解析不受影响。
            if (!json.has("prompt_len") && !json.has("decode_len") &&
                !json.has("decode_time_ms") && !json.has("prefill_time_ms")
            ) {
                return null
            }
            LlmPerformance(
                promptLen = json.optLong("prompt_len", 0),
                decodeLen = json.optLong("decode_len", 0),
                prefillTimeMs = json.optLong("prefill_time_ms", 0),
                decodeTimeMs = json.optLong("decode_time_ms", 0),
                prefillSpeed = json.optDouble("prefill_speed", 0.0).toFloat(),
                decodeSpeed = json.optDouble("decode_speed", 0.0).toFloat(),
                usedSandbox = json.optBoolean("used_sandbox", false),
                hybridLocalSteps = json.optInt("hybrid_local_steps", -1).takeIf { it >= 0 },
            )
        } catch (e: Exception) {
            Logger.w(TAG, "Failed to parse performance metadata", e)
            null
        }
    }

    private fun LlmGenerationMetrics.toLlmPerformance(): LlmPerformance {
        return LlmPerformance(
            promptLen = promptLen,
            decodeLen = decodeLen,
            prefillTimeMs = prefillTime / 1000,
            decodeTimeMs = decodeTime / 1000,
            prefillSpeed = prefillSpeed,
            decodeSpeed = decodeSpeed
        )
    }

    /**
     * 将 content:// URI 图片复制到内部存储，返回持久化路径
     * 解决 content picker 临时权限在进程重启后失效导致图片不显示的问题
     */
    private fun persistImage(sourceUri: Uri): String? {
        return try {
            val imagesDir = java.io.File(context.filesDir, "picme_images")
            if (!imagesDir.exists()) imagesDir.mkdirs()

            val destFile = java.io.File(imagesDir, "img_${UUID.randomUUID()}.jpg")
            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                java.io.FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            }
            destFile.absolutePath
        } catch (e: Exception) {
            Logger.e(TAG, "Failed to persist image", e)
            null
        }
    }

}

/**
 * 生产接线工厂：把 Android 数据源接进 [AppToolExecutor]。
 *
 * - 日志来自 [Logger] 内存环缓冲（最近 500 条）；崩溃栈来自 [CrashTraceStore] 落盘文件。
 * - 运行时状态只放元数据与 Boolean（绝不放 token 本体 / 用户 Key）。
 * - 相册摘要是纯统计数字（[PRIVACY]：绝不含路径 / 图片）。
 * - runtimeState/gallerySummary 是同步 lambda 但数据源是 suspend Flow：
 *   此处已在 IO 调度器上执行（[ChatViewModel.handleAppToolRequest] launch(Dispatchers.IO)），
 *   工厂内 runBlocking 取值可接受。
 */
internal fun buildAppToolExecutor(deps: ChatViewModelDependencies): AppToolExecutor = AppToolExecutor(
    logProvider = {
        Logger.logs.value.joinToString("\n") { e -> "${e.timestamp} ${e.level} PoLang:${e.tag}: ${e.message}" }
    },
    crashTraceReader = { CrashTraceStore.read(deps.context.filesDir) },
    chatHistoryLoader = { sessionId, limit ->
        // schema 缺省语义是「当前会话」：字面量 "default" 会漂移（工程师会话恒为 UUID），
        // 改从设置库读当前会话 id（switchSession/newSession 均经 updateChatCurrentSessionId 写入）
        val effectiveSessionId = sessionId
            ?: deps.userSettingsRepository.chatCurrentSessionIdFlow.first()
        // ADR-016：回灌经 toModelInput 显式转换（UIMessage→ModelMessage 双层分离）——
        // 文本消息呈现 (user|agent, 原文)；卡片类消息呈现为
        // tool_call/tool_result 语义对；data part 不进上下文。
        deps.chatMessageDao.getRecentMessages(effectiveSessionId, limit)
            .flatMap { entity -> entity.toModelInputItems() }
            .map { item -> item.toHistoryPair() }
    },
    runtimeStateProvider = RuntimeStateProvider {
        runBlocking {
            val settings = deps.userSettingsRepository
            val userConfigs = RemoteModelConfigs.fromJson(settings.aiAgentRemoteModelConfigsFlow.first())
            JSONObject()
                .put("appVersion", BuildConfig.VERSION_NAME)
                .put("gitSha", BuildConfig.GIT_SHA)
                .put("deviceModel", Build.MODEL)
                .put("androidVersion", Build.VERSION.RELEASE)
                .put("selectedModelId", settings.aiAgentSelectedRemoteModelFlow.first())
                .put("hasUserKey", userConfigs.configs.any { it.isConfigured })
                .put("agentMode", settings.aiAgentModeFlow.first().name)
                .put("hasServerAuthToken", settings.serverAuthTokenFlow.first().isNotBlank())
        }
    },
    gallerySummaryLoader = {
        runBlocking {
            val s = deps.getGallerySummaryUseCase()
            if (s == null) {
                JSONObject().put("empty", true).put("reason", "summary_unavailable")
            } else {
                JSONObject()
                    .put("totalPhotos", s.totalPhotos)
                    .put("totalVideos", s.totalVideos)
                    .put("totalMedia", s.totalMedia)
                    .put("hasFaceCount", s.hasFaceCount)
                    .put("personClusterCount", s.personClusterCount)
                    .put("namedPersonCount", s.namedPersonCount)
                    .put("labeledCount", s.labeledCount)
                    .put("unlabeledCount", s.unlabeledCount)
                    .put("semanticEncodedCount", s.semanticEncodedCount)
                    .put("isScanning", s.isScanning)
                    .put("recommendation", s.recommendation.name)
            }
        }
    },
)
