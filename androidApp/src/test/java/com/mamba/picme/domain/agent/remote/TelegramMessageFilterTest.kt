package com.mamba.picme.domain.agent.remote

import org.junit.Assert.assertEquals
import org.junit.Test

class TelegramMessageFilterTest {

    @Test
    fun `shouldAccept fails closed on blank or mismatched chatId and accepts exact match`() {
        val cases = listOf(
            Triple("123", "  ", false),
            Triple("123", "", false),
            Triple("123", "123", true),
            Triple("123", "999", false),
            Triple(null, "123", false),
        )
        for ((chatId, allowed, expected) in cases) {
            assertEquals("chatId=$chatId allowed='$allowed'", expected, TelegramMessageFilter.shouldAccept(chatId, allowed))
        }
    }
}
