package com.mamba.picme.domain.cleanup

import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.organize.SourceLedger
import com.mamba.picme.domain.organize.StorageStory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 给 LLM 的结论文案：[PRIVACY] 不漏 uri，数字与类目如实，存储叙事三段互斥账目 + 来源 + 预计可释放。 */
class CleanupToolTextsTest {

    @Test
    fun `summary and failure texts never leak uris or raw exception messages`() {
        val uris = listOf("content://media/external/images/media/11", "content://media/external/images/media/12")
        val plan = CleanupPlan(
            id = "p1",
            createdAt = 1L,
            groups = listOf(group(CleanupCategory.EXACT_DUP, sizes = listOf(3L * MB, 2L * MB), uris = uris)),
            selectedUris = setOf(uris[1]),
        )

        val baseText = CleanupToolTexts.summary(plan)
        for (uri in uris) {
            assertFalse("方案明细不进 LLM 上下文：$uri", baseText.contains(uri))
        }
        assertFalse(baseText.contains("content://"))
        assertFalse(baseText.contains("/storage/"))
        assertTrue("planId 要给模型续跑用", baseText.contains("planId: p1"))

        val notes = mapOf(
            DedupCoverage.Analyzing to CleanupToolTexts.DEDUP_ANALYZING_NOTE,
            DedupCoverage.Stale to CleanupToolTexts.DEDUP_STALE_NOTE,
            DedupCoverage.Updatable to CleanupToolTexts.DEDUP_UPDATABLE_NOTE,
        )
        notes.forEach { (coverage, note) ->
            val text = CleanupToolTexts.summary(plan, dedupCoverage = coverage)
            assertTrue("coverage=$coverage 要提这一句", text.contains(note))
            notes.values.filter { it != note }.forEach { other -> assertFalse(text.contains(other)) }
            for (uri in uris) assertFalse(text.contains(uri))
            assertFalse(text.contains("content://"))
            assertFalse(text.contains("/storage/"))
        }
        val fresh = CleanupToolTexts.summary(plan, dedupCoverage = DedupCoverage.Fresh)
        notes.values.forEach { note -> assertFalse(fresh.contains(note)) }
        assertEquals(fresh, baseText)

        val failText = CleanupToolOutcomeTexts.failed("生成清理方案", SecurityException("content://media/external/photo/42"))
        assertFalse(failText.contains("content://"))
        assertTrue(failText.contains("SecurityException"))
        assertTrue(failText.contains("稍后重试"))
    }

    @Test
    fun `summary formats selected categories, reference-only items, and empty selection`() {
        val plan = CleanupPlan(
            id = "p1",
            createdAt = 1L,
            groups = listOf(
                group(CleanupCategory.EXACT_DUP, sizes = listOf(10L, 20L), uris = listOf("d0", "d1")),
                group(CleanupCategory.STALE_SCREENSHOT, sizes = listOf(MB), uris = listOf("s0")),
                group(CleanupCategory.LARGE_PHOTO, sizes = listOf(5 * MB, 6 * MB), uris = listOf("l0", "l1")),
            ),
            selectedUris = setOf("d0", "d1", "s0"),
            protectedCount = 3,
        )
        val text = CleanupToolTexts.summary(plan)
        assertTrue(text.contains("默认勾选 3 项，预计释放 1.0 MB"))
        assertTrue(text.contains("分类：完全重复的照片 2 项（30 B）、过期截图 1 项（1.0 MB）。"))
        assertTrue(text.contains("另有 2 张大文件照片只是列出来供参考、默认不勾选。"))
        assertTrue(text.contains("已自动排除 3 张受保护的照片。"))
        assertFalse(text.contains("大文件照片 2 项"))
        assertTrue(text.contains("「批准清理」"))

        val emptyPlan = CleanupPlan(
            id = "p1",
            createdAt = 1L,
            groups = listOf(group(CleanupCategory.STALE_SCREENSHOT, sizes = listOf(MB), uris = listOf("s0"))),
            selectedUris = emptySet(),
        )
        val emptyText = CleanupToolTexts.summary(emptyPlan)
        assertTrue(emptyText.contains("默认勾选 0 项，预计释放 0 B"))
        assertTrue(emptyText.contains("当前没有勾选任何内容。"))
        assertFalse(emptyText.contains("分类："))
        assertFalse(emptyText.contains("另有"))
        assertFalse(emptyText.contains("受保护"))
    }

