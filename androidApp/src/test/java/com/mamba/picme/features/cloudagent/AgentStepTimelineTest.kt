package com.mamba.picme.features.cloudagent

import com.mamba.picme.R
import com.mamba.picme.agent.core.inference.remote.tool.CloudAgentToolContract
import com.mamba.picme.domain.chat.AgentStepStatus
import com.mamba.picme.domain.chat.AgentStepUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentStepTimelineTest {

    @Test
    fun `timeline tracks start finish fail idempotency unknown ids and duration`() {
        val timeline = AgentStepTimeline()
        timeline.start(1L, "search_media")
        timeline.start(1L, "other_label") // duplicate idempotent
        timeline.start(2L, "get_gallery_summary")
        assertEquals(
            listOf(
                AgentStepUi(1L, "search_media", AgentStepStatus.RUNNING),
                AgentStepUi(2L, "get_gallery_summary", AgentStepStatus.RUNNING),
            ),
            timeline.steps,
        )

        assertNull(timeline.finish(99L, ok = true))

        val finished1 = timeline.finish(1L, ok = true)
        assertNotNull(finished1)
        assertEquals(AgentStepStatus.SUCCESS, finished1!!.status)
        assertTrue(finished1.durationMs!! >= 0L)
        assertEquals(finished1.durationMs, timeline.steps[0].durationMs)
        assertEquals(AgentStepStatus.RUNNING, timeline.steps[1].status)
        assertNull(timeline.finish(1L, ok = false))

        val finished2 = timeline.finish(2L, ok = false)
        assertEquals(AgentStepStatus.FAILED, finished2?.status)
        assertEquals(AgentStepStatus.FAILED, timeline.steps[1].status)
    }

    @Test
    fun `agentStepLabelRes maps known cloud tools and returns null for server_time or unknown`() {
        mapOf(
            CloudAgentToolContract.TOOL_GET_GALLERY_SUMMARY to R.string.cloud_agent_step_gallery_summary,
            CloudAgentToolContract.TOOL_SEARCH_MEDIA to R.string.cloud_agent_step_search_media,
            CloudAgentToolContract.TOOL_REFINE_MEDIA_SEARCH to R.string.cloud_agent_step_refine_search,
            CloudAgentToolContract.TOOL_RENDER_UI to R.string.cloud_agent_step_compose_card,
            CloudAgentToolContract.TOOL_RENDER_UI_OPENUI to R.string.cloud_agent_step_compose_card,
            CloudAgentToolContract.TOOL_RENDER_HTML to R.string.cloud_agent_step_build_page,
            "server_time" to null,
            "totally_unknown_tool" to null,
        ).forEach { (tool, expected) ->
            assertEquals("tool=$tool", expected, agentStepLabelRes(tool))
        }
    }
}
