package com.mamba.picme.features.person.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mamba.picme.R
import com.mamba.picme.core.designsystem.MemoryPageTokens
import com.mamba.picme.domain.person.GroupPhotoCombo

/** feed 分区最多展示的组合数（2×2）；其余经「全部」进全部合影页。 */
private const val FEED_COMBO_LIMIT = 4

/**
 * 「合影」section（故事融合页 feed，人物分区之后；spec group-photos.yaml）：
 * 分区头（标题 `memory_section_group_photos` + 右侧「全部」→ 全部合影页）
 * + 组合卡双列竖排网格（同 PersonSection 的 wrap 布局随整页滚动，卡宽 =(行宽-12-1)/2）。
 * 只展示前 [FEED_COMBO_LIMIT] 个组合；combos 为空时宿主不挂本 section（无占位）。
 * 人物区顶栏 showAll 筛选不作用于本分区。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GroupPhotoSection(
    combos: List<GroupPhotoCombo>,
    onComboClick: (GroupPhotoCombo) -> Unit,
    onViewAllClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.padding(top = MemoryPageTokens.sectionTopSpacing)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MemoryPageTokens.sectionHorizontalPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.memory_section_group_photos),
                fontSize = MemoryPageTokens.sectionTitleFontSize.value.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = stringResource(R.string.memory_view_all),
                fontSize = MemoryPageTokens.sectionMoreFontSize.value.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(onClick = onViewAllClick)
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
        Spacer(modifier = Modifier.height(MemoryPageTokens.sectionHeaderGap))
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MemoryPageTokens.sectionHorizontalPadding),
        ) {
            // 减 1dp 容差同 PersonSection：防子项向上取整超 1px 致整行换行
            val itemWidth = (maxWidth - MemoryPageTokens.cardSpacing - 1.dp) / 2
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(MemoryPageTokens.cardSpacing),
                verticalArrangement = Arrangement.spacedBy(MemoryPageTokens.cardSpacing),
                maxItemsInEachRow = 2,
            ) {
                combos.take(FEED_COMBO_LIMIT).forEach { combo ->
                    GroupPhotoCard(
                        combo = combo,
                        onClick = { onComboClick(combo) },
                        modifier = Modifier.width(itemWidth),
                    )
                }
            }
        }
    }
}
