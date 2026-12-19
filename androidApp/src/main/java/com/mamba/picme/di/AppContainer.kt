package com.mamba.picme.di

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.mamba.picme.BuildConfig
import com.mamba.picme.R
import com.mamba.picme.agent.core.remote.catalog.ByokCatalogRepository
import com.mamba.picme.agent.core.model.context.toReplyLanguage
import com.mamba.picme.agent.core.platform.voice.KeywordSpotterEngine
import com.mamba.picme.beauty.api.PhotoProcessor
import com.mamba.picme.beauty.render.GlBeautyPreviewProviderFactory
import com.mamba.picme.beauty.api.BeautyProcessor
import com.mamba.picme.core.image.GpuBeautyProcessor
import com.mamba.picme.core.image.ImageProcessor
import com.mamba.picme.core.image.ImageProcessorImpl
import com.mamba.picme.core.agenttools.CloudAgentGalleryTools
import com.mamba.picme.core.agenttools.CloudAgentScriptTools
import com.mamba.picme.core.agenttools.DeviceToolExecutor
import com.mamba.picme.core.common.Logger
import com.mamba.picme.core.image.ThumbnailCache
import com.mamba.picme.data.artifact.AndroidArtifactStore
import com.mamba.picme.data.artifact.LegacyArtifactMigration
import com.mamba.picme.data.local.AppDatabase
import com.mamba.picme.data.local.DedupHashDao
import com.mamba.picme.data.local.FileByokCatalogCacheStore
import com.mamba.picme.data.local.HandleLookup
import com.mamba.picme.data.local.LocalHandleStore
import com.mamba.picme.features.chat.ChatTurnCoordinator
import com.mamba.picme.features.chat.artifacts.TaskArtifactDelivery
import com.mamba.picme.features.chat.openui.OpenUiPhoto
import com.mamba.picme.features.chat.openui.OpenUiPhotoResolver
import com.mamba.picme.data.local.MediaDao
import com.mamba.picme.data.local.RoomUserTaskStore
import com.mamba.picme.data.local.RoomConversationStore
import com.mamba.picme.data.local.dao.PersonDao
import com.mamba.picme.beauty.api.facedetect.FaceDetector
import com.mamba.picme.beauty.api.facedetect.FaceDetectorFactory
import com.mamba.picme.data.local.MlKitOcrProcessor
import com.mamba.picme.agent.core.facade.AgentOrchestrator
import com.mamba.picme.agent.core.mcp.McpClient
import com.mamba.picme.agent.core.mcp.McpServerRegistry
import com.mamba.picme.data.remote.mcp.McpOkHttpTransport
import com.mamba.picme.data.repository.McpAppArtifactRepository
import com.mamba.picme.data.repository.McpResourceStore
import com.mamba.picme.data.repository.McpServerRepository
import com.mamba.picme.data.repository.PhotoMapRepository
import com.mamba.picme.domain.chat.mcp.PhotoMapIdentity
import com.mamba.picme.domain.artifact.ArtifactStore
import com.mamba.picme.domain.chat.ConversationStore
import com.mamba.picme.domain.turn.TurnArtifactContext
import com.mamba.picme.data.indexing.IndexingTaskQueue
import okhttp3.OkHttpClient
import com.mamba.picme.data.indexing.MediaIndexingWorker
import com.mamba.picme.data.indexing.MediaStoreObserver
import com.mamba.picme.data.preferences.OtaUpdatePrefs
import com.mamba.picme.data.preferences.UserPreferencesRepository
import com.mamba.picme.data.preferences.dataStore
import com.mamba.picme.data.repository.ChatImageStoreImpl
import com.mamba.picme.data.repository.MediaFeedbackRepository
import com.mamba.picme.data.repository.MediaFeedbackRepositoryImpl
import com.mamba.picme.data.repository.MediaRepositoryImpl
import com.mamba.picme.data.repository.MediaStorePersonExportStorage
import com.mamba.picme.data.repository.PersonExportRepositoryImpl
import com.mamba.picme.data.repository.OrganizeRepositoryImpl
import com.mamba.picme.data.repository.PhotoEditRecipeRepository
import com.mamba.picme.domain.aesthetic.AestheticScoreWorker
import com.mamba.picme.domain.model.AppLanguage
import com.mamba.picme.domain.repository.ChatImageStore
import com.mamba.picme.domain.repository.AndroidMediaRepository
import com.mamba.picme.domain.repository.OrganizeRepository
import com.mamba.picme.domain.repository.PersonExportRepository
import com.mamba.picme.domain.repository.UserSettingsRepository
import com.mamba.picme.domain.search.ExplicitFirstSearchPipeline
import com.mamba.picme.domain.search.MediaFeedbackUseCase
import com.mamba.picme.domain.search.MediaSearchEngine
import com.mamba.picme.domain.search.QueryBuilder
import com.mamba.picme.domain.search.SemanticSearchEngine
import com.mamba.picme.domain.tag.ControlledVocab
import com.mamba.picme.domain.tag.i18n.BilingualVocab
import com.mamba.picme.domain.tag.i18n.ChineseQueryTranslator
import com.mamba.picme.domain.tag.i18n.OpusMtTranslator
import com.mamba.picme.domain.tag.i18n.TagTranslator
import com.mamba.picme.data.download.DownloadState
import com.mamba.picme.data.download.LlmModelDownloadManager
import com.mamba.picme.data.download.ModelConfig
import com.mamba.picme.data.download.ModelPathConfig
import com.mamba.picme.data.remote.appChannelValue
import com.mamba.picme.data.telemetry.ScanTelemetryCollector
import com.mamba.picme.data.telemetry.TelemetryReporter
import com.mamba.picme.domain.backup.BackupTagDataUseCase
import com.mamba.picme.domain.backup.RestoreTagDataUseCase
import com.mamba.picme.domain.backup.TagDataBackupRepository
import com.mamba.picme.domain.dedup.DedupScanConfig
import com.mamba.picme.domain.dedup.DedupScanSession
import com.mamba.picme.domain.dedup.DedupScanner
import com.mamba.picme.domain.dedup.DedupTrashManager
import com.mamba.picme.domain.agent.capability.optimize.analyzer.HeuristicSceneAnalyzer
import com.mamba.picme.domain.agent.capability.optimize.gacha.CandidateRenderer
import com.mamba.picme.domain.agent.capability.optimize.gacha.CandidateSampler
import com.mamba.picme.domain.agent.capability.optimize.gacha.OptimizeFeedbackLogger
import com.mamba.picme.domain.agent.capability.optimize.gacha.OptimizeGachaEngine
import com.mamba.picme.domain.agent.capability.optimize.gacha.OptimizeScorer
import com.mamba.picme.domain.agent.capability.optimize.preset.AssetPresetRepository
import com.mamba.picme.domain.aesthetic.AestheticScorer
import com.mamba.picme.domain.aesthetic.NimaScorer
import com.mamba.picme.domain.agent.capability.ImageEditCapability
import com.mamba.picme.domain.usecase.AiOptimizeUseCase
import com.mamba.picme.domain.usecase.ChatEditProcessor
import com.mamba.picme.domain.usecase.SaveChatEditResultUseCase
import com.mamba.picme.domain.usecase.GetGallerySummaryUseCase
import com.mamba.picme.domain.usecase.GetGroupedMediaUseCase
import com.mamba.picme.domain.usecase.QueryGalleryMediaUseCase
import com.mamba.picme.domain.usecase.StartTagScanUseCase
import com.mamba.picme.domain.usecase.GenerateSummaryOnDemandUseCase
import com.mamba.picme.domain.usecase.OcrProcessor
import com.mamba.picme.features.chat.ChatEditStateHolder
import com.mamba.picme.features.chat.ChatViewModel
import com.mamba.picme.data.remote.picme.AppUpdateClient
import com.mamba.picme.data.remote.picme.ByokCatalogClient
import com.mamba.picme.core.browser.BrowserFrameStream
import com.mamba.picme.data.remote.picme.CloudAgentApi
import com.mamba.picme.data.remote.picme.CloudAgentClient
import com.mamba.picme.data.remote.picme.PoLangAuthClient
import com.mamba.picme.features.chat.ChatImageRenderer
import com.mamba.picme.features.chat.ChatOptimizeGachaController
import com.mamba.picme.features.chat.ChatViewModelDependencies
import com.mamba.picme.features.chat.PrefsClaudeSidStore
import com.mamba.picme.features.chat.buildAppToolExecutor
import com.mamba.picme.features.chat.capability.ChatCleanupCapability
import com.mamba.picme.features.chat.capability.ChatGallerySummaryCapability
import com.mamba.picme.features.chat.capability.ChatHistoryRecallCapability
import com.mamba.picme.features.chat.capability.ChatSearchCapability
import com.mamba.picme.features.chat.capability.MemoryCapability
import com.mamba.picme.features.chat.capability.PersonRelationCapability
import com.mamba.picme.features.chat.js.QuickJsEngine
import com.mamba.picme.features.chat.js.loadChartBootstrapJs
import com.mamba.picme.features.chat.js.registerGalleryHandlers
import com.mamba.picme.features.chat.taskcenter.EngineerTaskSource
import com.mamba.picme.features.chat.taskcenter.TaskCenterViewModel
import com.mamba.picme.features.cloudagent.CloudAgentChatViewModel
import com.mamba.picme.domain.matting.MattingEngine
import com.mamba.picme.domain.matting.MattingEngineImpl
import com.mamba.picme.domain.memory.MemoryRepository
import com.mamba.picme.domain.person.PersonQueryResolver
import com.mamba.picme.data.repository.PersonRepository
import com.mamba.picme.features.editor.PhotoEditorViewModelFactory
import com.mamba.picme.features.editor.RecipeApplier
import com.mamba.picme.features.idphoto.IDPhotoViewModelFactory
import com.mamba.picme.features.gallery.MediaViewModel
import com.mamba.picme.features.gallery.dedup.DedupMediaSource
import com.mamba.picme.features.gallery.dedup.DedupViewModel
import com.mamba.picme.features.gallery.cleanup.CleanupPlanViewModel
import com.mamba.picme.features.gallery.dedup.MediaStoreDedupMediaSource
import com.mamba.picme.features.gallery.organize.OrganizeCategoryViewModel
import com.mamba.picme.features.gallery.organize.OrganizeSourceViewModel
import com.mamba.picme.features.gallery.memories.MemoriesViewModel
import com.mamba.picme.features.gallery.routine.CleanupRoutineViewModelFactory
import com.mamba.picme.features.gallery.swipe.SwipeReviewViewModel
import com.mamba.picme.data.preferences.DataStoreMemoryHiddenStore
import com.mamba.picme.data.preferences.DataStoreCleanupRoutineRepository
import com.mamba.picme.data.preferences.DataStoreSwipeKeepHistoryStore
import com.mamba.picme.domain.memories.MemoryHiddenStore
import com.mamba.picme.domain.swipe.SwipeKeepHistoryStore
import com.mamba.picme.domain.cleanup.ChatCleanupGateway
import com.mamba.picme.domain.cleanup.ChatCleanupTools
import com.mamba.picme.domain.cleanup.CleanupDedupHook
import com.mamba.picme.domain.cleanup.CleanupDedupRefresher
import com.mamba.picme.domain.cleanup.CleanupPlanCardPublisher
import com.mamba.picme.domain.cleanup.CleanupPlanCoordinator
import com.mamba.picme.domain.cleanup.CleanupPlanExecutor
import com.mamba.picme.domain.cleanup.CleanupPlanRepository
import com.mamba.picme.domain.cleanup.CleanupRoutinePlanStateSource
import com.mamba.picme.domain.cleanup.CleanupProtectionSource
import com.mamba.picme.domain.cleanup.CleanupReportPublisher
import com.mamba.picme.domain.cleanup.publishIfCompleted
import com.mamba.picme.data.local.cleanup.ChatCleanupPlanCardPublisher
import com.mamba.picme.data.local.cleanup.ChatCleanupReminderPublisher
import com.mamba.picme.data.local.cleanup.ChatCleanupReportPublisher
import com.mamba.picme.data.local.cleanup.DataCleanupProtectionSource
import com.mamba.picme.data.local.cleanup.DataDedupSignalsSource
import com.mamba.picme.data.local.cleanup.RoomCleanupPlanRepository
import com.mamba.picme.data.local.cleanup.PersonDaoNamedOrSelfUris
import com.mamba.picme.domain.trash.DedupTrashBackend
import com.mamba.picme.domain.trash.TrashBackend
import com.mamba.picme.domain.trash.TrashGuidanceGate
import com.mamba.picme.domain.trash.TrashPlatform
import com.mamba.picme.domain.trash.TrashSessionController
import com.mamba.picme.features.common.trash.SilentTrashGuidanceController
import com.mamba.picme.domain.usertask.DedupScanControl
import com.mamba.picme.domain.usertask.CleanupExecuteControl
import com.mamba.picme.domain.usertask.CleanupExecuteTaskAdapter
import com.mamba.picme.domain.usertask.DedupScanTaskAdapter
import com.mamba.picme.domain.usertask.ModelDownloadControl
import com.mamba.picme.domain.usertask.ModelDownloadTaskAdapter
import com.mamba.picme.domain.usertask.TagScanControl
import com.mamba.picme.domain.usertask.TagScanTaskAdapter
import com.mamba.picme.domain.usertask.UserTaskErrorCode
import com.mamba.picme.domain.usertask.UserTaskKind
import com.mamba.picme.domain.task.EngineerTaskActionDispatcher
import com.mamba.picme.domain.task.TaskRegistry
import com.mamba.picme.domain.task.UserTaskSource
import com.mamba.picme.domain.usertask.UserTaskRegistry
import com.mamba.picme.domain.usertask.UserTaskStatus
import androidx.lifecycle.ViewModel
import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.organize.OrganizeCategory
import com.mamba.picme.domain.routine.CleanupRoutineAnalysis
import com.mamba.picme.domain.routine.CleanupRoutineCoordinator
import com.mamba.picme.domain.routine.CleanupRoutineRepository
import com.mamba.picme.domain.tag.FaceClusterEngine
import com.mamba.picme.domain.tag.TagGenerationScheduler
import com.mamba.picme.domain.tag.TagScanProgress
import com.mamba.picme.domain.tag.scan.TagScanSessionProgress
import com.mamba.picme.data.indexing.MediaChangeEvent
import com.mamba.picme.service.dedup.DedupScanService
import com.mamba.picme.service.dedup.ServiceBackedDedupScanSession
import com.mamba.picme.service.organize.AndroidCleanupRoutineAlarm
import com.mamba.picme.service.organize.CleanupRoutineScheduler
import com.mamba.picme.service.organize.PreAnalysisScheduler
import com.mamba.picme.service.tag.TagGenerationService
import java.util.Locale
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

