package com.mamba.picme.features.chat.openui

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * OpenUI Image 组件渲染期解析到的照片（spec《openui-image-component-design》D4）。
 * uri 只在端侧存在——不进 program、不进 handle payload、不回灌 LLM（[PRIVACY]）。
 */
data class OpenUiPhoto(
    val uri: String,
    val faceFocusY: Float?,
    /** 照片真实宽高比（宽/高，MediaStore 元数据；null=取不到 → 渲染层回落 4:3）。
     *  aspect prop 缺省时渲染层按它定框（宽 sanity 界 [0.3, 3.0]），竖屏图不再被横框拦腰。 */
    val aspectRatio: Float? = null,
)

/** 默认空删除集：未接线删除事件的实现（调试画廊/占位接缝）共享的永不发射实例。 */
private val EMPTY_DELETED_MEDIA_URIS: StateFlow<Set<String>> = MutableStateFlow(emptySet())

/**
 * OpenUI Image 组件 photoId → 端侧媒体解析接缝（DI 显式注入，Agent First §2.1）。
 * 实现 = AppContainer 内 `AndroidMediaRepository.getMediaById` 双通道：Room 正 id 直查
 * DAO；未索引系统媒体的负 synthetic id 经 allMedia 合并流反查（2026-10-25 修复，此前
 * 直查 DAO 致负 id 恒 null）。解析不到（已删除/未索引）→ null，渲染层落占位（半信任
 * 输入防御，不炸整卡）。
 *
 * [deletedMediaUris] = 本进程已成功删除（回收站/永久）的媒体 uri 累积集：持有静态
 * uri 快照的消费方（PhotoGrid 网格 / 卡 host 翻页全集预解析）据此失效剔除已删项——
 * 2026-11-28 修复：chat 预览上滑删除后 OpenUI 卡缩略图黑洞（静态快照不失效 +
 * Coil 缓存被清 → 死 uri 渲染成空格）。非抽象成员，默认空集（无删除事件）。
 *
 * ⚠️ 本接口刻意不用 `fun interface`：带默认 getter 的属性会让 Kotlin 给 SAM lambda
 * 代理类合成 `<get-deletedMediaUris>`（JVM 合法但 D8 无法 dex 的方法名，真机
 * dexBuilderDebug 失败实证），因此实现方一律写 object 表达式，禁 SAM lambda。
 */
interface OpenUiPhotoResolver {
    suspend fun resolve(photoId: Long): OpenUiPhoto?

    /** 已删除媒体 uri 累积集（单调只增）；默认空集 = 无失效事件。 */
    val deletedMediaUris: StateFlow<Set<String>>
        get() = EMPTY_DELETED_MEDIA_URIS
}

/** [resolveAllUrisInOrder] 并发上限：会话全量照片实测可达 ~300 张，裸 launch 扇出会瞬间打满解析通道；8 在批量吞吐与 DAO 压力间取平衡。 */
private const val SESSION_PHOTO_RESOLVE_PARALLELISM = 8

/**
 * 批量解析照片 id → uri 列表（有界并行，2026-11-11 性能收口）：
 * `resolveAllProgressively` 并行模式 + Semaphore 限界的整批形态——结果顺序与 [ids]
 * 对齐（索引槽位），解析失败（null，已删除/未索引）跳过，mapNotNull 语义不变。
 * 替代 OpenUiCardHost 会话照片的串行 `mapNotNull { resolve(it)?.uri }`：~300 张
 * 串行在扫描负载下秒级白付，用户不点照片也全量执行（PhotoGrid 串行灰格同病灶）。
 *
 * 聚合前必须 [joinAll]：coroutineScope block 的返回表达式在 block 同步完成时即求值，
 * launch 的子协程此时仍排队在调度器上未执行（2026-11-27 真机实证：非 immediate
 * Main 调度器下 slots 恒空，函数恒返回空列表）。
 */
internal suspend fun OpenUiPhotoResolver.resolveAllUrisInOrder(ids: List<Long>): List<String> = coroutineScope {
    val slots = arrayOfNulls<OpenUiPhoto?>(ids.size)
    val gate = Semaphore(SESSION_PHOTO_RESOLVE_PARALLELISM)
    val jobs = ids.mapIndexed { index, photoId ->
        launch {
            gate.withPermit { slots[index] = resolve(photoId) }
        }
    }
    jobs.joinAll()
    slots.filterNotNull().map { photo -> photo.uri }
}

/**
 * PhotoGrid 展示 id 集过滤（JVM 可测的纯函数）：
 * - 已解析且 uri 命中 [deletedUris]（已删除）→ 剔除，网格重排不留黑洞；
 * - 已解析未命中 → 保留；
 * - 未解析：首批渐进加载中（[resolveDone]=false）→ 保留（落占位格，加载完自然填补）；
 *   加载结束后（[resolveDone]=true）仍无解析 → 剔除（删除/未索引死格不留占位黑洞）。
 */
internal fun filterLiveGridIds(
    ids: List<Long>,
    resolved: Map<Long, OpenUiPhoto>,
    deletedUris: Set<String>,
    resolveDone: Boolean,
): List<Long> = ids.filter { id ->
    val photo = resolved[id]
    when {
        photo != null -> photo.uri !in deletedUris
        else -> !resolveDone
    }
}
