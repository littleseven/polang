package com.mamba.picme.domain.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant

/**
 * [flattenChatItems]（ADR-016 M4，spec §7.2/§7.3）钉桩：
 * 拍平粒度 / key 与 contentType / turn 边界 / 流式卡 part 三分流 / paced 文本覆盖。
 */
class ChatListFlattenerTest {

    private fun textPart(id: String, text: String, state: PartState = PartState.DONE) =
        MessagePart.Text(partId = id, markdown = text, state = state)

    private fun agentText(id: String, text: String, parts: List<MessagePart>? = null) = ChatMessage(
        id = id,
        type = ChatMessageType.TEXT,
        content = text,
        role = ModelInputRole.ASSISTANT,
        parts = parts ?: listOf(textPart("p0", text)),
    )

    @Test
    fun `user message flattens to a single whole item and opens a turn`() {
        val items = flattenChatItems(
            listOf(
                ChatMessage(id = "u1", type = ChatMessageType.TEXT, content = "你好", role = ModelInputRole.USER),
                agentText("a1", "你好呀"),
            ),
        )
        assertEquals(2, items.size)
        assertEquals(ChatListItem.TYPE_USER_MESSAGE, items[0].contentType)
        assertEquals("u1:whole", items[0].key)
        assertEquals(0, items[0].turnIndex)
        assertTrue(items[0].isTurnStart)
        assertEquals(ChatListItem.TYPE_AGENT_TEXT, items[1].contentType)
        assertEquals("a1:p0", items[1].key)
        assertEquals(0, items[1].turnIndex)
        assertFalse(items[1].isTurnStart)
        // 用户消息与后续 agent 文本不合并（merge 仅限同 turn 相邻 agent 文本）
        assertFalse(items[1].mergeWithPrevious)
    }

    @Test
    fun `second user message starts a new turn`() {
        val items = flattenChatItems(
            listOf(
                ChatMessage(id = "u1", type = ChatMessageType.TEXT, content = "一", role = ModelInputRole.USER),
                agentText("a1", "答一"),
                ChatMessage(id = "u2", type = ChatMessageType.TEXT, content = "二", role = ModelInputRole.USER),
                agentText("a2", "答二"),
            ),
        )
        assertEquals(listOf(0, 0, 1, 1), items.map { it.turnIndex })
        assertEquals(listOf(true, false, true, false), items.map { it.isTurnStart })
    }

    @Test
    fun `leading agent message forms its own turn`() {
        val items = flattenChatItems(
            listOf(
                agentText("a0", "欢迎"),
                ChatMessage(id = "u1", type = ChatMessageType.TEXT, content = "问", role = ModelInputRole.USER),
            ),
        )
        assertEquals(listOf(0, 1), items.map { it.turnIndex })
        assertTrue(items[0].isTurnStart)
        assertTrue(items[1].isTurnStart)
    }

    @Test
    fun `agent message with multiple parts flattens to per part items`() {
        val message = ChatMessage(
            id = "a1",
            type = ChatMessageType.TEXT,
            content = "",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(
                textPart("p0", "统计如下"),
                MessagePart.Chart(partId = "p1", svg = "<svg/>"),
                textPart("p2", "以上"),
            ),
        )
        val items = flattenChatItems(listOf(message))
        assertEquals(listOf("a1:p0", "a1:p1", "a1:p2"), items.map { it.key })
        assertEquals(
            listOf(ChatListItem.TYPE_AGENT_TEXT, ChatListItem.TYPE_CHART, ChatListItem.TYPE_AGENT_TEXT),
            items.map { it.contentType },
        )
        assertEquals(listOf(false, false, true), items.map { it.isLastPartOfMessage })
        // 卡片隔开的两个文本不合并
        assertFalse(items[2].mergeWithPrevious)
    }

    @Test
    fun `adjacent agent text items in one turn merge`() {
        val streaming = ChatMessage(
            id = "s1",
            type = ChatMessageType.TEXT,
            content = "paced",
            role = ModelInputRole.ASSISTANT,
            isStreaming = true,
            parts = listOf(
                textPart("txt-0", "第一轮"),
                textPart("txt-1", "第二轮", PartState.STREAMING),
            ),
        )
        val items = flattenChatItems(listOf(streaming))
        assertEquals(2, items.size)
        assertFalse(items[0].mergeWithPrevious)
        assertTrue(items[1].mergeWithPrevious)
    }

