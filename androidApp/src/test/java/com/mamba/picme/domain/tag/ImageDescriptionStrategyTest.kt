package com.mamba.picme.domain.tag

import com.mamba.picme.domain.model.AppLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 校验 [ImageDescriptionStrategyResolver]：Qwen3-VL 按 UI 语言直出提示词；Florence-2 走 caption。
 */
class ImageDescriptionStrategyTest {

    @Test
    fun `resolve returns localized prompts for Qwen and caption-only with translate flag for Florence2`() {
        val qwenZh = ImageDescriptionStrategyResolver.resolve("qwen3_vl_2b", AppLanguage.CHINESE)
        assertTrue(qwenZh.systemPrompt.contains("图像理解助手"))
        assertEquals("请描述这张图片", qwenZh.userPrompt)
        assertFalse(qwenZh.needsZhTranslate)

        val qwenTw = ImageDescriptionStrategyResolver.resolve("qwen3_vl_2b", AppLanguage.TRADITIONAL_CHINESE)
        assertTrue(qwenTw.systemPrompt.contains("图像理解助手"))
        assertFalse(qwenTw.needsZhTranslate)

        val qwenEn = ImageDescriptionStrategyResolver.resolve("qwen3_vl_2b", AppLanguage.ENGLISH)
        assertTrue(qwenEn.systemPrompt.contains("image understanding assistant"))
        assertEquals("Describe this image", qwenEn.userPrompt)
        assertFalse(qwenEn.needsZhTranslate)

        val f2Zh = ImageDescriptionStrategyResolver.resolve("florence2_base", AppLanguage.CHINESE)
        assertEquals("", f2Zh.systemPrompt)
        assertEquals("", f2Zh.userPrompt)
        assertTrue(f2Zh.needsZhTranslate)

        val f2En = ImageDescriptionStrategyResolver.resolve("florence2_base", AppLanguage.ENGLISH)
        assertEquals("", f2En.systemPrompt)
        assertFalse(f2En.needsZhTranslate)
    }
}
