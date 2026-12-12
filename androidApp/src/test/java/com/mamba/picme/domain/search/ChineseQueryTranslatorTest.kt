package com.mamba.picme.domain.search

import android.content.Context
import android.util.Log
import com.mamba.picme.domain.tag.i18n.BilingualVocab
import com.mamba.picme.domain.tag.i18n.ChineseQueryTranslator
import com.mamba.picme.domain.tag.i18n.OpusMtTranslator
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 验证中文查询翻译器对人物类查询的处理。
 */
class ChineseQueryTranslatorTest {

    private val context: Context = mockk(relaxed = true)

    @Before
    fun setup() {
        mockkStatic(Log::class)
        every { Log.d(any(), any()) } returns 0
        every { Log.i(any(), any()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>(), any()) } returns 0
    }

    @Test
    fun `expandForClip expands vocab hits, keeps English queries, and detects Chinese`() {
        val vocab = BilingualVocab(
            zhToEn = mapOf("美女" to "beautiful woman", "女人" to "woman"),
            enToZh = emptyMap(),
            enSynonyms = emptyMap()
        )
        val translator = ChineseQueryTranslator(context, vocab, translator = null)

        assertEquals(
            listOf("beautiful woman", "woman", "female", "portrait of a woman"),
            translator.expandForClip("美女")
        )
        assertEquals(
            listOf("woman", "female", "adult woman"),
            translator.expandForClip("女人")
        )
        assertEquals(listOf("woman"), translator.expandForClip("woman"))
        assertEquals(listOf("beautiful woman"), translator.expandForClip("beautiful woman"))

        assertTrue(translator.containsChinese("美女"))
        assertTrue(translator.containsChinese("女人"))
        assertFalse(translator.containsChinese("woman"))
    }

    @Test
    fun `expandForClip falls back to CLIP expansions when OPUS-MT fails or hallucinates`() {
        val failingMt = mockk<OpusMtTranslator> {
            every { translate("女人") } throws IllegalStateException("OPUS-MT model not available")
        }
        val failingTranslator = ChineseQueryTranslator(context, BilingualVocab.empty(), translator = failingMt)
        val failedCandidates = failingTranslator.expandForClip("女人")
        assertEquals(listOf("woman", "female", "adult woman"), failedCandidates)
        assertFalse(failingTranslator.containsChinese(failedCandidates.first()))

        val badMt = mockk<OpusMtTranslator> {
            every { translate("大美女") } returns "Oh, oh, my God."
        }
        val badTranslator = ChineseQueryTranslator(context, BilingualVocab.empty(), translator = badMt)
        val filteredCandidates = badTranslator.expandForClip("大美女")
        assertEquals(listOf("beautiful woman", "woman", "female", "portrait of a woman"), filteredCandidates)
        assertFalse(filteredCandidates.any { it.contains("God", ignoreCase = true) })
    }
}
