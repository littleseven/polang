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
    fun `summary 不含任何 uri`() {
        val uris = listOf("content://media/external/images/media/11", "content://media/external/images/media/12")
        val plan = CleanupPlan(
            id = "p1",
            createdAt = 1L,
            groups = listOf(group(CleanupCategory.EXACT_DUP, sizes = listOf(3L * MB, 2L * MB), uris = uris)),
            selectedUris = setOf(uris[1]),
        )

        val text = CleanupToolTexts.summary(plan)

        for (uri in uris) {
            assertFalse("方案明细不进 LLM 上下文：$uri", text.contains(uri))
        }
        assertFalse(text.contains("content://"))
        assertFalse(text.contains("/storage/"))
        assertTrue("planId 要给模型续跑用", text.contains("planId: p1"))
    }

    @Test
    fun `失败结论只带异常类名，不带原始 message`() {
        // 媒体库查询抛的 SecurityException 文本里可能有 content:// uri；结论会进 LLM 上下文，只能带类名
        val text = CleanupToolOutcomeTexts.failed("生成清理方案", SecurityException("content://media/external/photo/42"))

        assertFalse(text.contains("content://"))
        assertTrue(text.contains("SecurityException"))
        assertTrue(text.contains("稍后重试"))
    }

    @Test
    fun `summary 列出有勾选的类目与字节数`() {
        val plan = CleanupPlan(
            id = "p1",
            createdAt = 1L,
            groups = listOf(
                group(CleanupCategory.EXACT_DUP, sizes = listOf(10L, 20L), uris = listOf("d0", "d1")),
                group(CleanupCategory.STALE_SCREENSHOT, sizes = listOf(MB), uris = listOf("s0")),
                // 大文件照片只列出不勾选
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
        assertFalse("只列出的类目不算勾选", text.contains("大文件照片 2 项"))
        assertTrue("引导去方案页批准", text.contains("「批准清理」"))
    }

    @Test
    fun `summary 没有勾选时如实说没有勾选`() {
        val plan = CleanupPlan(
            id = "p1",
            createdAt = 1L,
            groups = listOf(group(CleanupCategory.STALE_SCREENSHOT, sizes = listOf(MB), uris = listOf("s0"))),
            selectedUris = emptySet(),
        )

        val text = CleanupToolTexts.summary(plan)

        assertTrue(text.contains("默认勾选 0 项，预计释放 0 B"))
        assertTrue(text.contains("当前没有勾选任何内容。"))
        assertFalse(text.contains("分类："))
        assertFalse(text.contains("另有"))
        assertFalse(text.contains("受保护"))
    }

    /** D5：按去重分析状态各追加一句（分析中 / 过旧 / 有新结果），只说状态与下一步，不带方案明细。 */
    @Test
    fun `summary 的去重状态句不含 uri`() {
        val uris = listOf("content://media/external/images/media/21", "content://media/external/images/media/22")
        val plan = CleanupPlan(
            id = "p1",
            createdAt = 1L,
            groups = listOf(group(CleanupCategory.EXACT_DUP, sizes = listOf(3L * MB, 2L * MB), uris = uris)),
            selectedUris = setOf(uris[1]),
        )
        val notes = mapOf(
            DedupCoverage.Analyzing to CleanupToolTexts.DEDUP_ANALYZING_NOTE,
            DedupCoverage.Stale to CleanupToolTexts.DEDUP_STALE_NOTE,
            DedupCoverage.Updatable to CleanupToolTexts.DEDUP_UPDATABLE_NOTE,
        )

        notes.forEach { (coverage, note) ->
            val text = CleanupToolTexts.summary(plan, dedupCoverage = coverage)

            assertTrue("coverage=$coverage 要提这一句", text.contains(note))
            // 只提当前状态那一句
            notes.values.filter { other -> other != note }.forEach { other -> assertFalse(text.contains(other)) }
            for (uri in uris) {
                assertFalse("方案明细不进 LLM 上下文：$uri", text.contains(uri))
            }
            assertFalse(text.contains("content://"))
            assertFalse(text.contains("/storage/"))
        }

        // 新鲜：三句都不提；不传状态（既有调用方）等同于新鲜
        val fresh = CleanupToolTexts.summary(plan, dedupCoverage = DedupCoverage.Fresh)
        notes.values.forEach { note -> assertFalse(fresh.contains(note)) }
        assertEquals(fresh, CleanupToolTexts.summary(plan))
    }

    @Test
    fun `story 含三段互斥账目与来源`() {
        // 截图 ⊂ 照片 ∪ 视频：截图 800 KB 里有 500 KB 是照片、300 KB 是录屏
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
    }

    @Test
    fun `story 没有可释放内容时不引导生成方案`() {
        val text = CleanupToolTexts.story(EMPTY_STORY)

        assertTrue(text.contains("相册共 0 B"))
        assertTrue(text.contains("一年以上的旧截图 0 张（0 B）。"))
        assertTrue(text.contains("占用最多的来源："))
        assertTrue(text.contains("预计可释放 0 B"))
        assertFalse(text.contains("prepare_cleanup_plan"))
    }

    @Test
    fun `bytes 按量级格式化且边界正确`() {
        assertEquals("0 B", CleanupToolTexts.bytes(0))
        assertEquals("1023 B", CleanupToolTexts.bytes(KB - 1))
        assertEquals("1 KB", CleanupToolTexts.bytes(KB))
        assertEquals("1023 KB", CleanupToolTexts.bytes(MB - KB))
        assertEquals("1.0 MB", CleanupToolTexts.bytes(MB))
        assertEquals("1.5 MB", CleanupToolTexts.bytes(MB + 512 * KB))
        assertEquals("1024.0 MB", CleanupToolTexts.bytes(GB - 1))
        assertEquals("1.00 GB", CleanupToolTexts.bytes(GB))
        assertEquals("1.29 GB", CleanupToolTexts.bytes(GB + 300 * MB))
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

        /** 空账本：没有可释放内容。 */
        val EMPTY_STORY = StorageStory(
            totalBytes = 0,
            photoBytes = 0,
            videoBytes = 0,
            screenshotBytes = 0,
            screenshotPhotoBytes = 0,
            staleScreenshotCount = 0,
            staleScreenshotBytes = 0,
            sourceLedgers = emptyList(),
            reclaimBytes = 0,
        )
    }
}
