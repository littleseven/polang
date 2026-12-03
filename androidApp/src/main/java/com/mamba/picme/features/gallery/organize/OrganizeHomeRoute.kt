package com.mamba.picme.features.gallery.organize

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.mamba.picme.R
import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.organize.CleanupSuggestionKind
import com.mamba.picme.domain.organize.OrganizeCategory
import com.mamba.picme.features.common.topbar.AppTopBar
import com.mamba.picme.features.common.topbar.AppTopBarAction
import com.mamba.picme.features.common.topbar.TopBarIcons
import com.mamba.picme.features.gallery.GalleryViewFilter
import com.mamba.picme.features.gallery.GalleryViewRequest
import com.mamba.picme.features.gallery.components.TagGenerationControlScreen
import com.mamba.picme.features.gallery.components.TagScanToggleGuardDialog
import com.mamba.picme.features.gallery.components.rememberTagScanToggleState
import com.mamba.picme.features.gallery.dedup.DedupHomeRoute
import com.mamba.picme.features.gallery.dedup.DedupUiState
import com.mamba.picme.features.gallery.dedup.DedupViewModel
import com.mamba.picme.features.main.MAIN_PAGE_DEDUP
import com.mamba.picme.features.main.MainFloatingBottomBar
import com.mamba.picme.service.tag.TagGenerationService

/**
 * 整理 + 扫描合并页（主页面 Pager 页 3）：顶部居中胶囊分段开关切换
 * 「整理」（[DedupHomeRoute]，去重四态 hub）与「扫描」（[TagGenerationControlScreen]，
 * TAG 3-Pass 控制）。外部入口（设置页等）经
 * organizeTabRequest 预选 Tab。根页挂悬浮底 bar（整理项高亮，四项与 Pager 页序 1:1）。
 *
 * - 顶栏（Ardot `organize/hub` titleRow，2026-12-03）：标准 [AppTopBar] 标题「整理」+ 扫描 action（`ic/scan`，
 *   开始增量扫描 / 暂停，经后台扫描守卫，与相册页同语义）+ 设置 action；稿上 `ic/filter` 在本页无既定语义，暂不实现
 * - 「整理 | 扫描」胶囊分段两 Tab 常驻（Ardot `organize/tag_control` capsule_switch：圆角 24、内边距 6、
 *   分段 24/10）：整理 Tab 在标题行之下（上 6 / 下 10），扫描 Tab 自带状态栏避让（上下 8）；
 *   2026-12-03 用户反馈：从扫描切回整理胶囊不得消失；扫描页「稍后」回整理
 * - 单根 Box：HorizontalPager 会把 page 多根节点沿主轴平铺到屏外（Pager 页单根铁律）
 * - 子页 embedded 模式：两子页保留各自顶栏（标题/取消扫描/保留规则等 actions 零丢失），
 *   仅关闭内置状态栏避让，由本页顶栏统一避让；根页无返回箭头（DedupTopBar/TagGen
 *   顶栏无 navigationIcon）
 * - bar 可见性门控：Dedup 子页 Scanning/Results/Cleaned 态自带底部 CTA，此时隐藏悬浮
 *   bar 防遮挡（对齐相册页详情态隐藏先例）；hub（Config）态与 SCAN tab 显示
 * - 子页条件组合：SCAN tab 的进页副作用（启动前台 Service + 刷新统计）只在切到该 tab
 *   时执行，避免 Pager 常驻组合导致 app 启动即拉起扫描服务；切 tab 销毁子页组合，状态由
 *   Activity 级 DedupViewModel / Service 会话态承载，重组后恢复
 */
