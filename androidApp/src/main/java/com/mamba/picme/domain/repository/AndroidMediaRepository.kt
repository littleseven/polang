package com.mamba.picme.domain.repository

import android.content.IntentSender
import kotlinx.coroutines.flow.StateFlow

/**
 * Android 侧 [MediaRepository] 扩展接口。
 *
 * 单条恢复性删除的 IntentSender 通路是 Android 10 (API 29)
 * RecoverableSecurityException 专有机制，无法进入 shared commonMain 接口，
 * 由本接口承载；实现类为 data 层的 MediaRepositoryImpl。
 */
interface AndroidMediaRepository : MediaRepository {

    /**
     * 获取 Android 10 (API 29) 的单条恢复性删除 IntentSender
     */
    fun getPendingRecoverableIntentSender(): IntentSender?

    /**
     * 清除 Android 10 的恢复性删除状态
     */
    fun clearPendingRecoverable()

    /** 记录媒体在查看器被打开（整理中心 v2 价值保护「用户互动」信号）。 */
    suspend fun markMediaViewed(uri: String)

    /**
     * id → uri 统一解析真源（2026-12-08 媒体库重建韧性）：DAO 直查（正/负 id 均可），
     * 未命中且为合成负 id 时回退 `MediaRepositoryImpl.syntheticMediaUri` 反推 MediaStore
     * content uri + `isSystemMediaLive` 探活（含 IS_TRASHED）——Room 行被清/重建后
     * 句柄里的 id 仍能还原真实媒体引用；真已删除文件返回 null。
     * HTML 卡 media://、OpenUI 卡、分享等 id→uri 消费方统一走这里，不再各自只查 Room。
     */
    suspend fun resolveMediaUri(id: Long): String?

    /**
     * 本进程内已成功删除（回收站 Trashed / 永久删除）的媒体 uri 累积集（单调只增）。
     * 供持有静态 uri 快照的消费方（OpenUI 卡 PhotoGrid / 翻页全集预解析）失效剔除——
     * 否则 chat 预览上滑删除后卡内缩略图黑洞（Coil 缓存被清、uri 已回收，
     * 静态快照不失效）。
     */
    val deletedMediaUris: StateFlow<Set<String>>
}
