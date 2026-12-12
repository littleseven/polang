package com.mamba.picme.domain.organize

import org.junit.Assert.assertEquals
import org.junit.Test

class StorageStoryTest {

    @Test
    fun `ledger buckets by media kind, source, exclusive space parts, and clamps anomalies`() {
        val items = listOf(
            item("shot-photo", isVideo = false, size = 30, path = "Pictures/Screenshots"),
            item("shot-recording", isVideo = true, size = 700, path = "Pictures/Screenshots"),
            item("camera-photo", isVideo = false, size = 100, path = "DCIM/Camera"),
            item("camera-video", isVideo = true, size = 900, path = "DCIM/Camera"),
            item("wechat", isVideo = false, size = 200, path = "Pictures/WeChat"),
        )
        val story = StorageStory.of(items, emptyBoard(), now = NOW)
        assertEquals(1930L, story.totalBytes)
        assertEquals(330L, story.photoBytes)
        assertEquals(1600L, story.videoBytes)
        assertEquals(730L, story.screenshotBytes)
        assertEquals(30L, story.screenshotPhotoBytes)
        assertEquals(300L, story.photoPartBytes)
        assertEquals(900L, story.videoPartBytes)
        assertEquals(730L, story.screenshotPartBytes)
        assertEquals(story.totalBytes, story.photoPartBytes + story.videoPartBytes + story.screenshotPartBytes)
        assertEquals(
            listOf(
                SourceLedger(AppSource.CAMERA, 2, 1000L),
                SourceLedger(AppSource.SCREENSHOTS, 2, 730L),
                SourceLedger(AppSource.WECHAT, 1, 200L),
            ),
            story.sourceLedgers,
        )

        // Clamp negative parts & zero/empty safety
        val clamped = StorageStory(
            totalBytes = 100L, photoBytes = 10L, videoBytes = 0L,
            screenshotBytes = 50L, screenshotPhotoBytes = 30L,
            staleScreenshotCount = 0, staleScreenshotBytes = 0L,
            sourceLedgers = emptyList(), reclaimBytes = 0L,
        )
        assertEquals(0L, clamped.photoPartBytes)
        assertEquals(0L, clamped.videoPartBytes)
        assertEquals(50L, clamped.screenshotPartBytes)

        val empty = StorageStory.of(listOf(item("x", size = 0, path = null)), emptyBoard(), NOW)
        assertEquals(0L, empty.totalBytes)
        assertEquals(0L, empty.screenshotPhotoBytes)
        assertEquals(0L, empty.reclaimBytes)
    }

    @Test
    fun `stale screenshots count photos at or older than 365 days and exclude videos, unknown dates, and protected tiers`() {
        val old = NOW - 400L * 24 * 3600 * 1000
        val exactlyOneYear = NOW - StorageStory.STALE_SCREENSHOT_AGE_MS
        val items = listOf(
            item("old-shot", isVideo = false, size = 10, path = "Pictures/Screenshots", captureDate = old),
            item("new-shot", isVideo = false, size = 10, path = "Pictures/Screenshots", captureDate = NOW),
            item("old-video", isVideo = true, size = 10, path = "Pictures/Screenshots", captureDate = old),
            item("edge-shot", isVideo = false, size = 10, path = "Pictures/Screenshots", captureDate = exactlyOneYear),
            item("unknown-date-shot", isVideo = false, size = 10, path = "Pictures/Screenshots", captureDate = 0),
            item("fin-shot", size = 10, path = "Pictures/Screenshots", captureDate = old, fileName = "Screenshot_x_cn.futu.trader.jpg"),
            item("low-shot", size = 10, path = "Pictures/Screenshots", captureDate = old, fileName = "Screenshot_x_com.sankuai.meituan.jpg"),
        )
        val story = StorageStory.of(items, emptyBoard(), now = NOW)
        assertEquals(3, story.staleScreenshotCount)
        assertEquals(30L, story.staleScreenshotBytes)
        assertEquals(70L, story.screenshotBytes)
        assertEquals(60L, story.screenshotPhotoBytes)
    }

    @Test
    fun `reclaim subtracts low quality categories from hero and clamps to zero`() {
        val normalBoard = OrganizeBoard(
            categories = listOf(
                card(OrganizeCategory.DUPLICATES, highBytes = 500),
                card(OrganizeCategory.LOW_QUALITY_PHOTOS, highBytes = 300),
                card(OrganizeCategory.LOW_QUALITY_PORTRAITS, highBytes = 200),
            ),
            heroReclaimBytes = 1000L,
            heroReviewCount = 0,
        )
        assertEquals(500L, StorageStory.of(emptyList(), normalBoard, NOW).reclaimBytes)

        val clampedBoard = normalBoard.copy(heroReclaimBytes = 100L)
        assertEquals(0L, StorageStory.of(emptyList(), clampedBoard, NOW).reclaimBytes)
    }

    companion object {
        private const val NOW = 1_764_000_000_000L
    }

    private fun item(
        name: String,
        isVideo: Boolean = false,
        size: Long,
        path: String?,
        captureDate: Long = NOW,
        fileName: String? = null,
    ): OrganizeItem = OrganizeItem(
        uri = "content://media/external/$name",
        isVideo = isVideo,
        captureDate = captureDate,
        sizeBytes = size,
        relativePath = path,
        ocrText = null,
        pixelArea = null,
        labels = null,
        hasFace = false,
        aestheticScore = null,
        faceQualityScore = null,
        displayName = fileName,
    )

    private fun emptyBoard(): OrganizeBoard = OrganizeBoard(
        categories = emptyList(),
        heroReclaimBytes = 0L,
        heroReviewCount = 0,
    )

    private fun card(category: OrganizeCategory, highBytes: Long = 0L): CategoryBoard = CategoryBoard(
        category = category,
        totalCount = 0,
        totalBytes = 0L,
        highCount = 0,
        highBytes = highBytes,
        reviewCount = 0,
        protectedCount = 0,
        previewUris = emptyList(),
        coverage = SignalCoverage.READY,
    )
}
