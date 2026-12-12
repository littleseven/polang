package com.mamba.picme.agent.core.inference.remote.koog

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * chat system prompt 四段组装单测：base → 快照 → 摘要 → 技能清单。
 */
class ComposeChatSystemPromptTest {

    private val base = "你是相册助手。"

    @Test
    fun `composeChatSystemPrompt skips blank segments and preserves section order`() {
        assertEquals(base, composeChatSystemPrompt(base, null, null, null))
        assertEquals(base, composeChatSystemPrompt(base, "", "", ""))
        assertEquals(base, composeChatSystemPrompt(base, "  ", "  ", "  "))
        assertEquals("$base\n\n快照内容", composeChatSystemPrompt(base, "快照内容", null))
        assertEquals("$base\n\n【会话摘要】\n摘要内容", composeChatSystemPrompt(base, null, "摘要内容"))

        val multiLine = composeChatSystemPrompt(base, null, "会话意图：x\n已做决定：\n- A\n- B")
        assertTrue(multiLine.contains("- A") && multiLine.contains("- B"))

        val skillSection = "\n可用技能（SKILL）清单……\n- html-card: 规范\n"
        val full = composeChatSystemPrompt(base, "快照", "摘要", skillSection)
        assertTrue(full.endsWith(skillSection))
        val snapshotIdx = full.indexOf("快照")
        val summaryIdx = full.indexOf("【会话摘要】")
        val skillIdx = full.indexOf("可用技能（SKILL）清单")
        assertTrue(snapshotIdx > 0 && summaryIdx > snapshotIdx && skillIdx > summaryIdx)
    }
}