    @Test
    fun `story formats exclusive ledger parts, sources, and conditional plan guidance`() {
        val story = StorageStory(
            totalBytes = 2 * GB + 2 * MB + 500 * KB + 300 * KB,
            photoBytes = 2 * MB + 500 * KB,
            videoBytes = 2 * GB + 300 * KB,
            screenshotBytes = 800 * KB,
            screenshotPhotoBytes = 500 * KB,
            staleScreenshotCount = 3,
            staleScreenshotBytes = 300 * KB,
            sourceLedgers = listOf(
                SourceLedger(source = AppSource.CAMERA, count = 5, bytes = GB),
                SourceLedger(source = AppSource.WECHAT, count = 9, bytes = 500 * KB),
                SourceLedger(source = AppSource.SCREENSHOTS, count = 2, bytes = 300 * KB),
            ),
            reclaimBytes = MB + 512 * KB,
        )
        val text = CleanupToolTexts.story(story)
        assertTrue(text.contains("相册共 2.00 GB；照片 2.0 MB（不含截图）、视频 2.00 GB（不含录屏）、截图 800 KB（含录屏）。"))
        assertTrue(text.contains("一年以上的旧截图 3 张（300 KB）。"))
        assertTrue(text.contains("占用最多的来源：相机 1.00 GB、微信 500 KB、截图 300 KB。"))
        assertTrue(text.contains("预计可释放 1.5 MB（只含重复照片、过期截图、低价值应用转存，不含低质量照片）。"))
        assertTrue(text.contains("用户想清理时调用 prepare_cleanup_plan 生成方案。"))

        val emptyText = CleanupToolTexts.story(EMPTY_STORY)
        assertTrue(emptyText.contains("相册共 0 B"))
        assertTrue(emptyText.contains("预计可释放 0 B"))
        assertFalse(emptyText.contains("prepare_cleanup_plan"))
    }

    @Test
    fun `bytes formats across B, KB, MB, and GB boundaries`() {
        val cases = listOf(
            0L to "0 B",
            KB - 1 to "1023 B",
            KB to "1 KB",
            MB - KB to "1023 KB",
            MB to "1.0 MB",
            MB + 512 * KB to "1.5 MB",
            GB - 1 to "1024.0 MB",
            GB to "1.00 GB",
            GB + 300 * MB to "1.29 GB",
        )
        for ((input, expected) in cases) {
            assertEquals("bytes=$input", expected, CleanupToolTexts.bytes(input))
        }
    }

    private fun group(category: CleanupCategory, sizes: List<Long>, uris: List<String>): CleanupPlanGroup =
        CleanupPlanGroup(
            category = category,
            sourceApp = null,
            members = sizes.mapIndexed { index, size ->
                CleanupPlanMember(uri = uris[index], sizeBytes = size, captureDate = 0L, keeper = false)
            },
            preselectedUris = uris.toSet(),
        )

    private companion object {
        const val KB: Long = 1L shl 10
        const val MB: Long = 1L shl 20
        const val GB: Long = 1L shl 30

        val EMPTY_STORY = StorageStory(
            totalBytes = 0, photoBytes = 0, videoBytes = 0,
            screenshotBytes = 0, screenshotPhotoBytes = 0,
            staleScreenshotCount = 0, staleScreenshotBytes = 0,
            sourceLedgers = emptyList(), reclaimBytes = 0,
        )
    }
}
