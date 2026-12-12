package com.mamba.picme.agent.core.capability

import com.mamba.picme.agent.core.model.command.AgentCommand
import com.mamba.picme.agent.core.model.context.AgentAction
import com.mamba.picme.agent.core.model.context.AgentContext
import com.mamba.picme.agent.core.model.context.AgentScene
import com.mamba.picme.domain.chat.MessagePart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * 钉住 WebSearchCapability 的降级不变式与 source 抽取契约。
 */
class WebSearchCapabilityTest {

    private class FakeTransport(
        var result: String = """{"status":"ok","results":[]}""",
        var failWith: Exception? = null,
    ) : WebSearchTransport {
        val queries = mutableListOf<String>()
        override suspend fun search(query: String): String {
            queries += query
            failWith?.let { throw it }
            return result
        }
    }

    private val context = AgentContext(scene = AgentScene.CHAT)

    @Test
    fun `execute passes through json maps errors to degradation text and rethrows cancellation`() = runTest {
        val transport = FakeTransport(result = """{"status":"ok","results":[{"title":"t","url":"https://a.com"}]}""")
        val cap = WebSearchCapability(transport)
        assertEquals(listOf("web_search"), cap.supportedCommands())

        val ok = assertIs<AgentAction.TextReply>(cap.execute(AgentCommand.WebSearch(query = " polka 海报 "), context, null).getOrThrow())
        assertEquals("""{"status":"ok","results":[{"title":"t","url":"https://a.com"}]}""", ok.message)
        assertEquals(listOf(" polka 海报 "), transport.queries)
        assertEquals(listOf(MessagePart.SourceUrl("", "https://a.com", "https://a.com", "t")), extractWebSearchSources(ok.message))

        transport.failWith = WebSearchUnavailableException("not_configured")
        val unavail = assertIs<AgentAction.TextReply>(cap.execute(AgentCommand.WebSearch(query = "q"), context, null).getOrThrow())
        assertTrue(unavail.message.startsWith("[WEB_SEARCH_UNAVAILABLE]") && unavail.message.contains("not_configured"))

        transport.failWith = IllegalStateException("timeout")
        val failed = assertIs<AgentAction.TextReply>(cap.execute(AgentCommand.WebSearch(query = "q"), context, null).getOrThrow())
        assertTrue(failed.message.startsWith("[WEB_SEARCH_FAILED]"))

        transport.failWith = CancellationException("cancelled")
        assertFailsWith<CancellationException> {
            cap.execute(AgentCommand.WebSearch(query = "q"), context, null)
        }
    }

    @Test
    fun `extractWebSearchSources caps at five skips url-less entries and returns empty on degraded payloads`() {
        val seven = """
            {"status":"ok","results":[
              {"title":"t1","url":"https://a.com","snippet":"s","images":["https://img/1.jpg"]},
              {"title":"t2","url":"https://b.com"},
              {"title":"t3","url":"https://c.com"},
              {"title":"t4","url":"https://d.com"},
              {"title":"t5","url":"https://e.com"},
              {"title":"t6","url":"https://f.com"},
              {"title":"t7","url":"https://g.com"}
            ]}
        """.trimIndent()
        val capped = extractWebSearchSources(seven)
        assertEquals(5, capped.size)
        assertEquals(MessagePart.SourceUrl("", "https://a.com", "https://a.com", "t1"), capped.first())
        assertEquals("https://e.com", capped.last().url)

        val sparse = """
            {"status":"ok","results":[
              {"title":"无链接结果","snippet":"s"},
              {"title":"","url":"https://blank-title.com"},
              {"url":"https://no-title.com"}
            ]}
        """.trimIndent()
        assertEquals(
            listOf(
                MessagePart.SourceUrl("", "https://blank-title.com", "https://blank-title.com", null),
                MessagePart.SourceUrl("", "https://no-title.com", "https://no-title.com", null),
            ),
            extractWebSearchSources(sparse),
        )

        listOf(
            "[WEB_SEARCH_UNAVAILABLE] 网页搜索暂不可用：not_configured",
            "[WEB_SEARCH_FAILED] 网页搜索失败：timeout",
            """{"broken":""""",
            """{"status":"error","message":"upstream"}""",
        ).forEach { bad ->
            assertEquals(emptyList(), extractWebSearchSources(bad), bad)
        }
    }
}
