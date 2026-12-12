package com.mamba.picme.agent.core.platform.voice

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class KeywordSpotterEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `isAvailable returns false when model directory or required files are missing`() {
        val missingDir = File(tempFolder.root, "missing-kws-model")
        assertFalse(KeywordSpotterEngine(missingDir.absolutePath).isAvailable())

        val incompleteDir = tempFolder.newFolder("incomplete-kws-model")
        File(incompleteDir, "encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx").writeText("dummy")
        File(incompleteDir, "decoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx").writeText("dummy")
        assertFalse(KeywordSpotterEngine(incompleteDir.absolutePath).isAvailable())
    }

    @Test
    fun `getKeywords handles missing file, strips comments and whitespace, and caches result`() {
        val noKeywords = tempFolder.newFolder("kws-no-keywords")
        assertTrue(KeywordSpotterEngine(noKeywords.absolutePath).getKeywords().isEmpty())

        val modelDir = tempFolder.newFolder("kws-with-keywords")
        val keywordsFile = File(modelDir, "keywords.txt").apply {
            writeText("  小浪  \n小蜜\n# 注释\n\n  小米\n")
        }
        val engine = KeywordSpotterEngine(modelDir.absolutePath)
        val first = engine.getKeywords()
        assertEquals(listOf("小浪", "小蜜", "小米"), first)

        keywordsFile.writeText("其他\n")
        assertEquals(first, engine.getKeywords())
    }
}
