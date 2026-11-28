package com.mamba.picme.domain.organize

import com.mamba.picme.domain.dedup.DedupContentType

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
    /** 是否计入 Hero 总量（LARGE_PHOTO 恒 false；VISUAL_DUP 无可预选簇时为 false）。 */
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
 * 整理首页 v3 的清理建议（spec《2026-11-28-organize-home-redesign-design》§6.1）：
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

        /** 截图 / 文档的视觉组只列出不预选（去重 2.0 `autoPreselected` 语义）。 */
        private val LISTED_ONLY_CONTENT_TYPES = setOf(
            DedupContentType.SCREENSHOT,
            DedupContentType.DOCUMENT,
        )

        /**
         * 「只收照片」契约在入口单点成立：一切视频（含录屏）在此过滤，
         * 对五行（含重复两行）一律生效，各行函数不再各自判 `isVideo`。
         *
         * 「同一媒体只算一次」同样在入口单点成立：hub 查询（`observeOrganizeRows`）无 DISTINCT 且
         * `media_assets.uri` 非唯一索引，同一 uri 可出现两行——不去重则每行函数双计、Hero 翻倍。
         * 保留首次出现，与 OrganizeSourceViewModel / OrganizeCategoryViewModel 的 `distinctBy` 同规则。
         */
        fun of(items: List<OrganizeItem>, now: Long): CleanupSuggestions {
            val photos = items
                .distinctBy { item -> item.uri }
                .filter { item -> !item.isVideo }
            val consumed = HashSet<String>()
            val rows = listOf(
                exactDuplicatesRow(photos, consumed),
                visualDuplicatesRow(photos, consumed),
                staleScreenshotRow(photos, consumed, now),
                appNoiseRow(photos, consumed),
                largePhotoRow(photos, consumed),
            ).filterNotNull()
            return CleanupSuggestions(
                rows = rows,
                totalBytes = rows.filter { row -> row.preselected }.sumOf { row -> row.bytes },
            )
        }

        /** 完全重复：同 MD5 组，每组扣一张 keeper（组内字节最大者，同 board 口径）。 */
        private fun exactDuplicatesRow(
            photos: List<OrganizeItem>,
            consumed: MutableSet<String>,
        ): CleanupSuggestion? {
            val groups = photos
                .filter { item -> item.exactDupGroupKey != null }
                .groupBy { item -> item.exactDupGroupKey }
            val bytes = groups.values.sumOf { group ->
                group.sumOf { item -> item.sizeBytes } - group.maxOf { item -> item.sizeBytes }
            }
            return buildRow(
                kind = CleanupSuggestionKind.EXACT_DUP,
                count = groups.size,
                members = groups.values.flatten(),
                bytes = bytes,
                potentialBytes = bytes,
                target = CleanupSuggestionTarget.DedupSheet,
                consumed = consumed,
            )
        }

        /**
         * 视觉重复：pHash 簇。精确组成员已归完全重复行，这里只看簇内其余成员；
         * 簇内已有精确成员时 keeper 由完全重复行扣过，不再多扣。
         * `bytes` 只累计可预选簇；仅列出簇（全截图 / 全文档）的潜在量只进 `potentialBytes`。
         */
        private fun visualDuplicatesRow(
            photos: List<OrganizeItem>,
            consumed: MutableSet<String>,
        ): CleanupSuggestion? {
            val clusters = photos
                .filter { item -> item.exactDupGroupKey == null && item.similarDupGroupKey != null }
                .groupBy { item -> item.similarDupGroupKey }
            if (clusters.isEmpty()) return null
            val clustersWithExactMember: Set<String?> = photos
                .filter { item -> item.exactDupGroupKey != null && item.similarDupGroupKey != null }
                .map { item -> item.similarDupGroupKey }
                .toSet()
            var bytes = 0L
            var potentialBytes = 0L
            clusters.values.forEach { cluster ->
                val keeper = if (cluster.first().similarDupGroupKey in clustersWithExactMember) {
                    0L
                } else {
                    cluster.maxOf { item -> item.sizeBytes }
                }
                val reclaim = cluster.sumOf { item -> item.sizeBytes } - keeper
                potentialBytes += reclaim
                val listedOnly = cluster.all { item -> item.dedupContentType() in LISTED_ONLY_CONTENT_TYPES }
                if (!listedOnly) bytes += reclaim
            }
            return buildRow(
                kind = CleanupSuggestionKind.VISUAL_DUP,
                count = clusters.size,
                members = clusters.values.flatten(),
                bytes = bytes,
                potentialBytes = potentialBytes,
                target = CleanupSuggestionTarget.DedupSheet,
                consumed = consumed,
            )
        }

        /**
         * 过期截图：与 [StorageStory] 建议行同一规则（≥365 天、剔除保护档；仅照片由 [of] 保证），
         * 并跳过已被重复行取走的项。
         */
        private fun staleScreenshotRow(
            photos: List<OrganizeItem>,
            consumed: MutableSet<String>,
            now: Long,
        ): CleanupSuggestion? {
            val members = photos.filter { item ->
                item.uri !in consumed &&
                    appSourceOf(item.relativePath) == AppSource.SCREENSHOTS &&
                    item.captureDate > 0L &&
                    now - item.captureDate >= StorageStory.STALE_SCREENSHOT_AGE_MS &&
                    !screenshotImportanceOf(item).isProtectedTier
            }
            val bytes = members.sumOf { item -> item.sizeBytes }
            return buildRow(
                kind = CleanupSuggestionKind.STALE_SCREENSHOT,
                count = members.size,
                members = members,
                bytes = bytes,
                potentialBytes = bytes,
                target = CleanupSuggestionTarget.Category(OrganizeCategory.SCREEN_CONTENT),
                consumed = consumed,
            )
        }

        /** App 转存：低价值 IM 来源的照片，剔除收藏项。 */
        private fun appNoiseRow(
            photos: List<OrganizeItem>,
            consumed: MutableSet<String>,
        ): CleanupSuggestion? {
            val members = photos.filter { item ->
                item.uri !in consumed &&
                    !item.isFavorite &&
                    appSourceOf(item.relativePath).defaultTier == SourceTier.LOW_VALUE
            }
            val bytes = members.sumOf { item -> item.sizeBytes }
            val row = buildRow(
                kind = CleanupSuggestionKind.APP_NOISE,
                count = members.size,
                members = members,
                bytes = bytes,
                potentialBytes = bytes,
                target = CleanupSuggestionTarget.SourceList,
                consumed = consumed,
            )
            return row?.copy(
                sources = members
                    .map { item -> appSourceOf(item.relativePath) }
                    .distinct()
                    .sortedBy { source -> source.ordinal },
            )
        }

        /** 大文件照片：只列出、不预选（spec：大文件引导用户自己看）；`potentialBytes` = 该类合计。 */
        private fun largePhotoRow(
            photos: List<OrganizeItem>,
            consumed: MutableSet<String>,
        ): CleanupSuggestion? {
            val members = photos.filter { item -> item.uri !in consumed && isLargePhoto(item) }
            return buildRow(
                kind = CleanupSuggestionKind.LARGE_PHOTO,
                count = members.size,
                members = members,
                bytes = 0L,
                potentialBytes = members.sumOf { item -> item.sizeBytes },
                target = CleanupSuggestionTarget.Category(OrganizeCategory.LARGE_FILES),
                consumed = consumed,
            )
        }

        /**
         * 空成员 → 不出行；否则占用成员并取封面（按 uri 排序取首张，稳定序防缩略图闪换）。
         * 预选规则随行种类固定：大文件照片恒仅列出；视觉重复有可预选簇才预选；其余恒预选。
         */
        private fun buildRow(
            kind: CleanupSuggestionKind,
            count: Int,
            members: List<OrganizeItem>,
            bytes: Long,
            potentialBytes: Long,
            target: CleanupSuggestionTarget,
            consumed: MutableSet<String>,
        ): CleanupSuggestion? {
            if (members.isEmpty()) return null
            consumed += members.map { item -> item.uri }
            val preselected = when (kind) {
                CleanupSuggestionKind.LARGE_PHOTO -> false
                CleanupSuggestionKind.VISUAL_DUP -> bytes > 0L
                CleanupSuggestionKind.EXACT_DUP,
                CleanupSuggestionKind.STALE_SCREENSHOT,
                CleanupSuggestionKind.APP_NOISE,
                -> true
            }
            return CleanupSuggestion(
                kind = kind,
                count = count,
                bytes = bytes,
                potentialBytes = potentialBytes,
                preselected = preselected,
                coverUri = members.minByOrNull { item -> item.uri }?.uri,
                target = target,
            )
        }
    }
}
