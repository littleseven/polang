package com.mamba.picme.features.main

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.mamba.picme.R
import com.mamba.picme.features.common.components.FloatingBottomTab
import com.mamba.picme.features.common.components.FloatingBottomTabItem

/**
 * 主页面悬浮底 bar：四项与 Pager 页序 1:1——相册/回忆/对话/整理（Ardot 2026-12-03 版：图标 + 文字标签，
 * 自定义线性图标见 [MainNavIcons]；相册项选中态为异形「叠放照片」）。渲染于三个根页
 * （相册 / 回忆+人物合并页 / 整理，各自高亮自身项）；聊天页沉浸式不渲染。
 *
 * - 表驱动：icon + selectedIcon? + label + 页索引；选中项高亮且点击空操作
 * - 目标为整理页（[MAIN_PAGE_DEDUP]）或回忆页（[MAIN_PAGE_MEMORY]）时由调用方包装回调处理页内
 *   Tab 落点（整理：扫描进行中落 SCAN 否则保持上次选择；回忆：保持上次分段，见 MainPagerHost）
 */
@Composable
fun MainFloatingBottomBar(
    selectedMainPage: Int,
    onSwitchPage: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    FloatingBottomTab(
        items = listOf(
            bottomBarItem(
                icon = MainNavIcons.Gallery,
                selectedIcon = MainNavIcons.GallerySelected,
                labelRes = R.string.tab_gallery,
                page = MAIN_PAGE_GALLERY,
                selectedMainPage = selectedMainPage,
                onSwitchPage = onSwitchPage,
            ),
            bottomBarItem(
                icon = MainNavIcons.Memories,
                labelRes = R.string.tab_memories,
                page = MAIN_PAGE_MEMORY,
                selectedMainPage = selectedMainPage,
                onSwitchPage = onSwitchPage,
            ),
            bottomBarItem(
                icon = MainNavIcons.Chat,
                labelRes = R.string.tab_chat,
                page = MAIN_PAGE_CHAT,
                selectedMainPage = selectedMainPage,
                onSwitchPage = onSwitchPage,
            ),
            bottomBarItem(
                icon = MainNavIcons.Tidy,
                labelRes = R.string.tab_organize,
                page = MAIN_PAGE_DEDUP,
                selectedMainPage = selectedMainPage,
                onSwitchPage = onSwitchPage,
            ),
        ),
        modifier = modifier,
    )
}

/** 单项构造：选中项高亮、点击空操作；未选中项点击回调切页。 */
@Composable
private fun bottomBarItem(
    icon: ImageVector,
    labelRes: Int,
    page: Int,
    selectedMainPage: Int,
    onSwitchPage: (Int) -> Unit,
    selectedIcon: ImageVector? = null,
): FloatingBottomTabItem {
    val isSelected = selectedMainPage == page
    return FloatingBottomTabItem(
        icon = icon,
        selectedIcon = selectedIcon,
        label = stringResource(labelRes),
        contentDescription = stringResource(labelRes),
        selected = isSelected,
        onClick = { if (!isSelected) onSwitchPage(page) },
    )
}
