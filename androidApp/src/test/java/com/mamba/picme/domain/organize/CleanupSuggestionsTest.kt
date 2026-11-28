package com.mamba.picme.domain.organize

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
        assertEquals(1, row.count)
        assertEquals(0L, row.bytes)
        assertFalse(row.preselected)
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
        assertEquals(30_000_000L, result.rows.single().bytes)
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

    private fun suggestions(items: List<OrganizeItem>): CleanupSuggestions =
        CleanupSuggestions.of(items, now = NOW)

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
    }
}
