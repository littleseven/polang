package com.mamba.picme.domain.tag.i18n

import com.mamba.picme.domain.model.AppLanguage
import com.mamba.picme.domain.tag.ControlledVocab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TagTranslatorTest {

    @Test
    fun `expandForSearch resolves bilingual vocab, synonyms, fallback, and ES-FR routing`() {
        val vocab = BilingualVocab(
            zhToEn = mapOf("团队" to "Team", "汽车" to "car"),
            enToZh = mapOf("team" to "团队", "car" to "汽车"),
            enSynonyms = mapOf("automobile" to "car")
        )
        val translator = TagTranslator(vocab)

        val cases = listOf(
            Triple("团队", AppLanguage.CHINESE, setOf("团队", "team")),
            Triple("Team", AppLanguage.ENGLISH, setOf("team", "团队")),
            Triple("Team", AppLanguage.SPANISH, setOf("team", "团队")),
            Triple("Team", AppLanguage.FRENCH, setOf("team", "团队")),
            Triple("automobile", AppLanguage.ENGLISH, setOf("automobile", "car", "汽车"))
        )
        for ((query, lang, expected) in cases) {
            assertEquals("query=$query lang=$lang", expected, translator.expandForSearch(query, lang))
        }

        val emptyTranslator = TagTranslator(BilingualVocab.empty(), mtTranslator = null)
        assertEquals(setOf("未知标签"), emptyTranslator.expandForSearch("未知标签", AppLanguage.CHINESE))
    }

    @Test
    fun `expandForSearch expands Chinese controlled vocab synonyms bidirectionally`() {
        val controlledVocab = ControlledVocab(
            synonyms = mapOf("美女" to "女性", "大美女" to "女性", "帅哥" to "男性")
        )
        val translator = TagTranslator(BilingualVocab.empty(), controlledVocab = controlledVocab)

        val fromSynonym = translator.expandForSearch("美女", AppLanguage.CHINESE)
        assertTrue("女性" in fromSynonym)
        assertTrue("美女" in fromSynonym)

        val fromCanonical = translator.expandForSearch("女性", AppLanguage.CHINESE)
        assertTrue("美女" in fromCanonical)
        assertTrue("大美女" in fromCanonical)
        assertTrue("女性" in fromCanonical)

        val noControlled = TagTranslator(BilingualVocab.empty(), controlledVocab = null)
        assertEquals(setOf("美女"), noControlled.expandForSearch("美女", AppLanguage.CHINESE))
    }

    @Test
    fun `display and displayAll translate according to app language with EN fallback for ES-FR`() {
        val vocab = BilingualVocab(
            zhToEn = mapOf("猫" to "cat", "狗" to "dog"),
            enToZh = emptyMap(),
            enSynonyms = emptyMap()
        )
        val translator = TagTranslator(vocab)

        assertEquals("猫", translator.display("猫", AppLanguage.CHINESE))
        assertEquals("cat", translator.display("猫", AppLanguage.ENGLISH))
        assertEquals("cat", translator.display("猫", AppLanguage.SPANISH))
        assertEquals("cat", translator.display("猫", AppLanguage.FRENCH))
        assertEquals(listOf("cat", "dog"), translator.displayAll(listOf("猫", "狗"), AppLanguage.ENGLISH))
    }
}