data class MediaViewModelDependencies(
    val repository: AndroidMediaRepository,
    val getGroupedMediaUseCase: GetGroupedMediaUseCase,
    val ocrUseCase: OcrProcessor,
    val photoProcessor: PhotoProcessor,
    val faceDetector: FaceDetector,
    val generateSummaryOnDemandUseCase: GenerateSummaryOnDemandUseCase,
    val userSettingsRepository: UserSettingsRepository,
    val trashBackend: TrashBackend,
    val trashGuidanceGate: TrashGuidanceGate? = null
)

class MediaViewModelFactory(
    private val dependencies: MediaViewModelDependencies
) : ViewModelProvider.Factory {

    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(MediaViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return MediaViewModel(
                repository = dependencies.repository,
                getGroupedMediaUseCase = dependencies.getGroupedMediaUseCase,
                ocrUseCase = dependencies.ocrUseCase,
                photoProcessor = dependencies.photoProcessor,
                faceDetector = dependencies.faceDetector,
                generateSummaryOnDemandUseCase = dependencies.generateSummaryOnDemandUseCase,
                userSettingsRepository = dependencies.userSettingsRepository,
                trashBackend = dependencies.trashBackend,
                trashGuidanceGate = dependencies.trashGuidanceGate
            ) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}

class DedupViewModelFactory(
    private val session: DedupScanSession,
    private val trashManager: DedupTrashManager,
    private val organizeRepository: OrganizeRepository,
    private val settingsRepository: UserSettingsRepository,
    /** API < 30 无回收站授权接口，由调用方（MainActivity）注入旧删除流回调兜底。 */
    private val legacyDeleter: ((List<String>) -> Unit)?,
    /** 清理建议的保护信号源：hub 行与清理方案同一来源。 */
    private val protectionSource: CleanupProtectionSource,
    /** 去重保留项镜像出口：VM 每次变化推一次，容器侧落到 dedupUserKeptUris。 */
    private val userKeptUrisSink: (Set<String>) -> Unit = {},
) : ViewModelProvider.Factory {

    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(DedupViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return DedupViewModel(
                session = session,
                trashManager = trashManager,
                organizeRepository = organizeRepository,
                settingsRepository = settingsRepository,
                legacyDeleter = legacyDeleter,
                protectionSource = protectionSource,
                userKeptUrisSink = userKeptUrisSink,
            ) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}

class ChatViewModelFactory(
    private val dependencies: ChatViewModelDependencies
) : ViewModelProvider.Factory {

    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(ChatViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return ChatViewModel(dependencies) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}

/** 整理中心类目详情（F1）VM 工厂：TrashSessionController 在 VM 内构造，这里注入 backend 原料。 */
class OrganizeCategoryViewModelFactory(
    private val category: OrganizeCategory,
    private val organizeRepository: OrganizeRepository,
    private val trashManager: DedupTrashManager,
    private val silentTrashEnabled: suspend () -> Boolean = { false },
    private val trashGuidanceGate: TrashGuidanceGate? = null,
) : ViewModelProvider.Factory {

    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(OrganizeCategoryViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return OrganizeCategoryViewModel(
                category = category,
                organizeRepository = organizeRepository,
                trashBackend = DedupTrashBackend(trashManager, silentTrashEnabled),
                trashGuidanceGate = trashGuidanceGate,
            ) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}

/** 来源详情页 VM 工厂：同 F1 类目工厂，仅过滤维度换为 AppSource。 */
class OrganizeSourceViewModelFactory(
    private val source: AppSource,
    private val organizeRepository: OrganizeRepository,
    private val trashManager: DedupTrashManager,
    private val silentTrashEnabled: suspend () -> Boolean = { false },
    private val trashGuidanceGate: TrashGuidanceGate? = null,
) : ViewModelProvider.Factory {

    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(OrganizeSourceViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return OrganizeSourceViewModel(
                source = source,
                organizeRepository = organizeRepository,
                trashBackend = DedupTrashBackend(trashManager, silentTrashEnabled),
                trashGuidanceGate = trashGuidanceGate,
            ) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}

/** 手势快速整理（F2）VM 工厂：同 F1，TrashSessionController 在 VM 内构造；附 KEEP 抑制历史存储。 */
class SwipeReviewViewModelFactory(
    private val organizeRepository: OrganizeRepository,
    private val trashManager: DedupTrashManager,
    private val keepHistoryStore: SwipeKeepHistoryStore,
    private val silentTrashEnabled: suspend () -> Boolean = { false },
    private val trashGuidanceGate: TrashGuidanceGate? = null,
    /** 按月回顾建队月份起点（本地时区）；null = 全量建队。 */
    private val monthStartMs: Long? = null,
    private val source: AppSource? = null,
) : ViewModelProvider.Factory {

    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(SwipeReviewViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return SwipeReviewViewModel(
                organizeRepository = organizeRepository,
                trashBackend = DedupTrashBackend(trashManager, silentTrashEnabled),
                keepHistoryStore = keepHistoryStore,
                trashGuidanceGate = trashGuidanceGate,
                monthStartMs = monthStartMs,
                source = source,
            ) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}

/** 故事 carousel（F3）VM 工厂：媒体/人物 DAO + 隐藏集存储，VM 内 combine 生成。 */
class MemoriesViewModelFactory(
    private val mediaDao: MediaDao,
    private val personDao: PersonDao,
    private val hiddenStore: MemoryHiddenStore,
) : ViewModelProvider.Factory {

    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(MemoriesViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return MemoriesViewModel(
                mediaDao = mediaDao,
                personDao = personDao,
                hiddenStore = hiddenStore,
            ) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}

/** 任务中心页 VM 工厂：跨会话任务卡聚合（chat_messages + chat_sessions join）+ 用户任务注册表。 */
class TaskCenterViewModelFactory(
    private val taskRegistry: TaskRegistry,
) : ViewModelProvider.Factory {

    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(TaskCenterViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return TaskCenterViewModel(registry = taskRegistry) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}

/** AI 清理方案详情页 VM 工厂：按方案 id 参数化；协调器、任务注册表与去重分析状态源由容器注入。 */
class CleanupPlanViewModelFactory(
    private val planId: String,
    private val coordinator: CleanupPlanCoordinator,
    private val userTaskRegistry: UserTaskRegistry,
    private val refresher: CleanupDedupRefresher,
) : ViewModelProvider.Factory {

    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(CleanupPlanViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return CleanupPlanViewModel(
                planId = planId,
                coordinator = coordinator,
                registry = userTaskRegistry,
                refresher = refresher,
            ) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}

@Suppress("TooManyFunctions") // 组合根门面：VM/工厂方法 + 单点接线成员为同一职责族（组合根装配），不按数量拆分
interface AppContainer {
    val repository: AndroidMediaRepository
    val userPreferencesRepository: UserSettingsRepository
    val byokCatalogRepository: ByokCatalogRepository
    /** OTA 自更新：版本检查客户端 + 已装远程构建标识存储（仅非 Play 渠道启用） */
    val appUpdateClient: AppUpdateClient
    val otaUpdatePrefs: OtaUpdatePrefs
    val imageProcessor: ImageProcessor
    val faceDetector: FaceDetector
    val llmModelDownloadManager: LlmModelDownloadManager
    /** 遥测上报器（转化漏斗：模型下载/模型就绪/扫描会话）；进程级注入 downloadManager companion */
    val telemetryReporter: TelemetryReporter
    /** 用户任务注册表：任务中心后台任务 Tab 与顶栏角标的数据源 */
    val userTaskRegistry: UserTaskRegistry
    val kwsEngine: KeywordSpotterEngine?
    val mediaSearchEngine: MediaSearchEngine
    val mediaIndexingWorker: MediaIndexingWorker
    /** TAG 生成调度器(单张 retag 走 Pass3 pipeline,与集中扫描同源) */
    val tagGenerationScheduler: TagGenerationScheduler
    /** 人脸聚类引擎（人物页进入时跑跨簇合并 pass，愈合同人拆组） */
    val faceClusterEngine: FaceClusterEngine
    /** 美学/人脸画质打分 + 封面刷新（eDifFIQA；独立后台） */
    val aestheticScoreWorker: AestheticScoreWorker
    /** TAG 生成扫描状态（只读，从 TagGenerationService 获取） */
    val tagGenerationIsScanning: kotlinx.coroutines.flow.StateFlow<Boolean>
    /** TAG 生成扫描进度（旧版兼容） */
    val tagGenerationProgress: kotlinx.coroutines.flow.StateFlow<TagScanProgress?>
    /** TAG 生成最后消息 */
    val tagGenerationLastMessage: kotlinx.coroutines.flow.StateFlow<String?>
    /** TAG 生成会话级增强进度 */
    val tagGenerationSessionProgress: kotlinx.coroutines.flow.StateFlow<TagScanSessionProgress?>

    /** 库级 AI 打标完成率（口径立法唯一百分比数据源；无活跃会话时为 null） */
    val tagGenerationLibraryCompletion: kotlinx.coroutines.flow.StateFlow<com.mamba.picme.domain.tag.scan.LibraryCompletion?>
    /** 跨维度查询构建器（LLM 意图 → Room 查询） */
    val queryBuilder: QueryBuilder
    /** 双级缩略图缓存（LRU 内存 + 磁盘） */
    val thumbnailCache: ThumbnailCache

    val photoEditRecipeRepository: PhotoEditRecipeRepository
    val aiOptimizeUseCase: AiOptimizeUseCase

    /** 对话式图片编辑 Capability（全局注册） */
    val imageEditCapability: ImageEditCapability

    /** TAG 数据库备份用例 */
    val backupTagDataUseCase: BackupTagDataUseCase
    /** TAG 数据库还原用例 */
    val restoreTagDataUseCase: RestoreTagDataUseCase

    /** 相册摘要查询（chat JS handler / Debug 演示共用） */
    val getGallerySummaryUseCase: GetGallerySummaryUseCase
    /** 相册结构化查询（chat JS handler / Debug 演示共用） */
    val queryGalleryMediaUseCase: QueryGalleryMediaUseCase
    /** 人物/人脸聚类 DAO（chat JS handler face.cluster / Debug 演示共用） */
    val personDao: PersonDao
    /** Room 数据库（人物页封面解析等需读 media 表的场景共用） */
    val database: AppDatabase
    val artifactStore: ArtifactStore
    val conversationStore: ConversationStore
    val turnArtifactContext: TurnArtifactContext
    val taskArtifactDelivery: TaskArtifactDelivery
    val legacyArtifactMigration: LegacyArtifactMigration
    val taskRegistry: TaskRegistry
    val engineerTaskActionDispatcher: EngineerTaskActionDispatcher
    /** 外部 MCP 服务与 App 产物发布/缓存。 */
    val mcpServerRegistry: McpServerRegistry
    val mcpAppArtifactRepository: McpAppArtifactRepository
    /** 端侧照片地图的位置投影与产物仓库。 */
    val photoMapRepository: PhotoMapRepository
    /** 人物领域仓库（命名 / "我"标记 / 人物关系图谱收口，命名对话框与聊天工具共用） */
    val personRepository: PersonRepository
    /** 人物聚类照片导出公共素材目录 */
    val personExportRepository: PersonExportRepository
    /** 通用事实记忆仓库（"帮我记住…"事实的收口，聊天工具 / JS 通路 / 设置页共用） */
    val memoryRepository: MemoryRepository

    /** 人物关系声明 Capability（CHAT 场景，聊天 remember/forget_person_relation 落点） */
    val personRelationCapability: PersonRelationCapability
    /** 事实记忆 Capability（CHAT 场景，聊天工具直调与 JS dispatch 共用落点） */
    val memoryCapability: MemoryCapability
    /** 聊天历史召回 Capability（CHAT 场景，recall_chat_history 工具 → Room 长期轨检索） */
    val chatHistoryRecallCapability: ChatHistoryRecallCapability
    /** AI 清理对话路径：三工具（prepare / execute / storage story）的执行面，直接落 CleanupPlanCoordinator。 */
    val chatCleanupTools: ChatCleanupGateway
    /** AI 清理 Capability（CHAT 场景，prepare_cleanup_plan / execute_cleanup_plan / get_storage_story 落点） */
    val chatCleanupCapability: ChatCleanupCapability
    /** 受控词表（chat JS handler tag.audit 词表外标签比对 / Debug 演示共用） */
    val controlledVocab: ControlledVocab
    /** 服务端账号客户端（内含独立 OkHttpClient，进程级单例；设置页账号区与 chat 依赖共用） */
    val picMeAuthClient: PoLangAuthClient
    /** 浏览器直播帧流（内置 WebView 引擎的推帧出口）；由 PoLangApplication 的 browserEngine 提供 */
    val browserFrameStream: BrowserFrameStream

    /** 去重 2.0：MD5/pHash 缓存 DAO（增量扫描） */
    val dedupHashDao: DedupHashDao
    /** 去重 2.0：分层扫描器（暂停/恢复/取消控制；DedupScanService 会话消费） */
    val dedupScanner: DedupScanner
    /** 去重 2.0：扫描输入取数源（DedupScanService 会话消费） */
    val dedupMediaSource: DedupMediaSource
    /** 去重 2.0：回收站删除/恢复授权管理 */
    val dedupTrashManager: DedupTrashManager
    /** 「删除不再询问」删除现场一次性引导（全宿主共享单例，弹窗挂 MainActivity 根） */
    val silentTrashGuidance: SilentTrashGuidanceController

    /** 整理中心（F1）：Room + MediaStore 按 uri 合并的类目数据源 */
    val organizeRepository: OrganizeRepository

    /** 清理方案面保护信号源：KEEP 抑制历史 + 已命名 / 「我」人物聚类；hub 清理建议与方案生成共用。 */
    val cleanupProtectionSource: CleanupProtectionSource

    /** 去重结果里用户改过的保留项的进程内镜像（保护信号；去重结果本身不落库，随进程消失）。 */
    val dedupUserKeptUris: MutableStateFlow<Set<String>>

    /** AI 清理方案：方案落库仓库（`cleanup_plan` 表）。 */
    val cleanupPlanRepository: CleanupPlanRepository
    val cleanupRoutinePlanStateSource: CleanupRoutinePlanStateSource
    /** 静默回收用的后端（带用户开关）；执行器直接调它分批。 */
    val cleanupSilentBackend: TrashBackend
    /** 系统确认用的控制器：后端关闭静默，只走「系统弹窗」一条路；界面宿主在 MainActivity 根挂授权拉起。 */
    val cleanupConsentController: TrashSessionController
    val cleanupPlanExecutor: CleanupPlanExecutor
    val cleanupPlanCoordinator: CleanupPlanCoordinator
    /** 方案执行完成后的回联口（实现 = 向当前聊天会话插战报卡）。 */
    val cleanupReportPublisher: CleanupReportPublisher
    /** 对话路径「插卡」口：方案摘要卡 / 通知卡写进发起请求的会话。 */
    val cleanupPlanCardPublisher: CleanupPlanCardPublisher
    val chatCleanupReminderPublisher: ChatCleanupReminderPublisher
    /**
     * 无快照冷启动：去重分析信号 + 生成草稿前的钩子（协调器持有）
     * + 分析完成后的草稿更新 / 回联观察者（`PoLangApplication` 启动）。与 [cleanupPlanCoordinator] 互相引用。
     */
    val cleanupDedupRefresher: CleanupDedupRefresher

    /** 后台预分析调度器：hub「立即分析」手动入口接缝；与 Receiver/闲时闹钟链共享同实例。 */
    val preAnalysisScheduler: PreAnalysisScheduler
    val cleanupRoutineRepository: CleanupRoutineRepository
    val cleanupRoutineCoordinator: CleanupRoutineCoordinator
    val cleanupRoutineScheduler: CleanupRoutineScheduler

    fun createMediaViewModelFactory(): ViewModelProvider.Factory
    fun createChatViewModelFactory(): ViewModelProvider.Factory
    fun createPhotoEditorViewModelFactory(): ViewModelProvider.Factory

    fun createIDPhotoViewModelFactory(): ViewModelProvider.Factory

    /** 去重 2.0 主页 ViewModel 工厂；legacyDeleter 由持有 MediaViewModel 的调用方注入（API < 30 兜底） */
    fun createDedupViewModelFactory(
        legacyDeleter: ((List<String>) -> Unit)? = null
    ): ViewModelProvider.Factory

    /** 整理中心（F1）类目详情 ViewModel 工厂（按类目参数化） */
    fun createOrganizeCategoryViewModelFactory(category: OrganizeCategory): ViewModelProvider.Factory

    /** 来源详情页 ViewModel 工厂（按 AppSource 参数化） */
    fun createOrganizeSourceViewModelFactory(source: AppSource): ViewModelProvider.Factory

    /** 手势快速整理（F2）ViewModel 工厂（monthStartMs 非 null = 按月回顾建队；-1L 为路由「无月份」哨兵，负值月份起点合法——东八区 1970-01 起点为负） */
    fun createSwipeReviewViewModelFactory(monthStartMs: Long? = null, source: AppSource? = null): ViewModelProvider.Factory

    /** 故事 carousel（F3）ViewModel 工厂（无参数：数据源与隐藏集由容器注入） */
    fun createMemoriesViewModelFactory(): ViewModelProvider.Factory

    /** 任务中心页 ViewModel 工厂（无参数：跨会话任务卡聚合，DAO 由容器注入） */
    fun createTaskCenterViewModelFactory(): ViewModelProvider.Factory

    /** AI 清理方案详情页 ViewModel 工厂（按方案 id 参数化） */
    fun createCleanupPlanViewModelFactory(planId: String): ViewModelProvider.Factory
    fun createCleanupRoutineViewModelFactory(): ViewModelProvider.Factory

    /** 云端 Agent 最小聊天页 ViewModel 工厂（调试入口实验页；每次进入新建 VM，消息仅内存态） */
    fun createCloudAgentChatViewModelFactory(): ViewModelProvider.Factory

    /** 创建 MediaStoreObserver（需要 ContentResolver，按需创建） */
    fun createMediaStoreObserver(onChange: (List<MediaChangeEvent>) -> Unit): MediaStoreObserver

    /** OpenUI 卡 Query("local_handle") 的端侧取数接缝（openui P2；与 gallery 工具共用同一 LocalHandleStore 实例） */
    val localHandleLookup: HandleLookup

    /**
     * OpenUI Image 组件 photoId → uri 的端侧解析接缝。
     * [PRIVACY]：uri 只在渲染期端侧解析，不进 program / handle payload / 不回灌 LLM。
     */
    val openUiPhotoResolver: OpenUiPhotoResolver

    /**
     * 启动用户任务适配器（组合根接线）。
     * 幂等：由 Application.onCreate 单点调用；实现侧守卫兜底，重复调用直接返回（防双订阅）。
     */
    fun startUserTaskAdapters()

    /**
     * 注入本地回合 OpenUI 回滚闸：DataStore
     * `local_turn_openui_enabled`（默认 true）经 @Volatile 缓存桥接为同步 provider 注入
     * AgentOrchestrator（engine 每轮采样，翻转触发 chat agent 重建）。
     * 幂等：由 Application.onCreate 在 AndroidAgentComposition.initialize 之后单点调用；
     * 实现侧守卫兜底，重复调用直接返回。
     */
    fun injectLocalTurnOpenUiGate()

    /**
     * 接线 chat 相册工具句柄回执：向
     * ChatSearchCapability / ChatGallerySummaryCapability 注入 LocalHandleStore 与
     * id→MediaAsset 解析/全库快照——search_media/refine_media_search/get_gallery_summary
     * 回执尾部注册 local://scan 句柄供 OpenUI 程序绑定（镜像 CloudAgentGalleryTools 接线
     * 先例，同一 LocalHandleStore 实例）。幂等：由 Application.onCreate 单点调用；
     * 实现侧守卫兜底，重复调用直接返回。
     */
    fun attachChatGalleryScanHandles()
}

class AppContainerImpl(
    private val context: Context,
    private val thumbnailCacheParam: ThumbnailCache
) : AppContainer {

    override val database by lazy { AppDatabase.getDatabase(context) }
    override val artifactStore: ArtifactStore by lazy { AndroidArtifactStore(database) }
    override val legacyArtifactMigration: LegacyArtifactMigration by lazy { LegacyArtifactMigration(database) }
    override val conversationStore: ConversationStore by lazy { RoomConversationStore(database, artifactStore) }
    override val turnArtifactContext: TurnArtifactContext by lazy { TurnArtifactContext() }
    override val taskArtifactDelivery: TaskArtifactDelivery by lazy {
        TaskArtifactDelivery(
            deliverDetached = { turn, draft ->
                ChatTurnCoordinator(conversationStore).publishDetached(turn, draft)
            },
        ) {
            userPreferencesRepository.appLanguageFlow.first()
                .toReplyLanguage(java.util.Locale.getDefault().toLanguageTag())
        }
    }
    override val mcpAppArtifactRepository: McpAppArtifactRepository by lazy {
        McpAppArtifactRepository(
            resources = McpResourceStore(context),
            turnContext = turnArtifactContext,
            conversationStore = conversationStore,
            resourceReader = { serverId, uri ->
                if (serverId == PhotoMapIdentity.SERVER_ID && uri == PhotoMapIdentity.RESOURCE_URI) {
                    photoMapRepository.renderResource()
                } else {
                    mcpServerRegistry.readResource(serverId, uri)
                }
            },
        )
    }
    override val photoMapRepository: PhotoMapRepository by lazy {
        PhotoMapRepository(context, database.mediaDao())
    }
    override val mcpServerRegistry: McpServerRegistry by lazy {
        val httpClient = OkHttpClient()
        McpServerRegistry(
            store = McpServerRepository(userPreferencesRepository),
            clientFactory = { endpoint -> McpClient(endpoint, McpOkHttpTransport(endpoint, httpClient)) },
            artifactHandler = mcpAppArtifactRepository,
        )
    }

    /** 双语词表（全局共享，避免重复加载） */
    private val bilingualVocab: BilingualVocab by lazy {
        BilingualVocab.loadFromAssets(context)
    }

    /** 受控词表（标签规范化 + 搜索同义词扩展） */
    override val controlledVocab: ControlledVocab by lazy {
        ControlledVocab.loadFromAssets(context)
    }

    override val personDao: PersonDao
        get() = database.personDao()

    override val personRepository: PersonRepository by lazy {
        PersonRepository(
            personDao = database.personDao(),
            relationDao = database.personRelationDao(),
            mediaDao = database.mediaDao()
        )
    }

    override val personExportRepository: PersonExportRepository by lazy {
        PersonExportRepositoryImpl(
            personDao = database.personDao(),
            storage = MediaStorePersonExportStorage(context)
        )
    }

    override val memoryRepository: MemoryRepository by lazy {
        MemoryRepository(memoryFactDao = database.memoryFactDao())
    }

    override val personRelationCapability: PersonRelationCapability by lazy {
        PersonRelationCapability(personRepository = personRepository)
    }

    override val memoryCapability: MemoryCapability by lazy {
        MemoryCapability(memoryRepository = memoryRepository)
    }

    override val chatHistoryRecallCapability: ChatHistoryRecallCapability by lazy {
        ChatHistoryRecallCapability(conversationStore = conversationStore)
    }

    /** AI 清理对话路径：三工具的执行面 + Capability。 */
    override val chatCleanupTools: ChatCleanupGateway by lazy {
        ChatCleanupTools(
            coordinator = cleanupPlanCoordinator,
            executor = cleanupPlanExecutor,
            plans = cleanupPlanRepository,
            organizeRepository = organizeRepository,
            publisher = cleanupPlanCardPublisher,
            userKeptUris = { dedupUserKeptUris.first() },
            supported = { TrashPlatform.current.supportsTrashRequest },
            refresher = cleanupDedupRefresher,
            scope = userTaskScope,
        )
    }

    override val chatCleanupCapability: ChatCleanupCapability by lazy {
        ChatCleanupCapability(tools = chatCleanupTools)
    }

    /** OPUS-MT 翻译引擎（SentencePiece + ONNX Runtime） */
    private val opusMtTranslator: OpusMtTranslator by lazy {
        OpusMtTranslator(context)
    }

    /** 中文查询翻译器（注入 OPUS-MT 翻译引擎 + 受控词表） */
    private val chineseQueryTranslator: ChineseQueryTranslator by lazy {
        ChineseQueryTranslator(
            context = context,
            vocab = bilingualVocab,
            translator = opusMtTranslator,
            controlledVocab = controlledVocab
        )
    }

    /** 语义搜索引擎（MobileCLIP 跨模态检索，注入翻译器） */
    private val semanticSearchEngine: SemanticSearchEngine by lazy {
        SemanticSearchEngine(
            context = context,
            mediaDao = database.mediaDao(),
            queryTranslator = chineseQueryTranslator
        )
    }

    /** 显式约束优先搜索管道（注入翻译器支持跨语言扩展；人物解析器用于称谓词收窄） */
    private val explicitFirstSearchPipeline: ExplicitFirstSearchPipeline by lazy {
        ExplicitFirstSearchPipeline(
            mediaDao = database.mediaDao(),
            personDao = database.personDao(),
            tagTranslator = TagTranslator(bilingualVocab, opusMtTranslator, controlledVocab),
            personQueryResolver = personQueryResolver
        )
    }

    /** 人物查询解析器（人名/亲属称谓/“我” → personId，MediaSearchEngine 共现查询依赖） */
    private val personQueryResolver: PersonQueryResolver by lazy {
        PersonQueryResolver(personRepository)
    }

    /** 媒体搜索引擎（自然语言图片搜索） */
    override val mediaSearchEngine: MediaSearchEngine by lazy {
        MediaSearchEngine(
            mediaDao = database.mediaDao(),
            tagDao = database.tagDao(),
            ocrWordDao = database.ocrWordDao(),
            locationDao = database.locationDao(),
            personDao = database.personDao(),
            userSettingsRepository = userPreferencesRepository,
            tagTranslator = TagTranslator(bilingualVocab, opusMtTranslator, controlledVocab),
            semanticSearchEngine = semanticSearchEngine,
            explicitFirstPipeline = explicitFirstSearchPipeline,
            mediaFeedbackUseCase = mediaFeedbackUseCase,
            personQueryResolver = personQueryResolver
        )
    }

    /** 跨维度查询构建器 */
    override val queryBuilder: QueryBuilder by lazy {
        QueryBuilder(
            mediaDao = database.mediaDao(),
            tagDao = database.tagDao(),
            ocrWordDao = database.ocrWordDao(),
            locationDao = database.locationDao(),
            personDao = database.personDao(),
            userSettingsRepository = userPreferencesRepository,
            tagTranslator = TagTranslator(BilingualVocab.loadFromAssets(context), opusMtTranslator)
        )
    }

    /** 双级缩略图缓存（LRU 内存 + 磁盘） */
    override val thumbnailCache: ThumbnailCache = thumbnailCacheParam

    /** 图片反馈 Repository */
    private val mediaFeedbackRepository: MediaFeedbackRepository by lazy {
        MediaFeedbackRepositoryImpl(database.mediaFeedbackDao())
    }

    /** 图片反馈 UseCase */
    private val mediaFeedbackUseCase: MediaFeedbackUseCase by lazy {
        MediaFeedbackUseCase(mediaFeedbackRepository)
    }

    /** 媒体元数据索引器（ML Kit 标签+OCR+EXIF） */
    override val mediaIndexingWorker: MediaIndexingWorker by lazy {
        MediaIndexingWorker(context)
    }

    override val tagGenerationScheduler: TagGenerationScheduler by lazy {
        TagGenerationScheduler(context)
    }

    override val faceClusterEngine: FaceClusterEngine by lazy {
        FaceClusterEngine(context)
    }

    override val aestheticScoreWorker: AestheticScoreWorker by lazy {
        AestheticScoreWorker(context, tagGenerationScheduler, database)
    }

    /** TAG 生成扫描状态（从 TagGenerationService 获取） */
    override val tagGenerationIsScanning: kotlinx.coroutines.flow.StateFlow<Boolean>
        get() = TagGenerationService.isScanning

    /** TAG 生成扫描进度（旧版兼容） */
    override val tagGenerationProgress: kotlinx.coroutines.flow.StateFlow<TagScanProgress?>
        get() = TagGenerationService.progress

    /** TAG 生成最后消息 */
    override val tagGenerationLastMessage: kotlinx.coroutines.flow.StateFlow<String?>
        get() = TagGenerationService.lastScanMessage

    /** TAG 生成会话级增强进度 */
    override val tagGenerationSessionProgress: kotlinx.coroutines.flow.StateFlow<TagScanSessionProgress?>
        get() = TagGenerationService.sessionProgress

    /** 库级 AI 打标完成率（全 app 唯一对外百分比数据源） */
    override val tagGenerationLibraryCompletion: kotlinx.coroutines.flow.StateFlow<com.mamba.picme.domain.tag.scan.LibraryCompletion?>
        get() = TagGenerationService.libraryCompletion

    /**
     * 创建 MediaStoreObserver。
     * 每次调用创建新实例，生命周期由调用方管理。
     */
    override fun createMediaStoreObserver(
        onChange: (List<MediaChangeEvent>) -> Unit
    ): MediaStoreObserver {
        return MediaStoreObserver(
            contentResolver = context.contentResolver,
            onChange = onChange
        )
    }

    /**
     * 静态 Bitmap 美颜处理器（拍照后 CPU 路径）。
     * ⚠️ 仅用于拍照后的静态图像后处理，与实时预览无关。
     * 实时预览美颜由 beauty-engine 模块的 BeautyPreviewEngine（GPU 路径）负责。
     */
    private val beautyProcessor: BeautyProcessor by lazy {
        GpuBeautyProcessor(context)
    }

    override val repository: AndroidMediaRepository by lazy {
        MediaRepositoryImpl(database.mediaDao(), context)
    }

    override val photoEditRecipeRepository: PhotoEditRecipeRepository by lazy {
        PhotoEditRecipeRepository(database.photoEditRecipeDao())
    }

    private val optimizeFeedbackLogger: OptimizeFeedbackLogger by lazy {
        OptimizeFeedbackLogger(database.optimizeFeedbackDao())
    }

    private val gachaAestheticScorer: AestheticScorer by lazy { NimaScorer(context) }

    private val gachaProcessingDispatcher by lazy {
        // 与编辑器同一约束：PhotoProcessor 内部 EGL 上下文必须单线程调用，
        // 线程池切换会导致 EGL 上下文失效而黑屏（见 AI_OPTIMIZATION.md §9.1）
        Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    }

    private val optimizeGachaEngine: OptimizeGachaEngine by lazy {
        OptimizeGachaEngine(
            sampler = CandidateSampler(),
            renderer = CandidateRenderer(
                context = context,
                // 独立 PhotoProcessor 实例：不与相机/编辑器共享 EGL 上下文（§9.1 教训）
                recipeApplier = RecipeApplier(photoProcessorFactory(context), gachaProcessingDispatcher)
            ),
            optimizeScorer = OptimizeScorer(gachaAestheticScorer),
            aestheticScorer = gachaAestheticScorer
        )
    }

    override val aiOptimizeUseCase: AiOptimizeUseCase by lazy {
        AiOptimizeUseCase(
            presetRepository = AssetPresetRepository(context),
            sceneAnalyzer = HeuristicSceneAnalyzer(context, faceDetector),
            gachaEngine = optimizeGachaEngine,
            feedbackLogger = optimizeFeedbackLogger
        )
    }

    private val tagDataBackupRepository: TagDataBackupRepository by lazy {
        TagDataBackupRepository(
            database = database,
            mediaDao = database.mediaDao(),
            tagDao = database.tagDao(),
            tagScanTaskDao = database.tagScanTaskDao(),
            personDao = database.personDao(),
            ocrWordDao = database.ocrWordDao(),
            locationDao = database.locationDao(),
            mediaFeedbackDao = database.mediaFeedbackDao(),
            chatMessageDao = database.chatMessageDao(),
            chatSessionDao = database.chatSessionDao(),
            personRelationDao = database.personRelationDao(),
            memoryFactDao = database.memoryFactDao(),
            photoEditRecipeDao = database.photoEditRecipeDao(),
            dataStore = context.dataStore
        )
    }

    override val backupTagDataUseCase: BackupTagDataUseCase by lazy {
        BackupTagDataUseCase(context, tagDataBackupRepository)
    }

    override val restoreTagDataUseCase: RestoreTagDataUseCase by lazy {
        RestoreTagDataUseCase(context, tagDataBackupRepository, backupTagDataUseCase)
    }

    override val userPreferencesRepository: UserSettingsRepository by lazy {
        UserPreferencesRepository(context)
    }

    override val byokCatalogRepository: ByokCatalogRepository by lazy {
        ByokCatalogRepository(
            transport = ByokCatalogClient(),
            store = FileByokCatalogCacheStore(context),
        )
    }

    override val faceDetector: FaceDetector by lazy {
        FaceDetectorFactory.create(context)
    }

    private val photoProcessor: PhotoProcessor by lazy {
        photoProcessorFactory(context)
    }

    private fun photoProcessorFactory(ctx: Context): PhotoProcessor {
        return GlBeautyPreviewProviderFactory().createPhotoProcessor(ctx)
    }

    private val chatEditStateHolder: ChatEditStateHolder by lazy {
        ChatEditStateHolder()
    }

    private val chatImageStore: ChatImageStore by lazy {
        ChatImageStoreImpl(context = context, dao = database.chatImageCacheDao())
    }

    private val saveChatEditResultUseCase: SaveChatEditResultUseCase by lazy {
        SaveChatEditResultUseCase(store = chatImageStore, conversationStore = conversationStore)
    }

    private val chatEditProcessor: ChatEditProcessor by lazy {
        ChatEditProcessor(
            photoProcessor = photoProcessor,
            faceDetector = faceDetector,
            chatImageStore = chatImageStore,
            userSettingsRepository = userPreferencesRepository
        )
    }

    override val imageEditCapability: ImageEditCapability by lazy {
        ImageEditCapability(
            context = context,
            chatEditProcessor = chatEditProcessor,
            stateHolder = chatEditStateHolder
        )
    }

    override val imageProcessor: ImageProcessor by lazy {
        ImageProcessorImpl(beautyProcessor, photoProcessor, faceDetector)
    }

    /** 遥测上报器：进程级注入 [LlmModelDownloadManager] companion，覆盖全部实例 */
    override val telemetryReporter: TelemetryReporter by lazy {
        TelemetryReporter(
            appContext = context,
            deviceIdProvider = { (context.applicationContext as? com.mamba.picme.PoLangApplication)?.cachedDeviceIdProvider() },
            appVersion = BuildConfig.VERSION_NAME,
            channel = appChannelValue,
        )
    }

    override val llmModelDownloadManager: LlmModelDownloadManager by lazy {
        LlmModelDownloadManager(
            context,
            needsChineseLabels = {
                val appLang = runCatching { userPreferencesRepository.getAppLanguageBlocking() }
                    .getOrDefault(AppLanguage.SYSTEM)
                ModelConfig.isChineseLanguageContext(appLang)
            },
            // 模型中心 Tab/模型名描述的展示语言：与 MainActivity.getLocaleFromLanguage 同口径
            displayLocaleProvider = {
                val appLang = runCatching { userPreferencesRepository.getAppLanguageBlocking() }
                    .getOrDefault(AppLanguage.SYSTEM)
                when (appLang) {
                    AppLanguage.ENGLISH -> java.util.Locale.ENGLISH
                    AppLanguage.CHINESE -> java.util.Locale.SIMPLIFIED_CHINESE
                    AppLanguage.TRADITIONAL_CHINESE -> java.util.Locale.TRADITIONAL_CHINESE
                    AppLanguage.SPANISH -> java.util.Locale("es")
                    AppLanguage.FRENCH -> java.util.Locale.FRENCH
                    AppLanguage.SYSTEM -> java.util.Locale.getDefault()
                }
            },
        ).also {
            LlmModelDownloadManager.telemetryReporter = telemetryReporter
        }
    }

    override val appUpdateClient: AppUpdateClient by lazy { AppUpdateClient() }

    override val otaUpdatePrefs: OtaUpdatePrefs by lazy { OtaUpdatePrefs(context) }

    /**
     * 用户任务体系协程作用域：注册表合并流与适配器订阅的生命周期宿主（进程级单例，不随页面销毁）。
     * 与 PoLangApplication.applicationScope 平行独立——本 scope 只承载 usertask 体系，故障互不影响；
     * CoroutineExceptionHandler 作全局保险：体系内未捕获异常仅记日志，不穿透崩溃。
     */
    private val userTaskScope: CoroutineScope by lazy {
        CoroutineScope(
            SupervisorJob() + Dispatchers.Default +
                CoroutineExceptionHandler { _, throwable ->
                    Logger.e("AppContainer", "uncaught exception in userTaskScope", throwable)
                }
        )
    }

    override val userTaskRegistry: UserTaskRegistry by lazy {
        UserTaskRegistry(store = RoomUserTaskStore(database.userTaskDao()), scope = userTaskScope)
    }
    override val engineerTaskActionDispatcher: EngineerTaskActionDispatcher by lazy {
        EngineerTaskActionDispatcher()
    }
    override val taskRegistry: TaskRegistry by lazy {
        TaskRegistry(
            sources = listOf(
                UserTaskSource(userTaskRegistry),
                EngineerTaskSource(
                    messages = database.chatMessageDao(),
                    sessions = database.chatSessionDao(),
                    dispatcher = engineerTaskActionDispatcher,
                ),
            ),
            scope = userTaskScope,
        )
    }

    /** 幂等守卫：KDoc 约定不如代码可靠，重复调用直接返回（防双订阅） */
    @Volatile
    private var userTaskAdaptersStarted = false

    /**
     * 启动用户任务适配器（组合根接线）。
     * 幂等：正常由 Application.onCreate 单点调用；守卫兜底重复调用直接返回。
     */
    override fun startUserTaskAdapters() {
        if (userTaskAdaptersStarted) return
        userTaskAdaptersStarted = true
        // 扫描会话遥测（旁路订阅进度流，与 TagScanTaskAdapter 同「引擎零侵入」约定）
        ScanTelemetryCollector(reporter = telemetryReporter, scope = userTaskScope).start()
        userTaskRegistry.registerAdapter(
            TagScanTaskAdapter(
                registry = userTaskRegistry,
                control = TagScanControl { action -> startTagScanUseCase(action) },
                scope = userTaskScope,
            )
        )
        userTaskRegistry.registerAdapter(
            ModelDownloadTaskAdapter(
                registry = userTaskRegistry,
                control = object : ModelDownloadControl {
                    override val downloadStates: StateFlow<Map<String, DownloadState>>
                        get() = llmModelDownloadManager.downloadStates

                    override fun pause(modelId: String) = llmModelDownloadManager.pauseDownload(modelId)

                    override fun resume(modelId: String) =
                        enqueueVerifiedModelDownload(modelId, llmModelDownloadManager::enqueueResume)

                    override fun cancel(modelId: String) = llmModelDownloadManager.cancelDownload(modelId)

                    // retry 走 enqueueDownload（downloadModel 路径，审查钉死项）：其内部对已完成且
                    // 校验通过的文件会跳过，不会整模型重复下载（「重新下载」语义）
                    override fun retry(modelId: String) =
                        enqueueVerifiedModelDownload(modelId, llmModelDownloadManager::enqueueDownload)

                    // 查不到/清单加载失败回退 null，适配器侧回退 modelId（与预检同一数据源）
                    override suspend fun displayNameOf(modelId: String): String? = runCatching {
                        llmModelDownloadManager.loadAvailableModels()
                            .find { model -> model.id == modelId }?.name
                    }.onFailure { err ->
                        Logger.w("AppContainer", "displayNameOf failed for $modelId", err)
                    }.getOrNull()
                },
                scope = userTaskScope,
            )
        )
        // 去重扫描任务卡（agent-cleanup M1）：控制面复用 DedupViewModel 同款
        // ServiceBackedDedupScanSession intent 通道——start 走 startForegroundService、
        // pause/resume/cancel 走 startService+runCatching 防崩；
        // 任务卡 RETRY 以默认 DedupScanConfig 重启扫描（用户上次自定义档位不持久化，无法复原）
        val dedupScanSession = ServiceBackedDedupScanSession(context)
        userTaskRegistry.registerAdapter(
            DedupScanTaskAdapter(
                registry = userTaskRegistry,
                control = DedupScanControl { action ->
                    when (action) {
                        "start" -> dedupScanSession.startScan(DedupScanConfig())
                        "pause" -> dedupScanSession.pauseScan()
                        "resume" -> dedupScanSession.resumeScan()
                        "cancel" -> dedupScanSession.cancelScan()
                        else -> Logger.w("PoLang:UserTask", "unknown dedup scan control action: $action")
                    }
                },
                scope = userTaskScope,
            )
        )
        // AI 清理执行：一个方案一个任务（cleanup:<planId>），进度取自执行器；
        // 动词（取消 / 续跑）转给协调器。启动即订阅执行器进度流：进程重启后残留的 RUNNING 行由其对账为 FAILED
        userTaskRegistry.registerAdapter(
            CleanupExecuteTaskAdapter(
                registry = userTaskRegistry,
                control = CleanupExecuteControl { action, planId -> cleanupPlanCoordinator.control(action, planId) },
                scope = userTaskScope,
                progressFlow = cleanupPlanExecutor.progress,
            )
        )
    }

    // ── 本地回合 OpenUI 回滚闸 ──

    /** 回滚闸 DataStore 值的同步快照（默认 true 对齐持久化缺省）；engine provider 经它读取。 */
    @Volatile
    private var localTurnOpenUiEnabled = true

    private var localTurnOpenUiGateInjected = false

    /**
     * 注入本地回合 OpenUI 回滚闸：applicationScope 常驻收集 DataStore flow 刷新同步快照，
     * 快照读取 provider 注入 AgentOrchestrator（恒不抛异常——engine 在守卫外调用）。
     */
    override fun injectLocalTurnOpenUiGate() {
        if (localTurnOpenUiGateInjected) return
        localTurnOpenUiGateInjected = true
        val app = context.applicationContext as com.mamba.picme.PoLangApplication
        app.applicationScope.launch {
            runCatching {
                userPreferencesRepository.localTurnOpenUiEnabledFlow.collect { value ->
                    localTurnOpenUiEnabled = value
                }
            }.onFailure { err ->
                Logger.w("PoLang:DI", "Local-turn OpenUI gate collect failed, gate stays at cached value", err)
            }
        }
        AgentOrchestrator.getInstance().setOpenUiTurnNativeProvider { localTurnOpenUiEnabled }
        Logger.i("PoLang:DI", "Local-turn OpenUI rollback gate injected (cached=$localTurnOpenUiEnabled)")
    }

    private var chatGalleryScanHandlesAttached = false

    /**
     * 接线 chat 相册工具句柄回执：能力件为进程级单例，依赖经 attach 注入
     * （CloudAgentGalleryTools 为容器构造注入，能力件无构造缝——组合根单点等价接线）。
     */
    override fun attachChatGalleryScanHandles() {
        if (chatGalleryScanHandlesAttached) return
        chatGalleryScanHandlesAttached = true
        ChatSearchCapability.getInstance().attachScanHandles(
            localHandleStore = localHandleStore,
            // id 序 = 搜索相关度序（outcome.mediaIds 由 ChatViewModel 基数投影）；
            // 按 id 批查（DAO 分块 IN）而非 allMedia 全库加载——2026-12-04 真机：全库 8133 条全列加载
            // 把 Room/IO 池拖死（HYBRID 本地段卡死），Data 层 AGENTS.md 全量加载禁令同口径
            lookupMedia = { ids ->
                withContext(Dispatchers.IO) { repository.getMediaByIds(ids) }
            },
        )
        ChatGallerySummaryCapability.getInstance().attachScanHandles(
            localHandleStore = localHandleStore,
            // 轻量四列投影（id/captureDate/type 等）而非 allMedia 全库全列加载——与上方
            // ChatSearchCapability 同口径（2026-12-04 真机：全库加载把 Room/IO 池拖死，
            // 端侧取数 2.8~3.9s 直接撞 JS 沙盒 5s 超时，模型拿不到数据就编数）
            allMedia = { withContext(Dispatchers.IO) { repository.getMediaScanEntries() } },
        )
        Logger.i("PoLang:DI", "Chat gallery scan handles attached (local://scan tool receipts)")
    }

    /**
     * 模型下载动词统一入口：前置校验 + manager enqueue 发起（审查修复）。
     *
     * - **必须经 enqueue\***：enqueue 提供 activeJobs 去重（防双击并发双下载）+ Job 注册
     *   （pauseDownload/cancelDownload 靠 `activeJobs.remove(modelId)?.cancel()` 生效）+ finally 清理；
     *   裸 `launch { collect {} }` 三者皆无，全仓禁止。
     * - **前置校验**：冷流（downloadModel/resumeDownload）的 Unknown model / ModelScope 源缺失
     *   校验 throw 位于 flow 内层 try 之外，而 enqueue* 的 managerScope launch 无 catch，
     *   throw 会穿透崩溃。可达路径：注册表持久化的 modelId 已从模型清单下架 → 对账 FAILED →
     *   用户点 RETRY。此处先同步查配置并显式传入（跳过冷流内的重复查找），不可用则直接
     *   FAILED 落注册表不发起（降级语义，状态自愈可再 RETRY）。
     */
    private fun enqueueVerifiedModelDownload(
        modelId: String,
        enqueue: (String, ModelConfig) -> Unit,
    ) {
        userTaskScope.launch {
            val config = runCatching {
                llmModelDownloadManager.loadAvailableModels().find { model -> model.id == modelId }
            }.onFailure { err ->
                Logger.e("AppContainer", "loadAvailableModels failed for $modelId", err)
            }.getOrNull()
            val hasModelScopeSource = config?.sources?.keys
                ?.any { key -> key.equals("modelscope", ignoreCase = true) } == true
            if (config == null || !hasModelScopeSource) {
                Logger.w("AppContainer", "model $modelId unavailable (delisted or no ModelScope source), mark FAILED without enqueue")
                userTaskRegistry.upsertStatus(
                    id = ModelDownloadTaskAdapter.taskIdFor(modelId),
                    kind = UserTaskKind.MODEL_DOWNLOAD,
                    displayName = modelId,
                    status = UserTaskStatus.FAILED,
                    // errorDetail 放机器可读标识（UI 按 errorCode 取五语资源渲染，不原文展示）
                    errorCode = UserTaskErrorCode.MODEL_UNAVAILABLE,
                    errorDetail = modelId,
                )
            } else {
                enqueue(modelId, config)
            }
        }
    }

    /**
     * KWS 唤醒词引擎（sherpa-onnx 版），用于低功耗的 always-on 唤醒词检测。
     *
     * 初始化失败（模型文件缺失 / 为空 / native 构造不可用）时返回 null 安全降级：
     * 唤醒词功能不可用但不崩溃。模型路径由 [ModelPathConfig] 统一管理。
     */
    override val kwsEngine: KeywordSpotterEngine? by lazy {
        val kwsModelDir = ModelPathConfig.getKwsModelDir(context)
        Logger.i("AppContainer", "【KWS 初始化】Starting KWS engine initialization...")
        Logger.i("AppContainer", "  Model path: ${kwsModelDir.absolutePath}")

        val missingFiles = ModelPathConfig.getMissingFiles(kwsModelDir, ModelPathConfig.KWS_MODEL_FILES)
        if (missingFiles.isNotEmpty()) {
            val errorMsg = buildString {
                append("❌ KWS 模型文件缺失，跳过 native 初始化以避免崩溃\n")
                append("  Model dir: ${kwsModelDir.absolutePath}\n")
                append("  Missing files: ${missingFiles.joinToString(", ")}\n")
                append("  Expected ${ModelPathConfig.KWS_MODEL_FILES.size} files, " +
                    "found ${ModelPathConfig.KWS_MODEL_FILES.size - missingFiles.size}\n")
                append("【安全降级】返回 null，KWS 唤醒词功能不可用")
            }
            Logger.w("AppContainer", errorMsg)
            return@lazy null
        }

        val emptyFiles = ModelPathConfig.KWS_MODEL_FILES.filter { fileName ->
            val file = java.io.File(kwsModelDir, fileName)
            file.exists() && file.length() == 0L
        }
        if (emptyFiles.isNotEmpty()) {
            val errorMsg = buildString {
                append("❌ KWS 模型文件为空（可能损坏），跳过 native 初始化以避免崩溃\n")
                append("  Model dir: ${kwsModelDir.absolutePath}\n")
                append("  Empty files: ${emptyFiles.joinToString(", ")}\n")
                append("【安全降级】返回 null，KWS 唤醒词功能不可用")
            }
            Logger.w("AppContainer", errorMsg)
            return@lazy null
        }

        Logger.i("AppContainer", "✓ KWS model files validated, creating KeywordSpotterEngine...")
        val kwsEngine = KeywordSpotterEngine(kwsModelDir.absolutePath)

        if (!kwsEngine.isAvailable()) {
            val errorMsg = buildString {
                append("❌ KWS 引擎初始化失败 - native 构造返回不可用\n")
                append("  Model dir: ${kwsModelDir.absolutePath}\n")
                append("【安全降级】返回 null，KWS 唤醒词功能不可用")
            }
            Logger.w("AppContainer", errorMsg)
            return@lazy null
        }

        Logger.i("AppContainer", "✓ KWS engine initialized successfully")
        Logger.i("AppContainer", "  Keywords: ${kwsEngine.getKeywords().joinToString(", ")}")

        kwsEngine
    }

    private val ocrProcessor: OcrProcessor by lazy {
        MlKitOcrProcessor()
    }

    override val getGallerySummaryUseCase: GetGallerySummaryUseCase by lazy {
        GetGallerySummaryUseCase(db = database)
    }

    override val queryGalleryMediaUseCase: QueryGalleryMediaUseCase by lazy {
        QueryGalleryMediaUseCase(db = database)
    }

    private val startTagScanUseCase: StartTagScanUseCase by lazy {
        StartTagScanUseCase(context = context)
    }

    val generateSummaryOnDemandUseCase: GenerateSummaryOnDemandUseCase by lazy {
        // 注入容器内单例 scheduler，使 on-demand 路径走与 Pass3/「重新打标」同源的统一规格管道，
        // 而非只写 summary 自然语言桩。两者均 by lazy，首次访问时才解析，无循环依赖。
        GenerateSummaryOnDemandUseCase(
            context = context,
            tagGenerationScheduler = tagGenerationScheduler
        )
    }

    private val mediaViewModelDependencies: MediaViewModelDependencies by lazy {
        MediaViewModelDependencies(
            repository = repository,
            getGroupedMediaUseCase = GetGroupedMediaUseCase(),
            ocrUseCase = ocrProcessor,
            photoProcessor = photoProcessor,
            faceDetector = faceDetector,
            generateSummaryOnDemandUseCase = generateSummaryOnDemandUseCase,
            userSettingsRepository = userPreferencesRepository,
            trashBackend = DedupTrashBackend(
                trashManager = dedupTrashManager,
                silentTrashEnabled = { userPreferencesRepository.mediaManageSilentTrashFlow.first() },
            ),
            trashGuidanceGate = silentTrashGuidance,
        )
    }

    private val mediaViewModelFactory: ViewModelProvider.Factory by lazy {
        MediaViewModelFactory(mediaViewModelDependencies)
    }

    // ---------- 去重 2.0 ----------

    override val dedupHashDao: DedupHashDao
        get() = database.dedupHashDao()

    override val dedupScanner: DedupScanner by lazy {
        DedupScanner(context, dedupHashDao)
    }

    override val dedupTrashManager: DedupTrashManager by lazy {
        DedupTrashManager(context)
    }

    /** 全宿主共享单例：一次性引导状态机 + 根级弹窗数据源；scope 独立于 VM（引导跨页面存续） */
    override val silentTrashGuidance: SilentTrashGuidanceController by lazy {
        SilentTrashGuidanceController(
            appContext = context,
            settingsRepository = userPreferencesRepository,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        )
    }

    override val dedupMediaSource: DedupMediaSource by lazy {
        MediaStoreDedupMediaSource(context, repository)
    }

    override val organizeRepository: OrganizeRepository by lazy {
        OrganizeRepositoryImpl(
            context = context,
            mediaDao = database.mediaDao(),
            dedupHashDao = dedupHashDao,
            ioDispatcher = Dispatchers.IO,
        )
    }

    override val cleanupProtectionSource: CleanupProtectionSource by lazy {
        DataCleanupProtectionSource(
            keepHistory = DataStoreSwipeKeepHistoryStore(context),
            personUris = PersonDaoNamedOrSelfUris(personDao),
            ioDispatcher = Dispatchers.IO,
        )
    }

    /** 去重保留项镜像：DedupViewModel 推、方案构建方读；进程内单例，不落库。 */
    override val dedupUserKeptUris: MutableStateFlow<Set<String>> = MutableStateFlow(emptySet())

    // ---------- AI 清理方案 ----------

    private val roomCleanupPlanRepository: RoomCleanupPlanRepository by lazy {
        RoomCleanupPlanRepository(
            dao = database.cleanupPlanDao(),
            routineDao = database.routineCleanupPlanDao(),
            ioDispatcher = Dispatchers.IO,
        )
    }

    override val cleanupPlanRepository: CleanupPlanRepository
        get() = roomCleanupPlanRepository

    override val cleanupRoutinePlanStateSource: CleanupRoutinePlanStateSource
        get() = roomCleanupPlanRepository

    override val cleanupSilentBackend: TrashBackend by lazy {
        DedupTrashBackend(dedupTrashManager, silentTrashEnabled = { userPreferencesRepository.mediaManageSilentTrashFlow.first() })
    }

    /** 系统确认兜底：后端关闭静默、无引导门（引导只在用户主动删除现场弹），只剩「系统弹窗」一条路。 */
    override val cleanupConsentController: TrashSessionController by lazy {
        TrashSessionController(
            backend = DedupTrashBackend(dedupTrashManager, silentTrashEnabled = { false }),
            scope = userTaskScope,
            ioDispatcher = Dispatchers.IO,
        )
    }

    override val cleanupReportPublisher: CleanupReportPublisher by lazy {
        ChatCleanupReportPublisher(
            delivery = taskArtifactDelivery,
            chatSessionDao = database.chatSessionDao(),
            settingsRepository = userPreferencesRepository,
        )
    }

    override val cleanupPlanCardPublisher: CleanupPlanCardPublisher by lazy {
        ChatCleanupPlanCardPublisher(
            delivery = taskArtifactDelivery,
            chatSessionDao = database.chatSessionDao(),
        )
    }

    override val chatCleanupReminderPublisher: ChatCleanupReminderPublisher by lazy {
        ChatCleanupReminderPublisher(
            delivery = taskArtifactDelivery,
            chatSessionDao = database.chatSessionDao(),
            routineRepository = cleanupRoutineRepository,
        )
    }

    override val cleanupPlanExecutor: CleanupPlanExecutor by lazy {
        CleanupPlanExecutor(
            plans = cleanupPlanRepository,
            backend = cleanupSilentBackend,
            consent = cleanupConsentController,
            ioDispatcher = Dispatchers.IO,
            scope = userTaskScope,
            // 被回收的项从本地媒体缓存剔除（Room 行 + Coil 缓存 + 重发射），否则会留在清理建议里
            onTrashed = { uris -> repository.removeTrashedFromLocalCache(uris) },
            onCompleted = { plan -> cleanupReportPublisher.publishIfCompleted(plan) },
            // 启动时补查保护信号：批准之后才变成「必须保留」的照片不执行（源不依赖执行器，无 lazy 环）
            protectionSource = cleanupProtectionSource,
            // 去重结果里的用户保留项与协调器读同一个镜像：续跑时隔了很久，批准之后才被保留的照片也不执行
            userKeptUris = { dedupUserKeptUris.value },
        )
    }

    override val cleanupPlanCoordinator: CleanupPlanCoordinator by lazy {
        CleanupPlanCoordinator(
            plans = cleanupPlanRepository,
            organizeRepository = organizeRepository,
            protectionSource = cleanupProtectionSource,
            executor = cleanupPlanExecutor,
            silentTrash = { cleanupSilentBackend.canSilentTrash() },
            supported = { TrashPlatform.current.supportsTrashRequest },
            ioDispatcher = Dispatchers.IO,
            // 钩子延迟解析：cleanupDedupRefresher 构造时要拿本协调器，这里直接传它会在同一个 lazy 的初始化里递归成环
            dedupHook = CleanupDedupHook { cleanupDedupRefresher.ensureAnalysis() },
            // 去重结果里的用户保留项由协调器自己取：原地重建（后台观察者）没有界面 VM 可问，不能只靠页面入口传入
            userKeptUris = { dedupUserKeptUris.value },
        )
    }

    /**
     * 无快照冷启动：去重结果缺失 / 过旧且没在跑时，经协调器的钩子起后台分析；
     * 分析完成后由 [CleanupDedupRefresher.start] 起的观察者原地更新保鲜期内的草稿并回联。
     * 信号 = 任务注册表里的 DEDUP_SCAN 行 + 去重服务的进程级会话流，构造期只取两个流的引用，不做 IO。
     */
    override val cleanupDedupRefresher: CleanupDedupRefresher by lazy {
        CleanupDedupRefresher(
            coordinator = cleanupPlanCoordinator,
            plans = cleanupPlanRepository,
            signals = DataDedupSignalsSource(userTaskRegistry.tasks, DedupScanService.sessionProgress),
            startAnalysis = { preAnalysisScheduler.runNowAsync(PreAnalysisScheduler.TRIGGER_CLEANUP_PLAN) },
        )
    }

    /**
     * 后台预分析调度器：单实例语义——backfiller/scope 复用 PoLangApplication
     * 处的既有 lazy（启动回填 × 预分析调度共享单例）；App 属性委托本
     * getter，Receiver/闹钟/hub 手动入口三触发点同对象。
     */
    override val preAnalysisScheduler: PreAnalysisScheduler by lazy {
        val app = context.applicationContext as com.mamba.picme.PoLangApplication
        PreAnalysisScheduler(
            context = context,
            backfiller = app.mediaMetadataBackfiller,
            settingsRepository = userPreferencesRepository,
            scope = app.applicationScope,
        )
    }

    override val cleanupRoutineRepository: CleanupRoutineRepository by lazy {
        DataStoreCleanupRoutineRepository(context)
    }

    override val cleanupRoutineScheduler: CleanupRoutineScheduler by lazy {
        CleanupRoutineScheduler(AndroidCleanupRoutineAlarm(context))
    }

    override val cleanupRoutineCoordinator: CleanupRoutineCoordinator by lazy {
        CleanupRoutineCoordinator(
            routineRepository = cleanupRoutineRepository,
            organizeRepository = organizeRepository,
            protectionSource = cleanupProtectionSource,
            planState = cleanupRoutinePlanStateSource,
            analysis = CleanupRoutineAnalysis {
                preAnalysisScheduler.runNow(PreAnalysisScheduler.TRIGGER_CLEANUP_ROUTINE)
            },
            reschedule = { schedule -> cleanupRoutineScheduler.reschedule(schedule) },
        )
    }

    private val photoEditorViewModelFactory: ViewModelProvider.Factory by lazy {
        PhotoEditorViewModelFactory(
            appContext = context,
            photoProcessorFactory = ::photoProcessorFactory,
            faceDetector = faceDetector,
            recipeRepository = photoEditRecipeRepository,
            mediaRepository = repository,
            userSettingsRepository = userPreferencesRepository,
            aiOptimizeUseCase = aiOptimizeUseCase,
            downloadManager = llmModelDownloadManager,
            feedbackLogger = optimizeFeedbackLogger
        )
    }

    private val idPhotoViewModelFactory: ViewModelProvider.Factory by lazy {
        IDPhotoViewModelFactory(
            appContext = context,
            downloadManager = llmModelDownloadManager,
            mediaRepository = repository
        )
    }

    private val mattingEngine: MattingEngine by lazy {
        MattingEngineImpl(context, llmModelDownloadManager)
    }

    private val chatImageRenderer: ChatImageRenderer by lazy {
        ChatImageRenderer(
            context = context,
            photoProcessor = photoProcessor,
            mattingEngine = mattingEngine,
            optimizeUseCase = aiOptimizeUseCase,
            chatImageStore = chatImageStore,
            faceDetector = faceDetector,
            userSettingsRepository = userPreferencesRepository
        )
    }

    private val chatOptimizeGachaController: ChatOptimizeGachaController by lazy {
        ChatOptimizeGachaController(
            optimizeUseCase = aiOptimizeUseCase,
            chatImageRenderer = chatImageRenderer,
            chatImageStore = chatImageStore,
            feedbackLogger = optimizeFeedbackLogger,
            chatEditStateHolder = chatEditStateHolder
        )
    }

    override val picMeAuthClient: PoLangAuthClient by lazy {
        PoLangAuthClient(
            deviceIdProvider = {
                (context.applicationContext as? com.mamba.picme.PoLangApplication)
                    ?.cachedDeviceIdProvider().orEmpty()
            },
        )
    }

    override val browserFrameStream: BrowserFrameStream by lazy {
        (context.applicationContext as? com.mamba.picme.PoLangApplication)?.browserEngine
            ?: error("PoLangApplication missing: browser engine unavailable")
    }

    private val chatViewModelDependencies: ChatViewModelDependencies by lazy {
        ChatViewModelDependencies(
            context = context,
            chatMessageDao = database.chatMessageDao(),
            chatSessionDao = database.chatSessionDao(),
            userSettingsRepository = userPreferencesRepository,
            mediaSearchEngine = mediaSearchEngine,
            mediaRepository = repository,
            picMeAuthClient = picMeAuthClient,
            getGallerySummaryUseCase = getGallerySummaryUseCase,
            queryGalleryMediaUseCase = queryGalleryMediaUseCase,
            startTagScanUseCase = startTagScanUseCase,
            personDao = database.personDao(),
            controlledVocab = controlledVocab,
            chatEditStateHolder = chatEditStateHolder,
            chatEditProcessor = chatEditProcessor,
            chatImageRenderer = chatImageRenderer,
            chatImageStore = chatImageStore,
            saveChatEditResultUseCase = saveChatEditResultUseCase,
            optimizeGachaController = chatOptimizeGachaController,
            tagGenerationScheduler = tagGenerationScheduler,
            browserFrameStream = browserFrameStream,
            cloudAgentApi = cloudAgentApi,
            deviceToolExecutor = deviceToolExecutor,
            conversationStore = conversationStore,
            turnArtifactContext = turnArtifactContext,
            mcpAppArtifactRepository = mcpAppArtifactRepository,
            taskArtifactDelivery = taskArtifactDelivery,
            engineerTaskActionDispatcher = engineerTaskActionDispatcher,
            legacyArtifactMigration = legacyArtifactMigration,
        ).also { deps ->
            // app_tool_request 采集执行器：工厂依赖容器内数据源，构造后回填（先于 ChatViewModel 创建）
            deps.appToolExecutor = buildAppToolExecutor(deps)
            deps.claudeSidStore = PrefsClaudeSidStore(deps.context)
        }
    }

    private val chatViewModelFactory: ViewModelProvider.Factory by lazy {
        ChatViewModelFactory(chatViewModelDependencies)
    }

    override fun createMediaViewModelFactory(): ViewModelProvider.Factory {
        return mediaViewModelFactory
    }

    override fun createDedupViewModelFactory(
        legacyDeleter: ((List<String>) -> Unit)?
    ): ViewModelProvider.Factory {
        return DedupViewModelFactory(
            session = ServiceBackedDedupScanSession(context),
            trashManager = dedupTrashManager,
            organizeRepository = organizeRepository,
            settingsRepository = userPreferencesRepository,
            legacyDeleter = legacyDeleter,
            protectionSource = cleanupProtectionSource,
            // 去重保留项镜像进容器：拿不到 DedupViewModel 的方案构建方（对话路径）读同一份保护信号
            userKeptUrisSink = { kept -> dedupUserKeptUris.value = kept },
        )
    }

    override fun createPhotoEditorViewModelFactory(): ViewModelProvider.Factory {
        return photoEditorViewModelFactory
    }

    override fun createOrganizeCategoryViewModelFactory(
        category: OrganizeCategory
    ): ViewModelProvider.Factory {
        return OrganizeCategoryViewModelFactory(
            category = category,
            organizeRepository = organizeRepository,
            trashManager = dedupTrashManager,
            silentTrashEnabled = { userPreferencesRepository.mediaManageSilentTrashFlow.first() },
            trashGuidanceGate = silentTrashGuidance,
        )
    }

    override fun createOrganizeSourceViewModelFactory(source: AppSource): ViewModelProvider.Factory {
        return OrganizeSourceViewModelFactory(
            source = source,
            organizeRepository = organizeRepository,
            trashManager = dedupTrashManager,
            silentTrashEnabled = { userPreferencesRepository.mediaManageSilentTrashFlow.first() },
            trashGuidanceGate = silentTrashGuidance,
        )
    }

    override fun createSwipeReviewViewModelFactory(monthStartMs: Long?, source: AppSource?): ViewModelProvider.Factory {
        return SwipeReviewViewModelFactory(
            organizeRepository = organizeRepository,
            trashManager = dedupTrashManager,
            keepHistoryStore = DataStoreSwipeKeepHistoryStore(context),
            silentTrashEnabled = { userPreferencesRepository.mediaManageSilentTrashFlow.first() },
            trashGuidanceGate = silentTrashGuidance,
            monthStartMs = monthStartMs,
            source = source,
        )
    }

    override fun createMemoriesViewModelFactory(): ViewModelProvider.Factory {
        return MemoriesViewModelFactory(
            mediaDao = database.mediaDao(),
            personDao = database.personDao(),
            hiddenStore = DataStoreMemoryHiddenStore(context),
        )
    }

    override fun createTaskCenterViewModelFactory(): ViewModelProvider.Factory {
        return TaskCenterViewModelFactory(taskRegistry = taskRegistry)
    }

    override fun createCleanupPlanViewModelFactory(planId: String): ViewModelProvider.Factory {
        return CleanupPlanViewModelFactory(
            planId = planId,
            coordinator = cleanupPlanCoordinator,
            userTaskRegistry = userTaskRegistry,
            refresher = cleanupDedupRefresher,
        )
    }

    override fun createCleanupRoutineViewModelFactory(): ViewModelProvider.Factory {
        return CleanupRoutineViewModelFactory(
            repository = cleanupRoutineRepository,
            reschedule = { schedule -> cleanupRoutineScheduler.reschedule(schedule) },
            runDue = { cycleId -> cleanupRoutineCoordinator.runDue(cycleId) },
        )
    }

    /**
     * local:// handle 存储（T3）：gallery 工具（handle 注册）与 OpenUI 卡 local_handle
     * 取数接缝（填槽查取）共用同一实例，保证注册/解析看到同一份数据。
     */
    private val localHandleStore: LocalHandleStore by lazy {
        LocalHandleStore(database.localHandleDao())
    }

    override val localHandleLookup: HandleLookup get() = localHandleStore

    override val openUiPhotoResolver: OpenUiPhotoResolver by lazy {
        object : OpenUiPhotoResolver {
            // 已删 uri 累积集透传：OpenUI 卡 PhotoGrid / 翻页全集预解析据此失效剔除
            // （chat 预览删除后卡内缩略图黑洞修复）
            override val deletedMediaUris: StateFlow<Set<String>>
                get() = repository.deletedMediaUris

            override suspend fun resolve(photoId: Long): OpenUiPhoto? {
                // DAO 直查（正 id/负合成 id 均可命中）；不走的 getMediaById 的 allMedia 全库
                // 反查——合成负 id 在 DAO 未命中时直接走下方 uri 回退，输出等价且省一次全库加载。
                repository.getMediaByIds(listOf(photoId)).firstOrNull()?.let { asset ->
                    return OpenUiPhoto(
                        uri = asset.uri,
                        faceFocusY = asset.faceFocusY,
                        aspectRatio = queryMediaAspectRatio(asset.uri),
                    )
                }
                // 回退走仓库统一真源（合成负 id 反推 + 探活带并发闸）：
                // 媒体库重建/Room 行被清后，句柄里的 id 仍能还原真实媒体引用，死 uri 不落卡。
                val uri = repository.resolveMediaUri(photoId) ?: return null
                return OpenUiPhoto(
                    uri = uri,
                    faceFocusY = null,
                    aspectRatio = queryMediaAspectRatio(uri),
                )
            }
        }
    }

    /** MediaStore 元数据取真实宽高比（宽/高）。
     *  API 29+ 直查 WIDTH/HEIGHT 列（纯元数据不解码位图）；API<29 无此列（投影未知列
     *  MediaProvider 直接抛 IllegalArgumentException，非缺列返 -1），兜底 openInputStream +
     *  BitmapFactory 边界解码（inJustDecodeBounds 只读文件头）。
     *  取不到（权限/已删除/解码失败）→ null，渲染层回落 4:3。命中结果进程内缓存（uri 维度不可变）。 */
    /** MediaStore 并发闸（2026-12-04 真机事故：卡片按片解析宽高比 → ~50 个并发 contentResolver.query 把 MediaStore
     *  provider 打爆、IO 池（64 线程）全饿死——句柄注册/网络/DB 全部挂起，HYBRID 本地段卡死即此症状）。 */
    private val mediaStoreQuerySemaphore = kotlinx.coroutines.sync.Semaphore(4)

    private suspend fun queryMediaAspectRatio(uri: String): Float? = withContext(Dispatchers.IO) {
        mediaAspectRatioCache[uri]?.let { return@withContext it }
        val ratio = mediaStoreQuerySemaphore.withPermit { runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.contentResolver.query(
                    Uri.parse(uri),
                    arrayOf(MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (!cursor.moveToFirst()) return@use null
                    val widthCol = cursor.getColumnIndex(MediaStore.MediaColumns.WIDTH)
                    val heightCol = cursor.getColumnIndex(MediaStore.MediaColumns.HEIGHT)
                    if (widthCol < 0 || heightCol < 0) return@use null
                    val width = cursor.getLong(widthCol)
                    val height = cursor.getLong(heightCol)
                    if (width > 0 && height > 0) width.toFloat() / height.toFloat() else null
                }
            } else {
                context.contentResolver.openInputStream(Uri.parse(uri))?.use { stream ->
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeStream(stream, null, options)
                    if (options.outWidth > 0 && options.outHeight > 0) {
                        options.outWidth.toFloat() / options.outHeight.toFloat()
                    } else {
                        null
                    }
                }
            }
        }.getOrNull() }
        if (ratio != null) mediaAspectRatioCache[uri] = ratio
        ratio
    }

    /** uri → 真实宽高比进程内缓存（媒体文件内容不可变，uri 复用安全；未命中不缓存负结果）。 */
    private val mediaAspectRatioCache = java.util.concurrent.ConcurrentHashMap<String, Float>()

    /**
     * 云端 Agent 相册工具的无头执行器（ADR-018）：绕过场景注册表直执，
     * 不再委托 ChatToolService（后者依赖 ChatScreen 存活期绑定的 Delegate + CHAT 场景，
     * 云端 Agent 页双重不满足会被注册表入队而永不执行）。
     */
    private val cloudAgentGalleryTools: CloudAgentGalleryTools by lazy {
        CloudAgentGalleryTools(
            searchByQuery = { query, limitToIds ->
                mediaSearchEngine.search(query, limitToIds = limitToIds).media
            },
            searchByFilter = { filter, limitToIds ->
                mediaSearchEngine.search(filter = filter, limitToIds = limitToIds).media
            },
            gallerySummary = { includeDetails -> getGallerySummaryUseCase(includeDetails) },
            localHandleStore = localHandleStore,
            // 空 query 全量通道：语义搜索 blank 短路返回空，全相册取 Room 轻量投影
            //（不走 allMedia 首帧的 MediaStore 全量查询——真机实测可挂起 120s+）
            allPhotos = { repository.getMediaScanEntries() },
        )
    }

    /** 云端 Agent SSE 客户端（调试页与 Chat 页云端模式共用实例）；deviceId 同步快照供 X-Device-Id 头。 */
    private val cloudAgentApi: CloudAgentApi by lazy {
        CloudAgentClient(
            deviceIdProvider = { (context.applicationContext as? com.mamba.picme.PoLangApplication)?.cachedDeviceIdProvider() },
        )
    }

    /**
     * 云端 run_gallery_script 的无头 JS 执行器。
     * 只读 handler 与 chat 链路同源（registerGalleryHandlers 唯一注册点）；
     * 不注册 capability.dispatch 写通路，保持云端面只读；
     * 加载 Chart bootstrap（Chart.echarts 固定模板产物通路，HTML 信封不出端）。
     * [I18N] appLanguageTag 每次脚本执行前注入 JS 全局 __polangLang，
     * 图表卡兜底文案（读数行提示/默认系列名）按应用语言五语本地化。
     */
    private val cloudAgentScriptTools: CloudAgentScriptTools by lazy {
        CloudAgentScriptTools(
            engineFactory = {
                QuickJsEngine(
                    onLog = { msg -> Logger.i("CloudAgentScriptTools", msg) },
                    evalTimeoutMs = CloudAgentScriptTools.DEFAULT_EVAL_TIMEOUT_MS,
                )
            },
            scope = (context.applicationContext as com.mamba.picme.PoLangApplication).applicationScope,
            registerHandlers = { rt ->
                registerGalleryHandlers(
                    rt, getGallerySummaryUseCase, queryGalleryMediaUseCase, personDao, controlledVocab,
                    scanProgressProvider = { TagGenerationService.sessionProgress.value },
                )
            },
            chartBootstrapJs = { loadChartBootstrapJs(context) },
            appLanguageTag = { resolveChartLanguageTag() },
        )
    }

    /**
     * 图表卡兜底文案语言标签（[I18N] 五语）：应用语言设置 → BCP47 tag。
     * SYSTEM 跟随系统语言映射到最近支持语言，非支持语言回落 "en"（与 values/ 基线文案同口径）；
     * zh-HK/MO 等繁体地区归 zh-TW（对齐 Android zh-rTW 资源解析习惯）。
     */
    private fun resolveChartLanguageTag(): String {
        val lang = runCatching { userPreferencesRepository.getAppLanguageBlocking() }
            .getOrDefault(AppLanguage.SYSTEM)
        val systemLocale: Locale = when (lang) {
            AppLanguage.ENGLISH -> return "en"
            AppLanguage.CHINESE -> return "zh-CN"
            AppLanguage.TRADITIONAL_CHINESE -> return "zh-TW"
            AppLanguage.SPANISH -> return "es"
            AppLanguage.FRENCH -> return "fr"
            AppLanguage.SYSTEM -> Locale.getDefault()
        }
        return when (systemLocale.language) {
            "zh" -> if (systemLocale.country.uppercase(Locale.ROOT) in setOf("TW", "HK", "MO")) "zh-TW" else "zh-CN"
            "es" -> "es"
            "fr" -> "fr"
            else -> "en"
        }
    }

    /** 云端工具桥端侧执行器（调试页与 Chat 页云端模式共用实例）。 */
    private val deviceToolExecutor: DeviceToolExecutor by lazy {
        DeviceToolExecutor(
            gallerySummary = { cloudAgentGalleryTools.getGallerySummary() },
            searchMedia = { query, person, fromMs, toMs, hasFace, mediaType ->
                cloudAgentGalleryTools.searchMedia(query, person, fromMs, toMs, hasFace, mediaType)
            },
            refineSearch = { constraint, fromMs, toMs ->
                cloudAgentGalleryTools.refineMediaSearch(constraint, fromMs, toMs)
            },
            runGalleryScript = { code -> cloudAgentScriptTools.runScript(code) },
        )
    }

    override fun createCloudAgentChatViewModelFactory(): ViewModelProvider.Factory = viewModelFactory {
        initializer {
            CloudAgentChatViewModel(
                api = cloudAgentApi,
                deviceToolExecutor = deviceToolExecutor,
                settingsRepository = userPreferencesRepository,
                roundInFlightHint = { context.getString(R.string.cloud_agent_round_in_flight) },
                stepLabel = { resId -> context.getString(resId) },
            )
        }
    }

    override fun createIDPhotoViewModelFactory(): ViewModelProvider.Factory {
        return idPhotoViewModelFactory
    }

    override fun createChatViewModelFactory(): ViewModelProvider.Factory {
        return chatViewModelFactory
    }
}
