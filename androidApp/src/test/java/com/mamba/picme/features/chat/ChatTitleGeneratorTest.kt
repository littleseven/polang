package com.mamba.picme.features.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatTitleGeneratorTest {

    private companion object {
        const val FALLBACK = "New Chat"
        const val IMAGE_TITLE = "Image Chat"
    }

    @Test
    fun `generateTitle handles text image and unknown message types`() {
        val cases = listOf(
            Triple("text", "帮我找下去年冬天的照片", "帮我找下去年冬天的照片"),
            Triple("image", "file:///path/to/image.jpg", IMAGE_TITLE),
            Triple("image", "帮我把这张照片调亮一点", IMAGE_TITLE),
            Triple("unknown_type", "anything", FALLBACK),
        )
        cases.forEach { (type, content, expected) ->
            assertEquals("type=$type", expected, ChatTitleGenerator.generateTitle(type, content, IMAGE_TITLE, FALLBACK))
        }
    }

    @Test
    fun `sanitizeTitle trims punctuation collapses whitespace truncates and falls back`() {
        val cases = listOf(
            "「帮我找下去年冬天的照片。」" to "帮我找下去年冬天的照片",
            "帮我找\n\n  去年冬天的照片" to "帮我找 去年冬天的照片",
            "   " to FALLBACK,
            "。。。" to FALLBACK,
        )
        cases.forEach { (input, expected) ->
            assertEquals("input=$input", expected, ChatTitleGenerator.sanitizeTitle(input, FALLBACK))
        }
        val longInput = "请帮我找出所有去年夏天去海边旅行时拍摄的照片"
        assertEquals(21, ChatTitleGenerator.sanitizeTitle(longInput, FALLBACK).length)
    }
}
