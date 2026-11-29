package com.mamba.picme.domain.cleanup

import com.mamba.picme.domain.organize.CleanupProtections
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** 「已命名 / 我」人物聚类成员 uri 的读取口（由 PersonDao 适配，见 data/local/cleanup/）。 */
interface NamedOrSelfPersonUris {
    fun observeUris(): Flow<List<String>>
    suspend fun loadUris(): List<String>
}

/**
 * 清理方案面保护信号（[CleanupProtections]）的数据源（Agent 清理 spec §15 D4）：
 * SwipeReview 的 KEEP 抑制历史 + 已命名 / 「我」人物聚类。
 * 整理首页 hub 的清理建议与 AI 清理方案生成都从同一个源取值——同一处计算，账天然一致；
 * 任何路径都不得绕过它自算保护集。
 */
interface CleanupProtectionSource {
    /** KEEP 历史 / 人物任一变化即重发（同值不重发）；每次发射按当时钟点裁剪过期 KEEP 条目。 */
    fun observeProtections(): Flow<CleanupProtections>

    /** 当前快照（方案生成等一次性读取）。 */
    suspend fun snapshot(): CleanupProtections

    companion object {
        /** 测试 / 无保护数据时的空源。 */
        val NONE: CleanupProtectionSource = object : CleanupProtectionSource {
            override fun observeProtections(): Flow<CleanupProtections> = flowOf(CleanupProtections.NONE)
            override suspend fun snapshot(): CleanupProtections = CleanupProtections.NONE
        }
    }
}
