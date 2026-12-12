package com.mamba.picme.agent.core.inference.remote.tool

import ai.koog.agents.core.tools.ToolParameterType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CloudAgentToolCatalogTest {

    @Test
    fun `catalog declares local bridge tools with privacy clauses and excludes retired or write tools`() {
        val localTools = listOf(
            CloudAgentToolContract.TOOL_GET_GALLERY_SUMMARY,
            CloudAgentToolContract.TOOL_SEARCH_MEDIA,
            CloudAgentToolContract.TOOL_REFINE_MEDIA_SEARCH,
            CloudAgentToolContract.TOOL_RUN_GALLERY_SCRIPT,
        )
        assertEquals(localTools.toSet(), CloudAgentToolCatalog.localTools().map { it.name }.toSet())
        localTools.forEach { name ->
            val spec = assertNotNull(CloudAgentToolCatalog.specFor(name), "missing spec for $name")
            assertEquals(ToolExecutor.LOCAL, spec.executor)
            assertTrue(spec.projectionSchema.contains("不含"), "$name projection must state exclusion clause")
        }
        listOf(
            CloudAgentToolContract.TOOL_SEARCH_MEDIA,
            CloudAgentToolContract.TOOL_REFINE_MEDIA_SEARCH,
            CloudAgentToolContract.TOOL_GET_GALLERY_SUMMARY,
        ).forEach { tool ->
            assertTrue(CloudAgentToolCatalog.specFor(tool)!!.projectionSchema.contains("handle:"), "$tool 未声明 handle token")
        }

        // 已退役 CLOUD 工具常量保兼容但目录不再声明；写工具对云端不可见
        assertNull(CloudAgentToolCatalog.specFor(CloudAgentToolContract.TOOL_RENDER_UI))
        assertNull(CloudAgentToolCatalog.specFor(CloudAgentToolContract.TOOL_RENDER_UI_OPENUI))
        assertNull(CloudAgentToolCatalog.specFor(CloudAgentToolContract.TOOL_RENDER_HTML))
        assertNull(CloudAgentToolCatalog.specFor("delete_media"))
    }

    @Test
    fun `catalog parameter schemas defaults and paramNames match bridge contract`() {
        val expectedParams = mapOf(
            CloudAgentToolContract.TOOL_GET_GALLERY_SUMMARY to emptyList(),
            CloudAgentToolContract.TOOL_RUN_GALLERY_SCRIPT to listOf("code"),
            CloudAgentToolContract.TOOL_SEARCH_MEDIA to listOf("query", "person", "fromMs", "toMs", "hasFace", "mediaType"),
            CloudAgentToolContract.TOOL_REFINE_MEDIA_SEARCH to listOf("constraint", "fromMs", "toMs"),
        )
        val expectedDescriptions = mapOf(
            CloudAgentToolContract.TOOL_GET_GALLERY_SUMMARY to CloudAgentToolContract.DESC_GET_GALLERY_SUMMARY,
            CloudAgentToolContract.TOOL_RUN_GALLERY_SCRIPT to CloudAgentToolContract.DESC_RUN_GALLERY_SCRIPT,
            CloudAgentToolContract.TOOL_SEARCH_MEDIA to CloudAgentToolContract.DESC_SEARCH_MEDIA,
            CloudAgentToolContract.TOOL_REFINE_MEDIA_SEARCH to CloudAgentToolContract.DESC_REFINE_MEDIA_SEARCH,
        )
        val expectedParamDescriptions = mapOf(
            CloudAgentToolContract.TOOL_GET_GALLERY_SUMMARY to emptyList(),
            CloudAgentToolContract.TOOL_RUN_GALLERY_SCRIPT to listOf(CloudAgentToolContract.DESC_PARAM_CODE),
            CloudAgentToolContract.TOOL_SEARCH_MEDIA to listOf(
                CloudAgentToolContract.DESC_PARAM_QUERY,
                CloudAgentToolContract.DESC_PARAM_PERSON,
                CloudAgentToolContract.DESC_PARAM_FROM_MS,
                CloudAgentToolContract.DESC_PARAM_TO_MS,
                CloudAgentToolContract.DESC_PARAM_HAS_FACE,
                CloudAgentToolContract.DESC_PARAM_MEDIA_TYPE,
            ),
            CloudAgentToolContract.TOOL_REFINE_MEDIA_SEARCH to listOf(
                CloudAgentToolContract.DESC_PARAM_CONSTRAINT,
                CloudAgentToolContract.DESC_PARAM_FROM_MS,
                CloudAgentToolContract.DESC_PARAM_TO_MS,
            ),
        )
        expectedParams.forEach { (tool, names) ->
            val spec = CloudAgentToolCatalog.specFor(tool)!!
            assertEquals(expectedDescriptions.getValue(tool), spec.description)
            assertEquals(names, spec.params.map { it.name }, tool)
            assertEquals(expectedParamDescriptions.getValue(tool), spec.params.map { it.description }, tool)
            assertEquals(names, CloudAgentToolCatalog.paramNames(tool), tool)
            assertTrue(spec.params.all { it.required }, "$tool params should be required")
        }
        assertEquals(emptyList(), CloudAgentToolCatalog.paramNames("unknown_tool"))

        val searchTool = CloudAgentToolContract.TOOL_SEARCH_MEDIA
        assertEquals("photo", CloudAgentToolCatalog.defaultFor(searchTool, "mediaType"))
        assertEquals("", CloudAgentToolCatalog.defaultFor(searchTool, "query"))
        assertEquals("", CloudAgentToolCatalog.defaultFor(searchTool, "display"))
        assertEquals("", CloudAgentToolCatalog.defaultFor("unknown_tool", "query"))
    }

    @Test
    fun `descriptorFor builds koog descriptors with required string parameters`() {
        val search = CloudAgentToolCatalog.descriptorFor(CloudAgentToolContract.TOOL_SEARCH_MEDIA)
        assertEquals(CloudAgentToolContract.TOOL_SEARCH_MEDIA, search.name)
        assertEquals(CloudAgentToolContract.DESC_SEARCH_MEDIA, search.description)
        assertEquals(
            listOf("query", "person", "fromMs", "toMs", "hasFace", "mediaType"),
            search.requiredParameters.map { it.name },
        )
        assertTrue(search.optionalParameters.isEmpty())
        assertTrue(search.requiredParameters.all { it.type == ToolParameterType.String })
        assertEquals(
            CloudAgentToolContract.DESC_PARAM_MEDIA_TYPE,
            search.requiredParameters.single { parameter -> parameter.name == "mediaType" }.description,
        )

        val summary = CloudAgentToolCatalog.descriptorFor(CloudAgentToolContract.TOOL_GET_GALLERY_SUMMARY)
        assertEquals(CloudAgentToolContract.DESC_GET_GALLERY_SUMMARY, summary.description)
        assertTrue(summary.requiredParameters.isEmpty())
        assertTrue(summary.optionalParameters.isEmpty())
    }
}
