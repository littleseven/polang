package com.mamba.picme.domain.person

/** 合影人脸归属行（`face_embeddings` 的两列轻量投影；全列含 2KB BLOB，禁止全量读取）。 */
data class GroupPhotoFaceRow(val mediaId: Long, val personId: Long)

/** 合影封面候选媒体投影（id / uri / captureDate / aestheticScore 四列）。 */
data class GroupPhotoMediaInfo(val id: Long, val uri: String, val captureDate: Long, val aestheticScore: Float?)

/** 组合成员展示模型（domain 自持有，不依赖 data 层 PersonEntity）。 */
data class GroupPhotoMember(val personId: Long, val name: String?, val isSelf: Boolean, val faceCount: Int)

/**
 * 一个合影组合 = 人物集合完全相同（≥2 人、无集合外人物）的照片集。
 * 动态派生不落库：全量重聚类后未命名人物 personId 漂移不影响正确性。
 */
data class GroupPhotoCombo(
    /** 升序成员 id，组合 key。 */
    val memberIds: List<Long>,
    /** 展示序：是我 > 已命名 > faceCount 降序 > personId 升序。 */
    val members: List<GroupPhotoMember>,
    /** 只计库中仍存活的媒体行。 */
    val photoCount: Int,
    val coverUri: String?,
    val latestCaptureDate: Long,
)

object GroupPhotoCombos {

    /** 照片 → 人物集合（去重、升序）→ 按集合分组；集合 ≥2 人才保留。 */
    fun groupMediaByCombo(rows: List<GroupPhotoFaceRow>): Map<List<Long>, List<Long>> =
        rows.groupBy { it.mediaId }
            .mapValues { (_, faces) -> faces.map { it.personId }.distinct().sorted() }
            .filterValues { it.size >= 2 }
            .entries
            .groupBy({ it.value }, { it.key })

    fun buildCombos(
        grouped: Map<List<Long>, List<Long>>,
        persons: Map<Long, GroupPhotoMember>,
        media: List<GroupPhotoMediaInfo>,
    ): List<GroupPhotoCombo> {
        val mediaById = media.associateBy { it.id }
        return grouped.mapNotNull { (memberIds, mediaIds) ->
            // 已删媒体（投影缺失）不计入；全部缺失的组合整体剔除
            val alive = mediaIds.distinct().mapNotNull { mediaById[it] }
            if (alive.isEmpty()) return@mapNotNull null
            val cover = alive.sortedWith(
                compareByDescending<GroupPhotoMediaInfo> { it.aestheticScore != null }
                    .thenByDescending { it.aestheticScore ?: 0f }
                    .thenByDescending { it.captureDate }
            ).first()
            GroupPhotoCombo(
                memberIds = memberIds,
                members = memberIds.map { id ->
                    persons[id] ?: GroupPhotoMember(personId = id, name = null, isSelf = false, faceCount = 0)
                }.sortedWith(
                    compareByDescending<GroupPhotoMember> { it.isSelf }
                        .thenByDescending { !it.name.isNullOrBlank() }
                        .thenByDescending { it.faceCount }
                        .thenBy { it.personId }
                ),
                photoCount = alive.size,
                coverUri = cover.uri,
                latestCaptureDate = alive.maxOf { it.captureDate },
            )
        }.sortedWith(
            compareByDescending<GroupPhotoCombo> { it.photoCount }
                .thenByDescending { it.latestCaptureDate }
        )
    }
}
