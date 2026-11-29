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
    fun `exact group keeps largest member and preselects the rest`() {
        val groups = CleanupCandidateGrouper.group(
            listOf(
                item("a", size = 10, exact = "m1"),
                item("b", size = 30, exact = "m1"),
                item("c", size = 20, exact = "m1"),
            ),
            now,
        )
        val group = groups.single()
        assertEquals(CleanupSuggestionKind.EXACT_DUP, group.kind)
        assertEquals("b", group.keeperUri)
        assertEquals(setOf("a", "c"), group.preselectedUris)
        assertEquals(30L, group.preselectedBytes)
        assertEquals(30L, group.potentialBytes)
    }

    @Test
    fun `keeper tie breaks deterministically by uri`() {
        val first = CleanupCandidateGrouper.group(listOf(item("a", size = 5, exact = "m"), item("b", size = 5, exact = "m")), now).single()
        val second = CleanupCandidateGrouper.group(listOf(item("b", size = 5, exact = "m"), item("a", size = 5, exact = "m")), now).single()
        assertEquals(first.keeperUri, second.keeperUri)
    }

    @Test
    fun `visual cluster with exact member waives keeper and screenshot cluster is listed only`() {
        val groups = CleanupCandidateGrouper.group(
            listOf(
                item("x", size = 8, exact = "m", similar = "c1"),
                item("y", size = 8, similar = "c1"),
                item("s1", size = 4, similar = "c2", contentType = DedupContentType.SCREENSHOT),
                item("s2", size = 4, similar = "c2", contentType = DedupContentType.SCREENSHOT),
            ),
            now,
        )
        val visual = groups.filter { group -> group.kind == CleanupSuggestionKind.VISUAL_DUP }
        assertEquals(2, visual.size)
        val waived = visual.first { group -> group.members.any { member -> member.uri == "y" } }
        assertNull(waived.keeperUri)
        assertEquals(setOf("y"), waived.preselectedUris)
        val listedOnly = visual.first { group -> group.members.any { member -> member.uri == "s1" } }
        assertTrue(listedOnly.preselectedUris.isEmpty())
        // 仅列出簇仍有潜在量：4 + 4 − keeper 4
        assertEquals(4L, listedOnly.potentialBytes)
    }

    @Test
    fun `app noise splits by source in declaration order and never preselects favorites`() {
        val groups = CleanupCandidateGrouper.group(
            listOf(
                item("tg", size = 3, path = "Android/media/org.telegram/t.jpg"),
                item("wx", size = 7, path = "Pictures/WeChat/w.jpg"),
                item("wx-fav", size = 7, path = "Pictures/WeChat/f.jpg", isFavorite = true),
            ),
            now,
        ).filter { group -> group.kind == CleanupSuggestionKind.APP_NOISE }
        assertEquals(listOf(AppSource.WECHAT, AppSource.TELEGRAM), groups.map { group -> group.source })
        assertEquals(setOf("wx"), groups[0].preselectedUris)
    }

    @Test
    fun `large photos are listed with empty preselection`() {
        val large = item("big", size = 30L * 1024 * 1024, pixelArea = 60_000_000L)
        val group = CleanupCandidateGrouper.group(listOf(large), now).single()
        assertEquals(CleanupSuggestionKind.LARGE_PHOTO, group.kind)
        assertFalse(group.suggested)
        assertTrue(group.preselectedUris.isEmpty())
    }

    @Test
    fun `user kept large photo is listed but flagged must keep`() {
        // 大文件组只列出不预选：用户明确保留过的大照片仍留在组内供参考，但标记为必须保留（方案页据此锁定，不可勾选）
        val groups = CleanupCandidateGrouper.group(
            listOf(
                item("big-suppressed", size = 30L * 1024 * 1024, pixelArea = 60_000_000L),
                item("big-user-kept", size = 30L * 1024 * 1024, pixelArea = 60_000_000L),
                item("big-plain", size = 30L * 1024 * 1024, pixelArea = 60_000_000L),
            ),
            now,
            CleanupProtections(keepSuppressedUris = setOf("big-suppressed"), userKeptUris = setOf("big-user-kept")),
        )
        val group = groups.single()
        assertEquals(CleanupSuggestionKind.LARGE_PHOTO, group.kind)
        assertEquals(listOf("big-suppressed", "big-user-kept", "big-plain"), group.members.map { member -> member.uri })
        assertTrue(group.preselectedUris.isEmpty())
        assertEquals(setOf("big-suppressed", "big-user-kept"), group.mustKeepUris)
    }

    @Test
    fun `keep suppressed and user kept uris are never preselected anywhere`() {
        // a(10) 抑制保留、b(30) keeper、c(20) 用户手动保留：预选为空，a / c 都标记为必须保留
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
        val exact = groups.first { group -> group.kind == CleanupSuggestionKind.EXACT_DUP }
        assertTrue(exact.preselectedUris.isEmpty())
        assertEquals(setOf("a", "c"), exact.mustKeepUris)
        // App 转存组：受保护成员整张剔除（不进成员），未受保护的 wx 照常预选
        val noise = groups.first { group -> group.kind == CleanupSuggestionKind.APP_NOISE }
        assertEquals(setOf("wx"), noise.preselectedUris)
        assertEquals(listOf("wx"), noise.members.map { member -> member.uri })
        assertTrue(noise.mustKeepUris.isEmpty())
    }

    @Test
    fun `duplicate group reports must keep members`() {
        val groups = CleanupCandidateGrouper.group(
            listOf(
                item("a", size = 10, exact = "m1"),
                item("b", size = 30, exact = "m1"),
                item("c", size = 20, exact = "m1"),
            ),
            now,
            CleanupProtections(userKeptUris = setOf("c")),
        )
        val group = groups.single()
        assertEquals("b", group.keeperUri)
        assertEquals(setOf("a"), group.preselectedUris)
        assertEquals(setOf("c"), group.mustKeepUris)
    }

    @Test
    fun `person protections apply to app noise and stale screenshots only`() {
        val scarce = item("scarce", size = 7, path = "Pictures/WeChat/s.jpg", personPhotoCount = 2)
        val named = item("named", size = 7, path = "Pictures/WeChat/n.jpg", personPhotoCount = 50)
        val old = item("old", size = 7, path = "Pictures/WeChat/o.jpg", personPhotoCount = 50, captureDate = now - 6L * 365 * 24 * 3600 * 1000)
        val plain = item("plain", size = 7, path = "Pictures/WeChat/p.jpg", personPhotoCount = 50)
        val dupNamed = item("dup-named", size = 9, exact = "m2", personPhotoCount = 50)
        val dupOther = item("dup-other", size = 9, exact = "m2")
        val groups = CleanupCandidateGrouper.group(
            listOf(scarce, named, old, plain, dupNamed, dupOther),
            now,
            CleanupProtections(protectedPersonUris = setOf("named", "dup-named")),
        )
        val noise = groups.first { group -> group.kind == CleanupSuggestionKind.APP_NOISE }
        assertEquals(setOf("plain"), noise.preselectedUris)
        assertEquals(listOf("plain"), noise.members.map { member -> member.uri })
        val exact = groups.first { group -> group.kind == CleanupSuggestionKind.EXACT_DUP }
        assertEquals(2, exact.members.size)
        // 人物保护只作用于 App 转存 / 过期截图：重复组是客观冗余，受保护成员照常预选
        assertEquals(setOf("dup-named"), exact.preselectedUris)
    }

    @Test
    fun `favorite and scarce-person stale screenshots are excluded`() {
        val staleAt = now - 400L * DAY_MILLIS
        val groups = CleanupCandidateGrouper.group(
            listOf(
                item("shot-fav", path = "Pictures/Screenshots/fav.png", isFavorite = true, captureDate = staleAt),
                item("shot-scarce", path = "Pictures/Screenshots/scarce.png", personPhotoCount = 2, captureDate = staleAt),
                item("shot-plain", path = "Pictures/Screenshots/plain.png", captureDate = staleAt),
            ),
            now,
        )
        val stale = groups.single()
        assertEquals(CleanupSuggestionKind.STALE_SCREENSHOT, stale.kind)
        assertEquals(setOf("shot-plain"), stale.preselectedUris)
        // 受保护成员整张剔除，不进成员
        assertEquals(listOf("shot-plain"), stale.members.map { member -> member.uri })
    }

    @Test
    fun `old photo with a face cluster is excluded from app noise`() {
        val sixYearsAgo = now - 6L * 365 * DAY_MILLIS
        val groups = CleanupCandidateGrouper.group(
            listOf(
                item("old-clustered", size = 7, path = "Pictures/WeChat/old.jpg", personPhotoCount = 50, captureDate = sixYearsAgo),
                item("old-unclustered", size = 7, path = "Pictures/WeChat/older.jpg", captureDate = sixYearsAgo),
            ),
            now,
        )
        val noise = groups.single()
        assertEquals(CleanupSuggestionKind.APP_NOISE, noise.kind)
        assertEquals(listOf("old-unclustered"), noise.members.map { member -> member.uri })
        assertEquals(setOf("old-unclustered"), noise.preselectedUris)
    }

    @Test
    fun `summary of groups reproduces rows with same count bytes and cover`() {
        val items = listOf(
            item("a", size = 10, exact = "m1"),
            item("b", size = 30, exact = "m1"),
            item("wx", size = 7, path = "Pictures/WeChat/w.jpg"),
            item("big", size = 30L * 1024 * 1024, pixelArea = 60_000_000L),
        )
        val rows = CleanupSuggestions.of(items, now, CleanupProtections.NONE).rows
        val groups = CleanupCandidateGrouper.group(items, now)
        assertEquals(
            listOf(CleanupSuggestionKind.EXACT_DUP, CleanupSuggestionKind.APP_NOISE, CleanupSuggestionKind.LARGE_PHOTO),
            rows.map { row -> row.kind },
        )
        // 每行的封面 = 该类目全部分组成员里 uri 序最小者
        rows.forEach { row ->
            val members = groups.filter { group -> group.kind == row.kind }.flatMap { group -> group.members }
            assertEquals(members.minOf { member -> member.uri }, row.coverUri)
        }
    }

    @Suppress("LongParameterList") // 测试夹具工厂：与 OrganizeItem 构造参数一一对应（未用到的可选信号走默认值），非生产 API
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
        captureDate: Long = now - 30L * DAY_MILLIS,
    ): OrganizeItem = OrganizeItem(
        uri = name,
        isVideo = false,
        captureDate = captureDate,
        sizeBytes = size,
        relativePath = path ?: if (contentType == DedupContentType.SCREENSHOT) {
            "Pictures/Screenshots/$name.png"
        } else {
            "DCIM/Camera"
        },
        ocrText = null,
        pixelArea = pixelArea,
        labels = if (contentType == DedupContentType.DOCUMENT) "receipt" else null,
        hasFace = false,
        aestheticScore = null,
        faceQualityScore = null,
        isFavorite = isFavorite,
        personPhotoCount = personPhotoCount,
        exactDupGroupSize = if (exact != null) EXACT_GROUP_SIZE else 0,
        exactDupGroupKey = exact,
        similarDupGroupKey = similar,
    )

    companion object {
        private const val DAY_MILLIS = 24L * 60 * 60 * 1000
        private const val EXACT_GROUP_SIZE = 2
    }
}
