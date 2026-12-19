package com.mamba.picme.domain.organize

import com.mamba.picme.domain.dedup.DedupContentType

/** 清理候选成员（组内一张照片）。 */
data class CleanupMember(
    val uri: String,
    val sizeBytes: Long,
    val captureDate: Long,
) {
    companion object {
        fun of(item: OrganizeItem): CleanupMember =
            CleanupMember(uri = item.uri, sizeBytes = item.sizeBytes, captureDate = item.captureDate)
    }
}

/**
 * 清理建议行的成员级分组：一个重复组 / 视觉簇，或非重复类目下同来源与目录角色（App 转存）/ 整类的一批成员。
 * 首页的清理建议行与 AI 清理方案都由它派生——同一次分组，Hero 数字与方案账逐行对得上。
 */
data class CleanupCandidateGroup(
    val kind: CleanupSuggestionKind,
    /** App 转存按来源分组；其余为 null。 */
    val source: AppSource?,
    /** 全体成员，含 keeper 与受保护成员。 */
    val members: List<CleanupMember>,
    /** 保留的那一张（重复两类）；其余为 null。 */
    val keeperUri: String?,
    /** 默认勾选的删除候选；keeper、用户明确保留的成员永不入选。 */
    val preselectedUris: Set<String>,
    /**
     * 用户明确保留（`CleanupProtections.mustKeep`）的非 keeper 成员：重复类目与大文件类目里它们仍留在组内
     * 供展示（大文件组本就只列出），但既不预选也不允许被重新勾选（删除红线）。
     * 过期截图 / App 转存两类的受保护成员在分组时整张剔除、不进成员，此集合自然为空。
     */
    val mustKeepUris: Set<String> = emptySet(),
    val origin: AppOrigin? = null,
) {
    /** 是否建议删除：大文件照片只列出。 */
    val suggested: Boolean get() = kind != CleanupSuggestionKind.LARGE_PHOTO

    /** 计入「可安全清理」的字节 = 预选成员字节和。 */
    val preselectedBytes: Long =
        members.filter { member -> member.uri in preselectedUris }.sumOf { member -> member.sizeBytes }

    /** 潜在可释放量：扣 keeper 后的全组字节（大文件 = 全组字节）。 */
    val potentialBytes: Long =
        members.sumOf { member -> member.sizeBytes } -
            members.filter { member -> member.uri == keeperUri }.sumOf { member -> member.sizeBytes }
}

/** 成员级分组的唯一实现；首页行（[CleanupSuggestions.of]）与清理方案（`CleanupPlanBuilder`）共用。 */
object CleanupCandidateGrouper {

    /** 截图 / 文档的视觉组只列出不预选（去重 2.0 `autoPreselected` 语义）。 */
    private val LISTED_ONLY_CONTENT_TYPES = setOf(
        DedupContentType.SCREENSHOT,
        DedupContentType.DOCUMENT,
    )
    private val SIZE_THEN_URI = compareBy<OrganizeItem> { item -> item.sizeBytes }.thenBy { item -> item.uri }
    private val KEEPER_ORDER = compareBy<OrganizeItem> { item ->
        if (resolvedSourceOf(item).origin == AppOrigin.SENT_COPY) 0 else 1
    }.then(SIZE_THEN_URI)

    /**
     * 「只收照片」「同一媒体只算一次」在入口单点成立（视频在此过滤，同 uri 保留首次出现）；
     * 一个媒体最多进一组（按把握度先到先得，`consumed` 占位）。`now` 注入保证测试确定性。
     */
    fun group(
        items: List<OrganizeItem>,
        now: Long,
        protections: CleanupProtections = CleanupProtections.NONE,
    ): List<CleanupCandidateGroup> {
        val photos = items
            .distinctBy { item -> item.uri }
            .filter { item -> !item.isVideo }
        val consumed = HashSet<String>()
        val groups = mutableListOf<CleanupCandidateGroup>()
        groups += duplicateGroups(CleanupSuggestionKind.EXACT_DUP, photos, consumed, protections)
        groups += visualDuplicateGroups(photos, consumed, protections)
        staleScreenshotGroup(photos, now, protections, consumed)?.let(groups::add)
        groups += appNoiseGroups(photos, now, protections, consumed)
        largePhotoGroup(photos, protections, consumed)?.let(groups::add)
        return groups
    }

