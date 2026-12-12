package com.mamba.picme.domain.tag

import android.graphics.Bitmap
import com.mamba.picme.domain.model.AppLanguage
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MobileClipTagClassifierTest {

    @Test
    fun `classify returns localized labels for supported languages and null for unsupported`() {
        val engine = mockk<MobileClipEngine>(relaxed = true)
        val tokenizer = mockk<MobileClipTokenizer>(relaxed = true)
        val vocab = ControlledVocab(
            scene = listOf("室内"), sceneEn = listOf("indoor"),
            objects = listOf("猫"), objectsEn = listOf("cat"),
            people = listOf("男性"), peopleEn = listOf("male")
        )

        every { engine.initializeWithFallback() } returns true
        every { tokenizer.load() } returns true
        every { tokenizer.encode(any()) } returns longArrayOf(1L, 2L, 3L)
        every { engine.encodeText(any()) } returns floatArrayOf(1f, 0f)
        every { engine.encodeImage(any()) } returns floatArrayOf(1f, 0f)

        val classifier = MobileClipTagClassifier(engine, tokenizer, vocab)
        assertEquals(true, classifier.warmUp())

        val bitmap = mockk<Bitmap>(relaxed = true)
        val zh = classifier.classify(bitmap, AppLanguage.CHINESE)
        assertNotNull(zh)
        assertEquals("室内", zh?.scene)
        assertEquals(listOf("猫"), zh?.objects)
        assertEquals(listOf("男性"), zh?.tags)

        val en = classifier.classify(bitmap, AppLanguage.ENGLISH)
        assertNotNull(en)
        assertEquals("indoor", en?.scene)
        assertEquals(listOf("cat"), en?.objects)
        assertEquals(listOf("male"), en?.tags)

        assertNull(classifier.classify(bitmap, AppLanguage.SYSTEM))
        assertNull(classifier.classify(bitmap, AppLanguage.TRADITIONAL_CHINESE))
    }
}
