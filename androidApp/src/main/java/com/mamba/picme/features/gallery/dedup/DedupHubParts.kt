package com.mamba.picme.features.gallery.dedup

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.mamba.picme.features.gallery.organize.OrganizeHubTokens
import com.mamba.picme.features.gallery.organize.organizeTrackColor

/** 13sp 说明文字字阶（区块头动作、状态带、图例、来源行数值）。 */
@Composable
internal fun organizeCaptionStyle(): TextStyle =
    MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp)

/** 列表项标题字阶（瓷贴标题、清理建议行标题）：titleMedium 15sp SemiBold。 */
@Composable
internal fun organizeItemTitleStyle(): TextStyle =
    MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold)

/**
 * 区块头：标题（17sp SemiBold）+ 可选 [trailing] 插槽（标题右侧、动作文字之前的非点击内容，
 * 如空间卡「已用 X」说明）+ 可选右侧动作文字（13sp primary）。
 */
@Composable
internal fun OrganizeHubSectionHeader(
    title: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
        if (actionLabel != null && onAction != null) {
            Text(
                text = actionLabel,
                style = organizeCaptionStyle(),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onAction)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
            )
        }
    }
}

/** 区块内 1dp 分隔线。 */
@Composable
internal fun OrganizeHubHairline() {
    HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
}

/** 区块卡片容器：surfaceContainer 底 + 16dp 圆角；[contentPadding] 为卡内边距，[verticalArrangement] 为子项排布。 */
@Composable
internal fun OrganizeHubCard(
    modifier: Modifier = Modifier,
    contentPadding: Dp = 0.dp,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(OrganizeHubTokens.cardCorner))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(contentPadding),
        verticalArrangement = verticalArrangement,
        content = content,
    )
}

/**
 * 细进度条：轨道 onSurface × 0.12、填充 [color]（默认 primary——索引带；空间卡来源行传照片数据色，
 * primary 只留给动作）；[fraction] 截断到 0..1。
 */
@Composable
internal fun OrganizeProgressBar(
    fraction: Float,
    modifier: Modifier = Modifier,
    height: Dp = 4.dp,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    Box(
        modifier = modifier
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(organizeTrackColor()),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .fillMaxHeight()
                .background(color),
        )
    }
}

/**
 * 封面图：尺寸与圆角由调用方的 [modifier] 给定；[uri] 为空 → 同形 surfaceVariant 占位。
 * Coil 铁律同 OrgPreviewThumb：size(360) + crossfade(false)，防 recycled bitmap 崩溃。
 */
@Composable
internal fun OrganizeCoverImage(uri: String?, modifier: Modifier = Modifier) {
    val placeholder = ColorPainter(MaterialTheme.colorScheme.surfaceVariant)
    Box(modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant)) {
        if (uri != null) {
            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(uri)
                    .size(360)
                    .crossfade(false)
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                placeholder = placeholder,
                error = placeholder,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}
