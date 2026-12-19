package com.mamba.picme.domain.organize

/**
 * 清理建议行种类。声明序 = 把握度降序（对齐 Agent 清理 spec §7 的建议清单序），
 * 与该 spec 的 CleanupCategory 一一对应。
 */
enum class CleanupSuggestionKind { EXACT_DUP, VISUAL_DUP, STALE_SCREENSHOT, APP_NOISE, LARGE_PHOTO }

/** 清理建议行的点击去向（沿用现有可达路径，不新开导航）。 */
sealed interface CleanupSuggestionTarget {
    /** 去重配置底部弹层（尺度 / 保留规则 / 开始扫描）。 */
    data object DedupSheet : CleanupSuggestionTarget

    data class Category(val category: OrganizeCategory) : CleanupSuggestionTarget

    /** 展开完整来源列表（空间卡内的 hub 内展开形态）。 */
    data object SourceList : CleanupSuggestionTarget
}

/** 一行清理建议。 */
data class CleanupSuggestion(
    val kind: CleanupSuggestionKind,
    /** 组数（重复两类）或张数（其余三类）。 */
    val count: Int,
    /** 计入 Hero 的字节：预选行 = 可释放量；未预选行 = 0。 */
    val bytes: Long,
    /** 行展示用数值：该行全部成员的潜在可释放量（含仅列出的簇 / 张）。 */
    val potentialBytes: Long,
    /** 是否计入 Hero 总量（LARGE_PHOTO 恒 false；VISUAL_DUP / APP_NOISE 无可预选成员时为 false）。 */
    val preselected: Boolean,
    val coverUri: String?,
    val target: CleanupSuggestionTarget,
    /** APP_NOISE 行涉及的来源（副文「来自微信等」）；其余行为空。 */
    val sources: List<AppSource> = emptyList(),
) {
    /**
     * 行显示数值：预选行显示计入 Hero 的可释放量（= [bytes]），仅列出（未预选）行显示潜在量
     * （= [potentialBytes]）。Hero = 预选行显示值之和，故列表与 Hero 逐行对账。
     */
    val displayBytes: Long get() = if (preselected) bytes else potentialBytes
}

/**
 * 整理首页的清理建议：
 * Hero 主数字与清理建议列表的唯一数据源。只收冗余、只收照片（在 [of] 入口单点过滤）——
 * 低质量两类与一切视频（含录屏）不进建议；同一 uri 的重复行同样在 [of] 入口去重；
 * 一个媒体最多进一行（按把握度先到先得）。
 * 纯函数，`now` 注入保证测试确定性。
 */
data class CleanupSuggestions(
    val rows: List<CleanupSuggestion>,
    /** 预选行字节和 = Hero「可安全清理」。 */
    val totalBytes: Long,
) {
    companion object {
        val EMPTY = CleanupSuggestions(rows = emptyList(), totalBytes = 0L)

        /**
         * 「只收照片」「同一媒体只算一次」在 [CleanupCandidateGrouper.group] 入口单点成立。
         * [protections] 由调用方按当前快照注入（首页管线与清理方案同一来源），保证 Hero 与方案对账。
         */
        fun of(
            items: List<OrganizeItem>,
            now: Long,
            protections: CleanupProtections = CleanupProtections.NONE,
        ): CleanupSuggestions = summarize(CleanupCandidateGrouper.group(items, now, protections))

        private fun summarize(groups: List<CleanupCandidateGroup>): CleanupSuggestions {
            val rows = CleanupSuggestionKind.entries
                .mapNotNull { kind -> summarizeRow(kind, groups.filter { group -> group.kind == kind }) }
            return CleanupSuggestions(
                rows = rows,
                totalBytes = rows.filter { row -> row.preselected }.sumOf { row -> row.bytes },
            )
        }

        private fun summarizeRow(
            kind: CleanupSuggestionKind,
            groups: List<CleanupCandidateGroup>,
        ): CleanupSuggestion? {
            if (groups.isEmpty()) return null
            val members = groups.flatMap { group -> group.members }
            if (members.isEmpty()) return null
            val bytes = groups.sumOf { group -> group.preselectedBytes }
            val row = CleanupSuggestion(
                kind = kind,
                count = if (kind == CleanupSuggestionKind.EXACT_DUP || kind == CleanupSuggestionKind.VISUAL_DUP) {
                    groups.size
                } else {
                    members.size
                },
                bytes = bytes,
                potentialBytes = groups.sumOf { group -> group.potentialBytes },
                preselected = when (kind) {
                    CleanupSuggestionKind.LARGE_PHOTO -> false
                    CleanupSuggestionKind.VISUAL_DUP,
                    CleanupSuggestionKind.APP_NOISE,
                    -> bytes > 0L
                    else -> true
                },
                coverUri = members.minByOrNull { member -> member.uri }?.uri,
                target = when (kind) {
                    CleanupSuggestionKind.EXACT_DUP,
                    CleanupSuggestionKind.VISUAL_DUP,
                    -> CleanupSuggestionTarget.DedupSheet
                    CleanupSuggestionKind.STALE_SCREENSHOT ->
                        CleanupSuggestionTarget.Category(OrganizeCategory.SCREEN_CONTENT)
                    CleanupSuggestionKind.APP_NOISE -> CleanupSuggestionTarget.SourceList
                    CleanupSuggestionKind.LARGE_PHOTO ->
                        CleanupSuggestionTarget.Category(OrganizeCategory.LARGE_FILES)
                },
            )
            return if (kind == CleanupSuggestionKind.APP_NOISE) {
                row.copy(sources = groups.mapNotNull { group -> group.source })
            } else {
                row
            }
        }
    }
}
