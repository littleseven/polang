package com.mamba.picme.domain.cleanup

import com.mamba.picme.domain.trash.TrashBackend

/**
 * 清理协调器 / 方案页 ViewModel 测试共用的媒体库替身：`library` = 现存（未回收）uri；
 * 静默直写与系统确认放行都从这里移除。系统弹窗由测试扮演——读控制器的 `pendingRequest` 后调
 * `onTrashResult`，放行前先 [systemAllows]。
 */
internal class FakeCleanupTrashBackend(val library: MutableSet<String>) : TrashBackend {
    val silentBatches = mutableListOf<List<String>>()

    /** 静默回收是否可用（用户开关开 + MANAGE_MEDIA）；false 时 [trySilentTrash] 回 null。 */
    var silentAvailable: Boolean = true

    override val isSupported: Boolean = true

    override suspend fun canSilentTrash(): Boolean = silentAvailable

    override suspend fun trySilentTrash(uris: List<String>): List<String>? {
        if (!silentAvailable) return null
        silentBatches += uris
        library.removeAll(uris.toSet())
        return uris
    }

    override fun buildTrashToken(uris: List<String>): Any = "trash-token"

    override fun buildRestoreToken(uris: List<String>): Any = "restore-token"

    override fun queryExisting(uris: List<String>): List<String> = uris.filter { uri -> uri in library }

    /** 系统确认弹窗放行：这些 uri 离开媒体库。 */
    fun systemAllows(uris: List<String>) {
        library.removeAll(uris.toSet())
    }

    /** consent 控制器专用视图：静默永远不可用（生产 `silentTrashEnabled = { false }`）。 */
    val consentView: TrashBackend = object : TrashBackend by this {
        override suspend fun canSilentTrash(): Boolean = false
        override suspend fun trySilentTrash(uris: List<String>): List<String>? = null
    }
}
