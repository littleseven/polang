package com.mamba.picme.domain.organize

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class CleanupSuggestionsTest {

    @Test
    fun `exact duplicates count groups and deduct one keeper per group`() {
        val result = suggestions(
            listOf(
                item("a", size = 30, exactGroupKey = "m1"),
                item("b", size = 20, exactGroupKey = "m1"),
                item("c", size = 10, exactGroupKey = "m1"),
            )
        )
        val row = result.rows.single()
        assertEquals(CleanupSuggestionKind.EXACT_DUP, row.kind)
        assertEquals(1, row.count)
        // 60 − 组内最大 30（keeper，与 board 的 DUPLICATES 口径一致）
        assertEquals(30L, row.bytes)
        assertEquals(30L, row.potentialBytes)
        assertTrue(row.preselected)
        assertEquals(CleanupSuggestionTarget.DedupSheet, row.target)
        assertEquals("content://media/external/a", row.coverUri)
        assertEquals(30L, result.totalBytes)
    }

    @Test
    fun `visual duplicates deduct a keeper per cluster`() {
        val result = suggestions(
            listOf(
                item("a", size = 30, similarGroupKey = "k"),
                item("b", size = 20, similarGroupKey = "k"),
                item("c", size = 10, similarGroupKey = "k"),
            )
        )
        assertEquals(CleanupSuggestionKind.VISUAL_DUP, result.rows.single().kind)
        assertEquals(1, result.rows.single().count)
        assertEquals(30L, result.rows.single().bytes)
        assertEquals(30L, result.rows.single().potentialBytes)
        assertEquals(30L, result.totalBytes)
    }

    @Test
    fun `visual cluster holding exact members keeps no extra keeper`() {
        val result = suggestions(
            listOf(
                item("a", size = 30, exactGroupKey = "m1", similarGroupKey = "k"),
                item("b", size = 20, exactGroupKey = "m1", similarGroupKey = "k"),
                item("d", size = 5, similarGroupKey = "k"),
            )
        )
        assertEquals(
            listOf(CleanupSuggestionKind.EXACT_DUP, CleanupSuggestionKind.VISUAL_DUP),
            result.rows.map { row -> row.kind },
        )
        // 精确行：50 − 30；视觉行只剩 d，keeper 已由精确行扣过
        assertEquals(20L, result.rows[0].bytes)
        assertEquals(5L, result.rows[1].bytes)
        assertEquals(25L, result.totalBytes)
    }

    @Test
    fun `screenshot visual clusters are listed but not preselected`() {
        val result = suggestions(
            listOf(
                item("a", size = 10, path = "Pictures/Screenshots/a.png", similarGroupKey = "k"),
                item("b", size = 8, path = "Pictures/Screenshots/b.png", similarGroupKey = "k"),
            )
        )
        val row = result.rows.single()
        assertEquals(CleanupSuggestionKind.VISUAL_DUP, row.kind)
        assertEquals(1, row.count)
        assertEquals(0L, row.bytes)
        // 仅列出仍有展示数值：18 − keeper 10
        assertEquals(8L, row.potentialBytes)
        assertFalse(row.preselected)
        // 仅列出的视觉行：显示值 = 潜在量（与 Hero 对账：Hero 只加预选行，此行贡献 0）
        assertEquals(8L, row.displayBytes)
        assertEquals(0L, result.totalBytes)
    }

    @Test
    fun `stale screenshots are photos over a year old and skip duplicates`() {
        val old = NOW - 400L * 24 * 3600 * 1000
        val fresh = suggestions(
            listOf(
                item("old", size = 10, path = "Pictures/Screenshots/old.png", captureDate = old),
                item("new", size = 10, path = "Pictures/Screenshots/new.png", captureDate = NOW),
            )
        )
        assertEquals(CleanupSuggestionKind.STALE_SCREENSHOT, fresh.rows.single().kind)
        assertEquals(1, fresh.rows.single().count)
        assertEquals(10L, fresh.rows.single().bytes)
        assertEquals(
            CleanupSuggestionTarget.Category(OrganizeCategory.SCREEN_CONTENT),
            fresh.rows.single().target,
        )
        // 同一张过期截图若在精确组里，归完全重复行，不再重复计数
        val duplicated = suggestions(
            listOf(
                item("old", size = 10, path = "Pictures/Screenshots/old.png", captureDate = old, exactGroupKey = "m1"),
                item("old-copy", size = 10, path = "Pictures/Screenshots/old.png", captureDate = old, exactGroupKey = "m1"),
            )
        )
        assertEquals(listOf(CleanupSuggestionKind.EXACT_DUP), duplicated.rows.map { row -> row.kind })
    }

    @Test
    fun `app noise keeps non favorite photos from low value sources only`() {
        val result = suggestions(
            listOf(
                item("im", size = 7, path = "Pictures/WeChat/im.jpg"),
                item("im-fav", size = 7, path = "Pictures/WeChat/fav.jpg", isFavorite = true),
                item("im-video", size = 7, path = "Pictures/WeChat/v.mp4", isVideo = true),
                item("cam", size = 7, path = "DCIM/Camera/c.jpg"),
            )
        )
        val row = result.rows.single()
        assertEquals(CleanupSuggestionKind.APP_NOISE, row.kind)
        assertEquals(1, row.count)
        assertEquals(7L, row.bytes)
        assertEquals(7L, row.potentialBytes)
        assertEquals(listOf(AppSource.WECHAT), row.sources)
        assertEquals(CleanupSuggestionTarget.SourceList, row.target)
    }

    @Test
    fun `large photos are listed but never preselected and videos never appear`() {
        val result = suggestions(
            listOf(
                item("big", size = 30_000_000L, pixelArea = 60_000_000L),
                item("big-video", size = 200_000_000L, isVideo = true),
            )
        )
        assertEquals(listOf(CleanupSuggestionKind.LARGE_PHOTO), result.rows.map { row -> row.kind })
        assertEquals(1, result.rows.single().count)
        assertEquals(0L, result.rows.single().bytes)
        assertEquals(30_000_000L, result.rows.single().potentialBytes)
        assertFalse(result.rows.single().preselected)
        assertEquals(0L, result.totalBytes)
    }

    @Test
    fun `rows are ordered by certainty and total is the sum of preselected rows`() {
        val old = NOW - 400L * 24 * 3600 * 1000
        val result = suggestions(
            listOf(
                item("im", size = 7, path = "Pictures/WeChat/im.jpg"),
                item("big", size = 30_000_000L, pixelArea = 60_000_000L),
                item("old", size = 10, path = "Pictures/Screenshots/old.png", captureDate = old),
                item("v-a", size = 30, similarGroupKey = "k"),
                item("v-b", size = 20, similarGroupKey = "k"),
                item("x", size = 30, exactGroupKey = "m1"),
                item("y", size = 20, exactGroupKey = "m1"),
            )
        )
        assertEquals(
            listOf(
                CleanupSuggestionKind.EXACT_DUP,
                CleanupSuggestionKind.VISUAL_DUP,
                CleanupSuggestionKind.STALE_SCREENSHOT,
                CleanupSuggestionKind.APP_NOISE,
                CleanupSuggestionKind.LARGE_PHOTO,
            ),
            result.rows.map { row -> row.kind },
        )
        assertEquals(20L + 20L + 10L + 7L, result.totalBytes)
    }

    @Test
    fun `each media belongs to at most one row`() {
        val result = suggestions(
            listOf(
                item("im-dup", size = 7, path = "Pictures/WeChat/a.jpg", exactGroupKey = "m1"),
                item("im-dup-copy", size = 7, path = "DCIM/Camera/a.jpg", exactGroupKey = "m1"),
            )
        )
        assertEquals(listOf(CleanupSuggestionKind.EXACT_DUP), result.rows.map { row -> row.kind })
    }

    @Test
    fun `empty library yields no suggestions`() {
        val result = suggestions(emptyList())
        assertTrue(result.rows.isEmpty())
        assertEquals(0L, result.totalBytes)
    }

    @Test
    fun `videos sharing duplicate keys produce no rows`() {
        val old = NOW - 400L * 24 * 3600 * 1000
        val result = suggestions(
            listOf(
                item("v-a", size = 30, isVideo = true, exactGroupKey = "m1"),
                item("v-b", size = 20, isVideo = true, exactGroupKey = "m1"),
                item("v-c", size = 10, isVideo = true, similarGroupKey = "k"),
                item("v-d", size = 5, isVideo = true, similarGroupKey = "k"),
                item("v-stale", size = 10, path = "Pictures/Screenshots/v.png", isVideo = true, captureDate = old),
                item("v-im", size = 7, path = "Pictures/WeChat/v.mp4", isVideo = true),
                item("v-big", size = 200_000_000L, pixelArea = 60_000_000L, isVideo = true),
            )
        )
        // 「只收照片」在 of() 入口单点成立：含录屏在内的一切视频不进任何一行，重复行亦然
        assertTrue(result.rows.isEmpty())
        assertEquals(0L, result.totalBytes)
    }

    @Test
    fun `mixed visual row counts listed-only clusters into potential bytes only`() {
        val result = suggestions(
            listOf(
                item("p-a", size = 30, similarGroupKey = "photos"),
                item("p-b", size = 20, similarGroupKey = "photos"),
                item("s-a", size = 10, path = "Pictures/Screenshots/a.png", similarGroupKey = "shots"),
                item("s-b", size = 8, path = "Pictures/Screenshots/b.png", similarGroupKey = "shots"),
            )
        )
        val row = result.rows.single()
        assertEquals(CleanupSuggestionKind.VISUAL_DUP, row.kind)
        assertEquals(2, row.count)
        // 可预选簇：50 − 30；仅列出的截图簇 18 − 10 只进展示数值
        assertEquals(20L, row.bytes)
        assertEquals(28L, row.potentialBytes)
        assertTrue(row.preselected)
        assertEquals("content://media/external/p-a", row.coverUri)
        assertEquals(20L, result.totalBytes)
    }

    @Test
    fun `screenshots without capture date never count as stale`() {
        val old = NOW - 400L * 24 * 3600 * 1000
        val result = suggestions(
            listOf(
                item("unknown", size = 10, path = "Pictures/Screenshots/unknown.png", captureDate = 0L),
                item("old", size = 4, path = "Pictures/Screenshots/old.png", captureDate = old),
            )
        )
        val row = result.rows.single()
        assertEquals(CleanupSuggestionKind.STALE_SCREENSHOT, row.kind)
        assertEquals(1, row.count)
        assertEquals(4L, row.bytes)
        assertEquals(4L, row.potentialBytes)
        assertEquals("content://media/external/old", row.coverUri)
    }

    @Test
    fun `document visual clusters are listed only`() {
        val result = suggestions(
            listOf(
                item("doc-a", size = 12, similarGroupKey = "docs").copy(labels = "receipt"),
                item("doc-b", size = 8, similarGroupKey = "docs").copy(labels = "receipt"),
            )
        )
        val row = result.rows.single()
        assertEquals(CleanupSuggestionKind.VISUAL_DUP, row.kind)
        assertEquals(1, row.count)
        assertEquals(0L, row.bytes)
        // 20 − keeper 12：只进展示数值
        assertEquals(8L, row.potentialBytes)
        assertFalse(row.preselected)
        assertEquals(0L, result.totalBytes)
    }

    @Test
    fun `preselected row displays the bytes counted in the hero`() {
        val result = suggestions(
            listOf(
                item("a", size = 30, exactGroupKey = "m1"),
                item("b", size = 20, exactGroupKey = "m1"),
                item("c", size = 10, exactGroupKey = "m1"),
            )
        )
        val row = result.rows.single()
        // 预选行：显示值 = 计入 Hero 的可释放量（60 − keeper 30；真机对账：Hero 与各行显示值之和必须相等）
        assertEquals(30L, row.displayBytes)
        assertEquals(row.bytes, row.displayBytes)
        assertEquals(row.displayBytes, result.totalBytes)
    }

    @Test
    fun `listed only row displays its potential bytes`() {
        val result = suggestions(
            listOf(item("big", size = 30_000_000L, pixelArea = 60_000_000L)),
        )
        val row = result.rows.single()
        // 仅列出行（大文件照片）：bytes = 0 不计入 Hero，仍显示潜在量供用户参考
        assertEquals(0L, row.bytes)
        assertEquals(30_000_000L, row.displayBytes)
        assertEquals(row.potentialBytes, row.displayBytes)
        assertEquals(0L, result.totalBytes)
    }

    @Test
    fun `mixed visual row displays bytes only so the hero reconciles with the list`() {
        val result = suggestions(
            listOf(
                item("p-a", size = 30, similarGroupKey = "photos"),
                item("p-b", size = 20, similarGroupKey = "photos"),
                item("s-a", size = 10, path = "Pictures/Screenshots/a.png", similarGroupKey = "shots"),
                item("s-b", size = 8, path = "Pictures/Screenshots/b.png", similarGroupKey = "shots"),
            )
        )
        val row = result.rows.single()
        // 真机缺陷：行显示 potentialBytes（含仅列出的截图簇）→ 四行之和 321.1 ≠ Hero 305.4。
        // 混合视觉行已预选 → 显示值 = bytes（20），不含仅列出簇的 8
        assertTrue(row.preselected)
        assertEquals(28L, row.potentialBytes)
        assertEquals(20L, row.displayBytes)
        assertEquals(row.bytes, row.displayBytes)
        assertEquals(row.displayBytes, result.totalBytes)
    }

    @Test
    fun `shuffled input yields identical rows`() {
        val old = NOW - 400L * 24 * 3600 * 1000
        val items = listOf(
            item("im", size = 7, path = "Pictures/WeChat/im.jpg"),
            item("big", size = 30_000_000L, pixelArea = 60_000_000L),
            item("old", size = 10, path = "Pictures/Screenshots/old.png", captureDate = old),
            item("v-a", size = 30, similarGroupKey = "k"),
            item("v-b", size = 20, similarGroupKey = "k"),
            item("s-a", size = 10, path = "Pictures/Screenshots/s.png", similarGroupKey = "shots"),
            item("s-b", size = 8, path = "Pictures/Screenshots/t.png", similarGroupKey = "shots"),
            item("x", size = 30, exactGroupKey = "m1"),
            item("y", size = 20, exactGroupKey = "m1"),
        )
        val reference = suggestions(items)
        // 基线：20（精确）+ 20（视觉可预选簇）+ 10（过期截图）+ 7（App 转存）
        assertEquals(57L, reference.totalBytes)
        repeat(SHUFFLE_ROUNDS) { round ->
            val shuffled = suggestions(items.shuffled(Random(round.toLong())))
            assertEquals(reference.rows, shuffled.rows)
            assertEquals(reference.totalBytes, shuffled.totalBytes)
        }
    }

    @Test
    fun `same uri appearing twice counts once and keeps the first occurrence`() {
        val old = NOW - 400L * 24 * 3600 * 1000
        val items = listOf(
            item("x", size = 30, exactGroupKey = "m1"),
            item("y", size = 20, exactGroupKey = "m1"),
            item("v-a", size = 30, similarGroupKey = "k"),
            item("v-b", size = 20, similarGroupKey = "k"),
            item("old", size = 10, path = "Pictures/Screenshots/old.png", captureDate = old),
            item("im", size = 7, path = "Pictures/WeChat/im.jpg"),
            item("big", size = 30_000_000L, pixelArea = 60_000_000L),
        )
        val single = suggestions(items)
        assertEquals(listOf(1, 1, 1, 1, 1), single.rows.map { row -> row.count })
        // media_assets.uri 非唯一索引且查询无 DISTINCT：同一 uri 的第二行（size 不同）会混进列表
        val duplicated = suggestions(
            items + listOf(
                item("x", size = 5, exactGroupKey = "m1"),
                item("v-a", size = 5, similarGroupKey = "k"),
                item("old", size = 5, path = "Pictures/Screenshots/old.png", captureDate = old),
                item("im", size = 5, path = "Pictures/WeChat/im.jpg"),
                item("big", size = 25_000_000L, pixelArea = 60_000_000L),
            )
        )
        // 行集与 Hero 总量同无重复时逐项相等：count 不翻倍、字节不双计；保留首次出现（非末次）的 size
        assertEquals(single.rows, duplicated.rows)
        assertEquals(single.totalBytes, duplicated.totalBytes)
        assertEquals(listOf(1, 1, 1, 1, 1), duplicated.rows.map { row -> row.count })
        // 基线自证：Hero = 精确 20 + 视觉 20 + 过期截图 10 + App 转存 7（大文件仅列出不计入）
        assertEquals(57L, duplicated.totalBytes)
    }

    private fun suggestions(items: List<OrganizeItem>): CleanupSuggestions =
        CleanupSuggestions.of(items, now = NOW)

    @Suppress("LongParameterList") // 测试夹具工厂：与 OrganizeItem 构造参数一一对应（未用到的可选信号走默认值），非生产 API
    private fun item(
        name: String,
        size: Long = 10L,
        path: String? = "DCIM/Camera",
        isVideo: Boolean = false,
        captureDate: Long = NOW,
        isFavorite: Boolean = false,
        exactGroupKey: String? = null,
        similarGroupKey: String? = null,
        pixelArea: Long? = null,
    ): OrganizeItem = OrganizeItem(
        uri = "content://media/external/$name",
        isVideo = isVideo,
        captureDate = captureDate,
        sizeBytes = size,
        relativePath = path,
        ocrText = null,
        pixelArea = pixelArea,
        labels = null,
        hasFace = false,
        aestheticScore = null,
        faceQualityScore = null,
        isFavorite = isFavorite,
        exactDupGroupKey = exactGroupKey,
        similarDupGroupKey = similarGroupKey,
    )

    companion object {
        private const val NOW = 1_764_000_000_000L

        /** 乱序轮数：固定种子逐轮洗牌，保证可复现。 */
        private const val SHUFFLE_ROUNDS = 20
    }
}
