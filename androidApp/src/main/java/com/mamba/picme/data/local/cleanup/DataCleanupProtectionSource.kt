package com.mamba.picme.data.local.cleanup

import com.mamba.picme.data.local.dao.PersonDao
import com.mamba.picme.domain.cleanup.CleanupProtectionSource
import com.mamba.picme.domain.cleanup.NamedOrSelfPersonUris
import com.mamba.picme.domain.organize.CleanupProtections
import com.mamba.picme.domain.swipe.SwipeKeepHistory
import com.mamba.picme.domain.swipe.SwipeKeepHistoryStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

/**
 * [CleanupProtectionSource] 生产实现：KEEP 抑制历史（DataStore stringSet）+ 已命名 / 「我」人物聚类成员
 * （Room persons ⋈ media_assets）两路合并；过期的 KEEP 条目在 [buildProtections] 统一裁掉
 * （TTL 由 [SwipeKeepHistory] 定义）。`userKeptUris` 由去重结果页的内存态提供，这里恒空。
 */
class DataCleanupProtectionSource(
    private val keepHistory: SwipeKeepHistoryStore,
    private val personUris: NamedOrSelfPersonUris,
    private val ioDispatcher: CoroutineDispatcher,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : CleanupProtectionSource {

    override fun observeProtections(): Flow<CleanupProtections> = combine(
        keepHistory.observe(),
        personUris.observeUris(),
    ) { entries, protected ->
        buildProtections(entries, protected.toSet(), clock())
    }
        .flowOn(ioDispatcher)
        .distinctUntilChanged()

    override suspend fun snapshot(): CleanupProtections = withContext(ioDispatcher) {
        buildProtections(keepHistory.load(), personUris.loadUris().toSet(), clock())
    }

    companion object {
        /** 过期的 KEEP 条目在这里裁掉（TTL 由 [SwipeKeepHistory] 统一定义）。 */
        fun buildProtections(
            keepEntries: Set<String>,
            protectedPersonUris: Set<String>,
            now: Long,
        ): CleanupProtections = CleanupProtections(
            keepSuppressedUris = SwipeKeepHistory.activeUris(SwipeKeepHistory.activeEntries(keepEntries, now)),
            protectedPersonUris = protectedPersonUris,
        )
    }
}

/** PersonDao 的窄适配（只暴露两个查询，数据源不依赖整个 DAO）。 */
class PersonDaoNamedOrSelfUris(private val dao: PersonDao) : NamedOrSelfPersonUris {
    override fun observeUris(): Flow<List<String>> = dao.observeNamedOrSelfPersonUris()

    override suspend fun loadUris(): List<String> = dao.getNamedOrSelfPersonUris()
}
