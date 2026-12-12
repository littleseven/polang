package com.mamba.picme.domain.dedup

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 内容类型识别纯函数单测（spec §10.2 / AC-7 退化原则）。
 */
class DedupContentTypeDetectTest {

    private fun detect(
        path: String? = null,
        ocrText: String? = null,
        pixelArea: Long? = null,
        labels: String? = null,
        hasFace: Boolean = false,
        faceQualityScore: Float? = null,
    ) = detectContentType(
        path = path,
        ocrText = ocrText,
        pixelArea = pixelArea,
        labels = labels,
        hasFace = hasFace,
        faceQualityScore = faceQualityScore,
    )

    @Test
    fun `detectContentType resolves screenshot paths, OCR density, face signals, priority, and GENERAL fallback`() {
        assertEquals(DedupContentType.SCREENSHOT, detect(path = "DCIM/Screenshots/"))
        assertEquals(DedupContentType.SCREENSHOT, detect(path = "Pictures/screenshots/"))
        assertEquals(DedupContentType.SCREENSHOT, detect(path = "/storage/emulated/0/Pictures/Screenshots/a.png"))
        assertEquals(DedupContentType.GENERAL, detect(path = "DCIM/Camera/"))

        assertEquals(DedupContentType.GENERAL, detect(ocrText = "字".repeat(201), pixelArea = 12_000_000L))
        assertEquals(DedupContentType.DOCUMENT, detect(ocrText = "字".repeat(201), pixelArea = 500_000L))
        assertEquals(DedupContentType.DOCUMENT, detect(ocrText = "字".repeat(DOCUMENT_OCR_CHAR_THRESHOLD + 1)))
        assertEquals(DedupContentType.GENERAL, detect(ocrText = "字".repeat(DOCUMENT_OCR_CHAR_THRESHOLD)))

        assertEquals(DedupContentType.PORTRAIT, detect(hasFace = true))
        assertEquals(DedupContentType.PORTRAIT, detect(faceQualityScore = 0.8f))

        // Priority: SCREENSHOT > DOCUMENT > PORTRAIT
        assertEquals(
            DedupContentType.SCREENSHOT,
            detect(path = "DCIM/Screenshots/", ocrText = "x".repeat(DOCUMENT_OCR_CHAR_THRESHOLD + 1), hasFace = true),
        )
        assertEquals(
            DedupContentType.DOCUMENT,
            detect(labels = "receipt", hasFace = true, faceQualityScore = 0.9f),
        )

        // Fallback
        assertEquals(DedupContentType.GENERAL, detect())
        assertEquals(DedupContentType.GENERAL, detect(path = null, ocrText = "", labels = ""))
    }

    @Test
    fun `detectContentType matches document labels by whole tokens and plurals without substring false positives`() {
        val cases = listOf(
            "室内,document,纸张" to DedupContentType.DOCUMENT,
            "receipt photo" to DedupContentType.DOCUMENT,
            "证件照" to DedupContentType.DOCUMENT,
            "截图文字" to DedupContentType.DOCUMENT,
            "text" to DedupContentType.DOCUMENT,
            "Screenshot_Text,室内" to DedupContentType.DOCUMENT,
            "documents, desk" to DedupContentType.DOCUMENT,
            "receipts" to DedupContentType.DOCUMENT,
            "texts" to DedupContentType.DOCUMENT,
            "风景,山脉" to DedupContentType.GENERAL,
            "context" to DedupContentType.GENERAL,
            "texture,textile" to DedupContentType.GENERAL,
            "contexts" to DedupContentType.GENERAL,
        )
        for ((labels, expected) in cases) {
            assertEquals("labels=$labels", expected, detect(labels = labels))
        }
    }
}
