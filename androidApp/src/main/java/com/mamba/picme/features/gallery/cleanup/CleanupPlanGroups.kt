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
import com.mamba.picme.domain.cleanup.CleanupCategory
import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.domain.cleanup.CleanupPlanGroup
import com.mamba.picme.domain.cleanup.CleanupPlanMember
import com.mamba.picme.domain.organize.AppOrigin
import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.features.gallery.dedup.OrganizeCoverImage
import com.mamba.picme.features.gallery.dedup.OrganizeHubCard
import com.mamba.picme.features.gallery.dedup.cleanupCategoryLabelRes
import com.mamba.picme.features.gallery.dedup.formatBytes
import com.mamba.picme.features.gallery.dedup.organizeItemTitleStyle
import com.mamba.picme.features.gallery.organize.OrganizeHubTokens
import com.mamba.picme.features.gallery.organize.appOriginLabelRes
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
 * 单个分组（重复簇 / 单组类目）的纯逻辑：缩略图折叠 / 三态勾选，可单测；
 * keeper 与 mustKeep 成员永不可勾选（删除红线）。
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

/**
 * 页面上的一节：同类目 × 同来源 × 同目录角色的全部分组。重复照片一个重复簇一组，大相册光一类就有上百组——
 * 平铺成上百张同名卡既长又没法整类排除，所以按节归拢：节头三态勾选管整节，节内再逐簇看。
 */
internal data class CleanupPlanBucket(val groups: List<CleanupPlanGroup>) {
    val category: CleanupCategory get() = groups.first().category
    val sourceApp: AppSource? get() = groups.first().sourceApp
    val origin: AppOrigin? get() = groups.first().origin
}

/** 分节列表的纯逻辑：分节、节级三态、分组行的分页展开、张数与字节汇总。 */
internal object CleanupPlanBucketUi {

    /** 多组节首屏最多渲染几个分组；「展开全部」每次多显示几个（上限控制单张卡的高度）。 */
    const val INITIAL_CLUSTERS = 6
    const val CLUSTER_STEP = 20

    /** 按方案里的出现顺序分节（同类目、同来源、同目录角色的组归到一起，保持构建器的排序）。 */
    fun bucketsOf(plan: CleanupPlan): List<CleanupPlanBucket> = plan.groups
        .groupBy { group -> Triple(group.category, group.sourceApp, group.origin) }
        .values
        .map { groups -> CleanupPlanBucket(groups) }

    fun selectableUris(bucket: CleanupPlanBucket): Set<String> =
        bucket.groups.flatMapTo(mutableSetOf()) { group -> group.selectableUris }

    /** 节级三态看节内全部可勾选成员：keeper / mustKeep 不计入分母。 */
    fun checkState(bucket: CleanupPlanBucket, selected: Set<String>): ToggleableState {
        val selectable = selectableUris(bucket)
        if (selectable.isEmpty()) return ToggleableState.Off
        val picked = selectable.count { uri -> uri in selected }
        return when (picked) {
            0 -> ToggleableState.Off
            selectable.size -> ToggleableState.On
            else -> ToggleableState.Indeterminate
        }
    }

    /** 节内可清理的张数（可勾选成员；keeper / mustKeep 不算）。 */
    fun selectableCount(bucket: CleanupPlanBucket): Int = selectableUris(bucket).size

    fun selectedBytes(bucket: CleanupPlanBucket, selected: Set<String>): Long =
        bucket.groups.sumOf { group -> CleanupPlanGroupUi.selectedBytes(group, selected) }

    /** 节内全部可勾选成员的字节和（副文「可释放 X」）。 */
    fun reclaimableBytes(bucket: CleanupPlanBucket): Long =
        bucket.groups.sumOf { group -> CleanupPlanGroupUi.reclaimableBytes(group) }

    fun visibleClusters(bucket: CleanupPlanBucket, expandedBy: Int): Int =
        (INITIAL_CLUSTERS + expandedBy).coerceAtMost(bucket.groups.size)

