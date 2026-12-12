package com.mamba.picme.domain.dedup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DedupClusteringTest {

    private fun hashed(uri: String, phash: Long, captureDate: Long = 0L) = DedupMember(
        uri = uri, sizeBytes = 1_000_000, mime = "image/jpeg",
        captureDate = captureDate, modifiedAt = captureDate,
        pixelArea = 12_000_000, aestheticScore = null,
        role = VersionRole.UNKNOWN, md5 = null, phash = phash,
    )

    private fun typed(uri: String, phash: Long, contentType: DedupContentType) =
        hashed(uri, phash).copy(contentType = contentType)

    @Test
    fun `clusterVisual groups within threshold, splits by time window, and drops singletons`() {
        val visual = clusterVisual(
            listOf(hashed("a", 0b1111L), hashed("b", 0b1110L), hashed("c", -1L), hashed("d", -1L)),
            threshold = 5, timeWindowMs = null, level = DedupLevel.VISUAL,
        )
        assertEquals(2, visual.size)
        assertTrue(visual.all { it.level == DedupLevel.VISUAL })

        val scene = clusterVisual(
            listOf(
                hashed("a", 0L, captureDate = 0L),
                hashed("b", 0L, captureDate = 5_000L),
                hashed("c", 0L, captureDate = 3_600_000L),
                hashed("d", 0L, captureDate = 3_605_000L),
            ),
            threshold = 8, timeWindowMs = 10_000L, level = DedupLevel.SCENE,
        )
        assertEquals(2, scene.size)
        assertEquals(setOf("a", "b"), scene[0].members.map { it.uri }.toSet())
        assertEquals(setOf("c", "d"), scene[1].members.map { it.uri }.toSet())

        assertTrue(
            clusterVisual(listOf(hashed("a", 0L), hashed("b", -1L)), threshold = 5, timeWindowMs = null, level = DedupLevel.VISUAL).isEmpty()
        )
    }

    @Test
    fun `clusterVisualByContentType isolates buckets, tightens screenshot threshold, and sets autoPreselected`() {
        val tightened = clusterVisualByContentType(
            hashed = listOf(
                typed("s1", 0b1111L, DedupContentType.SCREENSHOT),
                typed("s2", 0L, DedupContentType.SCREENSHOT),
                typed("p1", 0b1111L, DedupContentType.GENERAL),
                typed("p2", 0L, DedupContentType.GENERAL),
            ),
            visualThreshold = 5,
            screenshotVisualThreshold = 3,
        )
        assertEquals(1, tightened.size)
        assertEquals(DedupContentType.GENERAL, tightened.single().contentType)
        assertTrue(tightened.single().autoPreselected)
        assertEquals(setOf("p1", "p2"), tightened.single().members.map { it.uri }.toSet())

        val isolated = clusterVisualByContentType(
            hashed = listOf(
                typed("s1", 0b1111L, DedupContentType.SCREENSHOT),
                typed("s2", 0b1111L, DedupContentType.SCREENSHOT),
                typed("p1", 0b1111L, DedupContentType.GENERAL),
                typed("p2", 0b1111L, DedupContentType.GENERAL),
            ),
            visualThreshold = 5,
            screenshotVisualThreshold = 3,
        )
        assertEquals(2, isolated.size)
        val byType = isolated.associateBy { it.contentType }
        assertEquals(setOf("s1", "s2"), byType.getValue(DedupContentType.SCREENSHOT).members.map { it.uri }.toSet())
        assertFalse(byType.getValue(DedupContentType.SCREENSHOT).autoPreselected)
        assertEquals(setOf("p1", "p2"), byType.getValue(DedupContentType.GENERAL).members.map { it.uri }.toSet())
        assertTrue(byType.getValue(DedupContentType.GENERAL).autoPreselected)
    }

    @Test
    fun `autoPreselectedFor matrix and all-GENERAL equivalence with legacy clustering`() {
        assertTrue(autoPreselectedFor(DedupLevel.EXACT, DedupContentType.SCREENSHOT))
        assertTrue(autoPreselectedFor(DedupLevel.EXACT, DedupContentType.DOCUMENT))
        assertTrue(autoPreselectedFor(DedupLevel.VISUAL, DedupContentType.GENERAL))
        assertTrue(autoPreselectedFor(DedupLevel.VISUAL, DedupContentType.PORTRAIT))
        assertFalse(autoPreselectedFor(DedupLevel.VISUAL, DedupContentType.SCREENSHOT))
        assertFalse(autoPreselectedFor(DedupLevel.VISUAL, DedupContentType.DOCUMENT))
        DedupContentType.entries.forEach { type ->
            assertFalse(autoPreselectedFor(DedupLevel.SCENE, type))
        }

        val items = listOf(
            hashed("a", 0b1111L, captureDate = 1L),
            hashed("b", 0b1110L, captureDate = 2L),
            hashed("c", -1L, captureDate = 3L),
            hashed("d", -2L, captureDate = 4L),
            hashed("e", 0xF0L, captureDate = 5L),
        )
        val legacy = clusterVisual(items, threshold = 5, timeWindowMs = null, level = DedupLevel.VISUAL)
        val bucketed = clusterVisualByContentType(hashed = items, visualThreshold = 5, screenshotVisualThreshold = 3)
        assertEquals(2, legacy.size)
        assertEquals(legacy.size, bucketed.size)
        val legacyById = legacy.associateBy { it.id }
        bucketed.forEach { group ->
            val legacyGroup = legacyById.getValue(group.id)
            assertEquals(legacyGroup.members.map { it.uri }.toSet(), group.members.map { it.uri }.toSet())
            assertEquals(legacyGroup.keepUri, group.keepUri)
        }
        assertTrue(bucketed.all { it.contentType == DedupContentType.GENERAL && it.autoPreselected })
    }
}
