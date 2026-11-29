package com.mamba.picme.domain.organize

/**
 * 清理方案面的保护信号（Agent 清理 spec §15 D4）：能进「默认勾选」的成员必须先过这一层。
 * 纯数据，由数据层按当前快照装配；首页清理建议与 AI 清理方案共用，账天然一致。
 */
data class CleanupProtections(
    /** SwipeReview 里用户保留过的 uri（30 天抑制期内）——不进任何建议组的默认勾选。 */
    val keepSuppressedUris: Set<String> = emptySet(),
    /** 已命名人物 / 「我」人物聚类里的照片 uri。 */
    val protectedPersonUris: Set<String> = emptySet(),
    /** 用户在去重结果里手动改过保留项（`DedupGroup.userOverride`）的 uri——永不默认勾选。 */
    val userKeptUris: Set<String> = emptySet(),
) {
    /** 用户意图明确的保留：任何类目都不默认勾选。 */
    fun mustKeep(item: OrganizeItem): Boolean =
        item.uri in keepSuppressedUris || item.uri in userKeptUris

    /**
     * 类目相关的价值保护，只作用于 App 转存与过期截图两行（重复是客观冗余；大文件只列出）：
     * 收藏 ∨ 已命名/「我」人物聚类 ∨ 稀缺人物 ∨（有人脸聚类 ∧ 5 年以上老照片）。
     * 收藏、稀缺人物、老照片三条只看 [OrganizeItem] 自带信号，无注入数据也成立。
     */
    fun isProtected(item: OrganizeItem, kind: CleanupSuggestionKind, now: Long): Boolean {
        if (kind != CleanupSuggestionKind.APP_NOISE &&
            kind != CleanupSuggestionKind.STALE_SCREENSHOT
        ) {
            return false
        }
        if (mustKeep(item) || item.isFavorite || item.uri in protectedPersonUris) return true
        val clustered = item.personPhotoCount != null
        val scarcePerson = item.personPhotoCount != null &&
            item.personPhotoCount in 1..OrganizeThresholds.PERSON_SCARCE_MAX
        val oldPhotoWithCluster = clustered &&
            now - item.captureDate >= OrganizeThresholds.OLD_PHOTO_YEARS * OrganizeThresholds.YEAR_MILLIS
        return scarcePerson || oldPhotoWithCluster
    }

    companion object {
        val NONE = CleanupProtections()
    }
}
