package com.mamba.picme.domain.agent.capability.optimize.analyzer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [QA] HeuristicSceneAnalyzer 回归守卫：锁住隐私红线（零网络调用）与核心启发式不变量。
 */
class HeuristicSceneAnalyzerTest {

    private fun sourceText(relPath: String): String {
        val moduleDir = java.io.File(System.getProperty("user.dir"))
        val candidates = listOf(
            java.io.File(moduleDir, relPath),
            java.io.File(moduleDir.parentFile, "app/$relPath"),
            java.io.File(moduleDir.parentFile?.parentFile, "app/$relPath")
        )
        return candidates.first { it.exists() }.readText()
    }

    private val heuristicSource: String by lazy { sourceText(BASE_REL_PATH + "HeuristicSceneAnalyzer.kt") }
    private val interfaceSource: String by lazy { sourceText(BASE_REL_PATH + "SceneAnalyzer.kt") }

    @Test
    fun `analyzer package makes zero network calls - privacy red line`() {
        val networkTokens = listOf(
            "OkHttp", "Retrofit", "HttpURLConnection", "java.net.URL",
            "langchain4j", "RemoteInference", "openai"
        )
        val allSource = heuristicSource + "\n" + interfaceSource
        val hits = networkTokens.filter { token ->
            Regex("(?<![A-Za-z])" + Regex.escape(token) + "(?![A-Za-z])").containsMatchIn(allSource)
        }
        assertTrue("T1 隐私红线：analyzer 包禁止任何网络调用，命中: $hits", hits.isEmpty())
        assertFalse(heuristicSource.contains("Cloud") || heuristicSource.contains("SmartOptimize"))
    }

    @Test
    fun `heuristic analyzer preserves threading, fallback, single-pass stats, and priority chain`() {
        assertTrue(interfaceSource.contains("suspend fun analyze(imageUri: String): Scene"))
        assertTrue(heuristicSource.contains("MAX_THUMBNAIL_DIM = 256"))
        assertTrue(heuristicSource.contains("faceDetector: FaceDetector? = null"))
        assertTrue(heuristicSource.contains("withContext(Dispatchers.Default)"))
        assertTrue(heuristicSource.contains("catch (e: Exception)"))
        assertTrue(heuristicSource.split("Scene.GENERAL").size - 1 >= 2)
        assertEquals(1, methodBody(heuristicSource, "computePixelStats").split("getPixels(").size - 1)

        val analyzeBody = methodBody(heuristicSource, "analyzeBitmap")
        val indices = listOf(
            analyzeBody.indexOf("detectFaceScene"),
            analyzeBody.indexOf("Scene.LOW_LIGHT"),
            analyzeBody.indexOf("Scene.FOOD"),
            analyzeBody.indexOf("Scene.DOCUMENT"),
            analyzeBody.indexOf("Scene.LANDSCAPE"),
            analyzeBody.lastIndexOf("Scene.GENERAL")
        )
        assertTrue("all priority anchors present", indices.all { it >= 0 })
        assertTrue("priority chain strictly ordered", indices.zipWithNext().all { (a, b) -> a < b })

        val faceBody = methodBody(heuristicSource, "detectFaceScene")
        assertTrue(faceBody.contains("Scene.GROUP") && faceBody.contains("Scene.SELFIE") && faceBody.contains("Scene.PORTRAIT"))
        assertTrue(faceBody.contains("detectFacesOnly"))
    }

    private fun methodBody(source: String, methodName: String): String {
        val startIdx = source.indexOf("fun $methodName(")
        assertTrue("$methodName 方法必须存在", startIdx >= 0)
        val braceStart = source.indexOf('{', startIdx)
        var depth = 0
        var endIdx = -1
        var i = braceStart
        while (i < source.length) {
            when (source[i]) {
                '{' -> depth++
                '}' -> if (--depth == 0) {
                    endIdx = i + 1
                    break
                }
            }
            i++
        }
        assertTrue("$methodName 方法体必须完整闭合", endIdx > 0)
        return source.substring(startIdx, endIdx)
    }

    companion object {
        private const val BASE_REL_PATH =
            "src/main/java/com/mamba/picme/domain/agent/capability/optimize/analyzer/"
    }
}
