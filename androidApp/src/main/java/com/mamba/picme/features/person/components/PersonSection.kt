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
import com.mamba.picme.data.local.entity.PersonEntity
import com.mamba.picme.data.repository.RelationDisplayItem
import com.mamba.picme.features.person.PersonCover

/**
 * 「人物」section（回忆融合页 feed 末尾分区，2026-12-05 Ardot `sec_people`；spec person.yaml §1/§2）：
 * 分区头（标题 `memory_section_people` 17sp SemiBold + 右侧「全部」入口 → 全部人物列表页）
 * + 人脸聚类卡**双列竖排网格**（Ardot carousel 为 wrap 布局——卡随整页上下滚动，非横滑）。
 * 卡片复用 [PersonListItem]（1:1 封面 + 张数角标 + 名称行内改名 + 关系胶囊 + 更多入口），
 * 卡宽 =（行宽 - 12）/ 2（393 画布下 ≈174，对齐 `component/person_card` 387:160）。
 * persons 为空时宿主不挂本 section（无占位）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PersonSection(
    persons: List<PersonEntity>,
    covers: Map<Long, PersonCover>,
    relations: Map<Long, RelationDisplayItem?>,
    photoCounts: Map<Long, Int>,
    editingPersonId: Long?,
    onCoverClick: (PersonEntity) -> Unit,
    onNameClick: (PersonEntity) -> Unit,
    onNameSave: (PersonEntity, String) -> Unit,
    onNameCancel: () -> Unit,
    onInfoClick: (PersonEntity) -> Unit,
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
                text = stringResource(R.string.memory_section_people),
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
            // 减 1dp 容差：卡宽恰为 (行宽-gap)/2 时子项向上取整会超出 1px 导致 FlowRow 整行换行
            val itemWidth = (maxWidth - MemoryPageTokens.cardSpacing - 1.dp) / 2
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(MemoryPageTokens.cardSpacing),
                verticalArrangement = Arrangement.spacedBy(MemoryPageTokens.cardSpacing),
                maxItemsInEachRow = 2,
            ) {
                persons.forEach { person ->
                    PersonListItem(
                        person = person,
                        cover = covers[person.personId],
                        relation = relations[person.personId],
                        photoCount = photoCounts[person.personId] ?: person.faceCount,
                        isEditingName = editingPersonId == person.personId,
                        onCoverClick = { onCoverClick(person) },
                        onNameClick = { onNameClick(person) },
                        onNameSave = { name -> onNameSave(person, name) },
                        onNameCancel = onNameCancel,
                        onInfoClick = { onInfoClick(person) },
                        modifier = Modifier.width(itemWidth),
                    )
                }
            }
        }
    }
}
