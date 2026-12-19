package com.mamba.picme.domain.organize

import org.junit.Assert.assertEquals
import org.junit.Test

class ConfidenceGraderTest {

    private val now = 1_800_000_000_000L
    private val oneYear = 365L * 24 * 3600 * 1000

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
        captureDate: Long = 1_000L,
        displayName: String? = null,
    ) = OrganizeItem(
        uri = uri, isVideo = isVideo, captureDate = captureDate, sizeBytes = sizeBytes,
        relativePath = relativePath, ocrText = ocrText, pixelArea = pixelArea,
        labels = labels, hasFace = hasFace, aestheticScore = aestheticScore,
        faceQualityScore = faceQualityScore, blurScore = blurScore,
        exposureScore = exposureScore, exactDupGroupSize = exactDupGroupSize,
        similarDupGroupSize = similarDupGroupSize, displayName = displayName,
    )

    @Test
    fun `screen content grades neutral, low-value age boundary, and protected tier`() {
        fun meituanShot(captureDate: Long) = item(
            relativePath = "Pictures/Screenshots/",
            displayName = "Screenshot_2025-06-12-08-29-24-341_com.sankuai.meituan.jpg",
            captureDate = captureDate,
        )
        val cases = listOf(
            "neutral" to (item(relativePath = "Pictures/Screenshots/") to OrganizeConfidence.HIGH),
            "low-value 400d" to (meituanShot(now - 400L * 24 * 3600 * 1000) to OrganizeConfidence.HIGH),
            "low-value exact 365d" to (meituanShot(now - oneYear) to OrganizeConfidence.HIGH),
            "low-value 100d" to (meituanShot(now - 100L * 24 * 3600 * 1000) to OrganizeConfidence.MEDIUM),
            "low-value unknown date" to (meituanShot(0) to OrganizeConfidence.MEDIUM),
            "low-value OCR" to (item(relativePath = "Pictures/Screenshots/", ocrText = "外卖订单", captureDate = now) to OrganizeConfidence.MEDIUM),
            "protected pkg" to (
                item(
                    relativePath = "Pictures/Screenshots/",
                    displayName = "Screenshot_2025-06-12-08-29-24-341_cn.futu.trader.jpg",
                    captureDate = now - 3 * oneYear,
                ) to OrganizeConfidence.MEDIUM
            ),
            "protected OCR" to (item(relativePath = "Pictures/Screenshots/", ocrText = "门诊挂号单", captureDate = now - 3 * oneYear) to OrganizeConfidence.MEDIUM),
        )
        for ((name, pair) in cases) {
            assertEquals(name, pair.second, ConfidenceGrader.grade(pair.first, OrganizeCategory.SCREEN_CONTENT, now))
        }
    }

    @Test
    fun `documents and large files enforce density and double-threshold boundaries`() {
        val docCases = listOf(
            "strong OCR" to (item(ocrText = "x".repeat(600)) to OrganizeConfidence.HIGH),
            "borderline OCR" to (item(ocrText = "x".repeat(300)) to OrganizeConfidence.MEDIUM),
            "labels only" to (item(labels = """["文档","纸张"]""") to OrganizeConfidence.MEDIUM),
            "sub-MP regression" to (item(ocrText = "x".repeat(20), pixelArea = 900_000) to OrganizeConfidence.MEDIUM),
            "null pixelArea HIGH" to (item(ocrText = "x".repeat(500), pixelArea = null) to OrganizeConfidence.HIGH),
            "null pixelArea MEDIUM" to (item(ocrText = "x".repeat(300), pixelArea = null) to OrganizeConfidence.MEDIUM),
        )
        for ((name, pair) in docCases) {
            assertEquals(name, pair.second, ConfidenceGrader.grade(pair.first, OrganizeCategory.DOCUMENTS, now))
        }

        val largeCases = listOf(
            "video 250MiB" to (item(isVideo = true, sizeBytes = 250L * 1024 * 1024) to OrganizeConfidence.HIGH),
            "video 200MiB boundary" to (item(isVideo = true, sizeBytes = 200L * 1024 * 1024) to OrganizeConfidence.HIGH),
            "video 120MiB" to (item(isVideo = true, sizeBytes = 120L * 1024 * 1024) to OrganizeConfidence.MEDIUM),
            "photo 45MiB" to (item(pixelArea = 60_000_000, sizeBytes = 45L * 1024 * 1024) to OrganizeConfidence.HIGH),
            "photo 25MiB" to (item(pixelArea = 60_000_000, sizeBytes = 25L * 1024 * 1024) to OrganizeConfidence.MEDIUM),
        )
        for ((name, pair) in largeCases) {
            assertEquals(name, pair.second, ConfidenceGrader.grade(pair.first, OrganizeCategory.LARGE_FILES, now))
        }
    }

    @Test
    fun `duplicates, portraits, and low quality photos grade strong vs borderline signals`() {
        assertEquals(OrganizeConfidence.HIGH, ConfidenceGrader.grade(item(exactDupGroupSize = 2), OrganizeCategory.DUPLICATES, now))
        assertEquals(OrganizeConfidence.MEDIUM, ConfidenceGrader.grade(item(similarDupGroupSize = 3), OrganizeCategory.DUPLICATES, now))

        assertEquals(
            OrganizeConfidence.HIGH,
            ConfidenceGrader.grade(
                item(hasFace = true, faceQualityScore = 0.1f),
                OrganizeCategory.LOW_QUALITY_PORTRAITS,
                now,
            ),
        )
        assertEquals(
            OrganizeConfidence.MEDIUM,
            ConfidenceGrader.grade(
                item(hasFace = true, faceQualityScore = 0.3f),
                OrganizeCategory.LOW_QUALITY_PORTRAITS,
                now,
            ),
        )

        val photoCases = listOf(
            "strong blur" to (item(blurScore = 20.0f) to OrganizeConfidence.HIGH),
            "blur boundary 50" to (item(blurScore = 50.0f) to OrganizeConfidence.MEDIUM),
            "borderline blur" to (item(blurScore = 80.0f) to OrganizeConfidence.MEDIUM),
            "underexposed" to (item(exposureScore = 0.05f) to OrganizeConfidence.MEDIUM),
            "overexposed" to (item(exposureScore = 0.9f) to OrganizeConfidence.MEDIUM),
            "aesthetic only" to (item(blurScore = 500.0f, exposureScore = 0.5f, aestheticScore = 2.0f) to OrganizeConfidence.LOW),
        )
        for ((name, pair) in photoCases) {
            assertEquals(name, pair.second, ConfidenceGrader.grade(pair.first, OrganizeCategory.LOW_QUALITY_PHOTOS, now))
        }
    }
}
