package com.mamba.picme.domain.organize

import org.junit.Assert.assertEquals
import org.junit.Test

class OrganizeCategorizerTest {

    private val now = 1_800_000_000_000L

    @Suppress("LongParameterList")
    private fun item(
        uri: String,
        isVideo: Boolean = false,
        captureDate: Long = now,
        sizeBytes: Long = 1_000_000,
        relativePath: String? = "DCIM/Camera/",
        ocrText: String? = null,
        pixelArea: Long? = 12_000_000,
        labels: String? = null,
        hasFace: Boolean = false,
        aestheticScore: Float? = null,
        faceQualityScore: Float? = null,
        blurScore: Float? = null,
        exposureScore: Float? = null,
        lastViewedAt: Long? = null,
        isFavorite: Boolean = false,
        personPhotoCount: Int? = null,
        exactDupGroupSize: Int = 0,
        similarDupGroupSize: Int = 0,
        exactDupGroupKey: String? = null,
    ) = OrganizeItem(
        uri = uri, isVideo = isVideo, captureDate = captureDate, sizeBytes = sizeBytes,
        relativePath = relativePath, ocrText = ocrText, pixelArea = pixelArea,
        labels = labels, hasFace = hasFace, aestheticScore = aestheticScore,
        faceQualityScore = faceQualityScore, blurScore = blurScore,
        exposureScore = exposureScore, lastViewedAt = lastViewedAt, isFavorite = isFavorite,
        personPhotoCount = personPhotoCount, exactDupGroupSize = exactDupGroupSize,
        similarDupGroupSize = similarDupGroupSize, exactDupGroupKey = exactDupGroupKey,
    )

    private fun cardOf(board: OrganizeBoard, category: OrganizeCategory): CategoryBoard =
        board.categories.single { it.category == category }

    @Test
    fun `mutex classification, hero union without double count, and protection exclusion`() {
        val shot = item("shot", relativePath = "Pictures/Screenshots/", sizeBytes = 100, aestheticScore = 1.0f, blurScore = 1.0f, ocrText = "x".repeat(600))
        val classified = OrganizeCategorizer.classifyAll(listOf(shot), now = now)
        assertEquals(1, classified.size)
        assertEquals(OrganizeCategory.SCREEN_CONTENT, classified[0].category)

        val board = OrganizeCategorizer.board(
            listOf(
                shot,
                item("big", isVideo = true, sizeBytes = 250L * 1024 * 1024),
                item("old", captureDate = now - 6 * OrganizeThresholds.YEAR_MILLIS, blurScore = 10.0f, sizeBytes = 500),
                item("normal"),
            ),
            now = now,
        )
        assertEquals(100L + 250L * 1024 * 1024, board.heroReclaimBytes)
        val photoCard = cardOf(board, OrganizeCategory.LOW_QUALITY_PHOTOS)
        assertEquals(1, photoCard.totalCount)
        assertEquals(0, photoCard.highCount)
        assertEquals(1, photoCard.protectedCount)
    }

    @Test
    fun `categories sort by highBytes descending, aggregate reviewCount, and truncate sorted previewUris`() {
        val board = OrganizeCategorizer.board(
            listOf(
                item("s5", relativePath = "Pictures/Screenshots/", sizeBytes = 30),
                item("s2", relativePath = "Pictures/Screenshots/", sizeBytes = 30),
                item("s4", relativePath = "Pictures/Screenshots/", sizeBytes = 30),
                item("s1", relativePath = "Pictures/Screenshots/", sizeBytes = 30),
                item("s3", relativePath = "Pictures/Screenshots/", sizeBytes = 30),
                item("blurHigh", blurScore = 10.0f, sizeBytes = 100),
                item("blurMid", blurScore = 80.0f, sizeBytes = 5000),
                item("aestheticOnly", blurScore = 500.0f, exposureScore = 0.5f, aestheticScore = 2.0f, sizeBytes = 10),
            ),
            now = now,
        )
        assertEquals(listOf(OrganizeCategory.SCREEN_CONTENT, OrganizeCategory.LOW_QUALITY_PHOTOS), board.categories.take(2).map { it.category })
        val screenCard = cardOf(board, OrganizeCategory.SCREEN_CONTENT)
        assertEquals(150L, screenCard.highBytes)
        assertEquals(listOf("s1", "s2", "s3", "s4"), screenCard.previewUris)
        val photoCard = cardOf(board, OrganizeCategory.LOW_QUALITY_PHOTOS)
        assertEquals(100L, photoCard.highBytes)
        assertEquals(5100L, photoCard.totalBytes)
        assertEquals(1, photoCard.reviewCount)
        assertEquals(1, board.heroReviewCount)
    }

