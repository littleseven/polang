package com.mamba.picme.agent.core.intent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 确定性路由策略层测试（spec §3.3）：回落规则、契约工具子集、逐回合 prompt 预算。
 */
class ChatRoutingPolicyTest {

    private fun routerOutput(
        deliverable: IntentId,
        confidence: Double = 0.9,
        isRefinement: Boolean = false,
        secondary: IntentId? = null,
        person: String? = null,
        constraint: String? = null,
        hasFace: Boolean? = null,
    ) = RouterOutput(
        deliverable = deliverable,
        confidence = confidence,
        isRefinement = isRefinement,
        secondary = secondary,
        person = person,
        fromMs = null,
        toMs = null,
        label = null,
        constraint = constraint,
        hasFace = hasFace,
    )

    private fun result(
        output: RouterOutput,
        path: RoutePath = RoutePath.LLM_ROUTER,
    ) = RoutingResult(output, path, latencyMs = 10)

    @Test
    fun `single-intent fallbacks carry contract subsets and intent reasons`() {
        val expected = mapOf(
            IntentId.VIEW_PHOTOS to setOf(
                "search_media", "refine_media_search", "list_person_relations", "render_html",
            ),
            IntentId.REFINE_RESULTS to setOf("refine_media_search", "search_media", "render_html"),
            IntentId.ANALYZE_STATS to setOf("run_gallery_script", "get_gallery_summary"),
            IntentId.DRAW_CHART to setOf("run_gallery_script", "draw_chart", "get_gallery_summary"),
            IntentId.EDIT_IMAGE to setOf("adjust_image", "edit_image", "ai_optimize"),
            IntentId.RENDER_RICH_HTML to setOf("run_gallery_script", "render_html", "draw_chart", "search_media"),
            IntentId.MEMORY to setOf(
                "remember_fact", "forget_fact", "recall_memory",
                "remember_person_relation", "forget_person_relation", "list_person_relations",
                "recall_chat_history",
            ),
            IntentId.NAVIGATE to setOf("navigate_to", "go_back", "launch_app", "open_system_settings"),
            IntentId.SETTINGS to setOf(
                "change_theme", "change_language", "toggle_setting", "download_model", "switch_face_engine",
            ),
            IntentId.CLEANUP_PHOTOS to setOf("prepare_cleanup_plan", "execute_cleanup_plan", "get_storage_story"),
            IntentId.BROWSE_WEB to setOf(
                "browser_open", "browser_navigate", "browser_click", "browser_type",
                "browser_extract", "browser_screenshot", "browser_close",
            ),
        )
        expected.forEach { (intent, tools) ->
            val loop = assertIs<ChatRoutingPolicy.RouteDecision.FullAgentLoop>(
                ChatRoutingPolicy.decide(result(routerOutput(intent))),
                "intent=$intent",
            )
            assertEquals("intent:${intent.name}", loop.reason)
            assertEquals(tools + setOf("finish", "delay"), loop.toolNames, "intent=$intent 子集")
        }

        // shortcut 路径与 LLM_ROUTER 同权：不直执且 reason 记 intent
        val patternView = assertIs<ChatRoutingPolicy.RouteDecision.FullAgentLoop>(
            ChatRoutingPolicy.decide(result(routerOutput(IntentId.VIEW_PHOTOS, confidence = 1.0), RoutePath.PATTERN_SHORTCUT)),
        )
        assertEquals("intent:VIEW_PHOTOS", patternView.reason)

        val browserShortcut = assertIs<ChatRoutingPolicy.RouteDecision.FullAgentLoop>(
            ChatRoutingPolicy.decide(result(routerOutput(IntentId.BROWSE_WEB, confidence = 1.0), RoutePath.BROWSER_SHORTCUT)),
        )
        assertEquals("intent:BROWSE_WEB", browserShortcut.reason)
        assertTrue("run_gallery_script" !in browserShortcut.toolNames!!)
        assertTrue("search_media" !in browserShortcut.toolNames)
    }

    @Test
    fun `photo map uses only local mcp tool and disables openui`() {
        val loop = assertIs<ChatRoutingPolicy.RouteDecision.FullAgentLoop>(
            ChatRoutingPolicy.decide(result(routerOutput(IntentId.PHOTO_MAP, confidence = 1.0), RoutePath.PATTERN_SHORTCUT)),
        )

        assertEquals(setOf("mcp_polang__show_photo_map", "finish", "delay"), loop.toolNames)
        assertFalse(loop.openUiContract)
    }

