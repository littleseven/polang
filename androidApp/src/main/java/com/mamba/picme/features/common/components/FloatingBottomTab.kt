package com.mamba.picme.features.common.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.mamba.picme.core.designsystem.BottomTabTokens

/**
 * 悬浮底部 Tab 项
 *
 * @param icon 图标（未选中态；无 [selectedIcon] 时选中态同形仅换色）
 * @param selectedIcon 选中态异形图标（如相册「叠放照片」）；null = 选中态沿用 [icon]
 * @param label 文字标签（显示在图标下方）
 * @param contentDescription 无障碍描述（不显示于界面；为空时回退 label，供 ui-driver/TalkBack 定位）
 * @param selected 当前页高亮（图标+标签着色 primary）
 * @param onClick 点击回调
 */
data class FloatingBottomTabItem(
    val icon: ImageVector,
    val selectedIcon: ImageVector? = null,
    val label: String? = null,
    val contentDescription: String? = null,
    val selected: Boolean = false,
    val onClick: () -> Unit
)

/**
 * 悬浮底部 Tab 栏（Ardot 2026-12-03 四项带标签版）：300×56 圆角胶囊、各项等分、图标 22 + 10sp 标签；
 * 配色微信系——选中 primary / 未选中 onSurfaceVariant（图标与标签同色）。
 * tonal/shadow 悬浮、surfaceContainer 底；尺寸与间距全部走 [BottomTabTokens]。
 */
@Composable
fun FloatingBottomTab(
    items: List<FloatingBottomTabItem>,
    modifier: Modifier = Modifier
) {
    val labelStyle = MaterialTheme.typography.labelSmall.copy(lineHeight = BottomTabTokens.labelLineHeight)
    Surface(
        shape = RoundedCornerShape(BottomTabTokens.cornerRadius),
        tonalElevation = BottomTabTokens.tonalElevation,
        shadowElevation = BottomTabTokens.shadowElevation,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier
            .width(BottomTabTokens.width)
            .height(BottomTabTokens.height)
    ) {
        Row(
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxHeight()
                .padding(
                    horizontal = BottomTabTokens.containerPaddingH,
                    vertical = BottomTabTokens.containerPaddingV,
                )
        ) {
            items.forEach { item ->
                val icon = if (item.selected && item.selectedIcon != null) item.selectedIcon else item.icon
                val tint = if (item.selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
                val hasLabel = !item.label.isNullOrBlank()
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Button,
                            onClick = item.onClick
                        )
                        .semantics { selected = item.selected }
                        .padding(
                            horizontal = BottomTabTokens.itemPaddingH,
                            vertical = if (hasLabel) {
                                BottomTabTokens.itemPaddingVWithLabel
                            } else {
                                BottomTabTokens.itemPaddingVIconOnly
                            }
                        )
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = item.contentDescription ?: item.label,
                        tint = tint,
                        modifier = Modifier.size(BottomTabTokens.iconSize)
                    )
                    if (hasLabel) {
                        Text(
                            text = item.label,
                            style = labelStyle,
                            color = tint,
                            maxLines = 1,
                            modifier = Modifier.padding(top = BottomTabTokens.labelTopPadding)
                        )
                    }
                }
            }
        }
    }
}
