package com.mamba.picme.agent.core.inference.remote

import com.mamba.picme.agent.core.inference.remote.tool.ChatToolManifest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * iOS chat prompt 诚实性守卫：prompt 列出已注册工具且不引用未注册能力。
 */
class IosChatPromptTest {

    @Test
    fun `prompt lists registered tools and excludes unregistered capabilities`() {
        val prompt = IosChatPrompt.build(ChatToolManifest.buildDescriptors())
        assertTrue(prompt.contains("可用工具（11）"), "应含 11 工具清单头")
        listOf("search_media", "refine_media_search", "delete_media", "ai_optimize", "render_html", "load_skill", "download_model")
            .forEach { assertTrue(prompt.contains(it), "缺少已注册工具: $it") }
        assertFalse(prompt.contains("看照片/图集 → render_html"))

        val rulesOnly = IosChatPrompt.build(emptyList())
        listOf(
            "run_gallery_script", "draw_chart", "capability.dispatch",
            "adjust_image", "edit_image",
            "remember_fact", "recall_memory", "remember_person_relation",
            "start_tag_scan", "bridge.callAsync",
        ).forEach { token ->
            assertFalse(rulesOnly.contains(token), "iOS prompt 规则段不应引用未注册能力：$token")
        }
    }
}
