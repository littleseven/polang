package com.mamba.picme.domain.chat.taskcenter

import com.mamba.picme.domain.chat.EngineerTaskResolution
import com.mamba.picme.domain.chat.EngineerTaskState
import com.mamba.picme.domain.chat.EngineerTaskStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * 任务卡 L1 模板组装器（[EngineerTaskHtml]）与合帧判定（[EngineerTaskThrottle]）单测。
 */
class EngineerTaskHtmlTest {

    private val palette = EngineerTaskPalette(
        cardBg = "#1A1A1A",
        iconBlockBg = "#222222",
        primary = "#07C160",
        onPrimary = "#FFFFFF",
        error = "#FA5151",
        onError = "#FFFFFF",
        onSurface = "#D5D5D5",
        onSurfaceVariant = "#7F7F7F",
        surfaceVariant = "#2C2C2C",
        outlineVariant = "#2C2C2C",
        neutralChipBg = "#222222",
        neutralChipFg = "#7F7F7F",
    )

    private fun texts(
        metaTurns: String? = "12 轮",
        metaElapsed: String? = "耗时 3:42",
        metaCost: String? = "成本 $0.31",
        usedTurns: String? = metaTurns,
        usedCost: String? = metaCost,
        filesChanged: String? = "3 files changed",
        deliverSummary: String? = null,
        stageLabels: Map<String, String> = emptyMap(),
        stageVerbs: Map<String, String> = emptyMap(),
        reasonMaxTurns: String? = null,
        reasonPhaseTimeout: String? = null,
    ) = EngineerTaskTexts(
        titlePrefix = "工程师任务：",
        badgeLabel = "TASK · HTML",
        chipRunning = "进行中",
        chipAwaiting = "待审批",
        chipCompleted = "已完成",
        chipFailed = "失败",
        chipResolvedContinued = "已继续",
        chipResolvedAbandoned = "已放弃",
        chipResolvedDelivered = "已交付",
        chipResolvedSkipped = "暂不交付",
        expandHint = "点击展开细节 ▾",
        collapseHint = "点击收起 ▴",
        recentEventsCaption = "最近事件",
        metaTurns = metaTurns,
        metaElapsed = metaElapsed,
        metaCost = metaCost,
        reasonPrefix = "截断原因：",
        usedPrefix = "已用：",
        summaryPrefix = "小结：",
        usedTurns = usedTurns,
        usedCost = usedCost,
        filesChanged = filesChanged,
        deliverSummary = deliverSummary,
        stageLabels = stageLabels,
        stageVerbs = stageVerbs,
        reasonMaxTurns = reasonMaxTurns,
        reasonPhaseTimeout = reasonPhaseTimeout,
    )

    private fun runningTask(
        sourceText: String = "修复相册扫描时的崩溃",
        stage: String? = "Edit · 正在修改 TagScanOrchestrator.kt",
        recentStages: List<String> = listOf("Read TagScanOrchestrator.kt", "Edit 2 files", "Bash ./gradlew compile"),
    ) = EngineerTaskState(
        taskId = "task_1",
        sourceText = sourceText,
        status = EngineerTaskStatus.RUNNING,
        stage = stage,
        recentStages = recentStages,
        turns = 12,
        costCents = 31,
        startedAtMs = 1_000L,
        updatedAtMs = 222_000L,
        fileChangeCount = 3,
    )

    private fun zhStageMaps() = EngineerTaskHtml.stageMaps(
        labelRead = "读取文件", labelEdit = "编辑代码", labelBash = "执行命令",
        labelSearch = "搜索代码", labelFileChange = "文件变更", labelTool = "调用工具",
        verbRead = "正在读取", verbEdit = "正在修改", verbBash = "正在执行",
        verbSearch = "正在搜索", verbFileChange = "正在变更", verbTool = "正在处理",
    )

    @Test
    fun `escapeHtml and assemble neutralize html injection`() {
        assertEquals("&lt;script&gt;&amp;quot;&#39;", EngineerTaskHtml.escapeHtml("<script>&quot;'"))
        assertEquals("a&amp;b", EngineerTaskHtml.escapeHtml("a&b"))
        assertEquals("plain 汉字 123", EngineerTaskHtml.escapeHtml("plain 汉字 123"))

        val malicious = """<img src=x onerror="alert(1)"><script>fetch('//evil')</script>"""
        val html = EngineerTaskHtml.assemble(
            runningTask(sourceText = malicious, stage = malicious, recentStages = listOf(malicious)),
            expanded = true,
            palette = palette,
            texts = texts(),
        )
        assertFalse(html.contains("<script>"))
        assertFalse(html.contains("<img "))
        assertTrue(html.contains("<html"))
        assertTrue(html.contains("&lt;script&gt;"))
    }

