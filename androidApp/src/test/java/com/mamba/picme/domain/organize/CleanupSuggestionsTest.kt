package com.mamba.picme.domain.organize

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class CleanupSuggestionsTest {

    @Test
    fun `exact and visual duplicates deduct keepers and reconcile mixed visual displayBytes with hero`() {
        val exact = suggestions(
            listOf(
                item("a", size = 30, exactGroupKey = "m1"),
                item("b", size = 20, exactGroupKey = "m1"),
                item("c", size = 10, exactGroupKey = "m1"),
            )
        )
        val exactRow = exact.rows.single()
        assertEquals(CleanupSuggestionKind.EXACT_DUP, exactRow.kind)
        assertEquals(1, exactRow.count)
        assertEquals(30L, exactRow.bytes)
        assertEquals(30L, exactRow.displayBytes)
        assertEquals(30L, exactRow.potentialBytes)
        assertTrue(exactRow.preselected)
        assertEquals(CleanupSuggestionTarget.DedupSheet, exactRow.target)
        assertEquals("content://media/external/a", exactRow.coverUri)
        assertEquals(30L, exact.totalBytes)

        // Visual cluster sharing exact members does not double-deduct keeper
        val shared = suggestions(
            listOf(
                item("a", size = 30, exactGroupKey = "m1", similarGroupKey = "k"),
                item("b", size = 20, exactGroupKey = "m1", similarGroupKey = "k"),
                item("d", size = 5, similarGroupKey = "k"),
            )
        )
        assertEquals(listOf(CleanupSuggestionKind.EXACT_DUP, CleanupSuggestionKind.VISUAL_DUP), shared.rows.map { it.kind })
        assertEquals(20L, shared.rows[0].bytes)
        assertEquals(5L, shared.rows[1].bytes)
        assertEquals(25L, shared.totalBytes)

        // Mixed visual row: displayBytes == bytes == totalBytes (excludes listed-only screenshot cluster)
        val mixed = suggestions(
            listOf(
                item("p-a", size = 30, similarGroupKey = "photos"),
                item("p-b", size = 20, similarGroupKey = "photos"),
                item("s-a", size = 10, path = "Pictures/Screenshots/a.png", similarGroupKey = "shots"),
                item("s-b", size = 8, path = "Pictures/Screenshots/b.png", similarGroupKey = "shots"),
            )
        )
        val mixedRow = mixed.rows.single()
        assertEquals(2, mixedRow.count)
        assertTrue(mixedRow.preselected)
        assertEquals(20L, mixedRow.bytes)
        assertEquals(20L, mixedRow.displayBytes)
        assertEquals(28L, mixedRow.potentialBytes)
        assertEquals("content://media/external/p-a", mixedRow.coverUri)
        assertEquals(20L, mixed.totalBytes)
    }

    @Test
    fun `screenshot visual, document visual, and large photos are listed-only with potentialBytes`() {
        val shotVisual = suggestions(
            listOf(
                item("a", size = 10, path = "Pictures/Screenshots/a.png", similarGroupKey = "k"),
                item("b", size = 8, path = "Pictures/Screenshots/b.png", similarGroupKey = "k"),
            )
        )
        val shotRow = shotVisual.rows.single()
        assertFalse(shotRow.preselected)
        assertEquals(0L, shotRow.bytes)
        assertEquals(8L, shotRow.displayBytes)
        assertEquals(8L, shotRow.potentialBytes)
        assertEquals(0L, shotVisual.totalBytes)

        val docVisual = suggestions(
            listOf(
                item("doc-a", size = 12, similarGroupKey = "docs").copy(labels = "receipt"),
                item("doc-b", size = 8, similarGroupKey = "docs").copy(labels = "receipt"),
            )
        )
        assertFalse(docVisual.rows.single().preselected)
        assertEquals(8L, docVisual.rows.single().potentialBytes)
        assertEquals(0L, docVisual.totalBytes)

        val large = suggestions(
            listOf(
                item("big", size = 30_000_000L, pixelArea = 60_000_000L),
                item("big-video", size = 200_000_000L, isVideo = true),
            )
        )
        val largeRow = large.rows.single()
        assertEquals(CleanupSuggestionKind.LARGE_PHOTO, largeRow.kind)
        assertFalse(largeRow.preselected)
        assertEquals(0L, largeRow.bytes)
        assertEquals(30_000_000L, largeRow.displayBytes)
        assertEquals(0L, large.totalBytes)
    }

    @Test
    fun `stale screenshots, app noise, and video-exclusion rules enforce photo-only and date guards`() {
        val old = NOW - 400L * 24 * 3600 * 1000
        val stale = suggestions(
            listOf(
                item("unknown", size = 10, path = "Pictures/Screenshots/unknown.png", captureDate = 0L),
                item("old", size = 4, path = "Pictures/Screenshots/old.png", captureDate = old),
                item("new", size = 10, path = "Pictures/Screenshots/new.png", captureDate = NOW),
            )
        )
        assertEquals(CleanupSuggestionKind.STALE_SCREENSHOT, stale.rows.single().kind)
        assertEquals(1, stale.rows.single().count)
        assertEquals(4L, stale.rows.single().bytes)
        assertEquals(CleanupSuggestionTarget.Category(OrganizeCategory.SCREEN_CONTENT), stale.rows.single().target)

        val noise = suggestions(
            listOf(
                item("im", size = 7, path = "Pictures/WeChat/im.jpg"),
                item("im-fav", size = 7, path = "Pictures/WeChat/fav.jpg", isFavorite = true),
                item("im-video", size = 7, path = "Pictures/WeChat/v.mp4", isVideo = true),
                item("cam", size = 7, path = "DCIM/Camera/c.jpg"),
            )
        )
        assertEquals(CleanupSuggestionKind.APP_NOISE, noise.rows.single().kind)
        assertEquals(listOf(AppSource.WECHAT), noise.rows.single().sources)
        assertEquals(CleanupSuggestionTarget.SourceList, noise.rows.single().target)

        val allVideos = suggestions(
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
        assertTrue(allVideos.rows.isEmpty())
        assertEquals(0L, allVideos.totalBytes)
        assertTrue(suggestions(emptyList()).rows.isEmpty())
    }

    @Test
    fun `rows are ordered by certainty, mutually exclusive per item, and invariant to input shuffling`() {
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
        assertEquals(
            listOf(
                CleanupSuggestionKind.EXACT_DUP,
                CleanupSuggestionKind.VISUAL_DUP,
                CleanupSuggestionKind.STALE_SCREENSHOT,
                CleanupSuggestionKind.APP_NOISE,
                CleanupSuggestionKind.LARGE_PHOTO,
            ),
            reference.rows.map { it.kind },
        )
        assertEquals(57L, reference.totalBytes)
        repeat(SHUFFLE_ROUNDS) { round ->
            val shuffled = suggestions(items.shuffled(Random(round.toLong())))
            assertEquals(reference.rows, shuffled.rows)
            assertEquals(reference.totalBytes, shuffled.totalBytes)
        }

        // Exact dup suppresses app-noise / stale-screenshot double counting
        val mutex = suggestions(
            listOf(
                item("im-dup", size = 7, path = "Pictures/WeChat/a.jpg", exactGroupKey = "m1"),
                item("im-dup-copy", size = 7, path = "DCIM/Camera/a.jpg", exactGroupKey = "m1"),
            )
        )
        assertEquals(listOf(CleanupSuggestionKind.EXACT_DUP), mutex.rows.map { it.kind })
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
        val duplicated = suggestions(
            items + listOf(
                item("x", size = 5, exactGroupKey = "m1"),
                item("v-a", size = 5, similarGroupKey = "k"),
                item("old", size = 5, path = "Pictures/Screenshots/old.png", captureDate = old),
                item("im", size = 5, path = "Pictures/WeChat/im.jpg"),
                item("big", size = 25_000_000L, pixelArea = 60_000_000L),
            )
        )
        assertEquals(single.rows, duplicated.rows)
        assertEquals(single.totalBytes, duplicated.totalBytes)
        assertEquals(57L, duplicated.totalBytes)
    }

    private fun suggestions(items: List<OrganizeItem>): CleanupSuggestions =
        CleanupSuggestions.of(items, now = NOW)

    @Suppress("LongParameterList")
    private fun item(
        name: String,
        size: Long = 10L,
        path: String? = "DCIM/Camera",
        isVideo: Boolean = false,
        captureDate: Long = NOW - 400L * 24 * 3600 * 1000,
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
        private const val SHUFFLE_ROUNDS = 20
    }
}