    @Test
    fun `streaming open text part renders paced content with cursor`() {
        val streaming = ChatMessage(
            id = "s1",
            type = ChatMessageType.TEXT,
            content = "打字中",
            role = ModelInputRole.ASSISTANT,
            isStreaming = true,
            showCursor = true,
            parts = listOf(textPart("txt-0", "全量快照", PartState.STREAMING)),
        )
        val item = flattenChatItems(listOf(streaming)).single()
        assertEquals("打字中", item.textOverride)
        assertTrue(item.showCursor)
    }

    @Test
    fun `done text part has no override and no cursor`() {
        val streaming = ChatMessage(
            id = "s1",
            type = ChatMessageType.TEXT,
            content = "正在调用工具",
            role = ModelInputRole.ASSISTANT,
            isStreaming = true,
            showCursor = false,
            parts = listOf(textPart("txt-0", "已完成")),
        )
        val item = flattenChatItems(listOf(streaming)).single()
        assertNull(item.textOverride)
        assertFalse(item.showCursor)
    }

    @Test
    fun `filled streaming card parts are skipped only after persisted row arrives`() {
        val streaming = ChatMessage(
            id = "s1",
            type = ChatMessageType.TEXT,
            content = "",
            role = ModelInputRole.ASSISTANT,
            isStreaming = true,
            parts = listOf(
                MessagePart.Chart(partId = "call-0", svg = "<svg/>", state = ToolPartState.OUTPUT_AVAILABLE),
                MessagePart.HtmlCard(partId = "call-1", html = "", state = ToolPartState.INPUT_STREAMING),
                MessagePart.Chart(partId = "call-2", svg = "", state = ToolPartState.OUTPUT_ERROR),
            ),
        )
        // 产物行（chart_ 前缀独立消息行，content 与 part 负载同值）已在列表中：
        // OUTPUT_AVAILABLE 跳过（双显禁止）；占位与失败保留
        val persistedChartRow = ChatMessage(
            id = "chart_1",
            type = ChatMessageType.CHART,
            content = "<svg/>",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(MessagePart.Chart(partId = "p0", svg = "<svg/>")),
        )
        val items = flattenChatItems(listOf(streaming, persistedChartRow))
        assertEquals(
            listOf("s1:call-1", "s1:call-2", "chart_1:p0"),
            items.map { it.key },
        )
        assertEquals(
            listOf(ChatListItem.TYPE_TOOL_PLACEHOLDER, ChatListItem.TYPE_TOOL_ERROR, ChatListItem.TYPE_CHART),
            items.map { it.contentType },
        )
    }

    @Test
    fun `filled streaming card part renders inline until persisted row arrives`() {
        // 🟡3 窗口期钉桩：feedToolOutput 已同步填满占位 part，但 Room invalidation 尚未把
        // 产物行送进列表——卡 part 必须继续按 OUTPUT_AVAILABLE 负载原位渲染（交错位），
        // 不得提前跳过造成窗口期卡片闪失
        val streaming = ChatMessage(
            id = "s1",
            type = ChatMessageType.TEXT,
            content = "",
            role = ModelInputRole.ASSISTANT,
            isStreaming = true,
            parts = listOf(
                textPart("txt-0", "统计如下"),
                MessagePart.Chart(partId = "call-0", svg = "<svg/>", state = ToolPartState.OUTPUT_AVAILABLE),
                MessagePart.HtmlCard(partId = "call-1", html = "<html/>", state = ToolPartState.OUTPUT_AVAILABLE),
            ),
        )
        val items = flattenChatItems(listOf(streaming))
        assertEquals(listOf("s1:txt-0", "s1:call-0", "s1:call-1"), items.map { it.key })
        assertEquals(
            listOf(ChatListItem.TYPE_AGENT_TEXT, ChatListItem.TYPE_CHART, ChatListItem.TYPE_HTML_CARD),
            items.map { it.contentType },
        )
    }