    private fun duplicateGroups(
        kind: CleanupSuggestionKind,
        photos: List<OrganizeItem>,
        consumed: MutableSet<String>,
        protections: CleanupProtections,
    ): List<CleanupCandidateGroup> = photos
        .filter { item -> item.exactDupGroupKey != null }
        .groupBy { item -> item.exactDupGroupKey }
        .values
        .map { group -> duplicateGroup(kind, group, consumed, protections) }

    /** 重复组：keeper = 字节最大者（并列取 uri 序稳定值）；用户明确保留的成员不进默认勾选，且标记为必须保留。 */
    private fun duplicateGroup(
        kind: CleanupSuggestionKind,
        items: List<OrganizeItem>,
        consumed: MutableSet<String>,
        protections: CleanupProtections,
    ): CleanupCandidateGroup {
        consumed += items.map { item -> item.uri }
        val keeper = items.maxWith(KEEPER_ORDER)
        val mustKeep = mustKeepUrisOf(items, keeper.uri, protections)
        val preselected = items
            .filter { item -> item.uri != keeper.uri && item.uri !in mustKeep }
            .mapTo(mutableSetOf()) { item -> item.uri }
        return CleanupCandidateGroup(
            kind = kind,
            source = null,
            members = items.map(CleanupMember::of),
            keeperUri = keeper.uri,
            preselectedUris = preselected,
            mustKeepUris = mustKeep,
        )
    }

    /**
     * 视觉重复：pHash 簇。精确组成员已归完全重复行，这里只看簇内其余成员；
     * 簇内已有精确成员时 keeper 由完全重复行扣过，不再多扣；全截图 / 全文档的簇只列出。
     */
    private fun visualDuplicateGroups(
        photos: List<OrganizeItem>,
        consumed: MutableSet<String>,
        protections: CleanupProtections,
    ): List<CleanupCandidateGroup> {
        val clusters = photos
            .filter { item -> item.exactDupGroupKey == null && item.similarDupGroupKey != null }
            .groupBy { item -> item.similarDupGroupKey }
        if (clusters.isEmpty()) return emptyList()
        val clustersWithExactMember = photos
            .filter { item -> item.exactDupGroupKey != null && item.similarDupGroupKey != null }
            .mapNotNull { item -> item.similarDupGroupKey }
            .toSet()
        return clusters.entries.map { (clusterKey, cluster) ->
            consumed += cluster.map { item -> item.uri }
            val keeper = if (clusterKey in clustersWithExactMember) null else cluster.maxWith(KEEPER_ORDER)
            val mustKeep = mustKeepUrisOf(cluster, keeper?.uri, protections)
            val listedOnly = cluster.all { item -> item.dedupContentType() in LISTED_ONLY_CONTENT_TYPES }
            val preselected = if (listedOnly) {
                emptySet()
            } else {
                cluster
                    .filter { item -> item.uri != keeper?.uri && item.uri !in mustKeep }
                    .mapTo(mutableSetOf()) { item -> item.uri }
            }
            CleanupCandidateGroup(
                kind = CleanupSuggestionKind.VISUAL_DUP,
                source = null,
                members = cluster.map(CleanupMember::of),
                keeperUri = keeper?.uri,
                preselectedUris = preselected,
                mustKeepUris = mustKeep,
            )
        }
    }

    /** 用户明确保留、又不是 keeper 的成员（keeper 本就永不勾选，不重复标记）。 */
    private fun mustKeepUrisOf(
        items: List<OrganizeItem>,
        keeperUri: String?,
        protections: CleanupProtections,
    ): Set<String> = items
        .filter { item -> item.uri != keeperUri && protections.mustKeep(item) }
        .mapTo(mutableSetOf()) { item -> item.uri }

