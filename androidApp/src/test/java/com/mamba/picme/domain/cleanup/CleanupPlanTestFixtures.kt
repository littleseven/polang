package com.mamba.picme.domain.cleanup

import com.mamba.picme.domain.organize.OrganizeItem

/** 测试基准钟点（与 [InMemoryCleanupPlanRepository] 盖完成时间的默认值对齐）。 */
internal const val NOW = InMemoryCleanupPlanRepository.COMPLETED_AT

/** prepareDraft / openPlan 生成的新方案 id（协调器 newId 注入）。 */
internal const val NEW_PLAN_ID = "new-plan"

/** 默认媒体库快照：a–e 都在库。 */
internal val DEFAULT_LIBRARY = setOf("a", "b", "c", "d", "e")

/** 默认整理快照：一组完全重复（a=30 是 keeper，b=10 默认勾选）。 */
internal val DUPLICATES = listOf(dup("a", size = 30), dup("b", size = 10))

private const val DAY_MILLIS = 24L * 60 * 60 * 1000
private const val AGE_DAYS = 400L
private const val BYTES_PER_INDEX = 10L
private const val EXACT_GROUP_SIZE = 2
private const val MEBIBYTE = 1024L * 1024L
private const val LARGE_PHOTO_BYTES = 30L * MEBIBYTE
private const val LARGE_PHOTO_PIXEL_AREA = 60_000_000L

/**
 * 单组方案（STALE_SCREENSHOT 类目），勾选集 = 全体成员；字节 = 10 × (序号 + 1)。
 * [approvedAt] 默认 null = 没批准过；手搭 APPROVED / EXECUTING / 中途停止的 CANCELLED 方案时要给凭据。
 */
internal fun draft(
    id: String,
    uris: List<String> = listOf("a", "b"),
    selected: Set<String> = uris.toSet(),
    executed: List<String> = emptyList(),
    status: CleanupPlanStatus = CleanupPlanStatus.DRAFT,
    approvedAt: Long? = null,
): CleanupPlan = CleanupPlan(
    id = id,
    createdAt = NOW,
    groups = listOf(
        CleanupPlanGroup(
            category = CleanupCategory.STALE_SCREENSHOT,
            sourceApp = null,
            members = uris.mapIndexed { index, uri ->
                CleanupPlanMember(
                    uri = uri,
                    sizeBytes = BYTES_PER_INDEX * (index + 1),
                    captureDate = 0L,
                    keeper = false,
                )
            },
            preselectedUris = selected,
        ),
    ),
    selectedUris = selected,
    executedUris = executed,
    status = status,
    approvedAt = approvedAt,
)

/** 精确重复组 m1 成员。 */
internal fun dup(name: String, size: Long): OrganizeItem = item(name, size, path = "DCIM/Camera", exact = "m1")

/** App 转存（微信）照片：默认进「App 转存」组且预选。 */
internal fun wx(name: String): OrganizeItem = item(name, size = 7, path = "Pictures/WeChat/$name.jpg")

/** 大文件照片：只列出不预选（可手动勾选）——「加选」的候选从这里来。 */
internal fun big(name: String): OrganizeItem =
    item(name, size = LARGE_PHOTO_BYTES, path = "DCIM/Camera", pixelArea = LARGE_PHOTO_PIXEL_AREA)

private fun item(name: String, size: Long, path: String, exact: String? = null, pixelArea: Long? = null): OrganizeItem = OrganizeItem(
    uri = name,
    isVideo = false,
    captureDate = NOW - AGE_DAYS * DAY_MILLIS,
    sizeBytes = size,
    relativePath = path,
    ocrText = null,
    pixelArea = pixelArea,
    labels = null,
    hasFace = false,
    aestheticScore = null,
    faceQualityScore = null,
    exactDupGroupSize = if (exact != null) EXACT_GROUP_SIZE else 0,
    exactDupGroupKey = exact,
)