    @Test
    fun `historical card row of other turn does not trigger early skip`() {
        // 🟡3 负载锚定：旧 turn 的历史卡行（负载不同）不得让本 turn 新填充的卡 part 提前跳过
        val historicalChartRow = ChatMessage(
            id = "chart_old",
            type = ChatMessageType.CHART,
            content = "<svg>old</svg>",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(MessagePart.Chart(partId = "p0", svg = "<svg>old</svg>")),
        )
        val streaming = ChatMessage(
            id = "s1",
            type = ChatMessageType.TEXT,
            content = "",
            role = ModelInputRole.ASSISTANT,
            isStreaming = true,
            parts = listOf(
                MessagePart.Chart(partId = "call-0", svg = "<svg>new</svg>", state = ToolPartState.OUTPUT_AVAILABLE),
            ),
        )
        val items = flattenChatItems(listOf(historicalChartRow, streaming))
        assertEquals(listOf("chart_old:p0", "s1:call-0"), items.map { it.key })
    }

    @Test
    fun `persisted chart part always renders`() {
        val persisted = ChatMessage(
            id = "c1",
            type = ChatMessageType.CHART,
            content = "<svg/>",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(MessagePart.Chart(partId = "p0", svg = "<svg/>")),
        )
        val items = flattenChatItems(listOf(persisted))
        assertEquals(1, items.size)
        assertEquals(ChatListItem.TYPE_CHART, items[0].contentType)
    }

    // ── OpenUI GenUI 卡分派（openui P1） ────────────────────────────

    @Test
    fun `tombstone part flattens to tombstone content type`() {
        // 前向兼容兜底（2026-11-08）：未知/损坏 part 原位渲染占位卡，块序保住
        val message = ChatMessage(
            id = "u1",
            type = ChatMessageType.TEXT,
            content = "",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(
                MessagePart.Text("p0", "前文", PartState.DONE),
                MessagePart.Tombstone("p1", originalType = "tool_video_edit"),
                MessagePart.Text("p2", "后文", PartState.DONE),
            ),
        )
        val items = flattenChatItems(listOf(message))
        assertEquals(3, items.size)
        assertEquals(ChatListItem.TYPE_AGENT_TEXT, items[0].contentType)
        assertEquals(ChatListItem.TYPE_TOMBSTONE, items[1].contentType)
        assertEquals("u1:p1", items[1].key)
        assertEquals(ChatListItem.TYPE_AGENT_TEXT, items[2].contentType)
    }

    // ── 值域终态三新桶（reasoning / source chips / tombstone，spec §6.1/§6.2） ──

    @Test
    fun `reasoning part flattens to reasoning bucket`() {
        // 思考链独立折叠块：不落正文桶（防思考链以正文形态双显），排序保 part 序
        val message = ChatMessage(
            id = "r1",
            type = ChatMessageType.TEXT,
            content = "答案",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(
                MessagePart.Reasoning("p0", text = "先想再答"),
                textPart("p1", "答案"),
            ),
        )
        val items = flattenChatItems(listOf(message))
        assertEquals(listOf(ChatListItem.TYPE_REASONING, ChatListItem.TYPE_AGENT_TEXT), items.map { it.contentType })
        assertEquals(listOf("r1:p0", "r1:p1"), items.map { it.key })
        assertEquals(listOf(true, false), items.map { it.isTurnStart })
        assertEquals(listOf(false, true), items.map { it.isLastPartOfMessage })
    }

    @Test
    fun `consecutive source parts aggregate into one chips item`() {
        // spec §6.2：连续 SourceUrl/SourceDocument parts 聚合单条 chips item
        //（key = messageId:source_chips，part 锚首个 source part）
        val message = ChatMessage(
            id = "s1",
            type = ChatMessageType.TEXT,
            content = "结果如下",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(
                textPart("p0", "结果如下"),
                MessagePart.SourceUrl("p1", sourceId = "s0", url = "https://a.com", title = "A"),
                MessagePart.SourceUrl("p2", sourceId = "s1", url = "https://b.com"),
                MessagePart.SourceDocument("p3", sourceId = "s2", mediaType = "text/html", title = "Doc"),
            ),
        )
        val items = flattenChatItems(listOf(message))
        assertEquals(2, items.size)
        assertEquals(
            listOf(ChatListItem.TYPE_AGENT_TEXT, ChatListItem.TYPE_SOURCE_CHIPS),
            items.map { it.contentType },
        )
        assertEquals("s1:source_chips", items[1].key)
        assertEquals("p1", items[1].part?.partId)
        assertFalse(items[0].isLastPartOfMessage)
        assertTrue(items[1].isLastPartOfMessage)
    }