    @Test
    fun `collapsed running card renders header meta progress and degrades missing fields`() {
        val task = runningTask()
        val html = EngineerTaskHtml.assemble(task, expanded = false, palette = palette, texts = texts())
        assertEquals(html, EngineerTaskHtml.assemble(task, expanded = false, palette = palette, texts = texts()))
        assertNotEquals(html, EngineerTaskHtml.assemble(task, expanded = true, palette = palette, texts = texts()))
        assertTrue(html.contains("TASK · HTML"))
        assertTrue(html.contains("进行中"))
        assertTrue(html.contains("工程师任务：修复相册扫描时的崩溃"))
        assertTrue(html.contains("Edit · 正在修改 TagScanOrchestrator.kt"))
        assertTrue(html.contains("12 轮 ｜ 耗时 3:42 ｜ 成本 $0.31"))
        assertTrue(html.contains("<div class=\"ptrack\""))
        assertTrue(html.contains("点击展开细节 ▾"))
        assertFalse(html.contains("最近事件"))

        val sparse = EngineerTaskHtml.assemble(
            task = runningTask(stage = null, recentStages = emptyList()),
            expanded = false,
            palette = palette,
            texts = texts(metaElapsed = null),
        )
        assertFalse(sparse.contains("<div class=\"stage\">"))
        assertTrue(sparse.contains("width:10%"))
        assertFalse(sparse.contains("点击展开"))
        assertTrue(sparse.contains("12 轮 ｜ 成本 $0.31"))

        val noMeta = EngineerTaskHtml.assemble(
            task = runningTask(recentStages = listOf("Read")),
            expanded = false,
            palette = palette,
            texts = texts(metaTurns = null, metaElapsed = null, metaCost = null),
        )
        assertFalse(noMeta.contains(" ｜ "))

        assertEquals(10, EngineerTaskHtml.progressFraction(runningTask(recentStages = emptyList())))
        assertEquals(50, EngineerTaskHtml.progressFraction(runningTask(recentStages = List(4) { "S$it" })))
        assertEquals(80, EngineerTaskHtml.progressFraction(runningTask(recentStages = List(20) { "S$it" })))
    }

    @Test
    fun `awaiting continue renders localized reason summary and hides progress`() {
        val localized = texts(reasonMaxTurns = "达到最大轮次", reasonPhaseTimeout = "阶段超时")
        assertEquals("达到最大轮次", EngineerTaskHtml.truncatedReasonLabel("max_turns", localized))
        assertEquals("阶段超时", EngineerTaskHtml.truncatedReasonLabel("phase_timeout", localized))
        assertEquals("other_reason", EngineerTaskHtml.truncatedReasonLabel("other_reason", localized))
        assertEquals("max_turns", EngineerTaskHtml.truncatedReasonLabel("max_turns", texts()))

        val base = runningTask().copy(status = EngineerTaskStatus.AWAITING_CONTINUE, truncatedReason = "max_turns")
        val html = EngineerTaskHtml.assemble(base, expanded = false, palette = palette, texts = localized)
        assertTrue(html.contains("截断原因：达到最大轮次"))
        assertFalse(html.contains("max_turns"))
        assertTrue(html.contains("已用：12 轮 ｜ 成本 $0.31"))
        assertTrue(html.contains("待审批"))
        assertFalse(html.contains("<div class=\"ptrack\""))
        assertFalse(html.contains("小结："))

        val withSummary = EngineerTaskHtml.assemble(
            base.copy(resultSummary = "已完成根因定位与修复，编译验证中断"),
            expanded = false,
            palette = palette,
            texts = localized,
        )
        assertTrue(withSummary.contains("小结：已完成根因定位与修复，编译验证中断"))
    }

    @Test
    fun `expanded card renders timeline cap and non-running done markers`() {
        val html = EngineerTaskHtml.assemble(runningTask(), expanded = true, palette = palette, texts = texts())
        assertTrue(html.contains("<div class=\"divider\""))
        assertTrue(html.contains("最近事件"))
        assertTrue(html.contains("3 files changed"))
        assertTrue(html.contains("点击收起 ▴"))
        assertTrue(html.contains("&#10003;"))
        assertTrue(html.contains("&#9679;"))
        assertTrue(html.contains("color:#07C160\">Bash ./gradlew compile"))
        assertFalse(html.contains("&#9675;"))

        val capped = EngineerTaskHtml.assemble(
            runningTask(stage = "Stage12", recentStages = (1..12).map { "Stage$it" }),
            expanded = true,
            palette = palette,
            texts = texts(),
        )
        assertTrue(capped.contains("&#8230;"))
        assertEquals(9, Regex("class=\"tlrow\"").findAll(capped).count())
        assertTrue(capped.contains("Stage5<"))

        val paused = EngineerTaskHtml.assemble(
            runningTask().copy(status = EngineerTaskStatus.AWAITING_CONTINUE, truncatedReason = "max_turns"),
            expanded = true,
            palette = palette,
            texts = texts(),
        )
        assertTrue(paused.contains("&#10003;"))
        assertFalse(paused.contains("&#9679;"))
    }

