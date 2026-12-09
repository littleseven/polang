package com.mamba.picme.features.chat.openui

import com.mamba.picme.data.local.HandleLookup
import com.mamba.picme.domain.chat.openui.OpenUiContract

/** PhotoGrid 卡内分页的一页：序号（0 起）/总页数/本页照片 id。 */
internal data class PhotoPage(val index: Int, val count: Int, val ids: List<Long>)

/**
 * 分页纯逻辑：每页大小 = 原卡内张数（12/9），全量命中集按同页大小切片。
 * 页码越界钳到合法区间；空集/非法 pageSize 返回 null（调用方不渲染分页条）。
 */
internal fun photoPageOf(allIds: List<Long>, pageSize: Int, page: Int): PhotoPage? {
    if (pageSize <= 0 || allIds.isEmpty()) return null
    val count = (allIds.size + pageSize - 1) / pageSize
    val clamped = page.coerceIn(0, count - 1)
    return PhotoPage(
        index = clamped,
        count = count,
        ids = allIds.drop(clamped * pageSize).take(pageSize),
    )
}

/**
 * 卡级全量照片 id 清单（与 [resolveCardFullPhotoUris] 同取数口径，只取 id 不解析 uri）：
 * handle payload 原始 entries（完整搜索结果，60 cap 只在投影层）+ 投影 id 回退，保序去重。
 * 供 PhotoGrid 卡内分页浏览全量（而不是只有卡内 12 张）。
 */
internal suspend fun resolveCardFullPhotoIds(
    handleLookup: HandleLookup,
    programText: String,
    projectedIds: List<Long>,
): List<Long> {
    val fullIds = extractScanPhotoHandleIds(programText).flatMap { handleId ->
        val payload = runCatching { handleLookup.payloadOf(OpenUiContract.DOMAIN_SCAN, handleId) }
            .getOrNull()
        parseScanPhotoIds(payload) ?: emptyList()
    }
    return (fullIds + projectedIds).distinct()
}