    fun hasMoreClusters(bucket: CleanupPlanBucket, expandedBy: Int): Boolean =
        visibleClusters(bucket, expandedBy) < bucket.groups.size

    /** 下一档展开后的增量；到底后不再增长。 */
    fun nextExpandedBy(bucket: CleanupPlanBucket, expandedBy: Int): Int {
        val next = expandedBy + CLUSTER_STEP
        return if (INITIAL_CLUSTERS + next >= bucket.groups.size) bucket.groups.size - INITIAL_CLUSTERS else next
    }
}

/** 节标题（复用整理首页清理建议行的类目文案）。App 转存节带来源名。 */
@Composable
internal fun cleanupBucketTitle(bucket: CleanupPlanBucket): String {
    val label = stringResource(cleanupCategoryLabelRes(bucket.category))
    val source = bucket.sourceApp ?: return label
    val sourceLabel = stringResource(appSourceLabelRes(source))
    val origin = bucket.origin ?: return "$label · $sourceLabel"
    return "$label · $sourceLabel · ${stringResource(appOriginLabelRes(origin))}"
}

/**
 * 一个节（同类目 × 同来源 × 同目录角色）。只有一组时 = 节头 + 缩略图流；多组（重复照片每个重复簇一组）= 节头 + 分组行
 * （首屏 6 行，「展开全部」每次多 20 行）；非草稿态只读。节头的三态勾选作用于节内全部可勾选成员。
 */
@Composable
internal fun CleanupPlanBucketSection(
    bucket: CleanupPlanBucket,
    selected: Set<String>,
    editable: Boolean,
    onToggleMember: (String) -> Unit,
    onToggleGroup: (CleanupPlanGroup, Boolean) -> Unit,
    onToggleBucket: (CleanupPlanBucket, Boolean) -> Unit,
) {
    var expandedBy by remember(bucket) { mutableIntStateOf(0) }
    OrganizeHubCard {
        Column(
            modifier = Modifier.padding(OrganizeHubTokens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(HEADER_ROW_GAP),
        ) {
            CleanupPlanBucketHeader(bucket = bucket, selected = selected, editable = editable, onToggleBucket = onToggleBucket)
            val single = bucket.groups.singleOrNull()
            if (single != null) {
                CleanupPlanMemberFlow(
                    group = single,
                    selected = selected,
                    editable = editable,
                    expandedBy = expandedBy,
                    onToggleMember = onToggleMember,
                    onExpand = { expandedBy = CleanupPlanGroupUi.nextExpandedBy(single, expandedBy) },
                )
            } else {
                val visible = CleanupPlanBucketUi.visibleClusters(bucket, expandedBy)
                bucket.groups.take(visible).forEach { group ->
                    CleanupPlanClusterRow(
                        group = group,
                        selected = selected,
                        editable = editable,
                        onToggleGroup = onToggleGroup,
                        onToggleMember = onToggleMember,
                    )
                }
                if (CleanupPlanBucketUi.hasMoreClusters(bucket, expandedBy)) {
                    ExpandAction(text = stringResource(R.string.cleanup_plan_expand_groups, bucket.groups.size)) {
                        expandedBy = CleanupPlanBucketUi.nextExpandedBy(bucket, expandedBy)
                    }
                }
            }
        }
    }
}

/** 节头：三态勾选框（整节）+ 标题 / 副文 + 右侧已勾选字节（未勾选时次级色）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CleanupPlanBucketHeader(
    bucket: CleanupPlanBucket,
    selected: Set<String>,
    editable: Boolean,
    onToggleBucket: (CleanupPlanBucket, Boolean) -> Unit,
) {
    val state = CleanupPlanBucketUi.checkState(bucket, selected)
    val single = bucket.groups.singleOrNull()
    val subtitle = if (single != null) {
        stringResource(
            R.string.cleanup_plan_group_sub,
            single.selectableUris.size,
            formatBytes(CleanupPlanGroupUi.reclaimableBytes(single)),
        )
    } else {
        stringResource(
            R.string.cleanup_plan_bucket_sub,
            bucket.groups.size,
            CleanupPlanBucketUi.selectableCount(bucket),
            formatBytes(CleanupPlanBucketUi.reclaimableBytes(bucket)),
        )
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(HEADER_ROW_GAP),
    ) {
        TriStateCheckbox(
            state = state,
            // 点半选 / 全选都按「全不选」处理，点未选按「全选」处理（可勾选成员，不含 keeper）
            onClick = { if (editable) onToggleBucket(bucket, state != ToggleableState.On) },
            enabled = editable && CleanupPlanBucketUi.selectableUris(bucket).isNotEmpty(),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = cleanupBucketTitle(bucket),
                style = organizeItemTitleStyle(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = organizeSecondaryText(),
            )
        }
        Text(
            text = formatBytes(CleanupPlanBucketUi.selectedBytes(bucket, selected)),
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
            // 只读态（已放弃 / 执行中 / 已完成）不再用 primary 色强调：那不是「将被清理」的承诺
            color = if (!editable || state == ToggleableState.Off) organizeSecondaryText() else MaterialTheme.colorScheme.primary,
        )
    }
}

/** 单组节的成员缩略图流：首屏 24 张，「展开全部 N 张」每次多 60 张；只列出不建议删除的组加一行说明。 */
@Composable
private fun CleanupPlanMemberFlow(
    group: CleanupPlanGroup,
    selected: Set<String>,
    editable: Boolean,
    expandedBy: Int,
    onToggleMember: (String) -> Unit,
    onExpand: () -> Unit,
) {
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
        ExpandAction(text = stringResource(R.string.cleanup_plan_expand, group.members.size), onClick = onExpand)
    }
}

