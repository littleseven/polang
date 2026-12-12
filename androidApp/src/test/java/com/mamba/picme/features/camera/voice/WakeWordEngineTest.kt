package com.mamba.picme.features.camera.voice

import com.mamba.picme.agent.core.platform.voice.AsrEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * WakeWordEngine 唤醒词过滤逻辑单元测试
 */
class WakeWordEngineTest {

    @Test
    fun `findMatchedWakeWord matches standard, homophone, and oral variants`() {
        val engine = createEngine()
        val cases = listOf(
            "小浪拍张照" to "小浪",
            "小蜜拍张照" to "小蜜",
            "小秘调高美颜" to "小秘",
            "小米打开前置" to "小米",
            "小咪换个冷调滤镜" to "小咪",
            "嘿小浪拍照" to "嘿小浪",
            "哎小浪换个美颜" to "哎小浪",
            "小浪你好拍张照" to "小浪你好",
            "今天天气不错" to null,
            "" to null
        )
        for ((input, expected) in cases) {
            assertEquals("input=$input", expected, engine.findMatchedWakeWord(input))
        }
    }

    @Test
    fun `stripWakeWord removes wake word across positions, variants, and edge inputs`() {
        val engine = createEngine()
        val cases = listOf(
            Triple("小浪拍张照", "小浪", "拍张照"),
            Triple("拍张照小浪", "小浪", "拍张照"),
            Triple("帮我小浪拍张照", "小浪", "帮我拍张照"),
            Triple("小浪小浪拍张照", "小浪", "拍张照"),
            Triple("小浪", "小浪", ""),
            Triple("拍张照", "小浪", "拍张照"),
            Triple("", "小浪", ""),
            Triple("小浪 拍张照", "小浪", "拍张照"),
            Triple("小浪调高美颜磨皮80", "小浪", "调高美颜磨皮80"),
            Triple("小浪拍张照小浪", "小浪", "拍张照"),
            Triple("小蜜拍张照", "小蜜", "拍张照"),
            Triple("小米调高美颜", "小米", "调高美颜"),
            Triple("嘿小浪拍照", "嘿小浪", "拍照"),
            Triple("小蜜拍照小米", "小蜜", "拍照"),
            Triple("小浪啊拍张照", "小浪啊", "拍张照"),
            Triple("小妹调整美颜", "小妹", "调整美颜")
        )
        for ((transcript, variant, expected) in cases) {
            assertEquals(
                "transcript=$transcript variant=$variant",
                expected,
                engine.stripWakeWord(transcript, variant)
            )
        }
    }

    @Test
    fun `stripWakeWord uses default variant when not specified`() {
        val engine = createEngine()
        assertEquals("拍张照", engine.stripWakeWord("小浪拍张照"))
    }

    @Test
    fun `findMatchedWakeWordWithScore returns expected variant and confidence`() {
        val engine = createEngine()
        val matchedCases = listOf(
            Triple("小浪拍张照", "小浪", 1.0f),
            Triple("小蜜拍张照", "小蜜", 0.95f),
            Triple("小米打开", "小米", 0.88f)
        )
        for ((input, expectedWord, expectedScore) in matchedCases) {
            val result = engine.findMatchedWakeWordWithScore(input)
            assertNotNull("input=$input should match", result)
            assertEquals("input=$input word", expectedWord, result?.first)
            assertEquals("input=$input score", expectedScore, result?.second)
        }
        assertNull("无关文本应该返回 null", engine.findMatchedWakeWordWithScore("今天天气不错"))
    }

    private fun createEngine(): WakeWordEngine {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val asrEngine = object : AsrEngine {
            override suspend fun transcribe(audioData: ByteArray): Result<String> = Result.success("")
            override fun isAvailable(): Boolean = true
        }
        return WakeWordEngine(asrEngine, scope)
    }
}
