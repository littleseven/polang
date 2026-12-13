package com.mamba.picme.agent

import ai.koog.agents.core.tools.ToolRegistry
import com.mamba.picme.agent.core.capability.IosAiOptimizeCapability
import com.mamba.picme.agent.core.capability.IosChartCapability
import com.mamba.picme.agent.core.capability.IosChatGalleryCapability
import com.mamba.picme.agent.core.capability.IosCloudAgentToolBridge
import com.mamba.picme.agent.core.capability.IosNavigationCapability
import com.mamba.picme.agent.core.capability.IosModelDownloadCapability
import com.mamba.picme.agent.core.capability.IosRenderHtmlCapability
import com.mamba.picme.agent.core.capability.IosRunScriptCapability
import com.mamba.picme.agent.core.facade.AgentDependencies
import com.mamba.picme.agent.core.facade.AgentOrchestrator
import com.mamba.picme.agent.core.inference.local.IosUnavailableImageInferenceEngine
import com.mamba.picme.agent.core.inference.remote.ChatAgentBridge
import com.mamba.picme.agent.core.inference.remote.IosChatPrompt
import com.mamba.picme.agent.core.inference.remote.tool.ChatToolManifest
import com.mamba.picme.agent.core.platform.logging.Logger
import com.mamba.picme.agent.core.platform.storage.ChatHistoryCleaner
import com.mamba.picme.agent.core.platform.thread.DispatcherProvider
import com.mamba.picme.agent.core.runtime.state.SceneManager
import com.mamba.picme.agent.core.skill.IosSkillCacheBridge
import com.mamba.picme.agent.core.skill.IosSkillTransportBridge
import com.mamba.picme.agent.core.skill.LoadSkillCapability
import com.mamba.picme.agent.core.skill.createSkillRepository
import com.mamba.picme.data.IosAiOptimizeBridge
import com.mamba.picme.data.IosChartBridge
import com.mamba.picme.data.IosChatSearchBridge
import com.mamba.picme.data.IosLocalHandleStore
import com.mamba.picme.domain.artifact.ArtifactStore
import com.mamba.picme.domain.artifact.IosArtifactStore
import com.mamba.picme.data.IosMediaRepository
import com.mamba.picme.data.IosMediaRepositoryBridge
import com.mamba.picme.data.IosModelDownloadBridge
import com.mamba.picme.data.IosNavigationBridge
import com.mamba.picme.data.IosRenderHtmlBridge
import com.mamba.picme.data.IosRunScriptBridge
import com.mamba.picme.domain.chat.openui.IosOpenUiCardController
import com.mamba.picme.domain.chat.openui.IosOpenUiMediaSeam
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * iOS Agent 组合根（Phase 6.2 T5）—— [AgentOrchestrator] 的 iOS 唯一直构点。
 *
 * 镜像 Android 的 `AndroidAgentComposition`（Application.onCreate 接线），
 * 但用 **手工清单** 替代 JVM 反射（K/N 无 `asToolsByClass()`），并注入 iOS 专属
 * actual 实现（T1-T4 产物）。
 *
 * 接线清单（plan §2 核对表逐项）：
 * - `dispatcherProvider` → iosMain `DispatcherProvider` actual（已有）
 * - `chatMemoryStore` → [IosKoogMessageMemoryStore]（T1，NSUserDefaults）
 * - `chatHistoryCleaner` → no-op lambda（iOS 无旧 `memory_` 键空间需清理）
 * - `imageEngineProvider` → [IosUnavailableImageInferenceEngine]（T1 stub，AgentConfigurator 构造期 eager 调用）
 * - `chatToolDescriptors/Registry` → [ChatToolManifest]（T2，手工 11 工具，含 download_model）
 * - `cameraToolDescriptors/Registry` → 空（相机 AI 指令不在 Chat 范围，plan §1 不进第一版）
 * - `remoteImToolRegistryProvider` → 空 ToolRegistry（飞书 RPA 不在 iOS 范围）
 * - `chatPromptBuilder` → [IosChatPrompt.build]（T3，精简版 prompt）
 *
 * **Capability 注册**：[IosChatGalleryCapability]（T4）在 [AgentOrchestrator.initialize]
 * 完成后注册到 `CapabilityRegistry(scene=CHAT)`，使 ChatToolService.dispatchCommand
 * 能路由到 iOS 相册能力执行端。
 *
 * 调用方式：Swift `AppContainer` 在初始化时经 SharedKit framework 调
 * [initialize]，传入 Swift 实现的 [IosMediaRepositoryBridge]（PhMediaBridge）、
 * `deviceId`（identifierForVendor + UserDefaults 持久化）与 [IosChatSearchBridge]
 * （PhSearchBridge → MediaSearchEngine，chat 搜索链路契约 §9），随后取 [chatBridge] 供
 * `ChatViewModel` 消费。
 *
 * [PRIVACY] 红线：组合根不注入任何 [com.mamba.picme.agent.core.inference.local.ImageInferenceEngine]
 * 的真实实现（VLM stub 的 `imageInference` 返回空串），确保 chat 链路无多模态上传能力。
 */
