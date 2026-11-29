package com.mamba.picme.features.gallery.cleanup

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mamba.picme.R
import com.mamba.picme.domain.cleanup.CleanupPlanGroup
import com.mamba.picme.domain.cleanup.CleanupPlanMember
import com.mamba.picme.features.gallery.dedup.OrganizeCoverImage
import com.mamba.picme.features.gallery.dedup.OrganizeHubCard
import com.mamba.picme.features.gallery.dedup.cleanupCategoryLabelRes
import com.mamba.picme.features.gallery.dedup.formatBytes
import com.mamba.picme.features.gallery.dedup.organizeItemTitleStyle
import com.mamba.picme.features.gallery.organize.OrganizeHubTokens
import com.mamba.picme.features.gallery.organize.appSourceLabelRes
import com.mamba.picme.features.gallery.organize.organizeSecondaryText

/** 缩略图尺寸（Ardot 帧 64×52）与圆角。 */
private val THUMB_WIDTH = 64.dp
private val THUMB_HEIGHT = 52.dp
private val THUMB_CORNER = 8.dp

/** 缩略图行内 / 行间间距。 */
private val THUMB_GAP = 6.dp

/** 选中对勾圆底直径（右下角）与图标尺寸。 */
private val CHECK_BADGE_SIZE = 18.dp
private val CHECK_BADGE_ICON = 12.dp

/** 角标距缩略图边缘的内缩。 */
private val BADGE_INSET = 4.dp

/** 「保留」小标签字阶、圆角与内边距。 */
private val KEEPER_PILL_TEXT = 10.sp
private val KEEPER_PILL_CORNER = 6.dp
private val KEEPER_PILL_PADDING_H = 6.dp
private val KEEPER_PILL_PADDING_V = 2.dp

/** 分组头行距与「展开全部」的竖向点击区。 */
private val HEADER_ROW_GAP = 8.dp
private val EXPAND_PADDING_V = 4.dp

/**
 * 分组列表的纯逻辑（缩略图折叠 / 三态勾选），可单测；keeper 与 mustKeep 成员永不可勾选（删除红线）。
 */
internal object CleanupPlanGroupUi {

    /** 首屏最多渲染几张缩略图；方案最多 2500 成员，不能一次全画。 */
    const val INITIAL_VISIBLE = 24

    /** 「展开全部」每次多显示几张。 */
    const val EXPAND_STEP = 60

    fun visibleCount(group: CleanupPlanGroup, expandedBy: Int): Int =
        (INITIAL_VISIBLE + expandedBy).coerceAtMost(group.members.size)

    fun hasMore(group: CleanupPlanGroup, expandedBy: Int): Boolean =
        visibleCount(group, expandedBy) < group.members.size

    /** 下一档展开后的增量；到底后不再增长。 */
    fun nextExpandedBy(group: CleanupPlanGroup, expandedBy: Int): Int {
        val next = expandedBy + EXPAND_STEP
        return if (INITIAL_VISIBLE + next >= group.members.size) group.members.size - INITIAL_VISIBLE else next
    }

    /** 三态只看可勾选成员：keeper / mustKeep 不计入分母。 */
    fun checkState(group: CleanupPlanGroup, selected: Set<String>): ToggleableState {
        val selectable = group.selectableUris
        if (selectable.isEmpty()) return ToggleableState.Off
        val picked = selectable.count { uri -> uri in selected }
        return when (picked) {
            0 -> ToggleableState.Off
            selectable.size -> ToggleableState.On
            else -> ToggleableState.Indeterminate
        }
    }

    /** 组内已勾选成员的字节和（分组头右侧数值）。 */
    fun selectedBytes(group: CleanupPlanGroup, selected: Set<String>): Long =
        group.members.sumOf { member -> if (member.uri in selected) member.sizeBytes else 0L }

    /** 组内全部可勾选成员的字节和（副文「可释放 X」）。 */
    fun reclaimableBytes(group: CleanupPlanGroup): Long =
        group.members.sumOf { member -> if (member.uri in group.selectableUris) member.sizeBytes else 0L }

    fun isLocked(member: CleanupPlanMember): Boolean = member.keeper || member.mustKeep
}

/** 类目标题（复用整理首页清理建议行的类目文案）。App 转存组带来源名。 */
@Composable
internal fun cleanupGroupTitle(group: CleanupPlanGroup): String {
    val label = stringResource(cleanupCategoryLabelRes(group.category))
    val source = group.sourceApp ?: return label
    return "$label · ${stringResource(appSourceLabelRes(source))}"
}