    @Test
    fun `multiple source runs get unique chip keys`() {
        // 防御钉：多段 run（parts-first 自由构造）不得产出重复 LazyColumn key
        val message = ChatMessage(
            id = "m1",
            type = ChatMessageType.TEXT,
            content = "中",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(
                MessagePart.SourceUrl("p0", sourceId = "s0", url = "https://a.com"),
                textPart("p1", "中"),
                MessagePart.SourceDocument("p2", sourceId = "s2", mediaType = "text/html", title = "Doc"),
            ),
        )
        val items = flattenChatItems(listOf(message))
        assertEquals(3, items.size)
        assertEquals(listOf("m1:source_chips", "m1:p1", "m1:source_chips1"), items.map { it.key })
        assertEquals(
            listOf(ChatListItem.TYPE_SOURCE_CHIPS, ChatListItem.TYPE_AGENT_TEXT, ChatListItem.TYPE_SOURCE_CHIPS),
            items.map { it.contentType },
        )
    }

    @Test
    fun `openui card part flattens to openui card content type`() {
        val message = ChatMessage(
            id = "o1",
            type = ChatMessageType.OPENUI_CARD,
            content = "",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(
                MessagePart.OpenUiCard(
                    partId = "p0",
                    program = "root = Card([Text(\"hi\")])",
                    fallbackSummary = "327 张，数据在原设备",
                ),
            ),
        )
        val items = flattenChatItems(listOf(message))
        assertEquals(1, items.size)
        assertEquals(ChatListItem.TYPE_OPENUI_CARD, items[0].contentType)
        assertEquals("o1:p0", items[0].key)
    }

    @Test
    fun `cleanup report part flattens to its own content type`() {
        // AI 清理回联战报卡（Agent 清理 M2 Task 10）：data part 独立桶 TYPE_CLEANUP_REPORT
        //（不落正文桶，卡片原生渲染）；key 沿 messageId:partId 锚
        val message = ChatMessage(
            id = "c1",
            type = ChatMessageType.TEXT,
            content = "",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(
                MessagePart.CleanupReport(
                    partId = "p0",
                    planId = "plan-1",
                    freedBytes = 10L,
                    trashedCount = 2,
                    selectedCount = 3,
                    byCategory = mapOf("EXACT_DUP" to 2),
                    completedAt = 1L,
                ),
            ),
        )
        val items = flattenChatItems(listOf(message))
        assertEquals(1, items.size)
        assertEquals(ChatListItem.TYPE_CLEANUP_REPORT, items.single().contentType)
        assertEquals("c1:p0", items.single().key)
        assertTrue(items.single().isLastPartOfMessage)
        assertTrue(items.single().part is MessagePart.CleanupReport)
    }

    @Test
    fun `cleanup plan part flattens to its own content type`() {
        // AI 清理方案摘要卡（Agent 清理 M2 对话路径 C1）：data part 独立桶 TYPE_CLEANUP_PLAN
        //（与战报卡 TYPE_CLEANUP_REPORT 分桶——两张卡渲染不同）；key 沿 messageId:partId 锚
        val message = ChatMessage(
            id = "c1",
            type = ChatMessageType.TEXT,
            content = "",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(MessagePart.CleanupPlan(partId = "p0", planId = "plan-1")),
        )
        val items = flattenChatItems(listOf(message))
        assertEquals(1, items.size)
        assertEquals(ChatListItem.TYPE_CLEANUP_PLAN, items.single().contentType)
        assertEquals("c1:p0", items.single().key)
        assertTrue(items.single().isLastPartOfMessage)
        assertTrue(items.single().part is MessagePart.CleanupPlan)
    }

    // ── browser 直播卡双显跳过（Task 13；browser 的 OUTPUT_ERROR 落库，终态都跳）──

    private fun streamingBrowser(state: ToolPartState, sessionId: String = "s-1") = ChatMessage(
        id = "s1",
        type = ChatMessageType.TEXT,
        content = "",
        role = ModelInputRole.ASSISTANT,
        isStreaming = true,
        parts = listOf(MessagePart.BrowserLive(partId = "call-1", sessionId = sessionId, state = state)),
    )

    private fun persistedBrowserRow(sessionId: String = "s-1", state: ToolPartState = ToolPartState.OUTPUT_AVAILABLE) =
        ChatMessage(
            id = "browser_1",
            type = ChatMessageType.TEXT,
            content = "{}",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(MessagePart.BrowserLive(partId = "p0", sessionId = sessionId, state = state)),
        )

