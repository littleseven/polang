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
    fun `recent tasks include cleanup execution, active first`() {
        val tasks = listOf(
            task("cleanup-done", UserTaskKind.CLEANUP_EXECUTE, UserTaskStatus.COMPLETED, updatedAt = 9L),
            task("dedup-done", UserTaskKind.DEDUP_SCAN, UserTaskStatus.COMPLETED, updatedAt = 5L),
            task("cleanup-running", UserTaskKind.CLEANUP_EXECUTE, UserTaskStatus.RUNNING, updatedAt = 1L),
        )
        // 进行中优先（哪怕最旧），其余按更新时间降序：清理任务与扫描任务同一套排序
        assertEquals(
            listOf("cleanup-running", "cleanup-done", "dedup-done"),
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
            quickTidyCover = "newest",
            monthReviewCover = "cover",
            hasMonths = true,
        )
        assertEquals(
            listOf(
                OrganizeTile.Action(OrganizeTileAction.QUICK_TIDY, "newest"),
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
            quickTidyCover = null,
            monthReviewCover = null,
            hasMonths = false,
        )
        assertEquals(
            listOf(OrganizeTile.Action(OrganizeTileAction.QUICK_TIDY, null), OrganizeTile.Category(screen), OrganizeTile.More),
            tiles,
        )
    }

    @Test
    fun `more tile short labels list exactly the categories without a home tile`() {
        // 「更多类目」副文 org_tile_more_sub（文档 · 人像 · 模糊）= 六大类目中不在首页瓷贴里的那几个：
        // TILE_CATEGORIES 的补集。TILE_CATEGORIES 增删时五语文案须同步，此测试钉死两端一致。
        assertEquals(6, OrganizeCategory.entries.size)
        assertEquals(
            listOf(OrganizeCategory.DOCUMENTS, OrganizeCategory.LOW_QUALITY_PORTRAITS, OrganizeCategory.LOW_QUALITY_PHOTOS),
            OrganizeCategory.entries - OrganizeHubProjections.TILE_CATEGORIES,
        )
    }

    @Test
    fun `newest photo uri picks the latest capture date, ties by smallest uri, photos only`() {
        val items = listOf(
            item("older", captureDate = 100L),
            item("tie-b", captureDate = 300L),
            item("tie-a", captureDate = 300L),
            // 视频即使最新也不当封面；未知时间不参与
            item("video", captureDate = 400L, isVideo = true),
            item("undated", captureDate = 0L),
        )
        assertEquals("content://media/external/tie-a", OrganizeHubProjections.newestPhotoUri(items))
    }

    @Test
    fun `newest photo uri is null without photo candidates`() {
        assertNull(OrganizeHubProjections.newestPhotoUri(emptyList()))
        assertNull(OrganizeHubProjections.newestPhotoUri(listOf(item("video", captureDate = 10L, isVideo = true))))
        assertNull(OrganizeHubProjections.newestPhotoUri(listOf(item("undated", captureDate = 0L))))
    }

    @Test
    fun `newest photo uri skips screenshots even when they are the newest`() {
        val items = listOf(
            // 真机缺陷：最新一张是应用自身的暗色截图，当封面像空白 → 截图不当候选
            item("shot", captureDate = 400L, relativePath = "Pictures/Screenshots/shot.png"),
            item("photo", captureDate = 100L, relativePath = "DCIM/Camera/a.jpg"),
        )
        assertEquals("content://media/external/photo", OrganizeHubProjections.newestPhotoUri(items))
    }

    @Test
    fun `newest photo uri is null when only screenshots are candidates`() {
        val items = listOf(
            item("shot", captureDate = 400L, relativePath = "DCIM/Screenshots/shot.png"),
            item("video", captureDate = 300L, relativePath = "DCIM/Camera/v.mp4", isVideo = true),
        )
        assertNull(OrganizeHubProjections.newestPhotoUri(items))
    }

    @Test
    fun `quick tidy cover takes the first preview of the blur card, then the portrait card`() {
        val blur = card(OrganizeCategory.LOW_QUALITY_PHOTOS, previewUris = listOf("blur-1", "blur-2"))
        val portraits = card(OrganizeCategory.LOW_QUALITY_PORTRAITS, previewUris = listOf("portrait-1"))
        assertEquals("blur-1", OrganizeHubProjections.quickTidyCoverOf(boardOf(blur, portraits)))

        // 模糊卡没有预览 → 低质量人像卡的首张
        val blurWithoutPreviews = card(OrganizeCategory.LOW_QUALITY_PHOTOS)
        assertEquals("portrait-1", OrganizeHubProjections.quickTidyCoverOf(boardOf(blurWithoutPreviews, portraits)))

        // 其它类目的预览不是滑动队列的「废片」桶，不当封面
        val duplicates = card(OrganizeCategory.DUPLICATES, previewUris = listOf("dup-1"))
        assertNull(OrganizeHubProjections.quickTidyCoverOf(boardOf(duplicates)))
    }

    @Test
    fun `quick tidy cover is null for an empty board or low quality cards without previews`() {
        assertNull(OrganizeHubProjections.quickTidyCoverOf(emptyBoard()))
        val blur = card(OrganizeCategory.LOW_QUALITY_PHOTOS)
        val portraits = card(OrganizeCategory.LOW_QUALITY_PORTRAITS)
        assertNull(OrganizeHubProjections.quickTidyCoverOf(boardOf(blur, portraits)))
    }

    @Test
    fun `quick tidy tile prefers the low quality preview over the newest photo`() {
        val blur = card(OrganizeCategory.LOW_QUALITY_PHOTOS, previewUris = listOf("blur-1"))
        val tiles = OrganizeHubProjections.organizeTilesOf(
            board = boardOf(blur),
            quickTidyCover = "newest",
            monthReviewCover = null,
            hasMonths = false,
        )
        assertEquals(OrganizeTile.Action(OrganizeTileAction.QUICK_TIDY, "blur-1"), tiles.first())
    }

    @Test
    fun `quick tidy tile falls back to the newest photo cover`() {
        // 低质量两类卡都没有预览 → 回退最新一张非截图照片
        val withoutPreviews = OrganizeHubProjections.organizeTilesOf(
            board = boardOf(card(OrganizeCategory.LOW_QUALITY_PHOTOS), card(OrganizeCategory.LOW_QUALITY_PORTRAITS)),
            quickTidyCover = "newest",
            monthReviewCover = null,
            hasMonths = false,
        )
        assertEquals(OrganizeTile.Action(OrganizeTileAction.QUICK_TIDY, "newest"), withoutPreviews.first())
        // 空看板 → 同样回退；回退封面也为空时瓷贴无封面（灰底占位）
        val empty = OrganizeHubProjections.organizeTilesOf(
            board = emptyBoard(),
            quickTidyCover = "newest",
            monthReviewCover = null,
            hasMonths = false,
        )
        assertEquals(OrganizeTile.Action(OrganizeTileAction.QUICK_TIDY, "newest"), empty.first())
        val noCover = OrganizeHubProjections.organizeTilesOf(
            board = emptyBoard(),
            quickTidyCover = null,
            monthReviewCover = null,
            hasMonths = false,
        )
        assertEquals(OrganizeTile.Action(OrganizeTileAction.QUICK_TIDY, null), noCover.first())
    }

    private fun item(
        name: String,
        captureDate: Long,
        isVideo: Boolean = false,
        relativePath: String? = null,
    ): OrganizeItem = OrganizeItem(
        uri = "content://media/external/$name",
        isVideo = isVideo,
        captureDate = captureDate,
        sizeBytes = 1_000L,
        relativePath = relativePath,
        ocrText = null,
        pixelArea = null,
        labels = null,
        hasFace = false,
        aestheticScore = null,
        faceQualityScore = null,
    )

    private fun card(
        category: OrganizeCategory,
        totalCount: Int = 3,
        coverage: SignalCoverage = SignalCoverage.READY,
        previewUris: List<String> = emptyList(),
    ): CategoryBoard = CategoryBoard(
        category = category,
        totalCount = totalCount,
        totalBytes = 0L,
        highCount = 0,
        highBytes = 0L,
        reviewCount = 0,
        protectedCount = 0,
        previewUris = previewUris,
        coverage = coverage,
    )

    private fun boardOf(vararg cards: CategoryBoard): OrganizeBoard = OrganizeBoard(
        categories = cards.toList(),
        heroReclaimBytes = 0L,
        heroReviewCount = 0,
    )

    private fun emptyBoard(): OrganizeBoard = boardOf()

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
