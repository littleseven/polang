@file:Suppress("OPT_IN_USAGE_ERROR")

package com.mamba.picme

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import android.graphics.Color
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.navigation.navOptions
import com.mamba.picme.core.designsystem.PoLangTheme
import com.mamba.picme.data.preferences.UserPreferencesRepository
import com.mamba.picme.domain.model.AppLanguage
import com.mamba.picme.domain.model.ThemeMode
import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.organize.CleanupSuggestionKind
import com.mamba.picme.domain.organize.OrganizeCategory
import com.mamba.picme.domain.usertask.CleanupExecuteTaskAdapter
import com.mamba.picme.domain.usertask.UserTaskDestination
import com.mamba.picme.features.common.avatar.AvatarCaptureController
import com.mamba.picme.features.common.avatar.AvatarCaptureOrigin
import com.mamba.picme.features.common.avatar.AvatarCaptureTarget
import com.mamba.picme.features.common.trash.SilentTrashGuidanceDialog
import com.mamba.picme.features.gallery.components.TrashConsentLauncher
import com.mamba.picme.features.gallery.cleanup.CleanupPlanRoute
import com.mamba.picme.service.organize.PreAnalysisScheduler
import com.mamba.picme.features.chat.ChatViewModel
import com.mamba.picme.features.chat.ChatTaskAnchor
import com.mamba.picme.features.chat.taskcenter.TaskCenterScreen
import com.mamba.picme.features.chat.taskcenter.TaskCenterViewModel
import com.mamba.picme.features.cloudagent.CloudAgentChatScreen
import com.mamba.picme.features.cloudagent.CloudAgentChatViewModel
import com.mamba.picme.features.debug.DebugScreen
import com.mamba.picme.features.debug.JsBridgeScreen
import com.mamba.picme.features.debug.LlmCallLogScreen
import com.mamba.picme.features.editor.PhotoEditorScreen
import com.mamba.picme.features.editor.PhotoEditorViewModel
import com.mamba.picme.features.idphoto.IDPhotoScreen
import com.mamba.picme.features.idphoto.IDPhotoViewModel
import com.mamba.picme.features.gallery.GalleryViewFilter
import com.mamba.picme.features.gallery.GalleryViewRequest
import com.mamba.picme.features.gallery.organize.OrganizeCategoriesScreen
import com.mamba.picme.features.gallery.organize.OrganizeCategoryScreen
import com.mamba.picme.features.gallery.organize.OrganizeCategoryViewModel
import com.mamba.picme.features.gallery.organize.OrganizeSourceScreen
import com.mamba.picme.features.gallery.organize.OrganizeSourceViewModel
import com.mamba.picme.features.gallery.organize.OrganizeTab
import com.mamba.picme.features.gallery.memories.MemoriesViewModel
import com.mamba.picme.features.gallery.memories.MemoryDetailScreen
import com.mamba.picme.features.gallery.memories.TripListScreen
import com.mamba.picme.features.gallery.swipe.SwipeReviewScreen
import com.mamba.picme.features.gallery.swipe.SwipeReviewViewModel
import com.mamba.picme.features.search.SearchTestScreen
import com.mamba.picme.features.gallery.MediaViewModel
import com.mamba.picme.features.camera.CameraScreen
import com.mamba.picme.features.gallery.dedup.DedupViewModel
import com.mamba.picme.features.gallery.dedup.hubItemsSnapshot
import com.mamba.picme.features.translation.SentencePieceTestScreen
import com.mamba.picme.features.tagviewer.TagViewerTestScreen
import com.mamba.picme.features.settings.DataPrivacyScreen
import com.mamba.picme.features.settings.AddRemoteProviderScreen
import com.mamba.picme.features.settings.ProviderConfigScreen
import com.mamba.picme.features.settings.MemoryFactsScreen
import com.mamba.picme.features.main.MAIN_PAGE_CHAT
import com.mamba.picme.features.main.MAIN_PAGE_COUNT
import com.mamba.picme.features.main.MAIN_PAGE_DEDUP
import com.mamba.picme.features.main.MAIN_PAGE_GALLERY
import com.mamba.picme.features.main.MAIN_PAGE_MEMORY
import com.mamba.picme.features.main.MainPagerHost
import com.mamba.picme.features.person.GroupPhotoListScreen
import com.mamba.picme.features.person.PersonListScreen
import com.mamba.picme.features.person.PersonViewModel
import com.mamba.picme.features.person.components.GroupPhotoTexts
import com.mamba.picme.features.settings.MemoryFactsViewModel
import com.mamba.picme.features.settings.CommunicationChannelScreen
import com.mamba.picme.features.settings.CommunicationChannelViewModel
import com.mamba.picme.domain.model.RemoteChannelType
import com.mamba.picme.features.settings.ModelCenterScreen
import com.mamba.picme.features.settings.SettingsCategory
import com.mamba.picme.features.settings.SettingsScreen
import com.mamba.picme.features.settings.SettingsViewModel
import com.mamba.picme.features.settings.SettingsViewModelFactory
import com.mamba.picme.features.debug.LogOverlay
import com.mamba.picme.navigation.Screen
import com.mamba.picme.core.common.Logger
import com.mamba.picme.features.update.AppUpdateController
import com.mamba.picme.features.update.AppUpdateDialog
import com.mamba.picme.agent.core.runtime.state.SceneManager
import com.mamba.picme.agent.core.facade.AgentOrchestrator
import com.mamba.picme.domain.agent.capability.NavigationCapability
import com.mamba.picme.domain.agent.capability.SystemCapability
import kotlinx.coroutines.CancellationException
import com.mamba.picme.domain.cleanup.CleanupRestoreResult
import com.mamba.picme.domain.routine.CleanupReminderActionState
import com.mamba.picme.domain.routine.CleanupSchedule
import com.mamba.picme.features.chat.components.CleanupReminderActions
import com.mamba.picme.features.gallery.routine.CleanupRoutineViewModel
import kotlinx.coroutines.launch
import java.util.Locale
import androidx.camera.core.ExperimentalGetImage
import androidx.compose.ui.platform.LocalConfiguration

class MainActivity : ComponentActivity() {

    companion object {
        private const val TAG = "MainActivity"
        /** AI 清理入口日志标签（Logger 自带 PoLang: 前缀；与 CleanupPlanCoordinator / ViewModel 同名）。 */
        private const val CLEANUP_PLAN_TAG = "CleanupPlan"
    }

    private var currentLanguage: AppLanguage? = null

    override fun attachBaseContext(newBase: Context) {
        val repository = UserPreferencesRepository(newBase)
        val language = repository.getAppLanguageBlocking()

        val locale = getLocaleFromLanguage(language)
        val context = updateLocale(newBase, locale)
        super.attachBaseContext(context)
    }

