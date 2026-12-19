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
 * 拍平粒度 / key 与 contentType / turn 边界 / 流式卡 part 三分流 / paced 文本覆盖 / 日期分隔 chip。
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
    fun `turn boundaries handle user-agent pairs and leading agent message`() {
        val multiTurn = flattenChatItems(
            listOf(
                ChatMessage(id = "u1", type = ChatMessageType.TEXT, content = "一", role = ModelInputRole.USER),
                agentText("a1", "答一"),
                ChatMessage(id = "u2", type = ChatMessageType.TEXT, content = "二", role = ModelInputRole.USER),
                agentText("a2", "答二"),
            ),
        )
        assertEquals(listOf("u1:whole", "a1:p0", "u2:whole", "a2:p0"), multiTurn.map { it.key })
        assertEquals(
            listOf(
                ChatListItem.TYPE_USER_MESSAGE,
                ChatListItem.TYPE_AGENT_TEXT,
                ChatListItem.TYPE_USER_MESSAGE,
                ChatListItem.TYPE_AGENT_TEXT,
            ),
            multiTurn.map { it.contentType },
        )
        assertEquals(listOf(0, 0, 1, 1), multiTurn.map { it.turnIndex })
        assertEquals(listOf(true, false, true, false), multiTurn.map { it.isTurnStart })
        assertFalse(multiTurn[1].mergeWithPrevious)

        val leadingAgent = flattenChatItems(
            listOf(
                agentText("a0", "欢迎"),
                ChatMessage(id = "u1", type = ChatMessageType.TEXT, content = "问", role = ModelInputRole.USER),
            ),
        )
        assertEquals(listOf(0, 1), leadingAgent.map { it.turnIndex })
        assertEquals(listOf(true, true), leadingAgent.map { it.isTurnStart })
    }

    @Test
    fun `multi-part agent message flattens per part and merges only adjacent text`() {
        val separated = flattenChatItems(
            listOf(
                ChatMessage(
                    id = "a1",
                    type = ChatMessageType.TEXT,
                    content = "",
                    role = ModelInputRole.ASSISTANT,
                    parts = listOf(
                        textPart("p0", "统计如下"),
                        MessagePart.Chart(partId = "p1", svg = "<svg/>"),
                        textPart("p2", "以上"),
                    ),
                ),
            ),
        )
        assertEquals(listOf("a1:p0", "a1:p1", "a1:p2"), separated.map { it.key })
        assertEquals(
            listOf(ChatListItem.TYPE_AGENT_TEXT, ChatListItem.TYPE_CHART, ChatListItem.TYPE_AGENT_TEXT),
            separated.map { it.contentType },
        )
        assertEquals(listOf(false, false, true), separated.map { it.isLastPartOfMessage })
        assertFalse(separated[2].mergeWithPrevious)

        val adjacent = flattenChatItems(
            listOf(
                ChatMessage(
                    id = "s1",
                    type = ChatMessageType.TEXT,
                    content = "paced",
                    role = ModelInputRole.ASSISTANT,
                    isStreaming = true,
                    parts = listOf(
                        textPart("txt-0", "第一轮"),
                        textPart("txt-1", "第二轮", PartState.STREAMING),
                    ),
                ),
            ),
        )
        assertEquals(listOf(false, true), adjacent.map { it.mergeWithPrevious })
    }

    @Test
    fun `streaming text part applies paced override and cursor only while open`() {
        val openItem = flattenChatItems(
            listOf(
                ChatMessage(
                    id = "s1",
                    type = ChatMessageType.TEXT,
                    content = "打字中",
                    role = ModelInputRole.ASSISTANT,
                    isStreaming = true,
                    showCursor = true,
                    parts = listOf(textPart("txt-0", "全量快照", PartState.STREAMING)),
                ),
            ),
        ).single()
        assertEquals("打字中", openItem.textOverride)
        assertTrue(openItem.showCursor)

        val doneItem = flattenChatItems(
            listOf(
                ChatMessage(
                    id = "s1",
                    type = ChatMessageType.TEXT,
                    content = "正在调用工具",
                    role = ModelInputRole.ASSISTANT,
                    isStreaming = true,
                    showCursor = false,
                    parts = listOf(textPart("txt-0", "已完成")),
                ),
            ),
        ).single()
        assertNull(doneItem.textOverride)
        assertFalse(doneItem.showCursor)
    }

    @Test
    fun `streaming card parts skip only when matching persisted row arrives`() {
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
        val persistedChartRow = ChatMessage(
            id = "chart_1",
            type = ChatMessageType.CHART,
            content = "<svg/>",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(MessagePart.Chart(partId = "p0", svg = "<svg/>")),
        )
        val deduped = flattenChatItems(listOf(streaming, persistedChartRow))
        assertEquals(listOf("s1:call-1", "s1:call-2", "chart_1:p0"), deduped.map { it.key })
        assertEquals(
            listOf(ChatListItem.TYPE_TOOL_PLACEHOLDER, ChatListItem.TYPE_TOOL_ERROR, ChatListItem.TYPE_CHART),
            deduped.map { it.contentType },
        )

        val inlineWindow = flattenChatItems(
            listOf(
                ChatMessage(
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
                ),
            ),
        )
        assertEquals(
            listOf(ChatListItem.TYPE_AGENT_TEXT, ChatListItem.TYPE_CHART, ChatListItem.TYPE_HTML_CARD),
            inlineWindow.map { it.contentType },
        )

        val otherTurnChart = ChatMessage(
            id = "chart_old",
            type = ChatMessageType.CHART,
            content = "<svg>old</svg>",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(MessagePart.Chart(partId = "p0", svg = "<svg>old</svg>")),
        )
        val newTurnStreaming = ChatMessage(
            id = "s1",
            type = ChatMessageType.TEXT,
            content = "",
            role = ModelInputRole.ASSISTANT,
            isStreaming = true,
            parts = listOf(MessagePart.Chart(partId = "call-0", svg = "<svg>new</svg>", state = ToolPartState.OUTPUT_AVAILABLE)),
        )
        assertEquals(
            listOf("chart_old:p0", "s1:call-0"),
            flattenChatItems(listOf(otherTurnChart, newTurnStreaming)).map { it.key },
        )
    }

    @Test
    fun `special part types map to dedicated content types preserving order`() {
        val message = ChatMessage(
            id = "m1",
            type = ChatMessageType.TEXT,
            content = "",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(
                MessagePart.Reasoning("p0", text = "先想再答"),
                textPart("p1", "前文"),
                MessagePart.Tombstone("p2", originalType = "tool_video_edit"),
                MessagePart.OpenUiCard(partId = "p3", program = "root = Card([Text(\"hi\")])", fallbackSummary = "327 张"),
                MessagePart.CleanupReport(
                    partId = "p4",
                    planId = "plan-1",
                    freedBytes = 10L,
                    trashedCount = 2,
                    selectedCount = 3,
                    byCategory = mapOf("EXACT_DUP" to 2),
                    completedAt = 1L,
                ),
                MessagePart.CleanupPlan(partId = "p5", planId = "plan-1"),
                MessagePart.CleanupReminder(partId = "p6", cycleId = "2026-W51", candidateCount = 12, reclaimBytes = 1024L, analyzedAt = 2L),
            ),
        )
        val items = flattenChatItems(listOf(message))
        assertEquals(
            listOf(
                ChatListItem.TYPE_REASONING,
                ChatListItem.TYPE_AGENT_TEXT,
                ChatListItem.TYPE_TOMBSTONE,
                ChatListItem.TYPE_OPENUI_CARD,
                ChatListItem.TYPE_CLEANUP_REPORT,
                ChatListItem.TYPE_CLEANUP_PLAN,
                ChatListItem.TYPE_CLEANUP_REMINDER,
            ),
            items.map { it.contentType },
        )
        assertEquals(listOf("m1:p0", "m1:p1", "m1:p2", "m1:p3", "m1:p4", "m1:p5", "m1:p6"), items.map { it.key })
        assertTrue(items.first().isTurnStart)
        assertTrue(items.last().isLastPartOfMessage)
    }

    @Test
    fun `consecutive source parts aggregate into one chips item with unique keys per run`() {
        val singleRun = flattenChatItems(
            listOf(
                ChatMessage(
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
                ),
            ),
        )
        assertEquals(listOf(ChatListItem.TYPE_AGENT_TEXT, ChatListItem.TYPE_SOURCE_CHIPS), singleRun.map { it.contentType })
        assertEquals("s1:source_chips", singleRun[1].key)
        assertEquals("p1", singleRun[1].part?.partId)
        assertTrue(singleRun[1].isLastPartOfMessage)

        val multiRun = flattenChatItems(
            listOf(
                ChatMessage(
                    id = "m1",
                    type = ChatMessageType.TEXT,
                    content = "中",
                    role = ModelInputRole.ASSISTANT,
                    parts = listOf(
                        MessagePart.SourceUrl("p0", sourceId = "s0", url = "https://a.com"),
                        textPart("p1", "中"),
                        MessagePart.SourceDocument("p2", sourceId = "s2", mediaType = "text/html", title = "Doc"),
                    ),
                ),
            ),
        )
        assertEquals(listOf("m1:source_chips", "m1:p1", "m1:source_chips1"), multiRun.map { it.key })
    }

    @Test
    fun `browser live parts skip only terminal streaming duplicates`() {
        for (terminalState in listOf(ToolPartState.OUTPUT_AVAILABLE, ToolPartState.OUTPUT_ERROR)) {
            val deduped = flattenChatItems(
                listOf(streamingBrowser(terminalState), persistedBrowserRow(state = terminalState)),
                persistedBrowserSessionIds = setOf("s-1"),
            )
            assertEquals(listOf("browser_1:p0"), deduped.map { it.key }, "$terminalState")
            assertEquals(listOf(ChatListItem.TYPE_BROWSER_LIVE), deduped.map { it.contentType })
        }

        val inFlight = flattenChatItems(
            listOf(streamingBrowser(ToolPartState.INPUT_AVAILABLE), persistedBrowserRow()),
            persistedBrowserSessionIds = setOf("s-1"),
        )
        assertEquals(listOf("s1:call-1", "browser_1:p0"), inFlight.map { it.key })

        val persistedOnly = flattenChatItems(listOf(persistedBrowserRow()), persistedBrowserSessionIds = setOf("s-1"))
        assertEquals(listOf(ChatListItem.TYPE_BROWSER_LIVE), persistedOnly.map { it.contentType })
    }

    @Test
    fun `browser artifact row suppresses terminal streaming duplicate without caller anchor`() {
        val artifactRow = ChatMessage(
            id = "browser_artifact",
            type = ChatMessageType.TEXT,
            content = "",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(
                MessagePart.ArtifactRef(
                    partId = "p0",
                    artifactId = "browser_snapshot-s-1",
                    revisionId = "r1",
                    fallbackSummary = "完成",
                    presentationHint = "BROWSER_SNAPSHOT",
                ),
            ),
        )

        val items = flattenChatItems(
            listOf(streamingBrowser(ToolPartState.OUTPUT_AVAILABLE), artifactRow),
        )

        assertEquals(listOf("browser_artifact:p0"), items.map { it.key })
        assertEquals(listOf(ChatListItem.TYPE_ARTIFACT), items.map { it.contentType })
    }

    @Test
    fun `legacy whole-message fallback applies to claude agent and partless messages`() {
        val claude = flattenChatItems(
            listOf(
                ChatMessage(
                    id = "cl1",
                    type = ChatMessageType.TEXT,
                    content = "",
                    role = ModelInputRole.ASSISTANT,
                    claudeAgent = ClaudeAgentState(text = "工作中"),
                    parts = listOf(textPart("p0", "")),
                ),
            ),
        ).single()
        assertEquals(ChatListItem.TYPE_LEGACY_MESSAGE, claude.contentType)
        assertNull(claude.part)

        val partless = flattenChatItems(
            listOf(
                ChatMessage(
                    id = "s1",
                    type = ChatMessageType.TEXT,
                    content = "思考中",
                    role = ModelInputRole.ASSISTANT,
                    isStreaming = true,
                    isThinking = true,
                ),
            ),
        ).single()
        assertEquals(ChatListItem.TYPE_LEGACY_MESSAGE, partless.contentType)
        assertEquals("s1:whole", partless.key)

        val commandText = flattenChatItems(
            listOf(
                ChatMessage(
                    id = "cmd1",
                    type = ChatMessageType.TEXT,
                    content = "/task x",
                    role = ModelInputRole.ASSISTANT,
                    parts = listOf(textPart("p0", "/task x")),
                ),
            ),
        ).single()
        assertEquals(ChatListItem.TYPE_AGENT_TEXT, commandText.contentType)
        assertTrue(commandText.part != null)
    }

    @Test
    fun `pending tool status appends only for streaming message`() {
        val streaming = ChatMessage(
            id = "s1",
            type = ChatMessageType.TEXT,
            content = "正在调用工具",
            role = ModelInputRole.ASSISTANT,
            isStreaming = true,
            parts = listOf(textPart("txt-0", "前文")),
        )
        val withStatus = flattenChatItems(listOf(streaming), pendingToolName = "search_media")
        assertEquals(2, withStatus.size)
        assertEquals(ChatListItem.TYPE_TOOL_STATUS, withStatus.last().contentType)
        assertEquals("s1:tool_status", withStatus.last().key)
        assertEquals("search_media", withStatus.last().pendingToolName)

        val noStreaming = flattenChatItems(listOf(agentText("a1", "完")), pendingToolName = "search_media")
        assertEquals(1, noStreaming.size)
    }

    @Test
    fun `date chips insert at day boundaries only when enabled`() {
        fun millisOf(date: LocalDate, hour: Int, minute: Int = 0): Long =
            date.atTime(hour, minute).toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds()

        fun userAt(id: String, epochMillis: Long) = ChatMessage(
            id = id,
            type = ChatMessageType.TEXT,
            content = "问",
            role = ModelInputRole.USER,
            timestamp = epochMillis,
        )

        fun agentAt(id: String, epochMillis: Long) = ChatMessage(
            id = id,
            type = ChatMessageType.TEXT,
            content = "答",
            role = ModelInputRole.ASSISTANT,
            timestamp = epochMillis,
            parts = listOf(MessagePart.Text(partId = "p0", markdown = "答")),
        )

        val day1 = LocalDate(2026, 12, 4)
        val day2 = LocalDate(2026, 12, 5)

        val disabled = flattenChatItems(listOf(agentAt("a1", millisOf(day2, 9))))
        assertTrue(disabled.none { it.contentType == ChatListItem.TYPE_DATE_CHIP })

        val crossDay = flattenChatItems(
            listOf(
                userAt("u1", millisOf(day1, 20)),
                agentAt("a1", millisOf(day1, 23)),
                userAt("u2", millisOf(day2, 9)),
                agentAt("a2", millisOf(day2, 10)),
            ),
            insertDateChips = true,
        )
        assertEquals(
            listOf(
                ChatListItem.TYPE_DATE_CHIP,
                ChatListItem.TYPE_USER_MESSAGE,
                ChatListItem.TYPE_AGENT_TEXT,
                ChatListItem.TYPE_DATE_CHIP,
                ChatListItem.TYPE_USER_MESSAGE,
                ChatListItem.TYPE_AGENT_TEXT,
            ),
            crossDay.map { it.contentType },
        )
        assertEquals("u1", crossDay[0].message.id)
        assertEquals("u2", crossDay[3].message.id)
        assertNull(crossDay[0].part)
        assertTrue(crossDay[0].isTurnStart && crossDay[3].isTurnStart)
        assertFalse(crossDay[1].isTurnStart || crossDay[4].isTurnStart)
        assertEquals(crossDay[0].turnIndex, crossDay[1].turnIndex)
        assertTrue(crossDay[0].key.startsWith("date_chip:") && crossDay[0].key != crossDay[3].key)

        val sameDay = flattenChatItems(
            listOf(userAt("u1", millisOf(day2, 8)), agentAt("a1", millisOf(day2, 8, 1)), userAt("u2", millisOf(day2, 22))),
            insertDateChips = true,
        )
        assertEquals(1, sameDay.count { it.contentType == ChatListItem.TYPE_DATE_CHIP })
    }
}
