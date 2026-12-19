package com.mamba.picme.features.gallery.dedup

import androidx.annotation.StringRes
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mamba.picme.R
import com.mamba.picme.domain.organize.CleanupSuggestion
import com.mamba.picme.domain.organize.CleanupSuggestionKind
import com.mamba.picme.domain.organize.CleanupSuggestionTarget
import com.mamba.picme.domain.organize.CleanupSuggestions
import com.mamba.picme.features.gallery.organize.OrganizeHubTokens
import com.mamba.picme.features.gallery.organize.appSourceLabelRes
import com.mamba.picme.features.gallery.organize.organizeSecondaryText

/** Hero 主数字字阶。 */
private val HERO_NUMBER_SIZE = 36.sp

/** 拼贴最多取几张建议代表图。 */
private const val COLLAGE_SIZE = 3

/**
 * 拼贴画布尺寸（宽 × 高）与单图外框尺寸（外框 68 = 图 64 + 两侧各 2dp 描边）。
 * 画布 = 最后槽位偏移 + 外框：宽 108 = 40 + 68，高 78 = 10 + 68——再小后帧就溢进卡内边距。
 */
private val COLLAGE_WIDTH = 108.dp
private val COLLAGE_HEIGHT = 78.dp
private val COLLAGE_FRAME_SIZE = 68.dp

/** 拼贴各槽位相对画布左上角的偏移：后 / 中 / 前。 */
private val COLLAGE_OFFSETS = listOf(40.dp to 10.dp, 20.dp to 5.dp, 0.dp to 0.dp)

/** 「让 AI 整理」主按钮打开方案期间的小转圈尺寸。 */
private val AI_BUTTON_PROGRESS_SIZE = 16.dp

/**
 * Hero（整理首页）：可安全清理 + 大数字 + 信任副文 + 建议代表图拼贴；
 * AI 与手动清理并列；AI 不可见时手动按钮独占通栏，[aiCleanupOpening] 期间 AI 按钮转圈且忽略点击。
 */
