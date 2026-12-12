package com.mamba.picme.domain.dedup

import org.junit.Assert.assertEquals
import org.junit.Test

class KeepReasonTest {

    private fun member(
        uri: String,
        pixelArea: Int = 4_000_000,
        sizeBytes: Long = 2_000_000L,
        aestheticScore: Float? = null,
        faceQualityScore: Float? = null,
        contentType: DedupContentType = DedupContentType.GENERAL,
        role: VersionRole = VersionRole.ORIGINAL,
    ) = DedupMember(
        uri = uri,
        sizeBytes = sizeBytes,
        mime = "image/jpeg",
        captureDate = 1_700_000_000_000L,
        modifiedAt = 1_700_000_000_000L,
        pixelArea = pixelArea,
        aestheticScore = aestheticScore,
        role = role,
        md5 = null,
        phash = null,
        contentType = contentType,
        faceQualityScore = faceQualityScore,
    )

    private fun group(
        members: List<DedupMember>,
        keepUri: String,
        userOverride: Boolean = false,
        contentType: DedupContentType = DedupContentType.GENERAL,
    ) = DedupGroup(
        id = "g1",
        level = DedupLevel.VISUAL,
        members = members,
        keepUri = keepUri,
        userOverride = userOverride,
        contentType = contentType,
    )

    @Test
    fun `user override, non-quality policies, and role mismatch fallback`() {
        val overrideGroup = group(listOf(member("a"), member("b")), keepUri = "b", userOverride = true)
        assertEquals(KeepReason.USER_CHOICE, keepReasonOf(overrideGroup, KeepPolicy.BEST_QUALITY))
        assertEquals(KeepReason.USER_CHOICE, keepReasonOf(overrideGroup, KeepPolicy.LATEST))

        val originalGroup = group(listOf(member("a"), member("b")), keepUri = "a")
        assertEquals(KeepReason.ORIGINAL, keepReasonOf(originalGroup, KeepPolicy.ORIGINAL))
        assertEquals(KeepReason.LATEST, keepReasonOf(originalGroup, KeepPolicy.LATEST))

        val editedGroup = group(listOf(member("a", role = VersionRole.EDITED), member("b")), keepUri = "a")
        assertEquals(KeepReason.EDITED, keepReasonOf(editedGroup, KeepPolicy.EDITED))

        val allEdited = group(
            listOf(
                member("a", pixelArea = 12_000_000, sizeBytes = 8_000_000L, role = VersionRole.EDITED),
                member("b", pixelArea = 4_000_000, sizeBytes = 2_000_000L, role = VersionRole.EDITED),
            ),
            keepUri = "a",
        )
        assertEquals(KeepReason.HIGHEST_RESOLUTION, keepReasonOf(allEdited, KeepPolicy.ORIGINAL))

        val allOriginal = group(
            listOf(
                member("a", pixelArea = 12_000_000, sizeBytes = 8_000_000L, role = VersionRole.ORIGINAL),
                member("b", pixelArea = 4_000_000, sizeBytes = 2_000_000L, role = VersionRole.ORIGINAL),
            ),
            keepUri = "a",
        )
        assertEquals(KeepReason.HIGHEST_RESOLUTION, keepReasonOf(allOriginal, KeepPolicy.EDITED))
    }

    @Test
    fun `portrait group attributes FACE_QUALITY only on strict win and falls back to resolution otherwise`() {
        val strictWin = group(
            listOf(
                member("a", faceQualityScore = 0.9f, contentType = DedupContentType.PORTRAIT),
                member("b", faceQualityScore = 0.4f, contentType = DedupContentType.PORTRAIT),
            ),
            keepUri = "a",
            contentType = DedupContentType.PORTRAIT,
        )
        assertEquals(KeepReason.FACE_QUALITY, keepReasonOf(strictWin, KeepPolicy.BEST_QUALITY))

        val missingScore = group(
            listOf(
                member("a", contentType = DedupContentType.PORTRAIT),
                member("b", contentType = DedupContentType.PORTRAIT),
            ),
            keepUri = "a",
            contentType = DedupContentType.PORTRAIT,
        )
        assertEquals(KeepReason.HIGHEST_RESOLUTION, keepReasonOf(missingScore, KeepPolicy.BEST_QUALITY))

        val tieScore = group(
            listOf(
                member("a", pixelArea = 12_000_000, faceQualityScore = 0.9f, contentType = DedupContentType.PORTRAIT),
                member("b", pixelArea = 4_000_000, faceQualityScore = 0.9f, contentType = DedupContentType.PORTRAIT),
            ),
            keepUri = "a",
            contentType = DedupContentType.PORTRAIT,
        )
        assertEquals(KeepReason.HIGHEST_RESOLUTION, keepReasonOf(tieScore, KeepPolicy.BEST_QUALITY))
    }

    @Test
    fun `general BEST_QUALITY distinguishes aesthetic tie-break from resolution win`() {
        val aestheticWin = group(
            listOf(member("a", aestheticScore = 7.5f), member("b", aestheticScore = 5.0f)),
            keepUri = "a",
        )
        assertEquals(KeepReason.AESTHETIC, keepReasonOf(aestheticWin, KeepPolicy.BEST_QUALITY))

        val resolutionWin = group(
            listOf(
                member("a", pixelArea = 12_000_000, sizeBytes = 8_000_000L, aestheticScore = 5.0f),
                member("b", pixelArea = 4_000_000, sizeBytes = 2_000_000L, aestheticScore = 9.0f),
            ),
            keepUri = "a",
        )
        assertEquals(KeepReason.HIGHEST_RESOLUTION, keepReasonOf(resolutionWin, KeepPolicy.BEST_QUALITY))

        val aestheticNotGlobalMax = group(
            listOf(
                member("a", pixelArea = 4_000_000, sizeBytes = 2_000_000L, aestheticScore = 7.5f),
                member("b", pixelArea = 4_000_000, sizeBytes = 2_000_000L, aestheticScore = 5.0f),
                member("c", pixelArea = 1_000_000, sizeBytes = 500_000L, aestheticScore = 9.0f),
            ),
            keepUri = "a",
        )
        assertEquals(KeepReason.HIGHEST_RESOLUTION, keepReasonOf(aestheticNotGlobalMax, KeepPolicy.BEST_QUALITY))
    }
}