    @Test
    fun `duplicates deduct one keeper per exact group, keep similar in review, and handle missing key or collapsed group`() {
        val multiGroup = OrganizeCategorizer.board(
            listOf(
                item("a1", sizeBytes = 5_000_000, exactDupGroupSize = 2, exactDupGroupKey = "md5a"),
                item("a2", sizeBytes = 5_000_000, exactDupGroupSize = 2, exactDupGroupKey = "md5a"),
                item("b1", sizeBytes = 2_000_000, exactDupGroupSize = 3, exactDupGroupKey = "md5b"),
                item("b2", sizeBytes = 2_000_000, exactDupGroupSize = 3, exactDupGroupKey = "md5b"),
                item("b3", sizeBytes = 2_000_000, exactDupGroupSize = 3, exactDupGroupKey = "md5b"),
                item("s1", sizeBytes = 4_000_000, similarDupGroupSize = 3),
            ),
            now = now,
        )
        val dupCard = cardOf(multiGroup, OrganizeCategory.DUPLICATES)
        assertEquals(6, dupCard.totalCount)
        assertEquals(3, dupCard.highCount)
        assertEquals(1, dupCard.reviewCount)
        assertEquals(9_000_000L, dupCard.highBytes)
        assertEquals(9_000_000L, multiGroup.heroReclaimBytes)

        val soleKeeper = OrganizeCategorizer.board(listOf(item("keeper", sizeBytes = 5_000_000, exactDupGroupSize = 0)), now = now)
        assertEquals(0, cardOf(soleKeeper, OrganizeCategory.DUPLICATES).totalCount)

        val noKey = OrganizeCategorizer.board(
            listOf(item("d1", sizeBytes = 5_000_000, exactDupGroupSize = 2), item("d2", sizeBytes = 5_000_000, exactDupGroupSize = 2)),
            now = now,
        )
        assertEquals(10_000_000L, cardOf(noKey, OrganizeCategory.DUPLICATES).highBytes)
    }

    @Test
    fun `signal coverage reports NEEDS_SCAN vs READY and empty input produces six zero cards`() {
        val noSignals = OrganizeCategorizer.board(listOf(item("a")), now = now)
        assertEquals(OrganizeCategory.entries.size, noSignals.categories.size)
        assertEquals(SignalCoverage.NEEDS_SCAN, cardOf(noSignals, OrganizeCategory.LOW_QUALITY_PHOTOS).coverage)
        assertEquals(SignalCoverage.READY, cardOf(noSignals, OrganizeCategory.SCREEN_CONTENT).coverage)
        assertEquals(SignalCoverage.NEEDS_SCAN, OrganizeCategorizer.coverageOf(OrganizeCategory.LOW_QUALITY_PHOTOS, listOf(item("a"))))

        val empty = OrganizeCategorizer.board(emptyList(), now = now)
        assertEquals(OrganizeCategory.entries.size, empty.categories.size)
        assertEquals(0L, empty.heroReclaimBytes)
        assertEquals(0, empty.heroReviewCount)
        empty.categories.forEach { card -> assertEquals(0, card.totalCount) }
    }
}
