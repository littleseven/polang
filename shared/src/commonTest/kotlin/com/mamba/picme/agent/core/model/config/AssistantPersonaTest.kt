package com.mamba.picme.agent.core.model.config

import com.mamba.picme.agent.core.model.context.ReplyLanguage
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AssistantPersonaTest {

    @Test
    fun `personaPromptSegment returns null for default and localized segments for others`() {
        ReplyLanguage.entries.forEach { language ->
            assertNull(personaPromptSegment(AssistantPersona.DEFAULT, language))
        }

        listOf(
            Triple(AssistantPersona.WARM, ReplyLanguage.SIMPLIFIED_CHINESE, "温暖贴心"),
            Triple(AssistantPersona.WARM, ReplyLanguage.TRADITIONAL_CHINESE, "溫暖貼心"),
            Triple(AssistantPersona.WARM, ReplyLanguage.ENGLISH, "warm and caring"),
            Triple(AssistantPersona.LIVELY, ReplyLanguage.SIMPLIFIED_CHINESE, "emoji"),
            Triple(AssistantPersona.LIVELY, ReplyLanguage.TRADITIONAL_CHINESE, "emoji"),
            Triple(AssistantPersona.LIVELY, ReplyLanguage.ENGLISH, "lively and humorous"),
            Triple(AssistantPersona.CONCISE, ReplyLanguage.SIMPLIFIED_CHINESE, "简洁干练"),
            Triple(AssistantPersona.CONCISE, ReplyLanguage.TRADITIONAL_CHINESE, "簡潔幹練"),
            Triple(AssistantPersona.CONCISE, ReplyLanguage.ENGLISH, "crisp and efficient"),
        ).forEach { (persona, lang, marker) ->
            assertTrue(personaPromptSegment(persona, lang)!!.contains(marker), "$persona/$lang")
        }
    }
}
