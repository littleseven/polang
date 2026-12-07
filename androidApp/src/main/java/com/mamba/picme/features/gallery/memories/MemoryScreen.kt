package com.mamba.picme.features.gallery.memories

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.mamba.picme.R
import com.mamba.picme.core.designsystem.MemoryPageTokens
import com.mamba.picme.domain.memories.Memory
import com.mamba.picme.domain.memories.MemoryType

/** 分区类型：时光（hero 卡 + pager dots）/ 旅程（小卡横滑）；卡片形态随分区不同（Ardot memory/feed 297:7）。 */
private enum class MemorySectionKind { TIME, TRIP }

/** 分区枚举 → 展示模型（内部）：分区类型 + 标题资源 + 该分区故事列表。 */
private data class MemorySection(
    val kind: MemorySectionKind,
    val titleRes: Int,
    val memories: List<Memory>,
)

/** 按类型分区：时光（ON_THIS_DAY + RECENT_HIGHLIGHTS + PAST_HIGHLIGHTS）→ 旅程（CITY）；空分区剔除。 */
private fun buildSections(memories: List<Memory>): List<MemorySection> = listOf(
    MemorySection(
        MemorySectionKind.TIME,
        R.string.memory_section_time,
        memories.filter { memory ->
            memory.type == MemoryType.ON_THIS_DAY ||
                memory.type == MemoryType.RECENT_HIGHLIGHTS ||
                memory.type == MemoryType.PAST_HIGHLIGHTS
        },
    ),
    MemorySection(
        MemorySectionKind.TRIP,
        R.string.memory_section_journey,
        memories.filter { memory -> memory.type == MemoryType.CITY },
    ),
).filter { section -> section.memories.isNotEmpty() }

/**
 * 故事融合页 feed（`MemoriesHomeRoute` 的内容区，2026-12-05 晚三轮 Ardot `memory/feed` 297:7）：
 * 顶栏由宿主统一渲染，本页画分区 feed——时光分区 = 全出血 hero（屏宽 × heroCardHeight，无圆角，
 * 底部渐变蒙层）横滑吸附 + 居中 pager dots（>1 张时，无分区标题），旅程分区 = 分区头（标题 +
 * 右侧「全部」）+ trip 卡横滑（贴边无 inset、蒙层）——+ 末尾人物 section（[peopleSection]
 * slot，宿主在有人物时挂 `PersonSection` 双列网格）→ 合影 section（[groupPhotosSection] slot，
 * 宿主在有合影组合时挂 `GroupPhotoSection` 双列网格）→ 整页空态（三内容皆空时）；
 * 长按卡片弹隐藏确认。悬浮底 bar 与 snackbar 由宿主持有。
 * PERSON 类型故事的 feed 分区已于 2026-12-05 随融合改版下线（生成器保留）。
 */
@Suppress("LongMethod") // 待重构：分区 feed / 隐藏弹窗可抽子组合函数
@Composable
fun MemoryScreen(
    memoriesViewModel: MemoriesViewModel,
    onNavigateToMemoryDetail: (String) -> Unit,
    /** 旅程分区头「全部」→ 全部旅程列表页。 */
    onViewAllTrips: () -> Unit,
    /** 人物 section slot（融合页 feed 末尾分区）；null = 不渲染（无人物时）。 */
    peopleSection: (@Composable () -> Unit)? = null,
    /** 合影 section slot（人物分区之后）；null = 不渲染（无合影组合时）。 */
    groupPhotosSection: (@Composable () -> Unit)? = null,
) {
    val memories by memoriesViewModel.memories.collectAsStateWithLifecycle()
    var pendingHide by remember { mutableStateOf<Memory?>(null) }

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        val sections = remember(memories) { buildSections(memories) }
        if (sections.isEmpty() && peopleSection == null && groupPhotosSection == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(R.string.memory_empty_page),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 96.dp), // 底 bar 悬浮遮挡预留
            ) {
                items(sections, key = { section -> section.titleRes }) { section ->
                    when (section.kind) {
                        MemorySectionKind.TIME -> TimeSectionRow(
                            section = section,
                            onMemoryClick = { memory -> onNavigateToMemoryDetail(memory.id) },
                            onMemoryLongClick = { memory -> pendingHide = memory },
                        )
                        MemorySectionKind.TRIP -> TripSectionRow(
                            section = section,
                            onMemoryClick = { memory -> onNavigateToMemoryDetail(memory.id) },
                            onMemoryLongClick = { memory -> pendingHide = memory },
                            onViewAllClick = onViewAllTrips,
                        )
                    }
                }
                if (peopleSection != null) {
                    item(key = "people_section") { peopleSection() }
                }
                if (groupPhotosSection != null) {
                    item(key = "group_photos_section") { groupPhotosSection() }
                }
            }
        }

        // 隐藏确认弹窗（从旧 MemoriesCarousel 平移，文案键不变）
        pendingHide?.let { memory ->
            AlertDialog(
                onDismissRequest = { pendingHide = null },
                title = { Text(stringResource(R.string.memory_hide)) },
                text = { Text(stringResource(R.string.memory_hide_confirm)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pendingHide = null
                            memoriesViewModel.hideMemory(memory.id)
                        },
                    ) {
                        Text(stringResource(R.string.memory_hide))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingHide = null }) {
                        Text(stringResource(R.string.memory_hide_cancel))
                    }
                },
            )
        }
    }
}