    @Test
    fun `stage parsing and localization format timeline and stage lines`() {
        assertEquals("Read" to "TagScanOrchestrator.kt", EngineerTaskHtml.parseStage("Read  TagScanOrchestrator.kt"))
        assertEquals("file_change" to "Login.kt", EngineerTaskHtml.parseStage("file_change:Login.kt"))
        assertEquals("Edit" to "", EngineerTaskHtml.parseStage("Edit"))

        val maps = zhStageMaps()
        val localized = texts(stageLabels = maps.labels, stageVerbs = maps.verbs)
        assertEquals("编辑代码", maps.labels["Write"])
        assertEquals("正在处理", maps.verbs["tool"])
        assertEquals("Edit · 正在修改 TagScanOrchestrator.kt", EngineerTaskHtml.stageLine("Edit  TagScanOrchestrator.kt", localized))
        assertEquals("文件变更 · Login.kt", EngineerTaskHtml.stageLine("file_change:Login.kt", localized))
        assertEquals("Foo · 正在处理", EngineerTaskHtml.stageLine("Foo", localized))
        assertEquals("Edit  X.kt", EngineerTaskHtml.stageLine("Edit  X.kt", texts()))

        val html = EngineerTaskHtml.assemble(
            runningTask(
                stage = "Bash  ./gradlew compile",
                recentStages = listOf("Read  TagScanOrchestrator.kt", "Edit  2 files", "Bash  ./gradlew compile"),
            ),
            expanded = true,
            palette = palette,
            texts = localized,
        )
        assertTrue(html.contains("读取文件 · TagScanOrchestrator.kt"))
        assertTrue(html.contains("color:#07C160\">执行命令 · ./gradlew compile"))
        assertTrue(html.contains("Read  TagScanOrchestrator.kt"))
        assertTrue(html.contains("Bash · 正在执行 ./gradlew compile"))
    }

    @Test
    fun `terminal and resolution states apply chip and error block rules`() {
        val completed = runningTask().copy(status = EngineerTaskStatus.COMPLETED, resultSummary = "修复完成")
        val completedHtml = EngineerTaskHtml.assemble(completed, expanded = false, palette = palette, texts = texts())
        assertTrue(completedHtml.contains("已完成"))
        assertTrue(completedHtml.contains("background:var(--primary);color:var(--on-primary)"))
        assertFalse(completedHtml.contains("background:var(--neutral)"))

        val abandonedHtml = EngineerTaskHtml.assemble(
            completed.copy(resolution = EngineerTaskResolution.ABANDONED),
            expanded = false,
            palette = palette,
            texts = texts(),
        )
        assertTrue(abandonedHtml.contains("已放弃"))
        assertTrue(abandonedHtml.contains("var(--neutral-fg)"))
        assertFalse(abandonedHtml.contains("var(--primary);color:var(--on-primary)"))

        val failedHtml = EngineerTaskHtml.assemble(
            runningTask().copy(status = EngineerTaskStatus.FAILED, errorSummary = "connection lost"),
            expanded = false,
            palette = palette,
            texts = texts(),
        )
        assertTrue(failedHtml.contains("#FA515114"))
        assertTrue(failedHtml.contains("connection lost"))
        assertFalse(failedHtml.contains("<div class=\"ptrack\""))

        val unresolvedErr = EngineerTaskHtml.assemble(
            completed.copy(errorSummary = "boom"),
            expanded = false,
            palette = palette,
            texts = texts(),
        )
        assertFalse(unresolvedErr.contains("boom"))
        val resolvedErr = EngineerTaskHtml.assemble(
            completed.copy(errorSummary = "boom", resolution = EngineerTaskResolution.CONTINUED),
            expanded = false,
            palette = palette,
            texts = texts(),
        )
        assertTrue(resolvedErr.contains("boom"))
    }
}

/** 500ms 合帧判定（spec §7）：状态/裁决跃迁即时，RUNNING 字段微更新合帧。 */
class EngineerTaskThrottleTest {

    @Test
    fun `throttle is immediate on appearance or state transition and coalesces micro updates`() {
        val running = state(status = EngineerTaskStatus.RUNNING, stage = "Read", turns = 3, recentStages = listOf("Read"))
        assertTrue(EngineerTaskThrottle.isImmediate(null, running))
        assertTrue(EngineerTaskThrottle.isImmediate(running, running.copy(status = EngineerTaskStatus.AWAITING_CONTINUE)))

        val awaiting = state(status = EngineerTaskStatus.AWAITING_CONTINUE)
        assertTrue(EngineerTaskThrottle.isImmediate(awaiting, awaiting.copy(resolution = EngineerTaskResolution.CONTINUED)))

        val microUpdate = running.copy(stage = "Edit", turns = 4, recentStages = listOf("Read", "Edit"), updatedAtMs = 9_999L)
        assertFalse(EngineerTaskThrottle.isImmediate(running, microUpdate))
    }

    private fun state(
        status: EngineerTaskStatus = EngineerTaskStatus.RUNNING,
        stage: String? = null,
        turns: Int = 0,
        recentStages: List<String> = emptyList(),
        updatedAtMs: Long = 1_000L,
        resolution: EngineerTaskResolution? = null,
    ) = EngineerTaskState(
        taskId = "task_t",
        sourceText = "s",
        status = status,
        stage = stage,
        recentStages = recentStages,
        turns = turns,
        startedAtMs = 0L,
        updatedAtMs = updatedAtMs,
        resolution = resolution,
    )
}
