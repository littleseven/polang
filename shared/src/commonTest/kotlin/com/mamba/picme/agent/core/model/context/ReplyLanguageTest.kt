package com.mamba.picme.agent.core.model.context

import com.mamba.picme.domain.model.AppLanguage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReplyLanguageTest {

    private val narrationMarkers = listOf("outside the program", "过渡说明", "過渡說明", "fuera del programa", "en dehors du programme")

    @Test
    fun `toReplyLanguage resolves explicit languages and system BCP-47 locale tags`() {
        listOf(
            Triple(AppLanguage.ENGLISH, "zh-CN", ReplyLanguage.ENGLISH),
            Triple(AppLanguage.CHINESE, "en-US", ReplyLanguage.SIMPLIFIED_CHINESE),
            Triple(AppLanguage.TRADITIONAL_CHINESE, "en-US", ReplyLanguage.TRADITIONAL_CHINESE),
            Triple(AppLanguage.SPANISH, "en-US", ReplyLanguage.SPANISH),
            Triple(AppLanguage.FRENCH, "zh-CN", ReplyLanguage.FRENCH),
        ).forEach { (lang, tag, expected) ->
            assertEquals(expected, lang.toReplyLanguage(tag), "lang=$lang tag=$tag")
        }

        listOf(
            "zh-CN" to ReplyLanguage.SIMPLIFIED_CHINESE,
            "zh-Hans" to ReplyLanguage.SIMPLIFIED_CHINESE,
            "zh-SG" to ReplyLanguage.SIMPLIFIED_CHINESE,
            "zh" to ReplyLanguage.SIMPLIFIED_CHINESE,
            "zh-Hans-CN" to ReplyLanguage.SIMPLIFIED_CHINESE,
            "yue-CN" to ReplyLanguage.SIMPLIFIED_CHINESE,
            "yue" to ReplyLanguage.SIMPLIFIED_CHINESE,
            "zh-TW" to ReplyLanguage.TRADITIONAL_CHINESE,
            "zh-Hant-HK" to ReplyLanguage.TRADITIONAL_CHINESE,
            "zh-MO" to ReplyLanguage.TRADITIONAL_CHINESE,
            "ZH-HANT-TW" to ReplyLanguage.TRADITIONAL_CHINESE,
            "zh-Hant" to ReplyLanguage.TRADITIONAL_CHINESE,
            "yue-Hant-HK" to ReplyLanguage.TRADITIONAL_CHINESE,
            "zh_TW" to ReplyLanguage.TRADITIONAL_CHINESE,
            "zh_Hant" to ReplyLanguage.TRADITIONAL_CHINESE,
            "es-ES" to ReplyLanguage.SPANISH,
            "es-MX" to ReplyLanguage.SPANISH,
            "es" to ReplyLanguage.SPANISH,
            "fr-FR" to ReplyLanguage.FRENCH,
            "fr-CA" to ReplyLanguage.FRENCH,
            "fr" to ReplyLanguage.FRENCH,
            "en-US" to ReplyLanguage.ENGLISH,
            "ja-JP" to ReplyLanguage.ENGLISH,
            "de-DE" to ReplyLanguage.ENGLISH,
            "esES" to ReplyLanguage.ENGLISH,
            "" to ReplyLanguage.ENGLISH,
            "zhcn" to ReplyLanguage.ENGLISH,
            "yuecn" to ReplyLanguage.ENGLISH,
        ).forEach { (tag, expected) ->
            assertEquals(expected, AppLanguage.SYSTEM.toReplyLanguage(tag), "tag=$tag")
        }
    }

    @Test
    fun `replyLanguageFromName and openUi language rules and fallbacks cover all languages`() {
        listOf(
            "ENGLISH" to ReplyLanguage.ENGLISH,
            "TRADITIONAL_CHINESE" to ReplyLanguage.TRADITIONAL_CHINESE,
            "SPANISH" to ReplyLanguage.SPANISH,
            "FRENCH" to ReplyLanguage.FRENCH,
            "SIMPLIFIED_CHINESE" to ReplyLanguage.SIMPLIFIED_CHINESE,
            null to ReplyLanguage.SIMPLIFIED_CHINESE,
            "" to ReplyLanguage.SIMPLIFIED_CHINESE,
            "english" to ReplyLanguage.SIMPLIFIED_CHINESE,
            "zh-CN" to ReplyLanguage.SIMPLIFIED_CHINESE,
        ).forEach { (raw, expected) ->
            assertEquals(expected, replyLanguageFromName(raw), "raw=$raw")
        }

        ReplyLanguage.entries.forEach { language ->
            val segment = openUiReplyLanguageRuleSegment(language)
            assertTrue(segment.contains("// summary") && segment.contains("handle id"), "dsl pin missing for $language")
            assertTrue(narrationMarkers.any { it in segment }, "narration rule missing for $language")
        }

        assertTrue(openUiReplyLanguageRuleSegment(ReplyLanguage.ENGLISH).contains("must always be written in English"))
        assertTrue(openUiReplyLanguageRuleSegment(ReplyLanguage.SIMPLIFIED_CHINESE).contains("简体中文"))
        assertTrue(openUiReplyLanguageRuleSegment(ReplyLanguage.TRADITIONAL_CHINESE).contains("繁體中文"))
        assertTrue(openUiReplyLanguageRuleSegment(ReplyLanguage.SPANISH).contains("español"))
        assertTrue(openUiReplyLanguageRuleSegment(ReplyLanguage.FRENCH).contains("français"))

        assertEquals("文本回复", openUiWrappedSummaryLabel(ReplyLanguage.SIMPLIFIED_CHINESE))
        assertEquals("Text reply", openUiWrappedSummaryLabel(ReplyLanguage.ENGLISH))
        assertEquals("回复生成失败，请重试", openUiHardFallbackMessage(ReplyLanguage.SIMPLIFIED_CHINESE))
        assertEquals("Failed to generate the reply, please try again", openUiHardFallbackMessage(ReplyLanguage.ENGLISH))
        assertEquals("錯誤", openUiHardFallbackSummaryLabel(ReplyLanguage.TRADITIONAL_CHINESE))
        assertEquals("Error", openUiHardFallbackSummaryLabel(ReplyLanguage.SPANISH))
        assertEquals("Erreur", openUiHardFallbackSummaryLabel(ReplyLanguage.FRENCH))
    }
}
