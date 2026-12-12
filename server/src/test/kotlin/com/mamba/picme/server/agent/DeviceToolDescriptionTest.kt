package com.mamba.picme.server.agent

import com.mamba.picme.agent.core.inference.remote.tool.CloudAgentToolCatalog
import com.mamba.picme.agent.core.inference.remote.tool.CloudAgentToolContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 端侧设备工具目录一致性与隐私投影契约测试。
 */
class DeviceToolDescriptionTest {

    @Test
    fun `device tool descriptors match shared catalog and declare projection-only surface`() {
        val descriptors = DeviceToolService("s", AgentBridgeRegistry()) { _ -> }
            .tools()
            .associateBy { it.descriptor.name }

        assertEquals(
            setOf("get_gallery_summary", "search_media", "refine_media_search", "run_gallery_script"),
            descriptors.keys,
        )

        descriptors.forEach { (name, tool) ->
            val desc = tool.descriptor.description
            assertTrue("$name description must state projection", desc.contains("投影"))
            assertTrue("$name description must state exclusion", desc.contains("不含文件路径"))
        }

        listOf("search_media", "refine_media_search").forEach { name ->
            assertTrue(descriptors.getValue(name).descriptor.description.contains("handle: scan/"))
        }

        assertEquals(CloudAgentToolContract.DESC_GET_GALLERY_SUMMARY, descriptors.getValue("get_gallery_summary").descriptor.description)
        assertEquals(CloudAgentToolContract.DESC_SEARCH_MEDIA, descriptors.getValue("search_media").descriptor.description)
        assertEquals(CloudAgentToolContract.DESC_REFINE_MEDIA_SEARCH, descriptors.getValue("refine_media_search").descriptor.description)
        assertEquals(CloudAgentToolContract.DESC_RUN_GALLERY_SCRIPT, descriptors.getValue("run_gallery_script").descriptor.description)

        CloudAgentToolCatalog.localTools().forEach { spec ->
            assertEquals(CloudAgentToolCatalog.descriptorFor(spec.name), descriptors.getValue(spec.name).descriptor)
        }
    }
}
