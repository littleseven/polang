package com.mamba.picme.features.gallery.organize

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * 整理首页 v3 页面级 token（spec《2026-11-28-organize-home-redesign-design》§5）。
 * 颜色一律取 Material colorScheme 语义色 + 透明度；圆角 / 间距对齐 Ardot 正典帧
 * `organize/hub`（首屏）/ `organize/hub_full`（长页）。
 */
object OrganizeHubTokens {

    /**
     * 卡内次级文字透明度（onSurface × alpha）。onSurfaceVariant 在 surfaceContainer 上
     * 对比度只有约 3.5:1（Light 更低），不用于卡内说明文字。
     */
    const val SECONDARY_TEXT_ALPHA = 0.62f

    /** 进度轨道透明度（onSurface × alpha）。 */
    const val TRACK_ALPHA = 0.12f

    /** 行尾 chevron 透明度。 */
    const val CHEVRON_ALPHA = 0.45f

    /** 区块间距（Hero / 清理建议 / 索引带 / 自己整理 / 空间 / 最近 之间）。 */
    val sectionGap = 20.dp

    /** 区块头与区块内容的间距。 */
    val headerGap = 12.dp

    /** 空间卡图例的项间距（项 = 色点 + 「类别 大小」）；一行放不下的项整体换到下一行，行距见 [legendLineGap]。 */
    val legendItemGap = 14.dp

    /** 空间卡图例换行后的行间距：中文三项单行不出，EN / ES / FR 等长文案语言第二行与第一行的距离（Ardot 英文帧）。 */
    val legendLineGap = 6.dp

    /** 卡片圆角。 */
    val cardCorner = 16.dp

    /** 卡片内边距（Hero / 空间卡等自带内边距的卡；与 [cardCorner] 数值相同但语义独立，勿互相顶替）。 */
    val cardPadding = 16.dp
}

/**
 * 空间叙事数据色（照片 / 视频 / 截图）。镜像 Ardot 变量 chart/blue、color/lavender、
 * chart/orange 的双模同值，iOS 跟随时按 organize.yaml §7 取同一组值。
 */
object OrganizeDataColors {
    val photo = Color(0xFF64B5F6)
    val video = Color(0xFFD0BCFF)
    val screenshot = Color(0xFFFFB74D)
}

/** 卡内次级文字色。 */
@Composable
internal fun organizeSecondaryText(): Color =
    MaterialTheme.colorScheme.onSurface.copy(alpha = OrganizeHubTokens.SECONDARY_TEXT_ALPHA)

/** 进度轨道色。 */
@Composable
internal fun organizeTrackColor(): Color =
    MaterialTheme.colorScheme.onSurface.copy(alpha = OrganizeHubTokens.TRACK_ALPHA)
