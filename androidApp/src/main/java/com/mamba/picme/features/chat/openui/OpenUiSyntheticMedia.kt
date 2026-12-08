package com.mamba.picme.features.chat.openui

/**
 * 负合成 id（`MediaRepositoryImpl.syntheticMediaId`：-(mediaStoreId*10+salt)，
 * PHOTO salt=1 / VIDEO salt=2）→ MediaStore content uri 反推。
 *
 * 句柄 payload（ScanPhotoEntry）持有的正是这种 id：媒体库重建/Room 行被清后，
 * Room 反查会全灭（PhotoGrid 消失、查看全部失效），但 id 本身已编码 mediaStoreId——
 * 直接反推 content uri 即可还原真实媒体引用，无需 Room 行在场，也不改变
 * payload「不含 uri/路径」的隐私口径（id 与 uri 数字段信息量等价）。
 */
internal fun syntheticMediaUri(photoId: Long): String? {
    if (photoId >= 0) return null
    val mediaStoreId = (-photoId) / 10
    if (mediaStoreId <= 0) return null
    return when ((-photoId) % 10) {
        1L -> "content://media/external/images/media/$mediaStoreId"
        2L -> "content://media/external/video/media/$mediaStoreId"
        else -> null
    }
}