@OptIn(ExperimentalAtomicApi::class)
object IosAgentComposition {

    private const val TAG = "IosAgentComposition"

    private val initialized = AtomicBoolean(false)

    /**
     * chat 桥（[ChatAgentBridge]），Swift 侧 ChatViewModel 的唯一入口。
     * [initialize] 完成后方可访问。
     */
    var chatBridge: ChatAgentBridge? = null
        private set

    /**
     * 云端 Agent 工具桥（ADR-018 M2，2026-10-17），Swift 侧 CloudAgentChatStore 的
     * tool_request 执行入口；持有自有 [IosChatGalleryCapability] 实例绕过场景注册表。
     * [initialize] 完成后方可访问。
     */
    var cloudAgentToolBridge: IosCloudAgentToolBridge? = null
        private set

    /**
     * OpenUI 卡端支持件（2026-11-12 主聊天云端回合）：local:// 句柄存储（云端相册工具
     * 注册 / 卡端 Query 补全共用）+ photoId 解析缝。Swift 侧 OpenUiCardHost 经
     * [createOpenUiCardController] 组装每卡控制器。
     */
    val openUiHandleStore: IosLocalHandleStore = IosLocalHandleStore()
    val artifactStore: ArtifactStore = IosArtifactStore()

    private var openUiMediaSeamImpl: IosOpenUiMediaSeam? = null

    /** photoId 解析缝（[initialize] 后可用；卡片视图直用）。 */
    val openUiMediaSeam: IosOpenUiMediaSeam?
        get() = openUiMediaSeamImpl

    /**
     * OpenUI 卡控制器工厂（每卡一颗：session + 动作链 + 句柄/媒体缝全注入）；
     * [initialize] 前调用返回 null（Swift 侧落降级卡）。
     */
    fun createOpenUiCardController(
        program: String,
        viewState: String?,
    ): IosOpenUiCardController? {
        val seam = openUiMediaSeam ?: return null
        return IosOpenUiCardController(
            program = program,
            initialViewState = viewState,
            handleStore = openUiHandleStore,
            writeTools = cloudAgentToolBridge?.openUiWriteTools,
            mediaSeam = seam,
        )
    }

