package com.mamba.picme.features.main

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import androidx.navigation.navOptions
import com.mamba.picme.agent.core.runtime.state.SceneManager
import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.features.chat.components.CleanupReminderActions
import com.mamba.picme.features.gallery.routine.CleanupRoutineViewModel
import com.mamba.picme.domain.usertask.UserTask
import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.organize.CleanupSuggestionKind
import com.mamba.picme.domain.organize.OrganizeCategory
import com.mamba.picme.features.chat.ChatScreen
import com.mamba.picme.features.chat.ChatTaskAnchor
import com.mamba.picme.features.chat.ChatViewModel
import com.mamba.picme.features.chat.openui.OpenUiNavigateTarget
import com.mamba.picme.features.gallery.GalleryScreen
import com.mamba.picme.features.gallery.GalleryViewFilter
import com.mamba.picme.features.gallery.GalleryViewRequest
import com.mamba.picme.features.gallery.MediaViewModel
import com.mamba.picme.features.gallery.dedup.DedupViewModel
import com.mamba.picme.features.gallery.memories.MemoriesHomeRoute
import com.mamba.picme.features.gallery.memories.MemoriesViewModel
import com.mamba.picme.features.gallery.organize.OrganizeHomeRoute
import com.mamba.picme.features.gallery.organize.OrganizeTab
import com.mamba.picme.features.person.PersonViewModel
import com.mamba.picme.features.person.components.GroupPhotoTexts
import com.mamba.picme.features.settings.SettingsViewModel
import com.mamba.picme.navigation.Screen
import com.mamba.picme.service.tag.TagGenerationService
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** 主页面 Pager 页索引（线性，无循环回绕；与底 bar 四项 1:1，Ardot 2026-12-03 四项带标签版） */
const val MAIN_PAGE_GALLERY = 0
const val MAIN_PAGE_MEMORY = 1
const val MAIN_PAGE_CHAT = 2
const val MAIN_PAGE_DEDUP = 3
const val MAIN_PAGE_COUNT = 4

/**
 * 主页面容器：以 HorizontalPager 承载 相册/故事+人物/聊天/整理+扫描 4 页。
 *
 * - 拖动跟手：横滑实时跟随手指，松手物理吸附；相册页左滑即达故事+人物合并页（页 1）
 * - 页面常驻：beyondViewportPageCount = 3，4 页全部常驻组合，相册滚动/搜索状态滑走不丢
 * - 相机不在 Pager：相机走 NavHost 全屏路由（Screen.Camera），
 *   仅头像拍摄与 Agent 指令进入，相机会话按路由生命周期门控
 * - 横滑使能：相册（详情/多选）与聊天（全屏预览）通过回调上报，局部禁用外层滑动
 * - 故事融合页（页 1，2026-12-05）：顶栏「故事」+ 故事 feed + 人物 section（`MemoriesHomeRoute`），
 *   无分段；外部入口（设置页「人物」/ 扫描页「查看人物」/ OpenUI）直接切页
 * - 整理+扫描合并页（页 3）：OrganizeHomeRoute 双 Tab 容器（整理/扫描），
 *   页内 Tab 选择由本宿主持有（rememberSaveable）；外部入口（设置页等 NavHost 路由）
 *   经 [organizeTabRequest] 一次性请求驱动，消费后清零
 */
