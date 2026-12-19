package com.mamba.picme.domain.organize

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CategoryArbiterTest {

    @Suppress("LongParameterList")
    private fun item(
        uri: String = "a",
        isVideo: Boolean = false,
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
        exactDupGroupSize: Int = 0,
        similarDupGroupSize: Int = 0,
    ) = OrganizeItem(
        uri = uri, isVideo = isVideo, captureDate = 1_000L, sizeBytes = sizeBytes,
        relativePath = relativePath, ocrText = ocrText, pixelArea = pixelArea,
        labels = labels, hasFace = hasFace, aestheticScore = aestheticScore,
        faceQualityScore = faceQualityScore, blurScore = blurScore,
        exposureScore = exposureScore, exactDupGroupSize = exactDupGroupSize,
        similarDupGroupSize = similarDupGroupSize,
    )

    @Test
    fun `classify enforces arbitration priority across all categories`() {
        val cases = listOf(
            "exact dup beats screenshot" to (item(relativePath = "Pictures/Screenshots/", exactDupGroupSize = 3) to OrganizeCategory.DUPLICATES),
            "screenshot beats blur" to (
                item(
                    relativePath = "Pictures/Screenshots/",
                    aestheticScore = 1.0f,
                    blurScore = 1.0f,
                ) to OrganizeCategory.SCREEN_CONTENT
            ),
            "screen recording" to (item(isVideo = true, relativePath = "Movies/ScreenRecorder/", sizeBytes = 5_000_000) to OrganizeCategory.SCREEN_CONTENT),
            "document beats blur" to (item(ocrText = "x".repeat(500), pixelArea = 12_000_000, blurScore = 1.0f) to OrganizeCategory.DOCUMENTS),
            "low face quality" to (item(hasFace = true, faceQualityScore = 0.2f) to OrganizeCategory.LOW_QUALITY_PORTRAITS),
            "blur photo" to (item(blurScore = 20.0f) to OrganizeCategory.LOW_QUALITY_PHOTOS),
            "underexposed" to (item(exposureScore = 0.05f) to OrganizeCategory.LOW_QUALITY_PHOTOS),
            "overexposed" to (item(exposureScore = 0.95f) to OrganizeCategory.LOW_QUALITY_PHOTOS),
            "large video" to (item(isVideo = true, sizeBytes = 150L * 1024 * 1024) to OrganizeCategory.LARGE_FILES),
            "large super-res photo" to (item(pixelArea = 60_000_000, sizeBytes = 25L * 1024 * 1024) to OrganizeCategory.LARGE_FILES),
        )
        for ((name, pair) in cases) {
            assertEquals(name, pair.second, CategoryArbiter.classify(pair.first))
        }
    }

    @Test
    fun `classify returns null for boundary, uncategorized, and video-excluded inputs`() {
        val nullCases = listOf(
            "default item" to item(),
            "face quality at threshold" to item(hasFace = true, faceQualityScore = 0.35f),
            "face quality null" to item(hasFace = true, faceQualityScore = null),
            "low aesthetic alone" to item(aestheticScore = 1.0f),
            "high pixel small size" to item(pixelArea = 60_000_000, sizeBytes = 5L * 1024 * 1024),
            "video excluded from doc/quality" to item(
                isVideo = true, ocrText = "x".repeat(500),
                faceQualityScore = 0.1f, hasFace = true, blurScore = 1.0f, sizeBytes = 1_000,
            ),
        )
        for ((name, input) in nullCases) {
            assertNull(name, CategoryArbiter.classify(input))
        }
    }

    @Test
    fun `category declaration order matches arbitration priority`() {
        assertEquals(
            listOf(
                "DUPLICATES", "SCREEN_CONTENT", "DOCUMENTS",
                "LOW_QUALITY_PORTRAITS", "LOW_QUALITY_PHOTOS", "LARGE_FILES",
            ),
            OrganizeCategory.entries.map { entry -> entry.name }
        )
    }
}
