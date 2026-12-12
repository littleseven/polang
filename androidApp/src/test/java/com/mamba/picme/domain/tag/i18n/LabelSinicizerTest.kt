package com.mamba.picme.domain.tag.i18n

import com.mamba.picme.domain.tag.ControlledVocab
import com.mamba.picme.domain.tag.FaceTagInfo
import com.mamba.picme.domain.tag.UnifiedTagResult
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 校验 [LabelSinicizer]：英文 [UnifiedTagResult] → 中文 [UnifiedTagResult]。
 */
class LabelSinicizerTest {

    private val vocab = ControlledVocab(
        scene = listOf("室内", "海边"),
        sceneEn = listOf("indoor", "beach"),
        animal = listOf("猫", "狗"),
        animalEn = listOf("cat", "dog")
    )

    private val bilingual = BilingualVocab(
        zhToEn = emptyMap(),
        enToZh = mapOf("sunset" to "日落"),
        enSynonyms = emptyMap()
    )

    private fun en() = UnifiedTagResult(
        face = FaceTagInfo(count = 1, selfie = true),
        scene = "indoor",
        activity = "walking",
        objects = listOf("cat", "unknown_thing"),
        tags = listOf("cat", "indoor", "sunset"),
        summary = "a cat indoors at sunset"
    )

    @Test
    fun `sinicize maps canonical vocab, bilingual fallback, case-insensitivity, keeps unmapped, and copies face`() {
        val sinicizer = LabelSinicizer(vocab, bilingual)
        val zh = sinicizer.sinicize(en())
        assertEquals("室内", zh.scene)
        assertEquals(listOf("猫", "unknown_thing"), zh.objects)
        assertEquals("日落", zh.tags[2])
        assertEquals("walking", zh.activity)
        assertEquals(1, zh.face.count)
        assertEquals(true, zh.face.selfie)

        assertEquals("室内", sinicizer.sinicize(en().copy(scene = "INDOOR")).scene)
    }

    @Test
    fun `sinicize delegates unmapped labels and summary to injected translators`() {
        val zh = LabelSinicizer(
            controlledVocab = vocab,
            bilingualVocab = bilingual,
            translateLabel = { label -> "[$label]" },
            translateSummary = { "$it[ZH]" }
        ).sinicize(en().copy(activity = "walking", objects = listOf("cat", "pendant")))

        assertEquals("[walking]", zh.activity)
        assertEquals(listOf("猫", "[pendant]"), zh.objects)
        assertEquals("a cat indoors at sunset[ZH]", zh.summary)
    }
}