    /** 过期截图：≥365 天、剔除保护档、剔除受保护成员；跳过已被重复行取走的项。 */
    private fun staleScreenshotGroup(
        photos: List<OrganizeItem>,
        now: Long,
        protections: CleanupProtections,
        consumed: MutableSet<String>,
    ): CleanupCandidateGroup? = plainGroup(
        kind = CleanupSuggestionKind.STALE_SCREENSHOT,
        members = photos.filter { item ->
            item.uri !in consumed &&
                appSourceOf(item.relativePath) == AppSource.SCREENSHOTS &&
                item.captureDate > 0L &&
                now - item.captureDate >= StorageStory.STALE_SCREENSHOT_AGE_MS &&
                !screenshotImportanceOf(item).isProtectedTier &&
                !protections.isProtected(item, CleanupSuggestionKind.STALE_SCREENSHOT, now)
        },
        source = null,
        protections = protections,
        consumed = consumed,
    )

    /** App 转存按来源与目录角色分桶；Saved、Unknown 与无原图 Sent 仅列出，接收图经过宽限期后才预选。 */
    private fun appNoiseGroups(
        photos: List<OrganizeItem>,
        now: Long,
        protections: CleanupProtections,
        consumed: MutableSet<String>,
    ): List<CleanupCandidateGroup> {
        val bySourceAndOrigin = photos
            .filter { item ->
                item.uri !in consumed &&
                    shouldListAppMedia(resolvedSourceOf(item)) &&
                    !protections.isProtected(item, CleanupSuggestionKind.APP_NOISE, now)
            }
            .groupBy { item ->
                val resolved = resolvedSourceOf(item)
                resolved.source to resolved.origin
            }
        return bySourceAndOrigin.entries
            .sortedWith(compareBy({ it.key.first.ordinal }, { it.key.second.ordinal }))
            .mapNotNull { (key, members) ->
                val (source, origin) = key
                plainGroup(
                    kind = CleanupSuggestionKind.APP_NOISE,
                    members = members,
                    source = source,
                    origin = origin,
                    preselectedUris = members
                        .filter { item -> shouldPreselectAppMedia(resolvedSourceOf(item), now, item.lastViewedAt) }
                        .mapTo(mutableSetOf()) { item -> item.uri },
                    protections = protections,
                    consumed = consumed,
                )
            }
    }

    /** 大文件照片：只列出、不预选；全组成员都占位。用户明确保留过的仍列出供参考，但标记为必须保留。 */
    private fun largePhotoGroup(
        photos: List<OrganizeItem>,
        protections: CleanupProtections,
        consumed: MutableSet<String>,
    ): CleanupCandidateGroup? = plainGroup(
        kind = CleanupSuggestionKind.LARGE_PHOTO,
        members = photos.filter { item -> item.uri !in consumed && isLargePhoto(item) },
        source = null,
        protections = protections,
        consumed = consumed,
    )

    /**
     * 非重复类目的组：成员全占位；调用方可传精确预选集，缺省时仅过期截图等非大文件类目全选。
     * 用户明确保留（[CleanupProtections.mustKeep]）的成员打上 `mustKeepUris`：过期截图 / App 转存在入口已把它们整张剔除，
     * 实际只有大文件组会带非空集合——留着不删、但方案页锁住不可勾选。
     */
    private fun plainGroup(
        kind: CleanupSuggestionKind,
        members: List<OrganizeItem>,
        source: AppSource?,
        origin: AppOrigin? = null,
        preselectedUris: Set<String>? = null,
        protections: CleanupProtections,
        consumed: MutableSet<String>,
    ): CleanupCandidateGroup? {
        if (members.isEmpty()) return null
        consumed += members.map { item -> item.uri }
        val preselected = preselectedUris ?: if (kind == CleanupSuggestionKind.LARGE_PHOTO) {
            emptySet()
        } else {
            members.mapTo(mutableSetOf()) { item -> item.uri }
        }
        return CleanupCandidateGroup(
            kind = kind,
            source = source,
            members = members.map(CleanupMember::of),
            keeperUri = null,
            preselectedUris = preselected,
            mustKeepUris = members.filter { item -> protections.mustKeep(item) }.mapTo(mutableSetOf()) { item -> item.uri },
            origin = origin,
        )
    }
}
