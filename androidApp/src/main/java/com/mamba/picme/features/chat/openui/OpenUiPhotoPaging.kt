package com.mamba.picme.features.chat.openui

import com.mamba.picme.data.local.HandleLookup
import com.mamba.picme.domain.chat.openui.OpenUiContract
import com.mamba.picme.domain.chat.openui.ScanPhotoEntry
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json

/**
 * 分页 id 集选择：卡内 ids 打头（首屏保持模型选图不变），全集补余——
 * 仅当全集更大且卡内 ids 全部属于全集时才分页，否则回退卡内 ids。
 */
internal fun pagedPhotoIdsOf(cardIds: List<Long>, fullIds: List<Long>): List<Long> {
    if (cardIds.isEmpty()) return emptyList()
    if (fullIds.size <= cardIds.size) return cardIds
    val cardSet = cardIds.toSet()
    val fullSet = fullIds.toSet()
    if (!cardIds.all { it in fullSet }) return cardIds
    return cardIds + fullIds.filterNot { it in cardSet }
}

/** PhotoGrid 卡内分页的一页：序号（0 起）/总页数/本页照片 id。 */
internal data class PhotoPage(val index: Int, val count: Int, val ids: List<Long>)

/** 分页纯逻辑：每页大小 = 原卡内张数（12/9），全量命中集按同页大小切片。
 *  页码越界钳到合法区间；空集/非法 pageSize 返回 null（调用方不渲染分页条）。 */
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

private val photoPagingJson = Json { ignoreUnknownKeys = true }

/** 只取照片 id（mediaType 缺省按 PHOTO；视频条目不混入 PhotoGrid 分页）。 */
private fun parsePhotoIdsOnly(payload: String?): List<Long> {
    payload ?: return emptyList()
    val entries = runCatching { photoPagingJson.decodeFromString<List<ScanPhotoEntry>>(payload) }
        .getOrElse { error ->
            if (error is CancellationException) throw error
            return emptyList()
        }
    return entries.filter { it.mediaType == null || it.mediaType == "PHOTO" }.map { it.id }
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
        parsePhotoIdsOnly(payload)
    }
    return (fullIds + projectedIds).distinct()
}
