package com.mamba.picme.features.gallery.memories

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mamba.picme.R
import com.mamba.picme.features.common.topbar.AppTopBar
import com.mamba.picme.features.common.topbar.AppTopBarAction
import com.mamba.picme.features.common.topbar.TopBarIcons
import com.mamba.picme.features.main.MAIN_PAGE_MEMORY
import com.mamba.picme.features.main.MainFloatingBottomBar
import com.mamba.picme.features.person.PersonScreen
import com.mamba.picme.features.person.PersonViewModel

/**
 * 回忆 + 人物合并页（主页面 Pager 页 1，Ardot `memory/feed` / `people/grid`，2026-12-03）：
 * 标准顶栏（标题恒为「回忆」）→ 顶部居中胶囊分段「回忆 | 人物」→ 子页内容。
 *
 * - 两子页以 slot 模式嵌入：顶栏与分段由本页统一渲染，子页只画内容；人物段的顶栏 actions
 *   （筛选 / 评分 / 重聚类）由 [PersonScreen] 经 `topBar` slot 挂入同一顶栏
 * - 单根 Box：HorizontalPager 会把 page 多根节点沿主轴平铺到屏外（Pager 页单根铁律）
 * - 子页条件组合：切分段销毁另一子页组合，状态由 Activity 级 MemoriesViewModel / PersonViewModel 承载
 * - 外部入口（设置页「人物」、相册人物过滤返回、扫描页「查看人物」、OpenUI PEOPLE/MEMORY）经
 *   MainPagerHost `memoriesTabRequest` 预选分段
 * - 顶栏 actions：人物段经 slot 挂入筛选 / 评分 / 重聚类；两分段共用末位设置 action（Ardot `ic/settings`）。
 *   Ardot `ic/filter` 在回忆段无既定语义，暂不实现
 * - 根页挂悬浮底 bar（回忆项高亮，四项与 Pager 页序 1:1）
 */
@Suppress("LongParameterList")
@Composable
fun MemoriesHomeRoute(
    memoriesViewModel: MemoriesViewModel,
    personViewModel: PersonViewModel,
    selectedTab: MemoriesTab,
    onSelectTab: (MemoriesTab) -> Unit,
    /** Memory 页大卡点击 → 回忆详情页（memory_detail/{memoryId} 路由）。 */
    onNavigateToMemoryDetail: (String) -> Unit,
    /** 人物封面点击 → 相册页按该人物过滤。 */
    onNavigateToGallery: (Long) -> Unit,
    /** 人物编辑页相机角标：登记 pending 头像拍摄后切到相机页。 */
    onNavigateToCamera: () -> Unit,
    /** 底 bar 页切换出口（回忆项=本页，高亮且点击空操作）。 */
    onSwitchMainPage: (Int) -> Unit,
    /** 顶栏设置 action（Ardot `ic/settings`，两分段共用）→ 设置页。 */
    onOpenSettings: () -> Unit,
) {
    val topBar: @Composable (actions: @Composable RowScope.() -> Unit) -> Unit = { actions ->
        AppTopBar(
            title = { Text(stringResource(R.string.memory_title)) },
            actions = {
                actions()
                AppTopBarAction(
                    icon = TopBarIcons.Settings,
                    contentDescription = stringResource(R.string.settings),
                    onClick = onOpenSettings,
                )
            },
        )
    }
    val header: @Composable () -> Unit = {
        MemoriesTabSwitch(
            selectedTab = selectedTab,
            onSelectTab = onSelectTab,
            // Ardot page_switch 外边距（大手版）：上 6 / 下 10
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp, bottom = 10.dp),
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        when (selectedTab) {
            MemoriesTab.MEMORIES -> MemoryScreen(
                memoriesViewModel = memoriesViewModel,
                onNavigateToMemoryDetail = onNavigateToMemoryDetail,
                topBar = topBar,
                header = header,
            )
            MemoriesTab.PEOPLE -> PersonScreen(
                viewModel = personViewModel,
                onNavigateToGallery = onNavigateToGallery,
                onNavigateToCamera = onNavigateToCamera,
                topBar = topBar,
                header = header,
            )
        }

        // 悬浮底 bar：回忆项 selected 高亮（共享组件，四项与 Pager 页序 1:1）
        MainFloatingBottomBar(
            selectedMainPage = MAIN_PAGE_MEMORY,
            onSwitchPage = onSwitchMainPage,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 16.dp)
                .navigationBarsPadding(),
        )
    }
}

/**
 * 顶部居中胶囊分段开关（回忆/人物），Ardot `seg_pages`（586:132，大手版分段项不变）：容器圆角 20 内边距 4、
 * 分段圆角 16 内边距 18/7、13sp；选中 primary 底 + onPrimary 半粗，未选中 onSurfaceVariant。
 */
@Composable
private fun MemoriesTabSwitch(
    selectedTab: MemoriesTab,
    onSelectTab: (MemoriesTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.Center) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(4.dp),
        ) {
            listOf(
                MemoriesTab.MEMORIES to R.string.tab_memories,
                MemoriesTab.PEOPLE to R.string.gallery_people_entry,
            ).forEach { (tab, labelRes) ->
                val isSelected = selectedTab == tab
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            if (isSelected) MaterialTheme.colorScheme.primary
                            else Color.Transparent,
                        )
                        .clickable { onSelectTab(tab) }
                        .semantics {
                            role = Role.Button
                            selected = isSelected
                        }
                        .padding(horizontal = 18.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = stringResource(labelRes),
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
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