    /**
     * iOS Agent 接线入口（幂等：重复调用直接跳过）。
     *
     * @param bridge Swift 侧 Photos framework 桥实现（PhMediaBridge）
     * @param deviceId 设备标识（identifierForVendor + UserDefaults 持久化），作访客 X-Device-Id
     * @param searchBridge Swift 侧搜索引擎桥（PhSearchBridge → MediaSearchEngine）；null 时
     *                     chat 搜索保持文件名匹配降级（防御路径，契约 §9）
     * @param chartBridge Swift 侧图表渲染桥（ChartRendererBridge → ChartJsEngine）；null 时
     *                   draw_chart 命令不可用（IosChartCapability.isAvailable=false）
     * @param renderHtmlBridge Swift 侧 HTML 卡渲染桥（RenderHtmlBridge → ChatViewModel 落卡消息，
     *                         M5 B4 chat.yaml §13）；null 时 render_html 命令不可用
     *                         （IosRenderHtmlCapability.isAvailable=false）
     * @param runScriptBridge Swift 侧脚本执行桥（RunScriptBridge → JsRuntime+JsCoreEngine）；null 时
     *                        run_gallery_script 命令不可用（IosRunScriptCapability.isAvailable=false）
     * @param aiOptimizeBridge Swift 侧 AI 优化桥（AiOptimizeBridge → AiOptimizeService 固定预设路径）；
     *                         null 时 ai_optimize 命令不可用（IosAiOptimizeCapability.isAvailable=false）
     * @param navigationBridge Swift 侧导航桥（2026-09-16 主导航统一）→ 真实切页/弹出；
     *                         null 时 navigate_to 命令不可用（IosNavigationCapability.isAvailable=false）
     * @param skillTransportBridge Swift 侧 skill 资产传输桥（URLSession → picme-server /v1/skills，
     *                             2026-11-08 端侧 load_skill 执行器 iOS 接线）；null 时不接线
     *                             （prompt 无技能段；load_skill 工具仍在清单但无执行端，dispatch
     *                             回 METHOD_NOT_FOUND error 文本——对齐 Android
     *                             `AgentDependencies.skillRepository=null` 降级语义）
     * @param skillCacheBridge Swift 侧 skill 缓存桥（Documents/skill_cache/snapshot.json）；
     *                         null 时同上不接线
     * @param debugBuild Swift `#if DEBUG` 传入；true 时诊断日志记全文（captureContent），
     *                   false 仅纯指标（隐私红线，对标 Android BuildConfig.DEBUG 注入）
     */
    fun initialize(
        bridge: IosMediaRepositoryBridge,
        deviceId: String,
        searchBridge: IosChatSearchBridge? = null,
        chartBridge: IosChartBridge? = null,
        renderHtmlBridge: IosRenderHtmlBridge? = null,
        runScriptBridge: IosRunScriptBridge? = null,
        aiOptimizeBridge: IosAiOptimizeBridge? = null,
        navigationBridge: IosNavigationBridge? = null,
        modelDownloadBridge: IosModelDownloadBridge? = null,
        skillTransportBridge: IosSkillTransportBridge? = null,
        skillCacheBridge: IosSkillCacheBridge? = null,
        debugBuild: Boolean = false
    ) {
        if (!initialized.compareAndSet(false, true)) {
            Logger.w(TAG, "initialize called twice, skipping")
            return
        }

        // 诊断日志三层 recorder + 模块门控 Logger（对标 Android PoLangApplication 安装段）
        com.mamba.picme.agent.core.platform.logging.IosDiagnosticLogStore.install(debugBuild)

        val dispatcherProvider = DispatcherProvider()
        val mediaRepository = IosMediaRepository(bridge)

        // T2 手工清单（替代 Android 的 asToolsByClass 反射展开）
        val chatTools = ChatToolManifest.tools

        // skill 资产仓库（2026-11-08 端侧 load_skill 执行器 iOS 接线）：Swift 双桥
        //（URLSession transport + Documents 缓存）经 iosMain 工厂组装；任一桥缺位 = 不接线
        //（load_skill 工具仍在清单但恒回 unknown_skill、prompt 无技能段——优雅降级）
        val skillRepository = if (skillTransportBridge != null && skillCacheBridge != null) {
            createSkillRepository(skillTransportBridge, skillCacheBridge)
        } else {
            null
        }

        AgentOrchestrator.initialize(
            AgentDependencies(
                dispatcherProvider = dispatcherProvider,
                chatMemoryStore = com.mamba.picme.agent.core.platform.storage.IosKoogMessageMemoryStore(),
                chatHistoryCleaner = ChatHistoryCleaner { }, // no-op：iOS 无旧 memory_ 键空间
                imageEngineProvider = { IosUnavailableImageInferenceEngine() },
                chatToolDescriptors = ChatToolManifest.buildDescriptors(),
                chatToolRegistry = ToolRegistry { tools(chatTools) },
                // M3 意图级工具裁剪：iOS 手工清单同源注入（子集过滤与 Android 同路径）
                chatTools = chatTools,
                cameraToolDescriptors = emptyList(), // 相机 AI 指令不在 Chat v1 范围
                cameraToolRegistry = ToolRegistry { },
                remoteImToolRegistryProvider = { ToolRegistry { } }, // 飞书 RPA 不在 iOS 范围
                chatPromptBuilder = IosChatPrompt::build,
                skillRepository = skillRepository,
            )
        )

        // 设置访客设备标识（访客模式仅 X-Device-Id，无需 X-App-Token）
        val orchestrator = AgentOrchestrator.getInstance()
        orchestrator.setDeviceId(deviceId)

        // 远程推理配置由 Swift 侧 ModelConfigStore 决定（用户自定义 > 访客 PICME_SERVER_DEFAULT）。
        // 初始值先设访客模式兜底，Swift AppContainer.init 完成后 ModelConfigStore.applyToOrchestrator() 会覆盖。
        orchestrator.updateRemoteRuntimeConfig(
            remoteConfig = com.mamba.picme.agent.core.remote.config.RemoteModelConfig.PICME_SERVER_DEFAULT,
            privacyLevel = com.mamba.picme.agent.core.model.config.AiAgentPrivacyLevel.PERMISSIVE,
        )

        // 注册 iOS chat 相册能力（T4），使 ChatToolService.dispatchCommand → CapabilityRegistry(CHAT) 路由可达
        val chatGalleryCapability = IosChatGalleryCapability(
            mediaRepository, bridge, searchBridge, openUiHandleStore)
        orchestrator.registerCapability(chatGalleryCapability)

        // 云端 Agent 工具桥（ADR-018 M2）：自有能力实例，绕过场景注册表（调试页 UNKNOWN 场景
        // 会被 registry 排队返回占位文本——Android 真机实证，场景解耦挂账 M3）；
        // 2026-11-12 注入句柄存储（search/refine 命中集注册 local://scan 供 OpenUI 卡取数）
        cloudAgentToolBridge = IosCloudAgentToolBridge(mediaRepository, bridge, searchBridge, openUiHandleStore)

        // OpenUI photoId 解析缝（2026-11-12 主聊天云端回合）：MediaRepository 单实例共享，
        // 单卡 fetch 一次快照缓存
        openUiMediaSeamImpl = IosOpenUiMediaSeam(mediaRepository)

        // 注册 iOS chat 图表能力（draw_chart 执行端 → ChartJsEngine 端侧渲染）
        orchestrator.registerCapability(IosChartCapability(chartBridge))

        // 注册 iOS chat HTML 卡能力（render_html 执行端 → ChatViewModel 落卡消息，M5 B4 chat.yaml §13）
        orchestrator.registerCapability(IosRenderHtmlCapability(renderHtmlBridge))

        // 注册 iOS chat 脚本能力（run_gallery_script 执行端 → JsRuntime+JsCoreEngine 端侧沙箱）
        orchestrator.registerCapability(IosRunScriptCapability(runScriptBridge))

        // 注册 iOS AI 优化能力（ai_optimize 执行端 → AiOptimizeService 固定预设；gacha 由 Swift UI 层分流）
        orchestrator.registerCapability(IosAiOptimizeCapability(aiOptimizeBridge))

        // 注册 iOS 导航能力（2026-09-16 主导航统一：navigate_to 执行端 → Swift 真实切页/弹出）
        orchestrator.registerCapability(IosNavigationCapability(navigationBridge))

        orchestrator.registerCapability(IosModelDownloadCapability(modelDownloadBridge))

        // 注册 skill 加载能力（2026-11-08 端侧执行器）：chat load_skill 执行端 →
        // SkillRepository 本地缓存 + 单点穿透；资产同步由 RemoteChatEngine 每轮跑 agent 前按 TTL 触发。
        // 未接线（skillRepository=null）时不注册——load_skill dispatch 回 METHOD_NOT_FOUND error 文本。
        skillRepository?.let { repo ->
            orchestrator.registerCapability(LoadSkillCapability(repo))
            Logger.i(TAG, "- LoadSkillCapability: chat load_skill via /v1/skills cache")
        }

        // 创建 chat 桥（searchBaseProvider：意图路由器紧凑状态 hasSearchBase 的 iOS 数据源）
        chatBridge = ChatAgentBridge(orchestrator, searchBaseProvider = { chatGalleryCapability.hasSearchBase })

        Logger.i(TAG, "iOS agent composition initialized (deviceId=${deviceId.take(8)}…)")
    }