    @Test
    fun `decision carries deliverables for hybrid pre-judgment`() {
        val single = assertIs<ChatRoutingPolicy.RouteDecision.FullAgentLoop>(
            ChatRoutingPolicy.decide(result(routerOutput(IntentId.VIEW_PHOTOS))),
        )
        assertEquals(setOf(IntentId.VIEW_PHOTOS), single.deliverables)
        assertFalse(ChatIntentContract.isCloudFavoredDeliverable(single.deliverables))

        val secondary = assertIs<ChatRoutingPolicy.RouteDecision.FullAgentLoop>(
            ChatRoutingPolicy.decide(result(routerOutput(IntentId.VIEW_PHOTOS, secondary = IntentId.RENDER_RICH_HTML))),
        )
        assertEquals(setOf(IntentId.VIEW_PHOTOS, IntentId.RENDER_RICH_HTML), secondary.deliverables)
        assertTrue(ChatIntentContract.isCloudFavoredDeliverable(secondary.deliverables))
    }

    @Test
    fun `open qa secondary and degraded paths keep full tool surface`() {
        val openQa = assertIs<ChatRoutingPolicy.RouteDecision.FullAgentLoop>(
            ChatRoutingPolicy.decide(result(routerOutput(IntentId.OPEN_QA))),
        )
        assertNull(openQa.toolNames)

        val secondary = assertIs<ChatRoutingPolicy.RouteDecision.FullAgentLoop>(
            ChatRoutingPolicy.decide(result(routerOutput(IntentId.VIEW_PHOTOS, secondary = IntentId.DRAW_CHART))),
        )
        assertNull(secondary.toolNames)
        assertTrue(secondary.openUiContract)
        assertEquals(ChatIntentContract.DEFAULT_MAX_LLM_ROUNDS, secondary.maxLlmRounds)

        listOf(
            RoutePath.GATED_PASSTHROUGH,
            RoutePath.DEGRADED_TIMEOUT,
            RoutePath.DEGRADED_SCHEMA,
            RoutePath.DEGRADED_NETWORK,
            RoutePath.DEGRADED_LOW_CONFIDENCE,
            RoutePath.DEGRADED_NO_EXECUTOR,
        ).forEach { path ->
            val degraded = assertIs<ChatRoutingPolicy.RouteDecision.FullAgentLoop>(
                ChatRoutingPolicy.decide(result(routerOutput(IntentId.VIEW_PHOTOS), path)),
                "path=$path 应回落",
            )
            assertNull(degraded.toolNames, "path=$path 应保留全量工具")
        }
    }

    @Test
    fun `llm path carries open ui contract and max llm rounds from intent`() {
        val view = ChatRoutingPolicy.decide(result(routerOutput(IntentId.VIEW_PHOTOS)))
        assertTrue(view.openUiContract, "看照片出 PhotoGrid 程序，须注入契约")
        assertEquals(6, view.maxLlmRounds)

        val browse = ChatRoutingPolicy.decide(result(routerOutput(IntentId.BROWSE_WEB)))
        assertFalse(browse.openUiContract, "浏览器回合交付物是文字总结，不注入契约")
        assertEquals(8, browse.maxLlmRounds)
    }

    @Test
    fun `gated passthrough drops contract while degraded paths keep it`() {
        val gated = ChatRoutingPolicy.decide(
            result(routerOutput(IntentId.OPEN_QA), RoutePath.GATED_PASSTHROUGH),
        )
        assertNull(gated.toolNames)
        assertFalse(gated.openUiContract)
        assertEquals(ChatIntentContract.DEFAULT_MAX_LLM_ROUNDS, gated.maxLlmRounds)

        listOf(
            RoutePath.DEGRADED_TIMEOUT,
            RoutePath.DEGRADED_SCHEMA,
            RoutePath.DEGRADED_NETWORK,
            RoutePath.DEGRADED_LOW_CONFIDENCE,
            RoutePath.DEGRADED_NO_EXECUTOR,
        ).forEach { path ->
            val degraded = ChatRoutingPolicy.decide(result(routerOutput(IntentId.OPEN_QA), path))
            assertNull(degraded.toolNames)
            assertTrue(degraded.openUiContract, "path=$path 须保守开契约")
        }
    }
}