@Suppress("LongParameterList", "LongMethod")
@Composable
fun OrganizeHomeRoute(
    dedupViewModel: DedupViewModel,
    selectedTab: OrganizeTab,
    onSelectTab: (OrganizeTab) -> Unit,
    /** Dedup 扫描态「后台运行」按钮离页回相册（根页无返回箭头，此回调仅服务该按钮语义） */
    onLeaveToGallery: () -> Unit,
    onQuickTidy: () -> Unit,
    onOpenMonthReview: (Long) -> Unit,
    onOpenCategory: (OrganizeCategory) -> Unit,
    /** hub 来源账行点击（透传 DedupHomeRoute → organize_source 路由）。 */
    onOpenSource: (AppSource) -> Unit = {},
    /** hub「空间去哪了」卡「立即分析」手动入口（透传 DedupHomeRoute）。 */
    onAnalyzeNow: () -> Unit = {},
    /** 整理首页「全部类目 / 更多类目」出口（organize_categories 路由，透传 DedupHomeRoute）。 */
    onOpenAllCategories: () -> Unit = {},
    /** 整理首页「最近」区块出口（task_center 路由，透传 DedupHomeRoute）。 */
    onOpenTaskCenter: () -> Unit = {},
    /** AI 清理入口开启 / 正在打开方案（透传 DedupHomeRoute）。 */
    aiCleanupEnabled: Boolean = false,
    aiCleanupOpening: Boolean = false,
    /** 整理首页 Hero 主按钮「让 AI 整理」与「方案详情 ›」出口（cleanup_plan/{planId} 路由，透传 DedupHomeRoute）。 */
    onStartAiCleanup: () -> Unit = {},
    /** 方案出口：类目 null =「方案详情 ›」的整份方案；非 null = 点建议行进只含这一类的方案。 */
    onOpenPlan: (CleanupSuggestionKind?) -> Unit = { _ -> },
    onNavigateToTagViewer: () -> Unit,
    /** 扫描 Tab v3 确定性相册视图出口（已打标/含人脸/最佳照片） */
    onRequestGalleryView: (GalleryViewRequest) -> Unit = {},
    /** 扫描页「查看人物」出口：切回忆+人物页并落「人物」分段（MainPagerHost 持有分段请求）。 */
    onOpenPeople: () -> Unit = {},
    /** 顶栏设置 action（Ardot `ic/settings`）→ 设置页。 */
    onOpenSettings: () -> Unit = {},
    /** 底 bar 页切换出口（整理项=本页，高亮且点击空操作） */
    onSwitchMainPage: (Int) -> Unit,
) {
    // bar 可见性：Dedup 自带底部 CTA 的三态隐藏；hub（Config）与 SCAN tab 显示
    val dedupState by dedupViewModel.uiState.collectAsState()
    val showBottomBar = selectedTab == OrganizeTab.SCAN || dedupState is DedupUiState.Config

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        // 顶栏扫描 action：开始增量扫描 / 暂停（与相册页顶栏同一语义）
        val scanToggle = rememberTagScanToggleState()
        val isScanning by TagGenerationService.isScanning.collectAsState(false)
        TagScanToggleGuardDialog(scanToggle)

        Column(modifier = Modifier.fillMaxSize()) {
            // 顶栏仅整理 Tab：标题行「整理」+ 扫描（开始/暂停）+ 设置（Ardot organize/hub titleRow）；
            // 扫描 Tab 无标题行，顶部直接是胶囊（organize/tag_control）
            if (selectedTab == OrganizeTab.ORGANIZE) {
                AppTopBar(
                    title = { Text(stringResource(R.string.org_title)) },
                    actions = {
                        AppTopBarAction(
                            icon = if (isScanning) Icons.Outlined.Pause else TopBarIcons.Scan,
                            contentDescription = if (isScanning) {
                                stringResource(R.string.pause)
                            } else {
                                stringResource(R.string.start_scan)
                            },
                            onClick = scanToggle::toggle,
                            tint = if (isScanning) MaterialTheme.colorScheme.primary else null,
                        )
                        AppTopBarAction(
                            icon = TopBarIcons.Settings,
                            contentDescription = stringResource(R.string.settings),
                            onClick = onOpenSettings,
                        )
                    },
                )
            }
            // 「整理 | 扫描」胶囊两 Tab 常驻（用户 2026-12-03：从扫描切回整理不得消失）：
            // 整理 Tab 位于标题行之下（上 6 / 下 10）；扫描 Tab 无标题行，自带状态栏避让 + 上下 8
            OrganizeTabSwitch(
                selectedTab = selectedTab,
                onSelectTab = onSelectTab,
                modifier = if (selectedTab == OrganizeTab.ORGANIZE) {
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 10.dp)
                } else {
                    Modifier
                        .statusBarsPadding()
                        .fillMaxWidth()
                        .padding(vertical = 8.dp)
                },
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    // bar 显示时内容底部避让（对齐 Memory 页 96dp 预留）；CTA 态 bar 隐藏时归零
                    .padding(bottom = if (showBottomBar) 96.dp else 0.dp),
            ) {
                when (selectedTab) {
                    OrganizeTab.ORGANIZE -> DedupHomeRoute(
                        viewModel = dedupViewModel,
                        onNavigateBack = onLeaveToGallery,
                        onQuickTidy = onQuickTidy,
                        onOpenMonthReview = onOpenMonthReview,
                        onOpenCategory = onOpenCategory,
                        onOpenSource = onOpenSource,
                        onAnalyzeNow = onAnalyzeNow,
                        onOpenAllCategories = onOpenAllCategories,
                        onOpenTaskCenter = onOpenTaskCenter,
                        aiCleanupEnabled = aiCleanupEnabled,
                        aiCleanupOpening = aiCleanupOpening,
                        onStartAiCleanup = onStartAiCleanup,
                        onOpenPlan = onOpenPlan,
                        // hub 引导态类目卡（NEEDS_SCAN）/ 索引带「继续扫描」点击切到 SCAN tab
                        onOpenScan = { onSelectTab(OrganizeTab.SCAN) },
                        embedded = true,
                    )
                    OrganizeTab.SCAN -> TagGenerationControlScreen(
                        onNavigateToTagViewer = onNavigateToTagViewer,
                        onOpenTagged = { onRequestGalleryView(GalleryViewRequest(GalleryViewFilter.TAGGED)) },
                        onOpenFaces = { onRequestGalleryView(GalleryViewRequest(GalleryViewFilter.FACES)) },
                        onOpenBest = { onRequestGalleryView(GalleryViewRequest(GalleryViewFilter.BEST)) },
                        // v4.1 成果格出口：合照/“我”/城市 → 相册确定性视图
                        onOpenGroup = { onRequestGalleryView(GalleryViewRequest(GalleryViewFilter.GROUP)) },
                        onOpenSelf = { onRequestGalleryView(GalleryViewRequest(GalleryViewFilter.SELF)) },
                        onOpenCity = { city ->
                            onRequestGalleryView(GalleryViewRequest(GalleryViewFilter.CITY, city))
                        },
                        onOpenPeople = onOpenPeople,
                        // 「稍后」=切回整理 tab（v4 设计稿 idle 次钮）
                        onLater = { onSelectTab(OrganizeTab.ORGANIZE) },
                        embedded = true,
                    )
                }
            }
        }

        // 悬浮底 bar：整理项高亮（门控见 showBottomBar）
        if (showBottomBar) {
            MainFloatingBottomBar(
                selectedMainPage = MAIN_PAGE_DEDUP,
                onSwitchPage = onSwitchMainPage,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 16.dp)
                    .navigationBarsPadding(),
            )
        }
    }
}

/** 顶部居中胶囊分段开关（整理/扫描，Ardot organize/tag_control capsule_switch）：容器圆角 24 内边距 6、分段圆角 24 内边距 24/10。 */
@Composable
private fun OrganizeTabSwitch(
    selectedTab: OrganizeTab,
    onSelectTab: (OrganizeTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.Center) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(6.dp),
        ) {
            listOf(
                OrganizeTab.ORGANIZE to R.string.org_title,
                OrganizeTab.SCAN to R.string.tag_section_scan,
            ).forEach { (tab, labelRes) ->
                val isSelected = selectedTab == tab
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(24.dp))
                        .background(
                            if (isSelected) MaterialTheme.colorScheme.primary
                            else Color.Transparent,
                        )
                        .clickable { onSelectTab(tab) }
                        .semantics {
                            role = Role.Button
                            selected = isSelected
                        }
                        .padding(horizontal = 24.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = stringResource(labelRes),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }
    }
}
