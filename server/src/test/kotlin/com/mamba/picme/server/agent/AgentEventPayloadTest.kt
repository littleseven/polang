package com.mamba.picme.server.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 事件载荷序列化：payload_json 往返无损，且每个载荷类型映射到唯一事件类型 wire 值。
 */
class AgentEventPayloadTest {

    @Test
    fun `all payload variants round-trip losslessly with distinct wire types`() {
        val payloads = listOf(
            AgentEventPayload.Message("你好，云端 Agent"),
            AgentEventPayload.Action(tool = "gallery.search", argsJson = """{"q":"猫"}""", reversible = false),
            AgentEventPayload.Observation(actionEventId = 42L, content = "找到 3 张", revert = true),
            AgentEventPayload.Condensation(summary = "前文摘要", upToEventId = 7L),
            AgentEventPayload.Finish(reason = "done"),
            AgentEventPayload.HtmlCard(
                html = "<html><body><h1>相册周报 \"精选\" '单引号'</h1>\n<p>换行与&nbsp;实体</p></body></html>",
                summary = "相册周报卡",
            ),
            AgentEventPayload.Artifact(testArtifactDraft()),
        )
        payloads.forEach { p ->
            assertEquals(p, AgentEventPayloadCodec.decode(AgentEventPayloadCodec.encode(p)))
        }
        val wires = payloads.map { it.type().wire }.toSet()
        assertEquals(setOf("message", "action", "observation", "condensation", "finish", "html_card", "artifact"), wires)
    }

    private fun testArtifactDraft() = com.mamba.picme.domain.artifact.ArtifactDraft(
        artifactId = "genui-turn-1",
        sessionId = "session-1",
        kind = com.mamba.picme.domain.artifact.ArtifactKind.GENUI,
        slot = "response",
        revisionId = "r1",
        content = com.mamba.picme.domain.artifact.ArtifactContent.Text(
            "root = Markdown(\"hello\")",
            "application/x-openui",
        ),
        rendererHint = com.mamba.picme.domain.artifact.RendererHint.OPENUI,
        fallbackSummary = "hello",
        trustDomain = com.mamba.picme.domain.artifact.ArtifactTrustDomain.FIRST_PARTY,
        originTurnId = "turn-1",
    )

    @Test
    fun `decode unknown payload throws`() {
        try {
            AgentEventPayloadCodec.decode("""{"type":"bogus"}""")
            org.junit.Assert.fail("should throw on unknown payload")
        } catch (_: Exception) {
            assertTrue(true)
        }
    }
}
