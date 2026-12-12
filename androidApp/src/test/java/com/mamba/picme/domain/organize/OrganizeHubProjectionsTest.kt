package com.mamba.picme.domain.organize

import com.mamba.picme.domain.usertask.UserTask
import com.mamba.picme.domain.usertask.UserTaskDestination
import com.mamba.picme.domain.usertask.UserTaskKind
import com.mamba.picme.domain.usertask.UserTaskStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OrganizeHubProjectionsTest {

    @Test
    fun `indexReadinessOf, sharesOf, and recentOrganizeTasks apply hub projection rules`() {
        assertNull(OrganizeHubProjections.indexReadinessOf(percent = 100, scanning = false, totalPhotos = 100))
        assertNull(OrganizeHubProjections.indexReadinessOf(percent = 0, scanning = false, totalPhotos = 0))
        assertEquals(IndexReadiness.Running(42), OrganizeHubProjections.indexReadinessOf(42, scanning = true, totalPhotos = 100))
        assertEquals(IndexReadiness.Idle(42), OrganizeHubProjections.indexReadinessOf(42, scanning = false, totalPhotos = 100))

        assertEquals(listOf(0.5f, 0.25f, 0.25f), OrganizeHubProjections.sharesOf(listOf(200L, 100L, 100L)))
        assertEquals(emptyList<Float>(), OrganizeHubProjections.sharesOf(listOf(0L, 0L)))

        val tasks = listOf(
            task("done-old", UserTaskKind.DEDUP_SCAN, UserTaskStatus.COMPLETED, updatedAt = 1L),
            task("done-new", UserTaskKind.TAG_SCAN, UserTaskStatus.COMPLETED, updatedAt = 5L),
            task("paused", UserTaskKind.TAG_SCAN, UserTaskStatus.PAUSED, updatedAt = 2L),
            task("running", UserTaskKind.DEDUP_SCAN, UserTaskStatus.RUNNING, updatedAt = 3L),
            task("model", UserTaskKind.MODEL_DOWNLOAD, UserTaskStatus.RUNNING, updatedAt = 9L),
        )
        assertEquals(listOf("running", "paused", "done-new"), OrganizeHubProjections.recentOrganizeTasks(tasks).map { it.id })

        val withCleanup = listOf(
            task("cleanup-done", UserTaskKind.CLEANUP_EXECUTE, UserTaskStatus.COMPLETED, updatedAt = 9L),
            task("dedup-done", UserTaskKind.DEDUP_SCAN, UserTaskStatus.COMPLETED, updatedAt = 5L),
            task("cleanup-running", UserTaskKind.CLEANUP_EXECUTE, UserTaskStatus.RUNNING, updatedAt = 1L),
        )
        assertEquals(listOf("cleanup-running", "cleanup-done", "dedup-done"), OrganizeHubProjections.recentOrganizeTasks(withCleanup).map { it.id })
    }

    @Test
    fun `organizeTilesOf orders actions, fixed categories, needs-scan retention, and more complement`() {
        val large = card(OrganizeCategory.LARGE_FILES)
        val documents = card(OrganizeCategory.DOCUMENTS)
        val screen = card(OrganizeCategory.SCREEN_CONTENT)
        val duplicates = card(OrganizeCategory.DUPLICATES)
        assertEquals(
            listOf(
                OrganizeTile.Action(OrganizeTileAction.QUICK_TIDY, "newest"),
                OrganizeTile.Action(OrganizeTileAction.MONTH_REVIEW, "cover"),
                OrganizeTile.Category(duplicates),
                OrganizeTile.Category(screen),
                OrganizeTile.Category(large),
                OrganizeTile.More,
            ),
            OrganizeHubProjections.organizeTilesOf(boardOf(large, documents, screen, duplicates), "newest", "cover", hasMonths = true),
        )

        val zeroReady = card(OrganizeCategory.DUPLICATES, totalCount = 0, coverage = SignalCoverage.READY)
        val needsScan = card(OrganizeCategory.SCREEN_CONTENT, totalCount = 0, coverage = SignalCoverage.NEEDS_SCAN)
        assertEquals(
            listOf(OrganizeTile.Action(OrganizeTileAction.QUICK_TIDY, null), OrganizeTile.Category(needsScan), OrganizeTile.More),
            OrganizeHubProjections.organizeTilesOf(boardOf(zeroReady, needsScan), null, null, hasMonths = false),
        )

        assertEquals(6, OrganizeCategory.entries.size)
        assertEquals(
            listOf(OrganizeCategory.DOCUMENTS, OrganizeCategory.LOW_QUALITY_PORTRAITS, OrganizeCategory.LOW_QUALITY_PHOTOS),
            OrganizeCategory.entries - OrganizeHubProjections.TILE_CATEGORIES,
        )
    }

    @Test
    fun `newestPhotoUri picks latest non-screenshot photo with uri tie-break and returns null when none`() {
        val items = listOf(
            item("older", captureDate = 100L),
            item("tie-b", captureDate = 300L),
            item("tie-a", captureDate = 300L),
            item("shot", captureDate = 400L, relativePath = "Pictures/Screenshots/shot.png"),
            item("video", captureDate = 500L, isVideo = true),
            item("undated", captureDate = 0L),
        )
        assertEquals("content://media/external/tie-a", OrganizeHubProjections.newestPhotoUri(items))

        assertNull(OrganizeHubProjections.newestPhotoUri(emptyList()))
        assertNull(OrganizeHubProjections.newestPhotoUri(listOf(item("video", 10L, isVideo = true), item("undated", 0L))))
        assertNull(OrganizeHubProjections.newestPhotoUri(listOf(item("shot", 400L, relativePath = "DCIM/Screenshots/shot.png"))))
    }

    @Test
    fun `quickTidyCoverOf and quick tidy tile prefer blur then portrait preview and fall back to newest photo`() {
        val blur = card(OrganizeCategory.LOW_QUALITY_PHOTOS, previewUris = listOf("blur-1", "blur-2"))
        val portraits = card(OrganizeCategory.LOW_QUALITY_PORTRAITS, previewUris = listOf("portrait-1"))
        val duplicates = card(OrganizeCategory.DUPLICATES, previewUris = listOf("dup-1"))

        assertEquals("blur-1", OrganizeHubProjections.quickTidyCoverOf(boardOf(blur, portraits)))
        assertEquals("portrait-1", OrganizeHubProjections.quickTidyCoverOf(boardOf(card(OrganizeCategory.LOW_QUALITY_PHOTOS), portraits)))
        assertNull(OrganizeHubProjections.quickTidyCoverOf(boardOf(duplicates)))
        assertNull(OrganizeHubProjections.quickTidyCoverOf(emptyBoard()))

        assertEquals(
            OrganizeTile.Action(OrganizeTileAction.QUICK_TIDY, "blur-1"),
            OrganizeHubProjections.organizeTilesOf(boardOf(blur), "newest", null, hasMonths = false).first(),
        )
        assertEquals(
            OrganizeTile.Action(OrganizeTileAction.QUICK_TIDY, "newest"),
            OrganizeHubProjections.organizeTilesOf(emptyBoard(), "newest", null, hasMonths = false).first(),
        )
        assertEquals(
            OrganizeTile.Action(OrganizeTileAction.QUICK_TIDY, null),
            OrganizeHubProjections.organizeTilesOf(emptyBoard(), null, null, hasMonths = false).first(),
        )
    }

    private fun item(name: String, captureDate: Long, isVideo: Boolean = false, relativePath: String? = null) = OrganizeItem(
        uri = "content://media/external/$name", isVideo = isVideo, captureDate = captureDate,
        sizeBytes = 1_000L, relativePath = relativePath, ocrText = null, pixelArea = null,
        labels = null, hasFace = false, aestheticScore = null, faceQualityScore = null,
    )

    private fun card(
        category: OrganizeCategory,
        totalCount: Int = 3,
        coverage: SignalCoverage = SignalCoverage.READY,
        previewUris: List<String> = emptyList(),
    ) = CategoryBoard(
        category = category, totalCount = totalCount, totalBytes = 0L, highCount = 0, highBytes = 0L,
        reviewCount = 0, protectedCount = 0, previewUris = previewUris, coverage = coverage,
    )

    private fun boardOf(vararg cards: CategoryBoard) = OrganizeBoard(cards.toList(), 0L, 0)
    private fun emptyBoard() = boardOf()

    private fun task(id: String, kind: UserTaskKind, status: UserTaskStatus, updatedAt: Long) = UserTask(
        id = id, kind = kind, displayName = null, status = status, progress = null, progressText = null,
        etaMs = null, errorCode = null, errorDetail = null, supportedActions = emptySet(),
        destination = UserTaskDestination.ORGANIZE_HUB, updatedAt = updatedAt,
    )
}
