package com.mamba.picme.agent.core.intent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * IntentRouter.route() 流程测试（无 executor 可达路径：门控/pattern/浏览器捷径/降级）。
 */
class IntentRouterTest {

    private val state = CompactChatState(lastArtifact = null, hasSearchBase = false)

    @Test
    fun `shortcut and gated paths return without invoking executor provider`() = runTest {
        val cases = listOf(
            Triple("今天天气怎么样", RoutePath.GATED_PASSTHROUGH, IntentId.OPEN_QA),
            Triple("看下我儿子的照片", RoutePath.PATTERN_SHORTCUT, IntentId.VIEW_PHOTOS),
            Triple("https://sina.com 有什么新闻", RoutePath.BROWSER_SHORTCUT, IntentId.BROWSE_WEB),
            Triple("用浏览器打开新浪体育", RoutePath.BROWSER_SHORTCUT, IntentId.BROWSE_WEB),
        )
        cases.forEach { (query, expectedPath, expectedIntent) ->
            var providerCalled = false
            val router = IntentRouter {
                providerCalled = true
                null
            }
            val result = router.route(query, state, "2026-09-26", traceId = null)
            assertEquals(expectedPath, result.path, "query=$query")
            assertEquals(expectedIntent, result.output.deliverable, "query=$query")
            assertEquals(0, result.latencyMs, "query=$query")
            assertTrue(!providerCalled, "query=$query 不得触发 executor provider")
        }
    }

    @Test
    fun `routed queries invoke provider and degrade cleanly when executor is null`() = runTest {
        listOf("清理一下", "帮我分析一下去年照片的构图风格").forEach { query ->
            var providerCalled = false
            val router = IntentRouter {
                providerCalled = true
                null
            }
            val result = router.route(query, state, "2026-11-29", traceId = null)
            assertEquals(RoutePath.DEGRADED_NO_EXECUTOR, result.path, "query=$query")
            assertEquals(IntentId.OPEN_QA, result.output.deliverable, "query=$query")
            assertEquals("executor unavailable", result.degradeReason, "query=$query")
            assertTrue(providerCalled, "query=$query 门控放行后应触达 executor provider")
        }
    }
}