/** 多组节里的一行 = 一个重复簇：簇级三态勾选框 + 簇内全部成员（首张是带「保留」标签的 keeper）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CleanupPlanClusterRow(
    group: CleanupPlanGroup,
    selected: Set<String>,
    editable: Boolean,
    onToggleGroup: (CleanupPlanGroup, Boolean) -> Unit,
    onToggleMember: (String) -> Unit,
) {
    val state = CleanupPlanGroupUi.checkState(group, selected)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(HEADER_ROW_GAP),
    ) {
        TriStateCheckbox(
            state = state,
            onClick = { if (editable) onToggleGroup(group, state != ToggleableState.On) },
            enabled = editable && group.selectableUris.isNotEmpty(),
        )
        FlowRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(THUMB_GAP),
            verticalArrangement = Arrangement.spacedBy(THUMB_GAP),
        ) {
            group.members.forEach { member ->
                CleanupPlanMemberThumb(
                    member = member,
                    selected = member.uri in selected,
                    editable = editable,
                    onToggle = { onToggleMember(member.uri) },
                )
            }
        }
    }
}

/** 「展开全部」文字动作（卡片底色上的 primary 色小字）。 */
@Composable
private fun ExpandAction(text: String, onClick: () -> Unit) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .clip(RoundedCornerShape(THUMB_CORNER))
            .clickable(onClick = onClick)
            .padding(vertical = EXPAND_PADDING_V),
    )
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
            // 非草稿态（已放弃 / 执行中 / 已完成）对勾退成中性色：那只是记录，不再是「将被清理」的承诺
            selected -> CheckBadge(
                modifier = Modifier.align(Alignment.BottomEnd).padding(BADGE_INSET),
                dimmed = !editable,
            )
        }
    }
}

/** 右下角选中对勾：primary 圆底 + 白 ✓（未选中不画角标，与 Ardot 帧一致）；[dimmed] = 只读态退成中性色。 */
@Composable
private fun CheckBadge(modifier: Modifier = Modifier, dimmed: Boolean = false) {
    val badgeColor = if (dimmed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary
    Box(
        modifier = modifier
            .size(CHECK_BADGE_SIZE)
            .clip(CircleShape)
            .background(badgeColor),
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