    @ExperimentalGetImage
    @Suppress("OPT_IN_USAGE_ERROR")
    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {

        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val app = application as PoLangApplication
            val context = LocalContext.current
            val chatViewModel: ChatViewModel = viewModel(
                factory = app.container.createChatViewModelFactory()
            )
            val mediaViewModel: MediaViewModel = viewModel(
                factory = app.container.createMediaViewModelFactory()
            )
            // 去重 2.0：Activity 级作用域（与 mediaViewModel 同款），转后台扫描不被取消；
            // API < 30 无回收站授权接口，经旧删除通道兜底（uris → ids → deleteMediaByIds）。
            val dedupViewModel: DedupViewModel = viewModel(
                factory = app.container.createDedupViewModelFactory { uris ->
                    val ids = mediaViewModel.allMedia.value
                        .filter { asset -> asset.uri in uris }
                        .map { asset -> asset.id }
                    if (ids.isNotEmpty()) mediaViewModel.deleteMediaByIds(ids)
                }
            )
            val settingsViewModel: SettingsViewModel = viewModel(
                factory = SettingsViewModelFactory(
                    app.container.userPreferencesRepository,
                    app.container.llmModelDownloadManager,
                    context,
                    app.container.byokCatalogRepository
                )
            )
            val memoriesViewModel: MemoriesViewModel = viewModel(factory = app.container.createMemoriesViewModelFactory())

            val themeMode by settingsViewModel.themeMode.collectAsState()
            val appLanguage by settingsViewModel.appLanguage.collectAsState()

            // 系统栏（状态栏 + 底部虚拟导航键）跟随**应用内**主题而非系统主题：
            // onCreate 里的无参 enableEdgeToEdge() 只认系统暗色——「应用强制深色 + 系统浅色」
            // 时虚拟键保持深色图标，叠在深色底栏上几乎不可见（浅色反向同理）。scrims 沿用
            // androidx 默认值（<29 半透明深色兜底），仅改暗色判定来源。
            val appDarkTheme = when (themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            LaunchedEffect(appDarkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(
                        Color.TRANSPARENT,
                        Color.argb(0x66, 0x1b, 0x1b, 0x1b),
                    ) { appDarkTheme },
                    navigationBarStyle = SystemBarStyle.auto(
                        Color.TRANSPARENT,
                        Color.argb(0x66, 0x1b, 0x1b, 0x1b),
                    ) { appDarkTheme },
                )
            }

            LaunchedEffect(appLanguage) {
                if (currentLanguage != null && currentLanguage != appLanguage) {
                    recreate()
                }
                currentLanguage = appLanguage
            }

            // 进入应用且处于 WiFi 时，后台静默下载缺失的 Tier 1 + Tier 2 模型
            LaunchedEffect(Unit) {
                settingsViewModel.startSilentDownloadIfWifi()
            }

            CompositionLocalProvider(
                LocalConfiguration provides Configuration(LocalConfiguration.current).apply {
                    setLocale(getLocaleFromLanguage(appLanguage))
                }
            ) {
                // dynamicColor 显式钉 false：全局钉青玉，防 Theme.kt 默认值未来回摆
                PoLangTheme(themeMode = themeMode, dynamicColor = false) {
                    // 「删除不再询问」删除现场一次性引导（全宿主共享单例，根级弹窗覆盖所有页面）
                    SilentTrashGuidanceDialog(app.container.silentTrashGuidance)
                    // AI 清理的系统回收站确认：只负责拉起弹窗，结局由后台执行器消费并结算；
                    // 不能用 TrashAuthEffects——它会抢着消费 errorEvent，可能让执行器永远等不到确认的结局
                    TrashConsentLauncher(controller = app.container.cleanupConsentController)
                    val navController = rememberNavController()
                    // 主页面 Pager 状态：提升到此层，保证导航到二级页再返回后页位与滚动状态保留
                    val pagerState = rememberPagerState(
                        initialPage = MAIN_PAGE_GALLERY,
                        pageCount = { MAIN_PAGE_COUNT }
                    )
                    val scope = rememberCoroutineScope()
                    var gallerySearchRequest by remember { mutableStateOf<Pair<String, Long>?>(null) }
                    // 扫描页 v3 确定性视图过滤一次性请求（已打标/含人脸/最佳照片 → 相册页）
                    var galleryViewRequest by remember { mutableStateOf<GalleryViewRequest?>(null) }
                    // 整理+扫描合并页（Pager 页 3）Tab 一次性请求：设置页等 NavHost 路由入口经此预选 Tab
                    var organizeTabRequest by remember { mutableStateOf<OrganizeTab?>(null) }
                    // 故事融合页（Pager 页 1，2026-12-05 起无分段）：设置页「人物」等入口直接切页
                    // 任务中心回锚一次性请求（US-15）：任务中心点击/继续/重试 → 切 chat 页 + 锚定任务卡
                    var chatTaskAnchor by remember { mutableStateOf<ChatTaskAnchor?>(null) }

                    // OTA 自更新：冷启动恢复 pending 下载 → 静默检查（仅非 Play 渠道）；
                    // 后台下载由系统 DownloadManager 承担，完成后前台自动拉安装器
                    val appUpdateController = remember {
                        AppUpdateController(
                            applicationContext,
                            app.container.appUpdateClient,
                            app.container.otaUpdatePrefs,
                            scope,
                        )
                    }
                    val updateLifecycleOwner = LocalLifecycleOwner.current
                    DisposableEffect(appUpdateController) {
                        val observer = LifecycleEventObserver { _, event ->
                            when (event) {
                                Lifecycle.Event.ON_START -> appUpdateController.onAppForegroundChanged(true)
                                Lifecycle.Event.ON_STOP -> appUpdateController.onAppForegroundChanged(false)
                                else -> Unit
                            }
                        }
                        updateLifecycleOwner.lifecycle.addObserver(observer)
                        onDispose {
                            updateLifecycleOwner.lifecycle.removeObserver(observer)
                            appUpdateController.shutdown()
                        }
                    }
                    LaunchedEffect(Unit) { appUpdateController.checkForUpdate() }
                    AppUpdateDialog(appUpdateController)

                    // 主页面切换（底部 Tab / 编程入口）：瞬时跳转，无横滑动画；手指拖动由 Pager 跟手处理
                    val switchMainPage: (Int) -> Unit = { index ->
                        if (navController.currentDestination?.route != Screen.Main.route) {
                            navController.popBackStack(Screen.Main.route, inclusive = false)
                        }
                        scope.launch { pagerState.scrollToPage(index) }
                    }

                    // 打开整理类目详情页（organize_category/{category}）：Pager 内 hub 的类目卡出口与
                    // 「全部类目」页的类目卡出口共用同一条导航，不各写一份
                    val openOrganizeCategory: (OrganizeCategory) -> Unit = { category ->
                        navController.navigate(
                            Screen.OrganizeCategory.createRoute(category.name)
                        ) {
                            launchSingleTop = true
                        }
                    }

                    // AI 清理：主按钮「让 AI 整理」与「方案详情 ›」进整份方案（类目 null）；点某条
                    // 清理建议行进只含这一类的方案（批准也只清理这一类）。复用 30 分钟内同一范围的草稿，否则重新生成：
                    // 媒体清单优先复用整理首页 hub 保鲜期内的快照（hub 与 loadItems 同一条 mergeRows 管线，省掉一次
                    // 全量取数），快照过期再自己读媒体库；去重结果里用户改过的保留项并进保护信号。
                    // openPlan 可能要读全量媒体行（快照过期时；大库 1–3 s，冷启动更久）：点击同步置 opening 让主按钮
                    // 立刻转圈（<100ms 反馈），拿到方案 / 出错 / 取消都复位（runCatching 必返回，等价 finally）；
                    // 异常不漏进协程作用域：记日志 + Toast 提示重试，取消异常照常上抛
                    var cleanupPlanOpening by remember { mutableStateOf(false) }
                    val cleanupFailedMessage = stringResource(R.string.org_ai_cleanup_failed)
                    val openCleanupPlan: (CleanupSuggestionKind?) -> Unit = { category ->
                        if (!cleanupPlanOpening) {
                            cleanupPlanOpening = true
                            scope.launch {
                                val opened = runCatching {
                                    val kept = dedupViewModel.currentUserKeptUris()
                                    val plan = app.container.cleanupPlanCoordinator.openPlan(
                                        userKeptUris = kept,
                                        category = category,
                                        itemsSnapshot = dedupViewModel.hubItemsSnapshot(),
                                    )
                                    navController.navigate(
                                        Screen.CleanupPlan.createRoute(plan.id),
                                        navOptions { launchSingleTop = true },
                                    )
                                }
                                cleanupPlanOpening = false
                                opened.onFailure { error ->
                                    if (error is CancellationException) throw error
                                    Logger.e(CLEANUP_PLAN_TAG, "open cleanup plan failed", error)
                                    Toast.makeText(context, cleanupFailedMessage, Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    }
                    val aiCleanupEnabled by dedupViewModel.aiCleanupEnabled.collectAsState()

                    val personViewModel: PersonViewModel = viewModel(
                        factory = PersonViewModel.factory(
                            app.container.personRepository,
                            app.container.database,
                            app.container.faceClusterEngine
                        )
                    )

                    // Navigation/System Capability：依赖 NavController/Context，在 Activity 期创建并
                    // 注册到全局 CapabilityRegistry（唯一注册表，单轨收敛——Compose
                    // CapabilityHost 已退役，不再有第二注册容器）。
                    // 主页面（相册等）已收敛进 HorizontalPager，经 mainPageSwitcher 切页；
                    // 相机为 NavHost 路由，由 Capability 内部直接 navigate
                    val navigationCapability = remember {
                        NavigationCapability(navController) { destination ->
                            when (destination) {
                                NavigationCapability.Destination.GALLERY -> switchMainPage(MAIN_PAGE_GALLERY)
                                else -> Unit
                            }
                        }
                    }
                    val systemCapability = remember { SystemCapability(applicationContext) }
                    val orchestrator = remember { AgentOrchestrator.getInstance() }
                    DisposableEffect(navigationCapability, systemCapability) {
                        orchestrator.registerCapability(navigationCapability)
                        orchestrator.registerCapability(systemCapability)
                        Logger.i(TAG, "NavigationCapability and SystemCapability registered globally")
                        onDispose {
                            // Activity recreate（切语言/配置变更）时注销旧实例，新 composition 的
                            // 新实例随后注册替换；旧实例不注销会让注册表持有捕获死 scope 的
                            // capability，agent 导航静默失效（navigate_to 假成功、切页不发生）
                            orchestrator.unregisterCapability(navigationCapability)
                            orchestrator.unregisterCapability(systemCapability)
                        }
                    }

                    LaunchedEffect(navController) {
                        Logger.i(TAG, "NavigationCapability initialized with NavController")
                    }

                    run {
                        Scaffold(
                            modifier = Modifier.fillMaxSize(),
                            contentWindowInsets = WindowInsets(0, 0, 0, 0)
                        ) { innerPadding ->
                            NavHost(
                                navController = navController,
                                startDestination = Screen.Main.route,
                                modifier = Modifier.padding(innerPadding),
                                enterTransition = {
                                    fadeIn(tween(400)) + slideIntoContainer(
                                        AnimatedContentTransitionScope.SlideDirection.Start,
                                        tween(400)
                                    )
                                },
                                exitTransition = {
                                    fadeOut(tween(400)) + slideOutOfContainer(
                                        AnimatedContentTransitionScope.SlideDirection.Start,
                                        tween(400)
                                    )
                                },
                                popEnterTransition = {
                                    fadeIn(tween(400)) + slideIntoContainer(
                                        AnimatedContentTransitionScope.SlideDirection.End,
                                        tween(400)
                                    )
                                },
                                popExitTransition = {
                                    fadeOut(tween(400)) + slideOutOfContainer(
                                        AnimatedContentTransitionScope.SlideDirection.End,
                                        tween(400)
                                    )
                                }
                            ) {
                            // 主页面：相机/相册/聊天/人物 由 HorizontalPager 承载，横滑跟手切换
                            composable(Screen.Main.route) {
                                // 聊天侧栏「任务」Tab 数据源（2026-12-05 顶栏任务入口迁侧栏，chat.yaml §2.5）
                                val userTasks by app.container.userTaskRegistry.tasks
                                    .collectAsStateWithLifecycle()
                                val routineViewModel: CleanupRoutineViewModel = viewModel(
                                    factory = app.container.createCleanupRoutineViewModelFactory()
                                )
                                val cleanupReminderActions = remember {
                                    CleanupReminderActions(
                                        state = { cycleId -> app.container.cleanupRoutineRepository.reminderState(cycleId) },
                                        onOpen = { cycleId ->
                                            scope.launch {
                                                app.container.cleanupRoutineRepository.markReminder(
                                                    cycleId,
                                                    CleanupReminderActionState.OPENED,
                                                )
                                                openCleanupPlan(null)
                                            }
                                        },
                                        onIgnore = { cycleId ->
                                            scope.launch {
                                                app.container.cleanupRoutineRepository.markReminder(
                                                    cycleId,
                                                    CleanupReminderActionState.IGNORED,
                                                )
                                            }
                                        },
                                        onDisable = { cycleId ->
                                            scope.launch {
                                                app.container.cleanupRoutineRepository.markReminder(
                                                    cycleId,
                                                    CleanupReminderActionState.DISABLED,
                                                )
                                                app.container.cleanupRoutineRepository.updateSchedule(CleanupSchedule())
                                                app.container.cleanupRoutineScheduler.reschedule(CleanupSchedule())
                                            }
                                        },
                                        onDeliver = { sessionId ->
                                            scope.launch { app.container.chatCleanupReminderPublisher.deliverPending(sessionId) }
                                        },
                                    )
                                }
                                MainPagerHost(
                                    pagerState = pagerState,
                                    chatViewModel = chatViewModel,
                                    mediaViewModel = mediaViewModel,
                                    settingsViewModel = settingsViewModel,
                                    personViewModel = personViewModel,
                                    dedupViewModel = dedupViewModel,
                                    memoriesViewModel = memoriesViewModel,
                                    navController = navController,
                                    onSwitchPage = switchMainPage,
                                    gallerySearchRequest = gallerySearchRequest,
                                    onGallerySearchRequestConsumed = { gallerySearchRequest = null },
                                    onRequestGallerySearch = { query, personId ->
                                        gallerySearchRequest = query to personId
                                        switchMainPage(MAIN_PAGE_GALLERY)
                                    },
                                    galleryViewRequest = galleryViewRequest,
                                    onGalleryViewRequestConsumed = { galleryViewRequest = null },
                                    onRequestGalleryView = { filter ->
                                        galleryViewRequest = filter
                                        switchMainPage(MAIN_PAGE_GALLERY)
                                    },
                                    // 整理中心 hub 出口：F2 Quick tidy → 手势整理页；类目卡 → F1 类目详情路由
                                    onQuickTidy = {
                                        navController.navigate(Screen.SwipeReview.createRoute()) {
                                            launchSingleTop = true
                                        }
                                    },
                                    // hub「按月回顾」入口：带月份起点进滑动整理（按月建队）
                                    onOpenMonthReview = { monthStart ->
                                        navController.navigate(Screen.SwipeReview.createRoute(monthStart)) {
                                            launchSingleTop = true
                                        }
                                    },
                                    onOpenCategory = openOrganizeCategory,
                                    // hub 来源账行：来源详情页路由
                                    onOpenSource = { source ->
                                        navController.navigate(
                                            Screen.OrganizeSource.createRoute(source.name)
                                        ) {
                                            launchSingleTop = true
                                        }
                                    },
                                    // hub「空间去哪了」卡「立即分析」：调度器自身 scope 异步执行
                                    onAnalyzeNow = {
                                        app.container.preAnalysisScheduler.runNowAsync(
                                            PreAnalysisScheduler.TRIGGER_MANUAL,
                                        )
                                    },
                                    onNavigateToMemoryDetail = { memoryId ->
                                        navController.navigate(Screen.MemoryDetail.createRoute(memoryId)) {
                                            launchSingleTop = true
                                        }
                                    },
                                    onNavigateToTagViewer = {
                                        navController.navigate(
                                            Screen.TagViewer.route,
                                            navOptions { launchSingleTop = true }
                                        )
                                    },
                                    organizeTabRequest = organizeTabRequest,
                                    onOrganizeTabRequestConsumed = { organizeTabRequest = null },
                                    taskAnchor = chatTaskAnchor,
                                    onTaskAnchorConsumed = { chatTaskAnchor = null },
                                    userTasks = userTasks,
                                    // 整理首页 AI 清理入口：开关关闭 / 平台不支持时为 false，首页回到旧去向
                                    aiCleanupEnabled = aiCleanupEnabled,
                                    aiCleanupOpening = cleanupPlanOpening,
                                    onStartAiCleanup = { openCleanupPlan(null) },
                                    onOpenPlan = openCleanupPlan,
                                    // AI 清理方案摘要卡：按 planId 实时读方案，卡片随勾选 / 状态同步
                                    cleanupPlanFlow = { planId ->
                                        app.container.cleanupPlanCoordinator.observePlan(planId)
                                    },
                                    cleanupReminderActions = cleanupReminderActions,
                                    routineViewModel = routineViewModel,
                                    // 战报卡「撤销」（2026-12-05）：经协调器走回收站恢复授权通道，结果 Toast 反馈
                                    onUndoCleanup = { planId ->
                                        scope.launch {
                                            val restored = when (
                                                val result = app.container.cleanupPlanCoordinator.restoreExecuted(planId)
                                            ) {
                                                is CleanupRestoreResult.Restored ->
                                                    if (result.count > 0) {
                                                        getString(R.string.cleanup_report_restored, result.count)
                                                    } else {
                                                        getString(R.string.cleanup_report_undo_failed)
                                                    }
                                                else -> getString(R.string.cleanup_report_undo_failed)
                                            }
                                            Toast.makeText(this@MainActivity, restored, Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                )
                            }
                            // 相机：NavHost 全屏路由（原 Pager 页 0 席位由相册整理接替），
                            // 入口为头像拍摄（AvatarCaptureController 登记 pending 后 navigate）与 Agent navigate_to(camera)
                            composable(Screen.Camera.route) { backStackEntry ->
                                // 按路由生命周期门控相机会话（替代原 Pager isActivePage）：
                                // 进入 RESUMED 绑定相机，弹栈/退后台即释放
                                val routeLifecycleState by backStackEntry.lifecycle.currentStateFlow.collectAsState()
                                CameraScreen(
                                    onNavigateToGallery = { switchMainPage(MAIN_PAGE_GALLERY) },
                                    onNavigateBack = { navController.popBackStack() },
                                    viewModel = mediaViewModel,
                                    settingsViewModel = settingsViewModel,
                                    isActivePage = routeLifecycleState.isAtLeast(Lifecycle.State.RESUMED)
                                )
                            }
                            composable(
                                route = Screen.PhotoEditor.route,
                                arguments = listOf(
                                    navArgument("sourceUri") { type = NavType.StringType },
                                    navArgument("recipeUri") {
                                        type = NavType.StringType
                                        defaultValue = ""
                                        nullable = true
                                    },
                                    navArgument("autoOptimize") {
                                        type = NavType.BoolType
                                        defaultValue = false
                                    }
                                )
                            ) { backStackEntry ->
                                val encodedSource = backStackEntry.arguments?.getString("sourceUri") ?: ""
                                val encodedRecipe = backStackEntry.arguments?.getString("recipeUri").orEmpty()
                                val sourceUri = java.net.URLDecoder.decode(encodedSource, "UTF-8")
                                val recipeUri = encodedRecipe.takeIf { it.isNotBlank() }
                                    ?.let { java.net.URLDecoder.decode(it, "UTF-8") }
                                val autoOptimize = backStackEntry.arguments?.getBoolean("autoOptimize") ?: false

                                val factory = app.container.createPhotoEditorViewModelFactory()
                                val viewModel: PhotoEditorViewModel = viewModel(factory = factory)

                                PhotoEditorScreen(
                                    sourceUri = sourceUri,
                                    recipeUri = recipeUri,
                                    autoOptimize = autoOptimize,
                                    viewModel = viewModel,
                                    onNavigateBack = { navController.popBackStack() },
                                    onEditSaved = { outputUri ->
                                        navController.previousBackStackEntry
                                            ?.savedStateHandle
                                            ?.set("photo_editor_output_uri", outputUri)
                                        navController.popBackStack()
                                    }
                                )
                            }
                            composable(
                                route = Screen.IDPhoto.route,
                                arguments = listOf(
                                    navArgument("sourceUri") { type = NavType.StringType }
                                )
                            ) { backStackEntry ->
                                val encodedSource = backStackEntry.arguments?.getString("sourceUri") ?: ""
                                val sourceUri = java.net.URLDecoder.decode(encodedSource, "UTF-8")
                                val factory = app.container.createIDPhotoViewModelFactory()
                                val viewModel: IDPhotoViewModel = viewModel(factory = factory)
                                IDPhotoScreen(
                                    sourceUri = sourceUri,
                                    viewModel = viewModel,
                                    onNavigateBack = { navController.popBackStack() },
                                    onSaved = { navController.popBackStack() }
                                )
                            }
                            composable(
                                route = Screen.OrganizeCategory.route,
                                arguments = listOf(
                                    navArgument("category") { type = NavType.StringType }
                                )
                            ) { backStackEntry ->
                                val categoryName = backStackEntry.arguments?.getString("category").orEmpty()
                                val category = runCatching {
                                    OrganizeCategory.valueOf(categoryName)
                                }.getOrNull()
                                if (category == null) {
                                    // 非法类目参数（旧版本路由/手写 deep link）：直接弹栈不崩溃
                                    LaunchedEffect(Unit) { navController.popBackStack() }
                                } else {
                                    val viewModel: OrganizeCategoryViewModel = viewModel(
                                        factory = app.container.createOrganizeCategoryViewModelFactory(category)
                                    )
                                    OrganizeCategoryScreen(
                                        viewModel = viewModel,
                                        onNavigateBack = { navController.popBackStack() }
                                    )
                                }
                            }
                            composable(
                                route = Screen.OrganizeSource.route,
                                arguments = listOf(
                                    navArgument("source") { type = NavType.StringType }
                                )
                            ) { backStackEntry ->
                                val sourceName = backStackEntry.arguments?.getString("source").orEmpty()
                                val source = runCatching { AppSource.valueOf(sourceName) }.getOrNull()
                                if (source == null) {
                                    // 非法来源参数（旧版本路由/手写 deep link）：直接弹栈不崩溃
                                    LaunchedEffect(Unit) { navController.popBackStack() }
                                } else {
                                    val viewModel: OrganizeSourceViewModel = viewModel(
                                        factory = app.container.createOrganizeSourceViewModelFactory(source)
                                    )
                                    OrganizeSourceScreen(
                                        viewModel = viewModel,
                                        onNavigateBack = { navController.popBackStack() },
                                        onSwipeSource = { source ->
                                            navController.navigate(Screen.SwipeReview.createRoute(source = source)) {
                                                launchSingleTop = true
                                            }
                                        },
                                    )
                                }
                            }
                            // 全部类目页（整理首页 v3）：承接自首页下移的六张完整类目卡；与 hub 共用 Activity 级
                            // dedupViewModel——「开始扫描」后弹回首页，hub 已切 Scanning 态展示进度
                            composable(Screen.OrganizeCategories.route) {
                                OrganizeCategoriesScreen(
                                    viewModel = dedupViewModel,
                                    onNavigateBack = { navController.popBackStack() },
                                    onOpenCategory = openOrganizeCategory,
                                    // 「需先扫描」：回首页并预选扫描 Tab
                                    onOpenScan = {
                                        navController.popBackStack()
                                        organizeTabRequest = OrganizeTab.SCAN
                                    },
                                )
                            }
                            // AI 清理方案详情审批页：唯一的批准闸门；planId 为空直接不渲染（不崩溃）
                            composable(Screen.CleanupPlan.route) { entry ->
                                val planId = entry.arguments?.getString("planId").orEmpty()
                                if (planId.isNotEmpty()) {
                                    CleanupPlanRoute(
                                        planId = planId,
                                        viewModel = viewModel(
                                            factory = app.container.createCleanupPlanViewModelFactory(planId)
                                        ),
                                        onNavigateBack = { navController.popBackStack() },
                                        onOpenSettings = {
                                            navController.navigate(Screen.Settings.route, navOptions { launchSingleTop = true })
                                        },
                                    )
                                }
                            }
                            composable(
                                route = Screen.SwipeReview.route,
                                arguments = listOf(
                                    navArgument("monthStart") {
                                        type = NavType.LongType
                                        defaultValue = -1L
                                    },
                                    navArgument("source") {
                                        type = NavType.StringType
                                        defaultValue = ""
                                    },
                                )
                            ) { backStackEntry ->
                                val monthStart = backStackEntry.arguments?.getLong("monthStart") ?: -1L
                                val sourceName = backStackEntry.arguments?.getString("source").orEmpty()
                                val source = sourceName.takeIf { it.isNotEmpty() }
                                    ?.let { name -> runCatching { AppSource.valueOf(name) }.getOrNull() }
                                if (sourceName.isNotEmpty() && source == null) {
                                    LaunchedEffect(Unit) { navController.popBackStack() }
                                } else {
                                    val viewModel: SwipeReviewViewModel = viewModel(
                                        factory = app.container.createSwipeReviewViewModelFactory(
                                            // -1L 为唯一「无月份」哨兵（>0 判定会误杀东八区 1970-01 的负起点）
                                            monthStartMs = monthStart.takeIf { ms -> ms != -1L },
                                            source = source,
                                        )
                                    )
                                    SwipeReviewScreen(
                                        viewModel = viewModel,
                                        onNavigateBack = { navController.popBackStack() }
                                    )
                                }
                            }
                            memoryDetailRoute(
                                memoriesViewModel = memoriesViewModel,
                                mediaViewModel = mediaViewModel,
                                onNavigateToPhotoEditor = { uri, autoOptimize ->
                                    navController.navigate(
                                        Screen.PhotoEditor.createRoute(
                                            sourceUri = uri,
                                            autoOptimize = autoOptimize
                                        ),
                                        navOptions { launchSingleTop = true }
                                    )
                                },
                                onNavigateToIDPhoto = { uri ->
                                    navController.navigate(
                                        Screen.IDPhoto.createRoute(sourceUri = uri),
                                        navOptions { launchSingleTop = true }
                                    )
                                }
                            ) { navController.popBackStack() }
                            // 全部旅程列表页（2026-12-05 晚三轮，故事融合页旅程分区「全部」入口）
                            composable(Screen.TripList.route) {
                                TripListScreen(
                                    memoriesViewModel = memoriesViewModel,
                                    onNavigateToMemoryDetail = { memoryId ->
                                        navController.navigate(Screen.MemoryDetail.createRoute(memoryId)) {
                                            launchSingleTop = true
                                        }
                                    },
                                    onBack = { navController.popBackStack() },
                                )
                            }
                            // 全部人物列表页（2026-12-05 晚三轮，故事融合页人物分区「全部」入口）
                            composable(Screen.PersonList.route) {
                                PersonListScreen(
                                    personViewModel = personViewModel,
                                    onNavigateToGallery = { personId ->
                                        // 列表页是栈顶路由：先弹栈回到主页面再切相册页过滤
                                        navController.popBackStack()
                                        gallerySearchRequest = "" to personId
                                        switchMainPage(MAIN_PAGE_GALLERY)
                                    },
                                    onNavigateToCamera = {
                                        navController.navigate(Screen.Camera.route) {
                                            launchSingleTop = true
                                        }
                                    },
                                    onBack = { navController.popBackStack() },
                                )
                            }
                            // 全部合影列表页（2026-12-07，故事融合页合影分区「全部」入口）
                            composable(Screen.GroupPhotoList.route) {
                                val comboContext = LocalContext.current
                                GroupPhotoListScreen(
                                    personViewModel = personViewModel,
                                    onComboClick = { combo ->
                                        // 列表页是栈顶路由：先弹栈回主页面再切相册页 COMBO 过滤
                                        navController.popBackStack()
                                        galleryViewRequest = GalleryViewRequest(
                                            GalleryViewFilter.COMBO,
                                            personIds = combo.memberIds,
                                            label = GroupPhotoTexts.title(comboContext, combo),
                                        )
                                        switchMainPage(MAIN_PAGE_GALLERY)
                                    },
                                    onBack = { navController.popBackStack() },
                                )
                            }
                            composable(Screen.TagViewer.route) {
                                TagViewerTestScreen(onNavigateBack = { navController.popBackStack() })
                            }
                            composable(Screen.Settings.route) {
                                // 场景管理：进入 Settings 主页面
                                DisposableEffect(Unit) {
                                    SceneManager.getInstance().transitionTo(SceneManager.Scene.SETTINGS)
                                    onDispose {
                                        SceneManager.getInstance().leaveScene(SceneManager.Scene.SETTINGS)
                                    }
                                }
                                SettingsScreen(
                                    viewModel = settingsViewModel,
                                    category = SettingsCategory.MAIN,
                                    onNavigateBack = { navController.popBackStack() },
                                    onNavigateToModelCenter = { categoryTag ->
                                        navController.navigate(Screen.ModelCenter.createRoute(categoryTag), navOptions { launchSingleTop = true })
                                    },
                                    onNavigateToTagControl = {
                                        // 扫描已并入整理+扫描合并页（Pager 页 1）SCAN Tab：预选 Tab 并切页弹回 Main
                                        organizeTabRequest = OrganizeTab.SCAN
                                        switchMainPage(MAIN_PAGE_DEDUP)
                                    },
                                    onNavigateToTagViewer = {
                                        navController.navigate(Screen.TagViewer.route, navOptions { launchSingleTop = true })
                                    },
                                    onNavigateToDebug = {
                                        navController.navigate(Screen.Debug.route, navOptions { launchSingleTop = true })
                                    },
                                    onNavigateToCloudAgentChat = {
                                        navController.navigate(Screen.CloudAgentChat.route, navOptions { launchSingleTop = true })
                                    },
                                    onNavigateToJsBridge = {
                                        navController.navigate(Screen.JsBridge.route, navOptions { launchSingleTop = true })
                                    },
                                    onNavigateToSearchTest = {
                                        navController.navigate(Screen.SearchTest.route, navOptions { launchSingleTop = true })
                                    },
                                    onNavigateToLlmLog = {
                                        navController.navigate(Screen.LlmLog.route, navOptions { launchSingleTop = true })
                                    },
                                    onNavigateToCategory = { target ->
                                        navController.navigate(Screen.SettingsCategory.createRoute(target.name.lowercase()), navOptions { launchSingleTop = true })
                                    },
                                    onNavigateToDataPrivacy = {
                                        navController.navigate(Screen.DataPrivacy.route, navOptions { launchSingleTop = true })
                                    },
                                    onNavigateToMemoryFacts = {
                                        navController.navigate(Screen.MemoryFacts.route, navOptions { launchSingleTop = true })
                                    },
                                    onNavigateToCommunicationChannel = {
                                        navController.navigate(Screen.CommunicationChannel.route, navOptions { launchSingleTop = true })
                                    },
                                    onNavigateToPeople = {
                                        // 人物已是故事融合页（Pager 页 1）的 feed section：切页并弹回 Main
                                        switchMainPage(MAIN_PAGE_MEMORY)
                                    },
                                    onNavigateToDedupHome = {
                                        // 整理+扫描合并页是主页面 Pager 页 1：预选整理 Tab 并切页弹回 Main
                                        organizeTabRequest = OrganizeTab.ORGANIZE
                                        switchMainPage(MAIN_PAGE_DEDUP)
                                    },
                                    onNavigateToAddProvider = {
                                        navController.navigate(Screen.AddRemoteProvider.route, navOptions { launchSingleTop = true })
                                    },
                                    onCaptureSelfAvatar = {
                                        // 账号 Hero 卡相机角标：登记 pending 后导航到相机路由拍「我」的头像
                                        AvatarCaptureController.begin(
                                            AvatarCaptureTarget.Self,
                                            AvatarCaptureOrigin.SETTINGS_PAGE
                                        )
                                        navController.navigate(Screen.Camera.route, navOptions { launchSingleTop = true })
                                    }
                                )
                            }
                            composable(
                                route = Screen.SettingsCategory.route,
                                arguments = listOf(
                                    navArgument("category") {
                                        type = NavType.StringType
                                        defaultValue = ""
                                    }
                                )
                            ) { backStackEntry ->
                                // 场景管理：进入 Settings 二级分类页
                                DisposableEffect(Unit) {
                                    SceneManager.getInstance().transitionTo(SceneManager.Scene.SETTINGS)
                                    onDispose {
                                        SceneManager.getInstance().leaveScene(SceneManager.Scene.SETTINGS)
                                    }
                                }
                                val categoryArg = backStackEntry.arguments?.getString("category") ?: ""
                                val category = try {
                                    SettingsCategory.valueOf(categoryArg.uppercase())
                                } catch (_: IllegalArgumentException) {
                                    SettingsCategory.MAIN
                                }
                                SettingsScreen(
                                    viewModel = settingsViewModel,
                                    category = category,
                                    onNavigateBack = { navController.popBackStack() },
                                    onNavigateToModelCenter = { categoryTag ->
                                        navController.navigate(Screen.ModelCenter.createRoute(categoryTag), navOptions { launchSingleTop = true })
                                    },
                                    onNavigateToTagControl = {
                                        // 扫描已并入整理+扫描合并页（Pager 页 1）SCAN Tab：预选 Tab 并切页弹回 Main
                                        organizeTabRequest = OrganizeTab.SCAN
                                        switchMainPage(MAIN_PAGE_DEDUP)
                                    },
                                    onNavigateToTagViewer = {
                                        navController.navigate(Screen.TagViewer.route, navOptions { launchSingleTop = true })
                                    },
                                    onNavigateToDebug = {
                                        navController.navigate(Screen.Debug.route, navOptions { launchSingleTop = true })
                                    },
                                    onNavigateToCloudAgentChat = {
                                        navController.navigate(Screen.CloudAgentChat.route, navOptions { launchSingleTop = true })
                                    },
                                    onNavigateToJsBridge = {
                                        navController.navigate(Screen.JsBridge.route, navOptions { launchSingleTop = true })
                                    },
                                    onNavigateToSearchTest = {
                                        navController.navigate(Screen.SearchTest.route, navOptions { launchSingleTop = true })
                                    },
                                    onNavigateToLlmLog = {
                                        navController.navigate(Screen.LlmLog.route, navOptions { launchSingleTop = true })
                                    },
                                    onNavigateToCategory = { target ->
                                        navController.navigate(Screen.SettingsCategory.createRoute(target.name.lowercase()), navOptions { launchSingleTop = true })
                                    },
                                    onNavigateToDataPrivacy = {
                                        navController.navigate(Screen.DataPrivacy.route, navOptions { launchSingleTop = true })
                                    },
                                    onNavigateToMemoryFacts = {
                                        navController.navigate(Screen.MemoryFacts.route, navOptions { launchSingleTop = true })
                                    },
                                    onNavigateToCommunicationChannel = {
                                        navController.navigate(Screen.CommunicationChannel.route, navOptions { launchSingleTop = true })
                                    },
                                    onNavigateToPeople = {
                                        // 人物已是故事融合页（Pager 页 1）的 feed section：切页并弹回 Main
                                        switchMainPage(MAIN_PAGE_MEMORY)
                                    },
                                    onNavigateToDedupHome = {
                                        // 整理+扫描合并页是主页面 Pager 页 1：预选整理 Tab 并切页弹回 Main
                                        organizeTabRequest = OrganizeTab.ORGANIZE
                                        switchMainPage(MAIN_PAGE_DEDUP)
                                    },
                                    onNavigateToAddProvider = {
                                        navController.navigate(Screen.AddRemoteProvider.route, navOptions { launchSingleTop = true })
                                    },
                                    onCaptureSelfAvatar = {
                                        // 账号 Hero 卡相机角标：登记 pending 后导航到相机路由拍「我」的头像
                                        AvatarCaptureController.begin(
                                            AvatarCaptureTarget.Self,
                                            AvatarCaptureOrigin.SETTINGS_PAGE
                                        )
                                        navController.navigate(Screen.Camera.route, navOptions { launchSingleTop = true })
                                    }
                                )
                            }
                            // 添加远程模型：供应商列表页（精确路由，优先于 settings/{category} 占位）
                            composable(Screen.AddRemoteProvider.route) {
                                val remoteModelConfigs by settingsViewModel.aiAgentRemoteModelConfigs.collectAsState()
                                val byokProviders by settingsViewModel.byokProviders.collectAsState()
                                LaunchedEffect(Unit) { settingsViewModel.refreshByokCatalog() }
                                AddRemoteProviderScreen(
                                    providers = byokProviders,
                                    configsJson = remoteModelConfigs,
                                    onNavigateBack = { navController.popBackStack() },
                                    onProviderSelected = { providerId ->
                                        navController.navigate(
                                            Screen.ProviderConfig.createRoute(providerId),
                                            navOptions { launchSingleTop = true }
                                        )
                                    }
                                )
                            }
                            // 供应商配置页：保存后确定性弹掉 config + add 两页，落回远程模型列表
                            composable(
                                route = Screen.ProviderConfig.route,
                                arguments = listOf(
                                    navArgument("providerId") {
                                        type = NavType.StringType
                                        defaultValue = Screen.ProviderConfig.CUSTOM_PROVIDER_ID
                                    }
                                )
                            ) { backStackEntry ->
                                val providerId = backStackEntry.arguments?.getString("providerId")
                                    ?: Screen.ProviderConfig.CUSTOM_PROVIDER_ID
                                val byokProviders by settingsViewModel.byokProviders.collectAsState()
                                ProviderConfigScreen(
                                    providerId = providerId,
                                    providers = byokProviders,
                                    onAddRemoteModel = { settingsViewModel.addRemoteModel(it) },
                                    onSaved = {
                                        navController.popBackStack(Screen.AddRemoteProvider.route, inclusive = true)
                                    },
                                    onNavigateBack = { navController.popBackStack() }
                                )
                            }
                            composable(
                                route = Screen.ModelCenter.route,
                                arguments = listOf(
                                    navArgument("categoryTag") {
                                        type = NavType.StringType
                                        defaultValue = ""
                                    }
                                )
                            ) { backStackEntry ->
                                // 场景管理：进入 Settings 子页面（复用 SETTINGS 场景）
                                DisposableEffect(Unit) {
                                    SceneManager.getInstance().transitionTo(SceneManager.Scene.SETTINGS)
                                    onDispose {
                                        SceneManager.getInstance().leaveScene(SceneManager.Scene.SETTINGS)
                                    }
                                }
                                val categoryTag = backStackEntry.arguments?.getString("categoryTag") ?: ""
                                ModelCenterScreen(
                                    viewModel = settingsViewModel,
                                    initialCategoryTag = categoryTag,
                                    onNavigateBack = { navController.popBackStack() }
                                )
                            }
                            composable(Screen.DataPrivacy.route) {
                                DataPrivacyScreen(onNavigateBack = { navController.popBackStack() })
                            }
                            composable(Screen.CommunicationChannel.route) {
                                val communicationChannelViewModel: CommunicationChannelViewModel = viewModel(
                                    factory = CommunicationChannelViewModel.factory(app.container.userPreferencesRepository)
                                )
                                val selectedChannel by communicationChannelViewModel.selectedChannel.collectAsState()
                                val feishuAppId by communicationChannelViewModel.feishuAppId.collectAsState()
                                val feishuAppSecret by communicationChannelViewModel.feishuAppSecret.collectAsState()
                                val telegramBotToken by communicationChannelViewModel.telegramBotToken.collectAsState()
                                val isConfigured = when (selectedChannel) {
                                    RemoteChannelType.FEISHU -> feishuAppId.isNotBlank() && feishuAppSecret.isNotBlank()
                                    RemoteChannelType.TELEGRAM -> telegramBotToken.isNotBlank()
                                    RemoteChannelType.NONE -> false
                                }
                                CommunicationChannelScreen(
                                    viewModel = communicationChannelViewModel,
                                    isConnected = app.remoteChannelManager.isConnected,
                                    isConfigured = isConfigured,
                                    onNavigateBack = { navController.popBackStack() }
                                )
                            }
                            composable(Screen.MemoryFacts.route) {
                                val memoryFactsViewModel: MemoryFactsViewModel = viewModel(
                                    factory = MemoryFactsViewModel.factory(
                                        app.container.memoryRepository,
                                        app.container.personRepository
                                    )
                                )
                                MemoryFactsScreen(
                                    viewModel = memoryFactsViewModel,
                                    onNavigateBack = { navController.popBackStack() }
                                )
                            }
                            composable(Screen.Debug.route) {
                                // 场景管理：进入 Debug 页面
                                DisposableEffect(Unit) {
                                    SceneManager.getInstance().transitionTo(SceneManager.Scene.DEBUG)
                                    onDispose {
                                        SceneManager.getInstance().leaveScene(SceneManager.Scene.DEBUG)
                                    }
                                }
                                DebugScreen(
                                    onNavigateBack = { navController.popBackStack() },
                                    mediaViewModel = mediaViewModel
                                )
                            }
                            if (BuildConfig.DEBUG) {
                                composable(Screen.JsBridge.route) {
                                    JsBridgeScreen(
                                        onNavigateBack = { navController.popBackStack() }
                                    )
                                }
                                composable(Screen.SearchTest.route) {
                                    SearchTestScreen(
                                        onNavigateBack = { navController.popBackStack() }
                                    )
                                }
                                composable(Screen.SentencePieceTest.route) {
                                    SentencePieceTestScreen(
                                        onNavigateBack = { navController.popBackStack() }
                                    )
                                }
                                // 云端 Agent 最小聊天页（调试入口实验页，仅 DEBUG 构建注册路由）
                                composable(Screen.CloudAgentChat.route) {
                                    val cloudAgentViewModel: CloudAgentChatViewModel = viewModel(
                                        factory = app.container.createCloudAgentChatViewModelFactory()
                                    )
                                    CloudAgentChatScreen(
                                        viewModel = cloudAgentViewModel,
                                        onNavigateBack = { navController.popBackStack() },
                                        onGoRemoteModelSettings = {
                                            navController.navigate(
                                                Screen.SettingsCategory.createRoute(SettingsCategory.REMOTE_MODEL.name.lowercase()),
                                                navOptions { launchSingleTop = true }
                                            )
                                        },
                                    )
                                }
                            }
                            // 诊断页全构建可用：release 下仅展示纯指标，不含消息内容
                            composable(Screen.LlmLog.route) {
                                LlmCallLogScreen(
                                    onNavigateBack = { navController.popBackStack() }
                                )
                            }
                            // 任务中心（spec US-12~16）：工程师任务跨会话集中管理，入口在 Chat 顶栏任务图标
                            composable(Screen.TaskCenter.route) {
                                val taskCenterViewModel: TaskCenterViewModel = viewModel(
                                    factory = app.container.createTaskCenterViewModelFactory()
                                )
                                TaskCenterScreen(
                                    taskCenterViewModel = taskCenterViewModel,
                                    chatViewModel = chatViewModel,
                                    onNavigateBack = { navController.popBackStack() },
                                    onOpenTaskInChat = { sessionId, taskId ->
                                        chatTaskAnchor = ChatTaskAnchor(
                                            sessionId = sessionId,
                                            taskId = taskId,
                                            nonce = System.currentTimeMillis()
                                        )
                                        switchMainPage(MAIN_PAGE_CHAT)
                                    },
                                    onOpenUserTaskDestination = { task ->
                                        when (task.destination) {
                                            UserTaskDestination.TAG_SCAN_CONTROL -> {
                                                organizeTabRequest = OrganizeTab.SCAN
                                                switchMainPage(MAIN_PAGE_DEDUP)
                                            }
                                            UserTaskDestination.MODEL_CENTER -> navController.navigate(
                                                Screen.ModelCenter.createRoute(""),
                                                navOptions { launchSingleTop = true }
                                            )
                                            UserTaskDestination.ORGANIZE_HUB -> {
                                                organizeTabRequest = OrganizeTab.ORGANIZE
                                                switchMainPage(MAIN_PAGE_DEDUP)
                                            }
                                            // AI 清理执行任务 → 方案详情页；方案 id 从任务 id（cleanup:<planId>）反推
                                            UserTaskDestination.CLEANUP_PLAN -> {
                                                CleanupExecuteTaskAdapter.planIdOf(task.id)?.let { planId ->
                                                    navController.navigate(
                                                        Screen.CleanupPlan.createRoute(planId),
                                                        navOptions { launchSingleTop = true }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                )
                            }
                            }
                        }
                    }

                    // 全局日志浮层：跨越页面生命周期
                    val showLogOverlay by settingsViewModel.showLogOverlay.collectAsState()
                    if (showLogOverlay) {
                        LogOverlay(onDismiss = { settingsViewModel.setShowLogOverlay(false) })
                    }
                }
            }
        }
    }

    private fun getLocaleFromLanguage(language: AppLanguage): Locale {
        return when (language) {
            AppLanguage.ENGLISH -> Locale.ENGLISH
            AppLanguage.CHINESE -> Locale.SIMPLIFIED_CHINESE
            AppLanguage.TRADITIONAL_CHINESE -> Locale.TRADITIONAL_CHINESE
            AppLanguage.SPANISH -> Locale("es")
            AppLanguage.FRENCH -> Locale.FRENCH
            AppLanguage.SYSTEM -> Locale.getDefault()
        }
    }

    private fun updateLocale(context: Context, locale: Locale): Context {
        Locale.setDefault(locale)
        val config = Configuration(context.resources.configuration)
        config.setLocale(locale)

        // Update resources for old context
        context.resources.updateConfiguration(config, context.resources.displayMetrics)

        return context.createConfigurationContext(config)
    }
}

/**
 * 故事详情（F3）路由注册：数据取自 Activity 级 [MemoriesViewModel.observeMemory] 未过滤全集
 * Flow（已隐藏条目直达也可复原；冷恢复/列表刷新随流更新，取代 remember 反查）；id 失效
 * （媒体清空等）→ 空态。[MemoriesViewModel.assetsByUri] 供详情页网格/封面点击进 MediaPager
 * 全屏预览时按 uri 反查完整 MediaAsset；预览内删除/OCR/跳编辑器与证件照经 [mediaViewModel]
 * 与导航回调落地。抽为 NavGraphBuilder 扩展避免 MainActivity 类体超限。
 */
private fun NavGraphBuilder.memoryDetailRoute(
    memoriesViewModel: MemoriesViewModel,
    mediaViewModel: MediaViewModel,
    onNavigateToPhotoEditor: (uri: String, autoOptimize: Boolean) -> Unit,
    onNavigateToIDPhoto: (uri: String) -> Unit,
    onNavigateBack: () -> Unit,
) {
    composable(
        route = Screen.MemoryDetail.route,
        arguments = listOf(
            navArgument("memoryId") { type = NavType.StringType }
        )
    ) { backStackEntry ->
        // Navigation 已对路径参数解码一次：此处直接取原始 id，不再手工二次解码（% 残留会抛 IAE）
        val memoryId = backStackEntry.arguments?.getString("memoryId").orEmpty()
        val memory by memoriesViewModel.observeMemory(memoryId)
            .collectAsStateWithLifecycle(initialValue = null)
        val assetsByUri by memoriesViewModel.assetsByUri.collectAsStateWithLifecycle()
        MemoryDetailScreen(
            memory = memory,
            assetsByUri = assetsByUri,
            mediaViewModel = mediaViewModel,
            onNavigateToPhotoEditor = onNavigateToPhotoEditor,
            onNavigateToIDPhoto = onNavigateToIDPhoto,
            onNavigateBack = onNavigateBack
        )
    }
}
