package com.mamba.picme.agent.core.intent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 意图契约表不变式校验（spec §3.1：allowed∩forbidden=∅、闭集完备、逐回合预算）。
 */
class ChatIntentContractTest {

    @Test
    fun `contract invariants pass and validate rejects out-of-range max llm rounds`() {
        assertEquals(emptyList(), ChatIntentContract.validate())
        assertEquals(IntentId.entries.toSet(), ChatIntentContract.intents.map { it.id }.toSet())
        assertEquals(10, ChatIntentContract.DEFAULT_MAX_LLM_ROUNDS)
        assertEquals(ChatIntentContract.DEFAULT_MAX_LLM_ROUNDS, ChatIntentContract.of(IntentId.OPEN_QA).maxLlmRounds)

        ChatIntentContract.intents.forEach { def ->
            val overlap = def.allowedTools intersect def.forbiddenTools.toSet()
            assertTrue(overlap.isEmpty(), "${def.id} allowed∩forbidden 非空: $overlap")
            assertTrue(
                def.maxLlmRounds in 1..ChatIntentContract.DEFAULT_MAX_LLM_ROUNDS,
                "${def.id} maxLlmRounds=${def.maxLlmRounds} 越界",
            )
        }

        val bad = ChatIntentContract.intents.map { intent ->
            if (intent.id == IntentId.MEMORY) intent.copy(maxLlmRounds = 0) else intent
        }
        val violations = ChatIntentContract.validate(bad)
        assertEquals(1, violations.size)
        assertTrue("MEMORY" in violations.single() && "maxLlmRounds" in violations.single())
    }

    @Test
    fun `key intents declare expected tool subsets forbidden tools and ui contracts`() {
        val viewPhotos = ChatIntentContract.of(IntentId.VIEW_PHOTOS)
        assertTrue("run_gallery_script" in viewPhotos.forbiddenTools)
        assertTrue("search_media" in viewPhotos.allowedTools)
        assertTrue("render_html" in viewPhotos.forbiddenTools)
        assertTrue("render_html" !in viewPhotos.allowedTools)
        assertEquals(UiArtifact.PHOTO_GRID, viewPhotos.uiContract)

        val refine = ChatIntentContract.of(IntentId.REFINE_RESULTS)
        assertEquals(UiArtifact.PHOTO_GRID, refine.uiContract)
        assertTrue("refine_media_search" in refine.allowedTools)
        assertTrue("render_html" in refine.forbiddenTools)
        assertTrue("render_html" !in refine.allowedTools)

        val cleanup = ChatIntentContract.of(IntentId.CLEANUP_PHOTOS)
        assertEquals(
            setOf("prepare_cleanup_plan", "execute_cleanup_plan", "get_storage_story"),
            cleanup.allowedTools.toSet(),
        )
        assertEquals(UiArtifact.TEXT_ONLY, cleanup.uiContract)

        val browse = ChatIntentContract.of(IntentId.BROWSE_WEB)
        assertTrue("browser_open" in browse.allowedTools)
        assertTrue("search_media" in browse.forbiddenTools)
        assertTrue("refine_media_search" in browse.forbiddenTools)
        assertTrue("run_gallery_script" in browse.forbiddenTools)
        assertEquals(UiArtifact.TEXT_ONLY, browse.uiContract)
    }

    @Test
    fun `turn native program is declared only on card rendering intents`() {
        assertEquals(
            setOf(
                IntentId.VIEW_PHOTOS, IntentId.REFINE_RESULTS, IntentId.ANALYZE_STATS,
                IntentId.DRAW_CHART, IntentId.RENDER_RICH_HTML,
            ),
            ChatIntentContract.intents.filter { it.turnNativeProgram }.map { it.id }.toSet(),
        )
    }
}
