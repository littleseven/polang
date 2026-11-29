package com.mamba.picme.agent.core.intent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * IntentRouter.route() 流程测试（无 executor 可达路径：门控/pattern/降级）。
 * LLM 调用路径（超时/重试/低置信降级）需 fake executor，暂以纯函数内核测试覆盖。
 */
class IntentRouterTest {

    private val state = CompactChatState(lastArtifact = null, hasSearchBase = false)

    @Test
    fun `gated query passes through without touching provider`() = runTest {
        var providerCalled = false
        val router = IntentRouter {
            providerCalled = true
            null
        }
        val result = router.route("今天天气怎么样", state, "2026-09-26", traceId = null)
        assertEquals(RoutePath.GATED_PASSTHROUGH, result.path)
        assertEquals(IntentId.OPEN_QA, result.output.deliverable)
        assertEquals(0, result.latencyMs)
        assertTrue(!providerCalled, "门控直通不得触发 executor provider")
    }

    @Test
    fun `pattern shortcut passes through without touching provider`() = runTest {
        var providerCalled = false
        val router = IntentRouter {
            providerCalled = true
            null
        }
        val result = router.route("看下我儿子的照片", state, "2026-09-26", traceId = null)
        assertEquals(RoutePath.PATTERN_SHORTCUT, result.path)
        assertEquals(IntentId.VIEW_PHOTOS, result.output.deliverable)
        assertTrue(!providerCalled, "pattern 捷径不得触发 executor provider")
    }

    @Test
    fun `browser shortcut hits before gating without touching provider`() = runTest {
        var providerCalled = false
        val router = IntentRouter {
            providerCalled = true
            null
        }
        // 裸 URL 查询不含相册域信号：门控本会 GATED_PASSTHROUGH，浏览器捷径必须先命中
        val result = router.route("https://sina.com 有什么新闻", state, "2026-09-26", traceId = null)
        assertEquals(RoutePath.BROWSER_SHORTCUT, result.path)
        assertEquals(IntentId.BROWSE_WEB, result.output.deliverable)
        assertEquals(1.0, result.output.confidence)
        assertEquals(0, result.latencyMs)
        assertTrue(!providerCalled, "浏览器捷径不得触发 executor provider")
    }

    @Test
    fun `browser shortcut hits browser phrase via route`() = runTest {
        var providerCalled = false
        val router = IntentRouter {
            providerCalled = true
            null
        }
        val result = router.route("用浏览器打开新浪体育", state, "2026-09-26", traceId = null)
        assertEquals(RoutePath.BROWSER_SHORTCUT, result.path)
        assertEquals(IntentId.BROWSE_WEB, result.output.deliverable)
        assertTrue(!providerCalled, "浏览器捷径不得触发 executor provider")
    }

    @Test
    fun `cleanup request passes gating and reaches the router`() = runTest {
        var providerCalled = false
        val router = IntentRouter {
            providerCalled = true
            null
        }
        // "清理一下"不带「相册」二字：必须靠强信号表（"清理"）放行，
        // 否则被门控直通 OPEN_QA、进不了闭集分类（Agent 清理 M2 对话路径 C2）
        val result = router.route("清理一下", state, "2026-11-29", traceId = null)
        assertTrue(RoutePath.GATED_PASSTHROUGH != result.path, "清理诉求不得被门控直通：path=${result.path}")
        // executor 为 null → 门控放行后的确定终点是 DEGRADED_NO_EXECUTOR，且 provider 必被触达
        assertEquals(RoutePath.DEGRADED_NO_EXECUTOR, result.path)
        assertTrue(providerCalled, "门控放行后应触达 executor provider")
    }

    @Test
    fun `null executor bundle degrades to OPEN_QA`() = runTest {
        val router = IntentRouter { null }
        val result = router.route("帮我分析一下去年照片的构图风格", state, "2026-09-26", traceId = null)
        assertEquals(RoutePath.DEGRADED_NO_EXECUTOR, result.path)
        assertEquals(IntentId.OPEN_QA, result.output.deliverable)
        assertEquals("executor unavailable", result.degradeReason)
    }
}