    @Test
    fun `terminal streaming browser live part is skipped when persisted row present`() {
        val items = flattenChatItems(
            listOf(streamingBrowser(ToolPartState.OUTPUT_AVAILABLE), persistedBrowserRow()),
            persistedBrowserSessionIds = setOf("s-1"),
        )
        // 流式定格卡跳过（双显禁止），只渲染产物行自身
        assertEquals(listOf("browser_1:p0"), items.map { it.key })
        assertEquals(listOf(ChatListItem.TYPE_BROWSER_LIVE), items.map { it.contentType })
    }

    @Test
    fun `failed terminal streaming browser live part is skipped when persisted row present`() {
        // browser 的 OUTPUT_ERROR 落库（与 chart/html 瞬态不落库不同）：失败定格卡
        // 产物行在场同样跳过，防流式错误卡 + 持久化错误行双显
        val items = flattenChatItems(
            listOf(
                streamingBrowser(ToolPartState.OUTPUT_ERROR),
                persistedBrowserRow(state = ToolPartState.OUTPUT_ERROR),
            ),
            persistedBrowserSessionIds = setOf("s-1"),
        )
        assertEquals(listOf("browser_1:p0"), items.map { it.key })
    }

    @Test
    fun `in-flight streaming browser live part renders even when session id in persisted set`() {
        // 未终态（live 会话进行中）不跳：卡片按全状态自渲染原位继续显示
        val items = flattenChatItems(
            listOf(streamingBrowser(ToolPartState.INPUT_AVAILABLE), persistedBrowserRow()),
            persistedBrowserSessionIds = setOf("s-1"),
        )
        assertEquals(listOf("s1:call-1", "browser_1:p0"), items.map { it.key })
        assertEquals(
            listOf(ChatListItem.TYPE_BROWSER_LIVE, ChatListItem.TYPE_BROWSER_LIVE),
            items.map { it.contentType },
        )
    }

    @Test
    fun `persisted browser row always renders`() {
        // 产物行自身（非流式）恒渲染——跳过谓词以 isStreaming 为前提，不自吞
        val items = flattenChatItems(
            listOf(persistedBrowserRow()),
            persistedBrowserSessionIds = setOf("s-1"),
        )
        assertEquals(1, items.size)
        assertEquals(ChatListItem.TYPE_BROWSER_LIVE, items[0].contentType)
    }

    @Test
    fun `claude agent messages render as whole legacy items`() {
        val claude = ChatMessage(
            id = "cl1",
            type = ChatMessageType.TEXT,
            content = "",
            role = ModelInputRole.ASSISTANT,
            claudeAgent = ClaudeAgentState(text = "工作中"),
            parts = listOf(textPart("p0", "")),
        )
        val items = flattenChatItems(listOf(claude))
        assertEquals(listOf(ChatListItem.TYPE_LEGACY_MESSAGE), items.map { it.contentType })
        assertEquals(listOf("cl1:p0"), items.map { it.key })
        assertTrue(items.all { it.part == null })
    }

    @Test
    fun `command merged into text renders per part not whole message`() {
        // 行为变化钉桩（spec §4）：COMMAND 枚举已删，命令并入 text——
        // 常规 Text part 按部分渲染，不再走 whole-message legacy 分支
        val command = ChatMessage(
            id = "cmd1",
            type = ChatMessageType.TEXT,
            content = "/task x",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(textPart("p0", "/task x")),
        )
        val items = flattenChatItems(listOf(command))
        assertEquals(listOf(ChatListItem.TYPE_AGENT_TEXT), items.map { it.contentType })
        assertEquals(listOf("cmd1:p0"), items.map { it.key })
        assertTrue(items.all { it.part != null })
    }

    @Test
    fun `message without parts falls back to whole legacy item`() {
        val thinking = ChatMessage(
            id = "s1",
            type = ChatMessageType.TEXT,
            content = "思考中",
            role = ModelInputRole.ASSISTANT,
            isStreaming = true,
            isThinking = true,
        )
        val item = flattenChatItems(listOf(thinking)).single()
        assertEquals(ChatListItem.TYPE_LEGACY_MESSAGE, item.contentType)
        assertEquals("s1:whole", item.key)
    }