/** 分区头（Ardot `sec_header`）：标题 17sp SemiBold 居左 +「全部」12sp 居右（两侧 16）。 */
@Composable
private fun MemorySectionHeader(
    titleRes: Int,
    onViewAllClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MemoryPageTokens.sectionHorizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(titleRes),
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
}

/**
 * 时光分区（Ardot `sec_time`，2026-12-05 晚三轮：无分区标题）：全出血 hero 卡横滑
 * （宽=屏宽、无 contentPadding、吸附翻页）→（gap 8）→ pager dots 居中
 * （>1 张时：激活 24×4 主色胶囊 / 未激活 8×4 灰条，gap 6）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TimeSectionRow(
    section: MemorySection,
    onMemoryClick: (Memory) -> Unit,
    onMemoryLongClick: (Memory) -> Unit,
) {
    Column {
        val listState = rememberLazyListState()
        LazyRow(
            state = listState,
            horizontalArrangement = Arrangement.spacedBy(MemoryPageTokens.cardSpacing),
            flingBehavior = rememberSnapFlingBehavior(lazyListState = listState),
        ) {
            items(section.memories, key = { memory -> memory.id }) { memory ->
                MemoryHeroCard(
                    memory = memory,
                    onClick = { onMemoryClick(memory) },
                    onLongClick = { onMemoryLongClick(memory) },
                    modifier = Modifier.fillParentMaxWidth(),
                )
            }
        }
        if (section.memories.size > 1) {
            val activeIndex by remember {
                derivedStateOf { listState.firstVisibleItemIndex.coerceAtMost(section.memories.lastIndex) }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = MemoryPageTokens.sectionHeaderGapTime),
                horizontalArrangement = Arrangement.spacedBy(
                    MemoryPageTokens.dotSpacing,
                    Alignment.CenterHorizontally,
                ),
            ) {
                section.memories.forEachIndexed { index, _ ->
                    val active = index == activeIndex
                    Box(
                        modifier = Modifier
                            .width(if (active) MemoryPageTokens.dotActiveWidth else MemoryPageTokens.dotWidth)
                            .height(MemoryPageTokens.dotHeight)
                            .clip(RoundedCornerShape(MemoryPageTokens.dotCornerRadius))
                            .background(
                                if (active) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                                },
                            ),
                    )
                }
            }
        }
    }
}

/** 旅程分区（Ardot `sec_trip`）：分区头（标题 +「全部」）→（gap 10）→ trip 卡横滑（贴边无 inset，gap 4）。 */
@Composable
private fun TripSectionRow(
    section: MemorySection,
    onMemoryClick: (Memory) -> Unit,
    onMemoryLongClick: (Memory) -> Unit,
    onViewAllClick: () -> Unit,
) {
    Column(modifier = Modifier.padding(top = MemoryPageTokens.sectionTopSpacing)) {
        MemorySectionHeader(titleRes = section.titleRes, onViewAllClick = onViewAllClick)
        Spacer(modifier = Modifier.height(MemoryPageTokens.sectionHeaderGap))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(MemoryPageTokens.tripCardSpacing),
        ) {
            items(section.memories, key = { memory -> memory.id }) { memory ->
                MemoryTripCard(
                    memory = memory,
                    onClick = { onMemoryClick(memory) },
                    onLongClick = { onMemoryLongClick(memory) },
                )
            }
        }
    }
}

