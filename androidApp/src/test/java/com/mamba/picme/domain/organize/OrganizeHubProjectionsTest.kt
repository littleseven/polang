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
    fun `index readiness hides when complete or library is empty`() {
        assertNull(OrganizeHubProjections.indexReadinessOf(percent = 100, scanning = false, totalPhotos = 100))
        assertNull(OrganizeHubProjections.indexReadinessOf(percent = 0, scanning = false, totalPhotos = 0))
    }

    @Test
    fun `index readiness distinguishes running and idle`() {
        assertEquals(
            IndexReadiness.Running(percent = 42),
            OrganizeHubProjections.indexReadinessOf(percent = 42, scanning = true, totalPhotos = 100),
        )
        assertEquals(
            IndexReadiness.Idle(percent = 42),
            OrganizeHubProjections.indexReadinessOf(percent = 42, scanning = false, totalPhotos = 100),
        )
    }

    @Test
    fun `recent tasks keep organize kinds, active first, newest first, at most three`() {
        val tasks = listOf(
            task("done-old", UserTaskKind.DEDUP_SCAN, UserTaskStatus.COMPLETED, updatedAt = 1L),
            task("done-new", UserTaskKind.TAG_SCAN, UserTaskStatus.COMPLETED, updatedAt = 5L),
            task("paused", UserTaskKind.TAG_SCAN, UserTaskStatus.PAUSED, updatedAt = 2L),
            task("running", UserTaskKind.DEDUP_SCAN, UserTaskStatus.RUNNING, updatedAt = 3L),
            task("model", UserTaskKind.MODEL_DOWNLOAD, UserTaskStatus.RUNNING, updatedAt = 9L),
        )
        assertEquals(
            listOf("running", "paused", "done-new"),
            OrganizeHubProjections.recentOrganizeTasks(tasks).map { task -> task.id },
        )
    }

    @Test
    fun `shares are proportional and empty on zero total`() {
        assertEquals(
            listOf(0.5f, 0.25f, 0.25f),
            OrganizeHubProjections.sharesOf(listOf(200L, 100L, 100L)),
        )
        assertEquals(emptyList<Float>(), OrganizeHubProjections.sharesOf(listOf(0L, 0L)))
    }

    @Test
    fun `tiles lead with actions, keep fixed category order and end with more`() {
        val large = card(OrganizeCategory.LARGE_FILES)
        val documents = card(OrganizeCategory.DOCUMENTS)
        val screen = card(OrganizeCategory.SCREEN_CONTENT)
        val duplicates = card(OrganizeCategory.DUPLICATES)
        val board = OrganizeBoard(
            categories = listOf(large, documents, screen, duplicates),
            heroReclaimBytes = 0L,
            heroReviewCount = 0,
        )
        val tiles = OrganizeHubProjections.organizeTilesOf(
            board = board,
            monthReviewCover = "cover",
            hasMonths = true,
        )
        assertEquals(
            listOf(
                OrganizeTile.Action(OrganizeTileAction.QUICK_TIDY, "cover"),
                OrganizeTile.Action(OrganizeTileAction.MONTH_REVIEW, "cover"),
                OrganizeTile.Category(duplicates),
                OrganizeTile.Category(screen),
                OrganizeTile.Category(large),
                OrganizeTile.More,
            ),
            tiles,
        )
    }

    @Test
    fun `zero hit ready categories are skipped, needs scan stays, no months means no month review`() {
        val duplicates = card(OrganizeCategory.DUPLICATES, totalCount = 0, coverage = SignalCoverage.READY)
        val screen = card(OrganizeCategory.SCREEN_CONTENT, totalCount = 0, coverage = SignalCoverage.NEEDS_SCAN)
        val board = OrganizeBoard(
            categories = listOf(duplicates, screen),
            heroReclaimBytes = 0L,
            heroReviewCount = 0,
        )
        val tiles = OrganizeHubProjections.organizeTilesOf(
            board = board,
            monthReviewCover = null,
            hasMonths = false,
        )
        assertEquals(
            listOf(OrganizeTile.Action(OrganizeTileAction.QUICK_TIDY, null), OrganizeTile.Category(screen), OrganizeTile.More),
            tiles,
        )
    }

    private fun card(
        category: OrganizeCategory,
        totalCount: Int = 3,
        coverage: SignalCoverage = SignalCoverage.READY,
    ): CategoryBoard = CategoryBoard(
        category = category,
        totalCount = totalCount,
        totalBytes = 0L,
        highCount = 0,
        highBytes = 0L,
        reviewCount = 0,
        protectedCount = 0,
        previewUris = emptyList(),
        coverage = coverage,
    )

    private fun task(
        id: String,
        kind: UserTaskKind,
        status: UserTaskStatus,
        updatedAt: Long,
    ): UserTask = UserTask(
        id = id,
        kind = kind,
        displayName = null,
        status = status,
        progress = null,
        progressText = null,
        etaMs = null,
        errorCode = null,
        errorDetail = null,
        supportedActions = emptySet(),
        destination = UserTaskDestination.ORGANIZE_HUB,
        updatedAt = updatedAt,
    )
}
