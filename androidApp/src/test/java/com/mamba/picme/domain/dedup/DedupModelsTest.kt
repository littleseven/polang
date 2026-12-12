package com.mamba.picme.domain.dedup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DedupModelsTest {

    private fun member(uri: String, sizeBytes: Long = 1_000_000) = DedupMember(
        uri = uri, sizeBytes = sizeBytes, mime = "image/jpeg",
        captureDate = 1_000L, modifiedAt = 1_000L,
        pixelArea = 12_000_000, aestheticScore = null,
        role = VersionRole.UNKNOWN, md5 = null, phash = null,
    )

    @Test
    fun `DedupGroup computes deleteUris, reclaimBytes, order-independent stableId, and validates keepUri`() {
        val g = DedupGroup(
            id = "g1", level = DedupLevel.EXACT,
            members = listOf(
                member("a", sizeBytes = 2_000_000),
                member("b", sizeBytes = 3_000_000),
                member("c", sizeBytes = 5_000_000),
            ),
            keepUri = "a",
        )
        assertEquals(listOf("b", "c"), g.deleteUris)
        assertEquals(8_000_000L, g.reclaimBytes)

        assertEquals(
            DedupGroup.stableId(DedupLevel.VISUAL, listOf("a", "b", "c")),
            DedupGroup.stableId(DedupLevel.VISUAL, listOf("c", "a", "b")),
        )

        assertThrows(IllegalArgumentException::class.java) {
            DedupGroup(
                id = "bad", level = DedupLevel.EXACT,
                members = listOf(member("a"), member("b")),
                keepUri = "x",
            )
        }
    }

    @Test
    fun `autoPreselected, userOverride, and SCENE level control deleteUris and batchEligible`() {
        val unconfirmed = DedupGroup(
            id = "g1", level = DedupLevel.VISUAL,
            members = listOf(member("a", sizeBytes = 2_000_000), member("b", sizeBytes = 3_000_000)),
            keepUri = "a",
            contentType = DedupContentType.SCREENSHOT,
            autoPreselected = false,
        )
        assertEquals(emptyList<String>(), unconfirmed.deleteUris)
        assertEquals(0L, unconfirmed.reclaimBytes)
        assertFalse(unconfirmed.batchEligible)
        assertEquals(3_000_000L, unconfirmed.potentialReclaimBytes)

        val confirmed = unconfirmed.copy(userOverride = true)
        assertEquals(listOf("b"), confirmed.deleteUris)
        assertEquals(3_000_000L, confirmed.reclaimBytes)
        assertTrue(confirmed.batchEligible)

        val scene = DedupGroup(
            id = "g2", level = DedupLevel.SCENE,
            members = listOf(member("a"), member("b")),
            keepUri = "a",
            autoPreselected = false,
            userOverride = true,
        )
        assertEquals(listOf("b"), scene.deleteUris)
        assertFalse(scene.batchEligible)
    }
}
