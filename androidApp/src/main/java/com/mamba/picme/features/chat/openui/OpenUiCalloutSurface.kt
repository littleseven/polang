package com.mamba.picme.features.chat.openui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import com.mamba.picme.core.designsystem.IconSize
import com.mamba.picme.core.designsystem.Spacing
import com.mamba.picme.domain.chat.openui.OpenUiTextRole

/** Callout 内容列内边距（v16 对帧 pattern-album-stats：横 14 / 纵 12），start 自导轨右缘起算（[OpenUiCardTokens.calloutRailWidth] + 横内边距）。 */
private val calloutContentPadding: PaddingValues = PaddingValues(
    start = OpenUiCardTokens.calloutRailWidth + OpenUiCardTokens.calloutContentPaddingH,
    top = OpenUiCardTokens.calloutContentPaddingV,
    end = OpenUiCardTokens.calloutContentPaddingH,
    bottom = OpenUiCardTokens.calloutContentPaddingV,
)

/**
 * Callout / TextCallout 共用「左导轨」提示块表面（v14，2026-11-29，spec《openui-card-refinement-design》§4；
 * 与整理首页 v3 的左导轨提示块同源）。原 Callout = 语义色淡底色块 + 正文缩进在图标右侧，TextCallout 另有
 * 自己的色块（8dp 圆角 + 22dp 图标），各画各的——现在两者都走本表面，外观同源。
 *
 * 结构：底 `surfaceVariant`、圆角 [OpenUiCardTokens.calloutCornerRadius] 并裁切；左缘
 * [OpenUiCardTokens.calloutRailWidth] 语义色竖条通高（上下留 0，随圆角裁切）；内容列四边 12dp 内边距
 * （start 自导轨右缘起算）。语义色 → 颜色 / 图标的映射由调用方决定（OpenUiNodeRenderer 的 OpenUiCallout
 * 按 tone、OpenUiContentRenderers 的 OpenUiContentTextCallout 按 variant），本表面只负责画。
 * - 有标题（[OpenUiCalloutTitleRow]）：标题行 = 18dp 语义色图标 + SUBHEAD 14 SemiBold `onSurface`（间距
 *   [OpenUiCardTokens.calloutIconTitleGap]），其下 [OpenUiCardTokens.calloutBodyGap] 接正文 Caption 12 次级色
 *   通栏（不随图标缩进；v16 七级归一，原 14sp onSurface × 0.8）——左缘导轨随表面圆角裁切（v16 对帧：导轨左侧圆角 12）；
 * - v16（2026-11-30，「克制的深色」§5 Callout）：内容内边距 14 / 12、S2 底不加描边（正典帧 strokes = null）；
 * - 无标题（[OpenUiCalloutBodyRow]）：图标与正文同行、顶对齐（间距 [Spacing.sm]）；
 * - 正文空白 / 缺省 → 不渲染正文；
 * - [actionLabel] 与 [onAction] 同时在场 → 正文下方右对齐一行 13sp SemiBold primary 文字按钮
 *   （[OpenUiCalloutAction]）；任一为 null → 不渲染动作行（v14 评审修复 D：原只看 actionLabel，
 *   有 label 无回调时会渲染一颗死按钮）。P1 调用点恒传 null（协议尚无动作属性），P2 接 Callout action。
 */
@Composable
internal fun OpenUiCalloutSurface(
    toneColor: Color,
    icon: ImageVector?,
    title: String?,
    text: String?,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val body = text?.takeIf { raw -> raw.isNotBlank() }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(OpenUiCardTokens.calloutCornerRadius))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            // 左缘语义色导轨直绘（O(1)，无额外布局节点）：与表面同高，随上面的圆角裁切
            .drawBehind {
                drawRect(
                    color = toneColor,
                    size = Size(OpenUiCardTokens.calloutRailWidth.toPx(), size.height),
                )
            },
    ) {
        Column(modifier = Modifier.padding(calloutContentPadding)) {
            if (title != null) {
                OpenUiCalloutTitleRow(toneColor = toneColor, icon = icon, title = title, body = body)
            } else {
                OpenUiCalloutBodyRow(toneColor = toneColor, icon = icon, body = body)
            }
            if (actionLabel != null && onAction != null) {
                OpenUiCalloutAction(
                    label = actionLabel,
                    onAction = onAction,
                    modifier = Modifier.align(Alignment.End),
                )
            }
        }
    }
}

/** 标题行（18dp 语义色图标 + SUBHEAD 14 SemiBold onSurface）+ 其下 6dp 接通栏正文；无图标时标题顶到导轨右缘。 */
@Composable
private fun OpenUiCalloutTitleRow(toneColor: Color, icon: ImageVector?, title: String, body: String?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        icon?.let { image ->
            OpenUiCalloutLeadingIcon(image = image, toneColor = toneColor)
            Spacer(modifier = Modifier.width(OpenUiCardTokens.calloutIconTitleGap))
        }
        Text(
            text = title,
            style = OpenUiCardTokens.textStyle(OpenUiTextRole.SUBHEAD),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
    body?.let { content ->
        Spacer(modifier = Modifier.height(OpenUiCardTokens.calloutBodyGap))
        OpenUiCalloutBody(text = content)
    }
}

/** 无标题形态：图标与正文同行、顶对齐（间距 [Spacing.sm]）；正文空白时只剩图标。 */
@Composable
private fun OpenUiCalloutBodyRow(toneColor: Color, icon: ImageVector?, body: String?) {
    Row(verticalAlignment = Alignment.Top) {
        icon?.let { image ->
            OpenUiCalloutLeadingIcon(image = image, toneColor = toneColor)
            Spacer(modifier = Modifier.width(Spacing.sm))
        }
        body?.let { content ->
            OpenUiCalloutBody(text = content)
        }
    }
}

/** 语义色图标（标题行 / 无标题正文行共用）：18dp（IconSize.sm），装饰性无 contentDescription。 */
@Composable
private fun OpenUiCalloutLeadingIcon(image: ImageVector, toneColor: Color) {
    Icon(
        imageVector = image,
        contentDescription = null,
        tint = toneColor,
        modifier = Modifier.size(IconSize.sm),
    )
}

/** 正文：Caption 12/18 次级色 [OpenUiCardTokens.secondaryText]（v16），占满所在行剩余宽度（通栏）。 */
@Composable
private fun OpenUiCalloutBody(text: String) {
    Text(
        text = text,
        style = OpenUiCardTokens.textStyle(OpenUiTextRole.CAPTION),
        color = OpenUiCardTokens.secondaryText(),
    )
}

/**
 * Callout 动作行文字按钮：Caption 12 SemiBold primary（[OpenUiCardTokens.calloutActionStyle]）。触控区向四周外扩
 * [Spacing.sm] 并裁成胶囊（M3 文字按钮同形；M3 TextButton 有 58×40 最小尺寸，短文案会被居中、末缘与正文
 * 不齐，故自绘）。只在 [OpenUiCalloutSurface] 同时拿到 actionLabel 与回调时渲染，故 [onAction] 非空。
 * 上外扩即正文与按钮的间距。
 */
@Composable
private fun OpenUiCalloutAction(label: String, onAction: () -> Unit, modifier: Modifier = Modifier) {
    Text(
        text = label,
        style = OpenUiCardTokens.calloutActionStyle,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier
            // 水平外扩会推开末缘对齐：offset 把它推回，使文字末缘与正文右缘齐平；外扩部分落在表面 12dp 内边距内、不出表面
            .offset(x = Spacing.sm)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onAction)
            .padding(Spacing.sm),
    )
}
