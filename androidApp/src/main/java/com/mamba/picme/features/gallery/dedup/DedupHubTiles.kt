package com.mamba.picme.features.gallery.dedup

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mamba.picme.R
import com.mamba.picme.domain.organize.OrganizeTile
import com.mamba.picme.domain.organize.OrganizeTileAction
import com.mamba.picme.domain.organize.SignalCoverage
import com.mamba.picme.domain.swipe.SwipeMonth
import com.mamba.picme.domain.swipe.SwipeMonths
import com.mamba.picme.features.gallery.organize.OrganizeHubTokens
import com.mamba.picme.features.gallery.organize.organizeCategoryIcon
import com.mamba.picme.features.gallery.organize.organizeCategoryLabelRes
import com.mamba.picme.features.gallery.organize.organizeSecondaryText
import com.mamba.picme.features.gallery.swipe.swipeMonthLabel

/** 瓷贴封面高度、网格列数、灰底图标封面的图标尺寸。 */
private val TILE_COVER_HEIGHT = 76.dp
private const val TILE_COLUMNS = 2
private val TILE_ICON_SIZE = 28.dp

/**
 * 自己整理：2 列封面瓷贴；末行单格通栏（「更多类目」补位成偶数）。
 * 同行两格等高：行高取本行最高瓷贴的 min intrinsic，矮的一格 fillMaxHeight 拉齐（底色 / 圆角随之外框铺满，
 * 文字块仍紧贴封面顶对齐，下方留空——同 Ardot 英文帧）；中文标题都单行、各行本就同高，版式零变化。
 */
@Composable
internal fun OrganizeTileGrid(tiles: List<OrganizeTile>, onOpenTile: (OrganizeTile) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        tiles.chunked(TILE_COLUMNS).forEach { rowTiles ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                rowTiles.forEach { tile ->
                    OrganizeTileView(
                        tile = tile,
                        onClick = { onOpenTile(tile) },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }
            }
        }
    }
}

/** 单格瓷贴：封面 + 文字块（标题最多两行——长文案语言如 EN「Screenshots & recordings」才放得下；副文恒单行）。 */
@Composable
private fun OrganizeTileView(tile: OrganizeTile, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(OrganizeHubTokens.cardCorner))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick),
    ) {
        TileCover(tile)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = stringResource(tileTitleRes(tile)),
                style = organizeItemTitleStyle(),
                // 两行封顶（长文案语言），仍超出省略号；中文标题全部单行不受影响
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = tileSubtitle(tile),
                style = MaterialTheme.typography.bodySmall,
                color = organizeSecondaryText(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TileCover(tile: OrganizeTile) {
    val coverModifier = Modifier
        .fillMaxWidth()
        .height(TILE_COVER_HEIGHT)
    when (tile) {
        is OrganizeTile.Action -> OrganizeCoverImage(uri = tile.coverUri, modifier = coverModifier)
        is OrganizeTile.Category -> {
            if (tile.card.coverage == SignalCoverage.NEEDS_SCAN) {
                TileIconCover(icon = organizeCategoryIcon(tile.card.category), modifier = coverModifier)
            } else {
                OrganizeCoverImage(uri = tile.card.previewUris.firstOrNull(), modifier = coverModifier)
            }
        }
        // 「更多类目」是泛指，不用某一具体类目（如文档）的图标，改用中性类目字形（spec §5.5）。
        OrganizeTile.More -> TileIconCover(icon = Icons.Rounded.Category, modifier = coverModifier)
    }
}

/** 灰底图标封面（需先扫描的类目 / 更多类目）。 */
@Composable
private fun TileIconCover(icon: ImageVector, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = organizeSecondaryText(),
            modifier = Modifier.size(TILE_ICON_SIZE),
        )
    }
}

@StringRes
private fun tileTitleRes(tile: OrganizeTile): Int = when (tile) {
    is OrganizeTile.Action -> when (tile.kind) {
        OrganizeTileAction.QUICK_TIDY -> R.string.org_quick_tidy
        OrganizeTileAction.MONTH_REVIEW -> R.string.swipe_month_entry
    }
    is OrganizeTile.Category -> organizeCategoryLabelRes(tile.card.category)
    OrganizeTile.More -> R.string.org_tile_more
}

@Composable
private fun tileSubtitle(tile: OrganizeTile): String = when (tile) {
    is OrganizeTile.Action -> stringResource(
        if (tile.kind == OrganizeTileAction.QUICK_TIDY) {
            R.string.org_tile_quick_tidy_sub
        } else {
            R.string.org_tile_month_sub
        },
    )

    is OrganizeTile.Category -> if (tile.card.coverage == SignalCoverage.NEEDS_SCAN) {
        stringResource(R.string.org_needs_scan)
    } else {
        stringResource(
            R.string.org_cat_meta,
            tile.card.totalCount,
            formatBytes(tile.card.totalBytes),
        )
    }

    // 副文 = 其余类目的短名串联（专用文案 org_tile_more_sub）：真机上完整类目名串联
    // 「文档与票据 · 低质量人像 · …」单行截断，改用可整行放下的短标签。
    // 短标签清单 = 六大类目中不在首页瓷贴里的那几个，即 OrganizeHubProjections.TILE_CATEGORIES
    // 在 OrganizeCategory 全集里的补集（现为 文档 · 人像 · 模糊，由 OrganizeHubProjectionsTest 钉死）；
    // TILE_CATEGORIES 增删时本键的五语文案必须同步改
    OrganizeTile.More -> stringResource(R.string.org_tile_more_sub)
}

/**
 * 月份选择对话框（原「按月回顾」OutlinedButton 的弹窗部分，文案与行为零改动）。
 * 选中 → [onPick] 带月份起点进滑动整理按月建队。
 */
@Composable
internal fun SwipeMonthPickerDialog(
    swipeMonths: List<SwipeMonth>,
    onPick: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.swipe_month_pick_title)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                swipeMonths.forEach { month ->
                    Text(
                        text = swipeMonthLabel(month.year, month.month) +
                            " · " + pluralStringResource(
                                R.plurals.swipe_month_photos, month.count, month.count,
                            ),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onDismiss()
                                onPick(SwipeMonths.startMsOf(month.year, month.month))
                            }
                            .padding(vertical = 12.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
