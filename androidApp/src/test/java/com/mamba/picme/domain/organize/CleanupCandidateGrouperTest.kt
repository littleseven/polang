package com.mamba.picme.domain.organize

import com.mamba.picme.domain.dedup.DedupContentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupCandidateGrouperTest {

    private val now = 1_800_000_000_000L

    @Test
    fun `exact and visual groups select deterministic keepers, waive shared keeper, and list screenshots only`() {
        val exact = CleanupCandidateGrouper.group(
            listOf(item("a", size = 10, exact = "m1"), item("b", size = 30, exact = "m1"), item("c", size = 20, exact = "m1")),
            now,
        ).single()
        assertEquals(CleanupSuggestionKind.EXACT_DUP, exact.kind)
        assertEquals("b", exact.keeperUri)
        assertEquals(setOf("a", "c"), exact.preselectedUris)
        assertEquals(30L, exact.preselectedBytes)

        val tie1 = CleanupCandidateGrouper.group(listOf(item("a", size = 5, exact = "m"), item("b", size = 5, exact = "m")), now).single()
        val tie2 = CleanupCandidateGrouper.group(listOf(item("b", size = 5, exact = "m"), item("a", size = 5, exact = "m")), now).single()
        assertEquals(tie1.keeperUri, tie2.keeperUri)

        val visual = CleanupCandidateGrouper.group(
            listOf(
                item("x", size = 8, exact = "m", similar = "c1"),
                item("y", size = 8, similar = "c1"),
                item("s1", size = 4, similar = "c2", contentType = DedupContentType.SCREENSHOT),
                item("s2", size = 4, similar = "c2", contentType = DedupContentType.SCREENSHOT),
            ),
            now,
        ).filter { it.kind == CleanupSuggestionKind.VISUAL_DUP }
        val waived = visual.first { g -> g.members.any { it.uri == "y" } }
        assertNull(waived.keeperUri)
        assertEquals(setOf("y"), waived.preselectedUris)
        val listedOnly = visual.first { g -> g.members.any { it.uri == "s1" } }
        assertTrue(listedOnly.preselectedUris.isEmpty())
        assertEquals(4L, listedOnly.potentialBytes)
    }

    @Test
    fun `app noise splits by source and large photos are listed without preselection`() {
        val noise = CleanupCandidateGrouper.group(
            listOf(
                item("tg", size = 3, path = "Android/media/org.telegram/t.jpg"),
                item("wx", size = 7, path = "Pictures/WeChat/w.jpg"),
                item("wx-fav", size = 7, path = "Pictures/WeChat/f.jpg", isFavorite = true),
            ),
            now,
        ).filter { it.kind == CleanupSuggestionKind.APP_NOISE }
        assertEquals(listOf(AppSource.WECHAT, AppSource.TELEGRAM), noise.map { it.source })
        assertEquals(setOf("wx"), noise[0].preselectedUris)

        val large = CleanupCandidateGrouper.group(
            listOf(
                item("big-suppressed", size = 30L * 1024 * 1024, pixelArea = 60_000_000L),
                item("big-user-kept", size = 30L * 1024 * 1024, pixelArea = 60_000_000L),
                item("big-plain", size = 30L * 1024 * 1024, pixelArea = 60_000_000L),
            ),
            now,
            CleanupProtections(keepSuppressedUris = setOf("big-suppressed"), userKeptUris = setOf("big-user-kept")),
        ).single()
        assertEquals(CleanupSuggestionKind.LARGE_PHOTO, large.kind)
        assertFalse(large.suggested)
        assertTrue(large.preselectedUris.isEmpty())
        assertEquals(setOf("big-suppressed", "big-user-kept"), large.mustKeepUris)
    }

    @Test
    fun `protections enforce mustKeep on duplicates and exclude protected items from app noise and stale screenshots`() {
        val protections = CleanupProtections(keepSuppressedUris = setOf("a", "wx-kept"), userKeptUris = setOf("c"))
        val groups = CleanupCandidateGrouper.group(
            listOf(
                item("a", size = 10, exact = "m1"),
                item("b", size = 30, exact = "m1"),
                item("c", size = 20, exact = "m1"),
                item("wx", size = 7, path = "Pictures/WeChat/k.jpg"),
                item("wx-kept", size = 7, path = "Pictures/WeChat/kept.jpg"),
            ),
            now,
            protections,
        )
        val exact = groups.first { it.kind == CleanupSuggestionKind.EXACT_DUP }
        assertTrue(exact.preselectedUris.isEmpty())
        assertEquals(setOf("a", "c"), exact.mustKeepUris)
        val noise = groups.first { it.kind == CleanupSuggestionKind.APP_NOISE }
        assertEquals(listOf("wx"), noise.members.map { it.uri })

        val sixYearsAgo = now - 6L * 365 * DAY_MILLIS
        val personGroups = CleanupCandidateGrouper.group(
            listOf(
                item("scarce", size = 7, path = "Pictures/WeChat/s.jpg", personPhotoCount = 2),
                item("named", size = 7, path = "Pictures/WeChat/n.jpg", personPhotoCount = 50),
                item("old-clustered", size = 7, path = "Pictures/WeChat/o.jpg", personPhotoCount = 50, captureDate = sixYearsAgo),
                item("plain", size = 7, path = "Pictures/WeChat/p.jpg", personPhotoCount = 50),
                item("dup-named", size = 9, exact = "m2", personPhotoCount = 50),
                item("dup-other", size = 9, exact = "m2"),
            ),
            now,
            CleanupProtections(protectedPersonUris = setOf("named", "dup-named")),
        )
        assertEquals(listOf("plain"), personGroups.first { it.kind == CleanupSuggestionKind.APP_NOISE }.members.map { it.uri })
        assertEquals(setOf("dup-named"), personGroups.first { it.kind == CleanupSuggestionKind.EXACT_DUP }.preselectedUris)

        val staleAt = now - 400L * DAY_MILLIS
        val stale = CleanupCandidateGrouper.group(
            listOf(
                item("shot-fav", path = "Pictures/Screenshots/fav.png", isFavorite = true, captureDate = staleAt),
                item("shot-scarce", path = "Pictures/Screenshots/scarce.png", personPhotoCount = 2, captureDate = staleAt),
                item("shot-plain", path = "Pictures/Screenshots/plain.png", captureDate = staleAt),
            ),
            now,
        ).single()
        assertEquals(listOf("shot-plain"), stale.members.map { it.uri })
    }

    @Test
    fun `CleanupSuggestions rows match grouped categories and covers`() {
        val items = listOf(
            item("a", size = 10, exact = "m1"),
            item("b", size = 30, exact = "m1"),
            item("wx", size = 7, path = "Pictures/WeChat/w.jpg"),
            item("big", size = 30L * 1024 * 1024, pixelArea = 60_000_000L),
        )
        val rows = CleanupSuggestions.of(items, now, CleanupProtections.NONE).rows
        val groups = CleanupCandidateGrouper.group(items, now)
        assertEquals(listOf(CleanupSuggestionKind.EXACT_DUP, CleanupSuggestionKind.APP_NOISE, CleanupSuggestionKind.LARGE_PHOTO), rows.map { it.kind })
        rows.forEach { row ->
            val members = groups.filter { it.kind == row.kind }.flatMap { it.members }
            assertEquals(members.minOf { it.uri }, row.coverUri)
        }
    }

    @Test
    fun `app origins control preselection and duplicate keepers prefer non sent originals`() {
        val groups = CleanupCandidateGrouper.group(
            listOf(
                item("old", path = "WhatsApp/Media/WhatsApp Images/old.jpg"),
                item("recent", path = "WhatsApp/Media/WhatsApp Images/recent.jpg", captureDate = now - DAY_MILLIS),
                item("saved", path = "Pictures/Instagram/saved.jpg"),
                item("sent-only", path = "WhatsApp/Media/WhatsApp Images/Sent/only.jpg"),
                item("sent-dup", size = 30, exact = "m-sent", path = "WhatsApp/Media/WhatsApp Images/Sent/dup.jpg"),
                item("original", size = 10, exact = "m-sent", path = "DCIM/Camera/original.jpg"),
            ),
            now,
        )
        val noise = groups.filter { it.kind == CleanupSuggestionKind.APP_NOISE }
        assertEquals(setOf("old"), noise.filter { it.origin == AppOrigin.RECEIVED }.flatMap { it.preselectedUris }.toSet())
        assertEquals(
            setOf("recent"),
            noise.filter { it.origin == AppOrigin.RECEIVED }
                .flatMap { it.members.map { member -> member.uri } }
                .toSet() - setOf("old"),
        )
        assertTrue(noise.filter { it.origin == AppOrigin.SAVED }.all { it.preselectedUris.isEmpty() })
        assertTrue(noise.filter { it.origin == AppOrigin.SENT_COPY }.all { it.preselectedUris.isEmpty() })

        val duplicate = groups.single { it.kind == CleanupSuggestionKind.EXACT_DUP }
        assertEquals("original", duplicate.keeperUri)
        assertEquals(setOf("sent-dup"), duplicate.preselectedUris)
    }

    @Test
    fun `sent only duplicate group still keeps one copy`() {
        val group = CleanupCandidateGrouper.group(
            listOf(
                item("sent-a", exact = "sent", path = "WhatsApp/Media/WhatsApp Images/Sent/a.jpg"),
                item("sent-b", exact = "sent", path = "WhatsApp/Media/WhatsApp Images/Sent/b.jpg"),
            ),
            now,
        ).single()
        assertEquals(1, group.preselectedUris.size)
        assertTrue(group.keeperUri in setOf("sent-a", "sent-b"))
    }

    @Suppress("LongParameterList")
    private fun item(
        name: String,
        size: Long = 10L,
        exact: String? = null,
        similar: String? = null,
        contentType: DedupContentType? = null,
        path: String? = null,
        isFavorite: Boolean = false,
        personPhotoCount: Int? = null,
        pixelArea: Long? = null,
        captureDate: Long = now - 400L * DAY_MILLIS,
    ): OrganizeItem = OrganizeItem(
        uri = name, isVideo = false, captureDate = captureDate, sizeBytes = size,
        relativePath = path ?: if (contentType == DedupContentType.SCREENSHOT) "Pictures/Screenshots/$name.png" else "DCIM/Camera",
        ocrText = null, pixelArea = pixelArea, labels = if (contentType == DedupContentType.DOCUMENT) "receipt" else null,
        hasFace = false, aestheticScore = null, faceQualityScore = null,
        isFavorite = isFavorite, personPhotoCount = personPhotoCount,
        exactDupGroupSize = if (exact != null) EXACT_GROUP_SIZE else 0,
        exactDupGroupKey = exact, similarDupGroupKey = similar,
    )

    companion object {
        private const val DAY_MILLIS = 24L * 60 * 60 * 1000
        private const val EXACT_GROUP_SIZE = 2
    }
}