    @Test
    fun `pending non card tool appends status item after streaming message`() {
        val streaming = ChatMessage(
            id = "s1",
            type = ChatMessageType.TEXT,
            content = "正在调用工具",
            role = ModelInputRole.ASSISTANT,
            isStreaming = true,
            parts = listOf(textPart("txt-0", "前文")),
        )
        val items = flattenChatItems(listOf(streaming), pendingToolName = "search_media")
        assertEquals(2, items.size)
        val status = items.last()
        assertEquals(ChatListItem.TYPE_TOOL_STATUS, status.contentType)
        assertEquals("s1:tool_status", status.key)
        assertEquals("search_media", status.pendingToolName)
        assertEquals(streaming.id, status.message.id)
    }

    @Test
    fun `pending tool without streaming message emits no status item`() {
        val items = flattenChatItems(listOf(agentText("a1", "完")), pendingToolName = "search_media")
        assertEquals(1, items.size)
    }
}

// ── 日期分隔 chip（2026-12-05，chat.yaml §3.3；insertDateChips = true 开启）─────────────
class ChatListFlattenerDateChipTest {

    private fun millisOf(date: LocalDate, hour: Int, minute: Int = 0): Long =
        date.atTime(hour, minute).toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds()

    private fun userAt(id: String, epochMillis: Long) = ChatMessage(
        id = id,
        type = ChatMessageType.TEXT,
        content = "问",
        role = ModelInputRole.USER,
        timestamp = epochMillis,
    )

    private fun agentAt(id: String, epochMillis: Long) = ChatMessage(
        id = id,
        type = ChatMessageType.TEXT,
        content = "答",
        role = ModelInputRole.ASSISTANT,
        timestamp = epochMillis,
        parts = listOf(MessagePart.Text(partId = "p0", markdown = "答")),
    )

    @Test
    fun `date chips disabled by default keeps legacy sequence`() {
        val items = flattenChatItems(listOf(agentAt("a1", millisOf(LocalDate(2026, 12, 5), 9))))
        assertEquals(1, items.size)
        assertTrue(items.none { it.contentType == ChatListItem.TYPE_DATE_CHIP })
    }

    @Test
    fun `chip inserted before first message and at each day boundary`() {
        val day1 = LocalDate(2026, 12, 4)
        val day2 = LocalDate(2026, 12, 5)
        val items = flattenChatItems(
            listOf(
                userAt("u1", millisOf(day1, 20)),
                agentAt("a1", millisOf(day1, 23)),
                userAt("u2", millisOf(day2, 9)),
                agentAt("a2", millisOf(day2, 10)),
            ),
            insertDateChips = true,
        )
        val types = items.map { it.contentType }
        assertEquals(
            listOf(
                ChatListItem.TYPE_DATE_CHIP,
                ChatListItem.TYPE_USER_MESSAGE,
                ChatListItem.TYPE_AGENT_TEXT,
                ChatListItem.TYPE_DATE_CHIP,
                ChatListItem.TYPE_USER_MESSAGE,
                ChatListItem.TYPE_AGENT_TEXT,
            ),
            types,
        )
        val chip1 = items[0]
        val chip2 = items[3]
        // chip = 合成 item：锚点消息承载时间戳、稳定 key、承担日界大间距
        assertEquals("u1", chip1.message.id)
        assertEquals("u2", chip2.message.id)
        assertNull(chip1.part)
        assertTrue(chip1.isTurnStart)
        assertTrue(chip2.isTurnStart)
        assertTrue(chip1.key.startsWith("date_chip:"))
        assertTrue(chip1.key != chip2.key)
        // chip 沿用所引领 turn 的 turnIndex → 其后首 item turnStart = false（chip 与消息间仅段落档间距）
        assertEquals(chip1.turnIndex, items[1].turnIndex)
        assertFalse(items[1].isTurnStart)
        assertEquals(chip2.turnIndex, items[4].turnIndex)
        assertFalse(items[4].isTurnStart)
    }

    @Test
    fun `same day messages share a single leading chip`() {
        val day = LocalDate(2026, 12, 5)
        val items = flattenChatItems(
            listOf(
                userAt("u1", millisOf(day, 8)),
                agentAt("a1", millisOf(day, 8, 1)),
                userAt("u2", millisOf(day, 22)),
            ),
            insertDateChips = true,
        )
        assertEquals(1, items.count { it.contentType == ChatListItem.TYPE_DATE_CHIP })
        assertEquals(ChatListItem.TYPE_DATE_CHIP, items.first().contentType)
    }
}
