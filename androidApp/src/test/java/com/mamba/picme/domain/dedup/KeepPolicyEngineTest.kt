package com.mamba.picme.domain.dedup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepPolicyEngineTest {

    private fun member(
        uri: String, sizeBytes: Long = 1_000_000, pixelArea: Int = 12_000_000,
        captureDate: Long = 1_000L, modifiedAt: Long = captureDate,
        aestheticScore: Float? = null,
        contentType: DedupContentType = DedupContentType.GENERAL,
        faceQualityScore: Float? = null,
    ) = DedupMember(
        uri = uri, sizeBytes = sizeBytes, mime = "image/jpeg",
        captureDate = captureDate, modifiedAt = modifiedAt,
        pixelArea = pixelArea, aestheticScore = aestheticScore,
        role = VersionRole.UNKNOWN, md5 = null, phash = null,
        contentType = contentType, faceQualityScore = faceQualityScore,
    )

    @Test
    fun `classify detects COMPRESSED and EDITED roles with exact boundary thresholds`() {
        val compressed = KeepPolicyEngine.classify(
            listOf(member("a", sizeBytes = 4_000_000, pixelArea = 12_000_000), member("b", sizeBytes = 900_000, pixelArea = 3_000_000))
        )
        assertEquals(VersionRole.ORIGINAL, compressed.first { it.uri == "a" }.role)
        assertEquals(VersionRole.COMPRESSED, compressed.first { it.uri == "b" }.role)

        val halfBoundary = KeepPolicyEngine.classify(
            listOf(member("a", sizeBytes = 2_000_000, pixelArea = 12_000_000), member("b", sizeBytes = 1_000_000, pixelArea = 6_000_000))
        )
        assertEquals(VersionRole.ORIGINAL, halfBoundary.first { it.uri == "b" }.role)

        val edited = KeepPolicyEngine.classify(listOf(member("a"), member("b", modifiedAt = 1_000L + 48 * 3600_000L)))
        assertEquals(VersionRole.EDITED, edited.first { it.uri == "b" }.role)

        val sixHourBoundary = KeepPolicyEngine.classify(listOf(member("a", modifiedAt = 1_000L + 6 * 3600_000L)))
        assertEquals(VersionRole.ORIGINAL, sixHourBoundary.first().role)
    }

    @Test
    fun `recommend selects expected keeper across all KeepPolicy modes`() {
        val qualityA = member("a", sizeBytes = 4_000_000, pixelArea = 12_000_000)
        val qualityB = member("b", sizeBytes = 5_000_000, pixelArea = 8_000_000)
        assertEquals("a", KeepPolicyEngine.recommend(KeepPolicy.BEST_QUALITY, KeepPolicyEngine.classify(listOf(qualityA, qualityB))).first().uri)

        val original = member("orig")
        val edited = member("edit", modifiedAt = 1_000L + 48 * 3600_000L)
        val compressed = member("comp", sizeBytes = 500_000, pixelArea = 2_000_000)
        val mixed = KeepPolicyEngine.classify(listOf(edited, compressed, original))
        assertEquals("orig", KeepPolicyEngine.recommend(KeepPolicy.ORIGINAL, mixed).first().uri)
        assertEquals("edit", KeepPolicyEngine.recommend(KeepPolicy.EDITED, mixed).first().uri)
        assertEquals("edit", KeepPolicyEngine.recommend(KeepPolicy.LATEST, mixed).first().uri)

        val triple = listOf(member("a"), member("b"), member("c"))
        KeepPolicy.entries.forEach { policy ->
            val sorted = KeepPolicyEngine.recommend(policy, triple)
            assertEquals(3, sorted.size)
            assertTrue(sorted.first().uri.isNotEmpty())
        }
    }

    @Test
    fun `BEST_QUALITY prioritizes faceQualityScore for PORTRAIT only and sorts null last`() {
        val portraitScored = KeepPolicyEngine.recommend(
            KeepPolicy.BEST_QUALITY,
            KeepPolicyEngine.classify(
                listOf(
                    member("a", sizeBytes = 4_000_000, pixelArea = 12_000_000, contentType = DedupContentType.PORTRAIT, faceQualityScore = 0.2f),
                    member("b", sizeBytes = 2_000_000, pixelArea = 6_000_000, contentType = DedupContentType.PORTRAIT, faceQualityScore = 0.9f),
                )
            ),
        )
        assertEquals("b", portraitScored.first().uri)

        val portraitWithNull = KeepPolicyEngine.recommend(
            KeepPolicy.BEST_QUALITY,
            KeepPolicyEngine.classify(
                listOf(
                    member("b", pixelArea = 12_000_000, contentType = DedupContentType.PORTRAIT, faceQualityScore = null),
                    member("a", pixelArea = 2_000_000, contentType = DedupContentType.PORTRAIT, faceQualityScore = 0.5f),
                )
            ),
        )
        assertEquals("a", portraitWithNull.first().uri)

        val general = KeepPolicyEngine.recommend(
            KeepPolicy.BEST_QUALITY,
            KeepPolicyEngine.classify(
                listOf(
                    member("b", pixelArea = 6_000_000, contentType = DedupContentType.GENERAL, faceQualityScore = 0.9f),
                    member("a", pixelArea = 12_000_000, contentType = DedupContentType.GENERAL, faceQualityScore = 0.1f),
                )
            ),
        )
        assertEquals("a", general.first().uri)
    }
}