    /**
     * 翻页同步 SceneManager（MainTabView currentPage → scene 切换）。
     *
     * 不同步的后果：CapabilityRegistry 按 currentScene 路由，chat_gallery 只在 CHAT
     * 场景激活；iOS 此前从不切场景（恒 UNKNOWN），所有 chat 工具命令被入队并回复
     * 「正在为您切换到对应页面执行操作...」——真机四链路工具层全废的根因（T7 gap）。
     *
     * 页序契约（2026-09-16 主导航统一，对齐 Android MainPagerHost，相机已移出 Pager）：
     * 0=gallery(GALLERY) / 1=organize(GALLERY 沿用) / 2=chat(CHAT) /
     * 3=person（无独立场景，沿用进入前场景，不 transition）/ 4=memories(GALLERY 沿用)。
     *
     * @param page 主 Pager 页索引（0-4）
     */
    fun onMainPageChanged(page: Long) {
        val orchestrator = AgentOrchestrator.getInstance()
        val scene = when (page.toInt()) {
            0, 1, 4 -> SceneManager.Scene.GALLERY
            2 -> SceneManager.Scene.CHAT
            else -> return // person 页沿用进入前场景（对齐 Android MainPagerHost 不 transition）
        }
        orchestrator.transitionToScene(scene, saveToHistory = false)
    }