@Composable
internal fun OrganizeHubHero(
    suggestions: CleanupSuggestions,
    showAiButton: Boolean = false,
    onStartAiCleanup: () -> Unit = {},
    aiCleanupOpening: Boolean = false,
    onQuickTidy: () -> Unit = {},
) {
    OrganizeHubCard(contentPadding = OrganizeHubTokens.cardPadding) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.org_cleanup_safe_label),
                    style = organizeCaptionStyle(),
                    color = organizeSecondaryText(),
                )
                if (suggestions.totalBytes > 0L) {
                    Text(
                        text = formatBytes(suggestions.totalBytes),
                        style = TextStyle(
                            fontSize = HERO_NUMBER_SIZE,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = stringResource(R.string.org_cleanup_trust),
                        style = MaterialTheme.typography.bodySmall,
                        color = organizeSecondaryText(),
                    )
                } else {
                    Text(
                        text = stringResource(R.string.org_cleanup_empty),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            val coverUris = suggestions.rows
                .mapNotNull { row -> row.coverUri }
                .distinct()
                .take(COLLAGE_SIZE)
            if (coverUris.isNotEmpty()) {
                CleanupCollage(coverUris = coverUris)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (showAiButton) {
                OrganizeHubAiButton(
                    onStartAiCleanup = onStartAiCleanup,
                    opening = aiCleanupOpening,
                    modifier = Modifier.weight(1f),
                )
            }
            OutlinedButton(
                onClick = onQuickTidy,
                modifier = Modifier.weight(1f).height(44.dp),
                shape = RoundedCornerShape(22.dp),
            ) {
                Text(
                    text = stringResource(R.string.org_manual_cleanup_cta),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * AI 主按钮「让 AI 整理」：44dp 圆角 22 primary；无可清理内容不渲染（由调用方决定）。
 * [opening] = 正在打开方案（openPlan 读全量媒体行要 1–3 s）：文案换成 16dp 转圈，点击忽略，不让按钮看起来没反应。
 */
@Composable
private fun OrganizeHubAiButton(onStartAiCleanup: () -> Unit, opening: Boolean, modifier: Modifier = Modifier) {
    Button(
        onClick = { if (!opening) onStartAiCleanup() },
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp),
        shape = RoundedCornerShape(22.dp),
    ) {
        if (opening) {
            CircularProgressIndicator(
                modifier = Modifier.size(AI_BUTTON_PROGRESS_SIZE),
                color = MaterialTheme.colorScheme.onPrimary,
                strokeWidth = 2.dp,
            )
        } else {
            Text(
                text = stringResource(R.string.org_ai_cleanup_cta),
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onPrimary,
            )
        }
    }
}

/** 建议代表图叠放拼贴：后图在下、前图在上；每张带 2dp 卡底色外框，叠放处自然留缝。 */
@Composable
private fun CleanupCollage(coverUris: List<String>) {
    val frameColor = MaterialTheme.colorScheme.surfaceContainer
    Box(modifier = Modifier.size(COLLAGE_WIDTH, COLLAGE_HEIGHT)) {
        // 不足三张时靠前摆放：1 张 = 前位，2 张 = 中位 + 前位
        val firstSlot = COLLAGE_SIZE - coverUris.size
        coverUris.forEachIndexed { index, uri ->
            val slot = COLLAGE_OFFSETS[firstSlot + index]
            Box(
                modifier = Modifier
                    .offset(x = slot.first, y = slot.second)
                    .size(COLLAGE_FRAME_SIZE)
                    .border(2.dp, frameColor, RoundedCornerShape(13.dp))
                    .padding(2.dp),
            ) {
                OrganizeCoverImage(
                    uri = uri,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(12.dp)),
                )
            }
        }
    }
}

/**
 * 清理建议列表：按把握度排序的缩略图行；零行不渲染。
 * [showPlanLink] = 区块头右侧「方案详情 ›」（AI 清理入口开启时）；[aiCleanupOpening] 期间忽略点击。
 */
@Composable
internal fun CleanupSuggestionsSection(
    suggestions: CleanupSuggestions,
    onOpenTarget: (CleanupSuggestionTarget) -> Unit,
    showPlanLink: Boolean = false,
    onOpenPlan: (CleanupSuggestionKind?) -> Unit = { _ -> },
    aiCleanupOpening: Boolean = false,
) {
    if (suggestions.rows.isEmpty()) return
    // 「方案详情 ›」= 整份方案（类目 null）；入口开启才出；打开方案期间保留文字但忽略点击（与主按钮同一把锁）
    val openPlan: (() -> Unit)? = if (showPlanLink) {
        { if (!aiCleanupOpening) onOpenPlan(null) }
    } else {
        null
    }
    // 建议行：入口开启时点哪行进只含这一类的方案页（与主按钮共用一把锁）；关闭时走逐类旧去向
    val rowOpener = remember(showPlanLink, onOpenTarget, onOpenPlan) {
        suggestionRowOpener(aiEntryEnabled = showPlanLink, onOpenTarget = onOpenTarget, onOpenPlan = onOpenPlan)
    }
    Column(verticalArrangement = Arrangement.spacedBy(OrganizeHubTokens.headerGap)) {
        OrganizeHubSectionHeader(
            title = stringResource(R.string.org_suggest_title),
            actionLabel = if (showPlanLink) stringResource(R.string.org_plan_details) else null,
            onAction = openPlan,
        )
        OrganizeHubCard {
            suggestions.rows.forEachIndexed { index, suggestion ->
                if (index > 0) {
                    OrganizeHubHairline()
                }
                SuggestionRow(
                    suggestion = suggestion,
                    onClick = { if (!showPlanLink || !aiCleanupOpening) rowOpener(suggestion) },
                )
            }
        }
    }
}

@Composable
private fun SuggestionRow(suggestion: CleanupSuggestion, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 12.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OrganizeCoverImage(
            uri = suggestion.coverUri,
            modifier = Modifier
                .size(56.dp, 44.dp)
                .clip(RoundedCornerShape(8.dp)),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = stringResource(cleanupCategoryLabelRes(suggestion.kind)),
                style = organizeItemTitleStyle(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = suggestionSubtitle(suggestion),
                style = MaterialTheme.typography.bodySmall,
                color = organizeSecondaryText(),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            // 预选行显示计入 Hero 的可释放量（displayBytes = bytes），仅列出（未预选）行显示潜在量
            // （displayBytes = potentialBytes）：Hero = 预选行显示值之和，列表与 Hero 逐行对账
            text = formatBytes(suggestion.displayBytes),
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
            // 「仅列出」行（如大文件照片）数值用次级色：不计入 Hero
            color = if (suggestion.preselected) {
                MaterialTheme.colorScheme.primary
            } else {
                organizeSecondaryText()
            },
        )
    }
}

/** 清理类目 → 文案（首页清理建议行与 AI 清理方案页分组头共用）。 */
@StringRes
internal fun cleanupCategoryLabelRes(kind: CleanupSuggestionKind): Int = when (kind) {
    CleanupSuggestionKind.EXACT_DUP -> R.string.org_suggest_exact_dup
    CleanupSuggestionKind.VISUAL_DUP -> R.string.org_suggest_visual_dup
    CleanupSuggestionKind.STALE_SCREENSHOT -> R.string.org_suggest_stale
    CleanupSuggestionKind.APP_NOISE -> R.string.org_suggest_app_noise
    CleanupSuggestionKind.LARGE_PHOTO -> R.string.org_suggest_large_photo
}

@Composable
private fun suggestionSubtitle(suggestion: CleanupSuggestion): String = when (suggestion.kind) {
    CleanupSuggestionKind.EXACT_DUP,
    CleanupSuggestionKind.VISUAL_DUP,
    -> pluralStringResource(
        R.plurals.org_suggest_sub_groups, suggestion.count, suggestion.count,
    )

    CleanupSuggestionKind.STALE_SCREENSHOT -> pluralStringResource(
        R.plurals.org_suggest_sub_years, suggestion.count, suggestion.count,
    )

    // 来源名先在 map（inline lambda）里解析再 join：joinToString 的 transform 不是 @Composable 上下文，
    // 编译器拒绝在其中调用 stringResource
    CleanupSuggestionKind.APP_NOISE -> {
        val sourceNames = suggestion.sources
            .map { source -> stringResource(appSourceLabelRes(source)) }
            .joinToString(" / ")
        pluralStringResource(
            R.plurals.org_suggest_sub_source,
            suggestion.count,
            suggestion.count,
            sourceNames,
        )
    }

    CleanupSuggestionKind.LARGE_PHOTO -> pluralStringResource(
        R.plurals.org_suggest_sub_large, suggestion.count, suggestion.count,
    )
}