/** 卡片封面图（Coil size 512、crossfade(false) 防 recycled bitmap 红线）。 */
@Composable
private fun MemoryCardImage(coverUri: String?, modifier: Modifier = Modifier) {
    val placeholder = ColorPainter(MaterialTheme.colorScheme.surface)
    AsyncImage(
        model = ImageRequest.Builder(LocalContext.current)
            .data(coverUri)
            .size(512)
            .crossfade(false)
            .build(),
        contentDescription = null,
        modifier = modifier,
        contentScale = ContentScale.Crop,
        placeholder = placeholder,
        error = placeholder,
    )
}

/** 卡上标题文字样式：白色 SemiBold + 1px 60% 黑投影（Ardot t_title/t_shadow 双层，叠加在渐变蒙层上）。 */
@Composable
private fun cardTitleStyle(fontSizeSp: Int) = LocalTextStyle.current.copy(
    fontSize = fontSizeSp.sp,
    fontWeight = FontWeight.SemiBold,
    color = Color.White,
    shadow = Shadow(color = Color.Black.copy(alpha = 0.6f), offset = Offset(1f, 1f), blurRadius = 0f),
)

/** 卡底渐变蒙层（Ardot `scrim`：线性渐变 顶部透明 → 底部黑，hero 72% / trip 70%）。 */
private fun Modifier.cardScrim(height: androidx.compose.ui.unit.Dp, endAlpha: Float): Modifier = this
    .fillMaxWidth()
    .height(height)
    .background(
        androidx.compose.ui.graphics.Brush.verticalGradient(
            colors = listOf(Color.Transparent, Color.Black.copy(alpha = endAlpha)),
        ),
    )

/**
 * 时光 hero 卡（Ardot `hero_time`，2026-12-05 晚三轮）：宽=屏宽全出血（调用方给定宽，
 * feed 内为 LazyRow fillParentMaxWidth）× heroCardHeight，无圆角；底部渐变蒙层（heroScrimHeight，
 * 黑 0→72%）+ 左下 26sp SemiBold 标题（带投影）+ 12sp 副行（起始 20 / 底 18，行距 7）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MemoryHeroCard(
    memory: Memory,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val title = memoryTitle(memory)
    val subtitle = memorySubtitle(memory)
    Box(
        modifier = modifier
            .height(MemoryPageTokens.heroCardHeight)
            .clip(RoundedCornerShape(MemoryPageTokens.heroCardCornerRadius))
            .background(MaterialTheme.colorScheme.surface)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .semantics { contentDescription = "$title · $subtitle" },
    ) {
        MemoryCardImage(coverUri = memory.coverUri, modifier = Modifier.fillMaxSize())
        Box(modifier = Modifier.align(Alignment.BottomStart).cardScrim(MemoryPageTokens.heroScrimHeight, 0.72f))
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(
                    start = MemoryPageTokens.heroTextStart,
                    bottom = MemoryPageTokens.heroTextBottom,
                ),
            verticalArrangement = Arrangement.spacedBy(MemoryPageTokens.heroTextGap),
        ) {
            Text(text = title, style = cardTitleStyle(26), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text = subtitle,
                color = Color.White,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 旅程小卡（Ardot `card_trip`，2026-12-05 晚三轮）：默认 194×110 r8（feed 横滑，尺寸由
 * token 经默认 modifier 给出；全部旅程网格页传 fillMaxWidth 自适应格宽）；底部渐变蒙层
 * （tripScrimHeight，黑 0→70%）+ 左下 22sp SemiBold 标题（带投影）+ 11sp 副行（起始 12 / 底 12，行距 6）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MemoryTripCard(
    memory: Memory,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
        .width(MemoryPageTokens.tripCardWidth)
        .height(MemoryPageTokens.tripCardHeight),
) {
    val title = memoryTitle(memory)
    val subtitle = memorySubtitle(memory)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(MemoryPageTokens.tripCardCornerRadius))
            .background(MaterialTheme.colorScheme.surface)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .semantics { contentDescription = "$title · $subtitle" },
    ) {
        MemoryCardImage(coverUri = memory.coverUri, modifier = Modifier.fillMaxSize())
        Box(modifier = Modifier.align(Alignment.BottomStart).cardScrim(MemoryPageTokens.tripScrimHeight, 0.70f))
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(
                    start = MemoryPageTokens.tripTextStart,
                    bottom = MemoryPageTokens.tripTextBottom,
                ),
            verticalArrangement = Arrangement.spacedBy(MemoryPageTokens.tripTextGap),
        ) {
            Text(text = title, style = cardTitleStyle(22), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text = subtitle,
                color = Color.White,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