    /// 相机 cover 打开前的场景暂存（关闭时恢复；人物页无场景映射，重发页映射恢复不到来源场景）
    private var sceneBeforeCamera: SceneManager.Scene? = null

    /**
     * 相机 fullScreenCover 路由同步 SceneManager（2026-09-17 补齐，main-nav.yaml §2）：
     * cover 打开 → CAMERA 场景（对齐 Android 相机路由 ≥RESUMED 时 Scene.CAMERA；
     * iOS 此前 cover 期间沿用来源页场景，navigate_to(camera) 等相机域命令会被错误入队）。
     * cover 关闭 → 恢复暂存场景；MainTabView 随后重发 [onMainPageChanged] 页映射兜底纠偏
     * （页 0/1/2/4 两者一致；人物页页映射为 no-op，全靠暂存恢复，防场景滞留 CAMERA）。
     *
     * @param active 相机 cover 是否呈现中
     */
    fun onCameraRouteChanged(active: Boolean) {
        val orchestrator = AgentOrchestrator.getInstance()
        if (active) {
            sceneBeforeCamera = orchestrator.currentScene.value
                .takeIf { it != SceneManager.Scene.CAMERA }
            orchestrator.transitionToScene(SceneManager.Scene.CAMERA, saveToHistory = false)
        } else {
            sceneBeforeCamera?.let { orchestrator.transitionToScene(it, saveToHistory = false) }
            sceneBeforeCamera = null
        }
    }
}