/** 一个分组卡：分组头（三态勾选 + 标题 + 副文 + 已勾选字节）+ 缩略图流；非草稿态只读。 */
@Composable
internal fun CleanupPlanGroupSection(
    group: CleanupPlanGroup,
    selected: Set<String>,
    editable: Boolean,
    onToggleMember: (String) -> Unit,
    onToggleGroup: (CleanupPlanGroup, Boolean) -> Unit,
) {
    var expandedBy by remember(group) { mutableIntStateOf(0) }
    OrganizeHubCard {
        Column(
            modifier = Modifier.padding(OrganizeHubTokens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(HEADER_ROW_GAP),
        ) {
            CleanupPlanGroupHeader(
                group = group,
                selected = selected,
                editable = editable,
                onToggleGroup = onToggleGroup,
            )
            if (!group.suggested) {
                Text(
                    text = stringResource(R.string.cleanup_plan_listed_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = organizeSecondaryText(),
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(THUMB_GAP),
                verticalArrangement = Arrangement.spacedBy(THUMB_GAP),
            ) {
                val visible = CleanupPlanGroupUi.visibleCount(group, expandedBy)
                group.members.take(visible).forEach { member ->
                    CleanupPlanMemberThumb(
                        member = member,
                        selected = member.uri in selected,
                        editable = editable,
                        onToggle = { onToggleMember(member.uri) },
                    )
                }
            }
            if (CleanupPlanGroupUi.hasMore(group, expandedBy)) {
                Text(
                    text = stringResource(R.string.cleanup_plan_expand, group.members.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(THUMB_CORNER))
                        .clickable { expandedBy = CleanupPlanGroupUi.nextExpandedBy(group, expandedBy) }
                        .padding(vertical = EXPAND_PADDING_V),
                )
            }
        }
    }
}

/** 分组头：三态勾选框 + 标题 / 副文 + 右侧已勾选字节（未勾选时次级色）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CleanupPlanGroupHeader(
    group: CleanupPlanGroup,
    selected: Set<String>,
    editable: Boolean,
    onToggleGroup: (CleanupPlanGroup, Boolean) -> Unit,
) {
    val state = CleanupPlanGroupUi.checkState(group, selected)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(HEADER_ROW_GAP),
    ) {
        TriStateCheckbox(
            state = state,
            // 点半选 / 全选都按「全不选」处理，点未选按「全选」处理（可勾选成员，不含 keeper）
            onClick = { if (editable) onToggleGroup(group, state != ToggleableState.On) },
            enabled = editable && group.selectableUris.isNotEmpty(),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = cleanupGroupTitle(group),
                style = organizeItemTitleStyle(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(
                    R.string.cleanup_plan_group_sub,
                    group.members.size,
                    formatBytes(CleanupPlanGroupUi.reclaimableBytes(group)),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = organizeSecondaryText(),
            )
        }
        Text(
            text = formatBytes(CleanupPlanGroupUi.selectedBytes(group, selected)),
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
            color = if (state == ToggleableState.Off) organizeSecondaryText() else MaterialTheme.colorScheme.primary,
        )
    }
}

/** 成员缩略图：选中 = 右下角对勾；keeper / mustKeep = 左上角「保留」小标签且不可点。 */
@Composable
private fun CleanupPlanMemberThumb(
    member: CleanupPlanMember,
    selected: Boolean,
    editable: Boolean,
    onToggle: () -> Unit,
) {
    val locked = CleanupPlanGroupUi.isLocked(member)
    val typeLabel = stringResource(R.string.media_type_photo)
    val stateLabel = if (locked) {
        stringResource(R.string.cleanup_plan_keeper)
    } else {
        stringResource(if (selected) R.string.media_state_selected else R.string.media_state_unselected)
    }
    val base = Modifier
        .size(THUMB_WIDTH, THUMB_HEIGHT)
        .clip(RoundedCornerShape(THUMB_CORNER))
        .background(MaterialTheme.colorScheme.surfaceVariant)
    // 锁定成员（keeper / 用户保留）与非草稿态都没有点击：删除路径 UI 的硬约束
    val tappable = if (locked || !editable) base else base.clickable(onClick = onToggle)
    Box(
        modifier = tappable.semantics {
            contentDescription = typeLabel
            stateDescription = stateLabel
        },
    ) {
        OrganizeCoverImage(uri = member.uri, modifier = Modifier.size(THUMB_WIDTH, THUMB_HEIGHT))
        when {
            locked -> KeeperPill(modifier = Modifier.align(Alignment.TopStart).padding(BADGE_INSET))
            selected -> CheckBadge(modifier = Modifier.align(Alignment.BottomEnd).padding(BADGE_INSET))
        }
    }
}

/** 右下角选中对勾：primary 圆底 + 白 ✓（未选中不画角标，与 Ardot 帧一致）。 */
@Composable
private fun CheckBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(CHECK_BADGE_SIZE)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.Check,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(CHECK_BADGE_ICON),
        )
    }
}

/** 左上角「保留」小标签：卡面色底 + 10sp SemiBold；位置由调用方（BoxScope）给。 */
@Composable
private fun KeeperPill(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.cleanup_plan_keeper),
        fontSize = KEEPER_PILL_TEXT,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = modifier
            .clip(RoundedCornerShape(KEEPER_PILL_CORNER))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = KEEPER_PILL_PADDING_H, vertical = KEEPER_PILL_PADDING_V),
    )
}