@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod")
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MainPagerHost(
    pagerState: PagerState,
    chatViewModel: ChatViewModel,
    mediaViewModel: MediaViewModel,
    settingsViewModel: SettingsViewModel,
    personViewModel: PersonViewModel,
    dedupViewModel: DedupViewModel,
    /** Memory 页 / 详情页共用的 Activity 级 VM */
    memoriesViewModel: MemoriesViewModel,
    navController: NavHostController,
    onSwitchPage: (Int) -> Unit,
    gallerySearchRequest: Pair<String, Long>?,
    onGallerySearchRequestConsumed: () -> Unit,
    onRequestGallerySearch: (query: String, personId: Long) -> Unit,
    /** 扫描页 v3 确定性视图过滤请求（已打标/含人脸/最佳照片）与出口 */
    galleryViewRequest: GalleryViewRequest? = null,
    onGalleryViewRequestConsumed: () -> Unit = {},
    onRequestGalleryView: (GalleryViewRequest) -> Unit = {},
    /** 整理中心 hub「滑动整理」(Swipe to tidy)（swipe_review 路由）。 */
    onQuickTidy: () -> Unit = {},
    /** 整理中心 hub「按月回顾」入口（带月份起点进 swipe_review 按月建队）。 */
    onOpenMonthReview: (Long) -> Unit = {},
    /** 整理中心 hub 类目卡点击（organize_category/{category} 路由）。 */
    onOpenCategory: (OrganizeCategory) -> Unit = {},
    /** 整理中心 hub 来源账行点击（organize_source/{source} 路由）。 */
    onOpenSource: (AppSource) -> Unit = {},
    /** hub「空间去哪了」卡「立即分析」手动入口（透传 OrganizeHomeRoute）。 */
    onAnalyzeNow: () -> Unit = {},
    /** Memory 页大卡点击 → 故事详情页（memory_detail/{memoryId} 路由）。 */
    onNavigateToMemoryDetail: (String) -> Unit = {},
    /** 整理+扫描合并页扫描 Tab 内「查看标签」出口（tag_viewer 路由）。 */
    onNavigateToTagViewer: () -> Unit = {},
    /** 外部入口（设置页）一次性请求整理页 Tab；null = 无请求。 */
    organizeTabRequest: OrganizeTab? = null,
    onOrganizeTabRequestConsumed: () -> Unit = {},
    /** 任务中心回锚请求（US-15）：切 chat 页 + 切会话 + 滚动锚定任务卡；null = 无请求。 */
    taskAnchor: ChatTaskAnchor? = null,
    onTaskAnchorConsumed: () -> Unit = {},
    /** 侧栏「任务」Tab 数据源（2026-12-05 顶栏任务入口迁侧栏，chat.yaml §2.5）：透传 ChatScreen */
    userTasks: List<UserTask> = emptyList(),
    /** AI 清理战报卡「撤销」出口（2026-12-05，透传 ChatScreen）：参数 = CleanupPlan.id */
    onUndoCleanup: (String) -> Unit = {},
    /** AI 清理入口开启 / 正在打开方案（透传 OrganizeHomeRoute → DedupHomeRoute）。 */
    aiCleanupEnabled: Boolean = false,
    aiCleanupOpening: Boolean = false,
    /** 整理首页 Hero 主按钮「让 AI 整理」与「方案详情 ›」出口（MainActivity 打开 cleanup_plan 路由）。 */
    onStartAiCleanup: () -> Unit = {},
    /** 方案出口：类目 null =「方案详情 ›」的整份方案；非 null = 点建议行进只含这一类的方案。 */
    onOpenPlan: (CleanupSuggestionKind?) -> Unit = { _ -> },
    /** AI 清理方案卡的数据源（透传 ChatScreen）：planId → 方案实时流。 */
    cleanupPlanFlow: (String) -> Flow<CleanupPlan?> = { flowOf(null) },
    cleanupReminderActions: CleanupReminderActions? = null,
    routineViewModel: CleanupRoutineViewModel? = null,
) {
    var gallerySwipeEnabled by remember { mutableStateOf(true) }
    var chatSwipeEnabled by remember { mutableStateOf(true) }
    val context = LocalContext.current
    // 合并页 Tab 选择：页内手动切换直接写；外部入口经请求一次性驱动
    var organizeTab by rememberSaveable { mutableStateOf(OrganizeTab.ORGANIZE) }
    LaunchedEffect(organizeTabRequest) {
        organizeTabRequest?.let { requested ->
            organizeTab = requested
            onOrganizeTabRequestConsumed()
        }
    }
    // 故事融合页顶栏设置 action → 设置页
    val openSettings: () -> Unit = {
        navController.navigate(Screen.Settings.route, navOptions { launchSingleTop = true })
    }
    // 整理页 / 扫描页「查看人物」：切故事融合页（人物为 feed 末尾 section，2026-12-05 起无分段）
    val onOpenPeople: () -> Unit = {
        onSwitchPage(MAIN_PAGE_MEMORY)
    }

    // 底 bar 页切换（导航统一；入口优化）：目标为整理页时不再
    // 强制重置 tab——organizeTab 为 rememberSaveable，自然记住上次选择；扫描进行中
    // （isScanning，暂停不算）智能落 SCAN tab——此刻点整理的高频意图是查进度。
    // 故事融合页无分段态；深链走 organizeTabRequest
    val onBarSwitchPage: (Int) -> Unit = { index ->
        if (index == MAIN_PAGE_DEDUP && TagGenerationService.isScanning.value) {
            organizeTab = OrganizeTab.SCAN
        }
        onSwitchPage(index)
    }

    // 场景管理：跟随 Pager 稳定页切换（相册/整理/故事+人物页沿用相册场景）
    LaunchedEffect(pagerState.settledPage) {
        val scene = when (pagerState.settledPage) {
            MAIN_PAGE_GALLERY, MAIN_PAGE_MEMORY, MAIN_PAGE_DEDUP -> SceneManager.Scene.GALLERY
            MAIN_PAGE_CHAT -> SceneManager.Scene.CHAT
            else -> null
        }
        scene?.let { targetScene -> SceneManager.getInstance().transitionTo(targetScene) }
    }

    // 返回键：非相册页回到相册页（对齐原 popUpTo(Gallery) 语义，含相册整理页）。
    // 各 page 内部 BackHandler（预览/多选/顶栏返回）均以 isActivePage 守卫，
    // 仅激活页消费返回键，避免 HorizontalPager 全 page 组合下的跨页 LIFO 抢占。
    BackHandler(enabled = pagerState.currentPage != MAIN_PAGE_GALLERY) {
        onSwitchPage(MAIN_PAGE_GALLERY)
    }

    val userScrollEnabled = when (pagerState.currentPage) {
        MAIN_PAGE_GALLERY -> gallerySwipeEnabled
        MAIN_PAGE_CHAT -> chatSwipeEnabled
        else -> true
    }

    HorizontalPager(
        state = pagerState,
        beyondViewportPageCount = MAIN_PAGE_COUNT - 1,
        userScrollEnabled = userScrollEnabled,
        modifier = Modifier.fillMaxSize()
    ) { page ->
        when (page) {
            MAIN_PAGE_GALLERY -> GalleryScreen(
                navController = navController,
                viewModel = mediaViewModel,
                settingsViewModel = settingsViewModel,
                // 相机已是 NavHost 路由：头像拍摄登记 pending 后全屏进入
                onNavigateToCamera = {
                    navController.navigate(Screen.Camera.route, navOptions { launchSingleTop = true })
                },
                onNavigateToSettings = {
                    navController.navigate(Screen.Settings.route, navOptions { launchSingleTop = true })
                },
                onNavigateToModelCenter = {
                    navController.navigate(Screen.ModelCenter.createRoute("llm"), navOptions { launchSingleTop = true })
                },
                onNavigateToDebug = {
                    navController.navigate(Screen.Debug.route, navOptions { launchSingleTop = true })
                },
                onSwitchMainPage = onBarSwitchPage,
                // 人物过滤态关闭搜索 → 回故事+人物页「人物」分段
                onOpenPeople = onOpenPeople,
                searchRequest = gallerySearchRequest,
                onSearchRequestConsumed = onGallerySearchRequestConsumed,
                viewFilterRequest = galleryViewRequest,
                onViewFilterRequestConsumed = onGalleryViewRequestConsumed,
                onHorizontalSwipeEnabledChange = { enabled -> gallerySwipeEnabled = enabled },
                isActivePage = pagerState.currentPage == MAIN_PAGE_GALLERY,
            )

            // 整理+扫描合并页：双 Tab 容器承载去重 2.0（四态不变）与 TAG 扫描控制；
            // 返回（顶栏/系统返回键由外层 BackHandler 兜底）切回相册页，不弹栈
            MAIN_PAGE_DEDUP -> OrganizeHomeRoute(
                dedupViewModel = dedupViewModel,
                selectedTab = organizeTab,
                onSelectTab = { tab -> organizeTab = tab },
                onLeaveToGallery = { onSwitchPage(MAIN_PAGE_GALLERY) },
                onQuickTidy = onQuickTidy,
                onOpenMonthReview = onOpenMonthReview,
                onOpenCategory = onOpenCategory,
                onOpenSource = onOpenSource,
                onAnalyzeNow = onAnalyzeNow,
                // 整理首页 v3 新出口（本页自持 navController，不再往 MainActivity 加参数）：
                // 「全部类目 / 更多类目」→ 全部类目页；「最近」→ 任务中心（与 ChatScreen 同路由同选项）
                onOpenAllCategories = {
                    navController.navigate(Screen.OrganizeCategories.route, navOptions { launchSingleTop = true })
                },
                onOpenTaskCenter = {
                    navController.navigate(Screen.TaskCenter.route, navOptions { launchSingleTop = true })
                },
                aiCleanupEnabled = aiCleanupEnabled,
                aiCleanupOpening = aiCleanupOpening,
                onStartAiCleanup = onStartAiCleanup,
                onOpenPlan = onOpenPlan,
                onNavigateToTagViewer = onNavigateToTagViewer,
                onRequestGalleryView = onRequestGalleryView,
                // 扫描页「查看人物」→ 故事+人物页「人物」分段
                onOpenPeople = onOpenPeople,
                onSwitchMainPage = onBarSwitchPage,
                routineViewModel = routineViewModel,
            )

            MAIN_PAGE_CHAT -> ChatScreen(
                viewModel = chatViewModel,
                settingsViewModel = settingsViewModel,
                onNavigateBack = { onSwitchPage(MAIN_PAGE_GALLERY) },
                onNavigateToSettings = {
                    navController.navigate(Screen.Settings.route, navOptions { launchSingleTop = true })
                },
                onNavigateToModelCenter = {
                    navController.navigate(Screen.ModelCenter.createRoute("llm"), navOptions { launchSingleTop = true })
                },
                mediaViewModel = mediaViewModel,
                onNavigateToPhotoEditor = { uri, autoOptimize ->
                    navController.navigate(
                        Screen.PhotoEditor.createRoute(sourceUri = uri, autoOptimize = autoOptimize),
                        navOptions { launchSingleTop = true }
                    )
                },
                onNavigateToIDPhoto = { uri ->
                    navController.navigate(
                        Screen.IDPhoto.createRoute(sourceUri = uri),
                        navOptions { launchSingleTop = true }
                    )
                },
                onRequestGalleryView = onRequestGalleryView,
                onNavigateToTaskCenter = {
                    navController.navigate(Screen.TaskCenter.route, navOptions { launchSingleTop = true })
                },
                // OpenUI 卡 @Navigate 出口（动作三通道）：闭集目的地 →
                // Pager 切页 / gallerySearchRequest / organizeTab / NavHost 路由四通道先例
                onOpenUiNavigate = { target, param ->
                    when (target) {
                        OpenUiNavigateTarget.GALLERY -> onSwitchPage(MAIN_PAGE_GALLERY)
                        OpenUiNavigateTarget.GALLERY_SEARCH ->
                            onRequestGallerySearch(param.orEmpty(), 0L)
                        OpenUiNavigateTarget.ORGANIZE -> {
                            organizeTab = if (param == "scan") OrganizeTab.SCAN else OrganizeTab.ORGANIZE
                            onSwitchPage(MAIN_PAGE_DEDUP)
                        }
                        OpenUiNavigateTarget.PEOPLE -> onOpenPeople()
                        OpenUiNavigateTarget.MEMORY -> onSwitchPage(MAIN_PAGE_MEMORY)
                        // ChatScreen 就地拦截（chat 内全屏翻页预览），正常不到本层；
                        // 兜底跳相册主页优于无响应
                        OpenUiNavigateTarget.SCAN_PHOTOS -> onSwitchPage(MAIN_PAGE_GALLERY)
                        OpenUiNavigateTarget.TASK_CENTER -> navController.navigate(
                            Screen.TaskCenter.route,
                            navOptions { launchSingleTop = true },
                        )
                        OpenUiNavigateTarget.SETTINGS -> navController.navigate(
                            Screen.Settings.route,
                            navOptions { launchSingleTop = true },
                        )
                    }
                },
                taskAnchor = taskAnchor,
                onTaskAnchorConsumed = onTaskAnchorConsumed,
                onHorizontalSwipeEnabledChange = { enabled -> chatSwipeEnabled = enabled },
                isActivePage = pagerState.currentPage == MAIN_PAGE_CHAT,
                userTasks = userTasks,
                // AI 清理回联战报卡「查看方案」：进方案详情页，同整理首页入口的路由与选项
                onOpenCleanupPlan = { planId ->
                    navController.navigate(Screen.CleanupPlan.createRoute(planId), navOptions { launchSingleTop = true })
                },
                onUndoCleanup = onUndoCleanup,
                cleanupPlanFlow = cleanupPlanFlow,
                cleanupReminderActions = cleanupReminderActions,
            )

            // 故事融合页（页 1，2026-12-05）：顶栏「故事」+ 故事 feed + 人物 section 轮播（无分段）；
            // 返回（系统返回键由外层 BackHandler 兜底）切回相册页，不弹栈
            MAIN_PAGE_MEMORY -> MemoriesHomeRoute(
                memoriesViewModel = memoriesViewModel,
                personViewModel = personViewModel,
                onNavigateToMemoryDetail = onNavigateToMemoryDetail,
                onNavigateToGallery = { personId -> onRequestGallerySearch("", personId) },
                onNavigateToCamera = {
                    navController.navigate(Screen.Camera.route, navOptions { launchSingleTop = true })
                },
                onSwitchMainPage = onBarSwitchPage,
                // 顶栏设置 action → 设置页
                onOpenSettings = { openSettings() },
                // 分区头「全部」（2026-12-05 晚三轮）：旅程 / 人物列表页路由
                onViewAllTrips = {
                    navController.navigate(Screen.TripList.route, navOptions { launchSingleTop = true })
                },
                onViewAllPersons = {
                    navController.navigate(Screen.PersonList.route, navOptions { launchSingleTop = true })
                },
                // 合影组合卡 → 相册 COMBO 过滤态（恰好该人物集合）；label 与卡片标题同口径
                onComboClick = { combo ->
                    onRequestGalleryView(
                        GalleryViewRequest(
                            GalleryViewFilter.COMBO,
                            personIds = combo.memberIds,
                            label = GroupPhotoTexts.title(context, combo),
                        )
                    )
                },
                onViewAllGroupPhotos = {
                    navController.navigate(Screen.GroupPhotoList.route, navOptions { launchSingleTop = true })
                },
            )
        }
    }
}
