package com.mamba.picme.features.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatImageRendererFaceWiringTest {

    private val sourceFile: java.io.File by lazy {
        val moduleDir = java.io.File(System.getProperty("user.dir"))
        listOf(
            java.io.File(moduleDir, SRC_REL_PATH),
            java.io.File(moduleDir.parentFile, "app/$SRC_REL_PATH"),
            java.io.File(moduleDir.parentFile?.parentFile, "app/$SRC_REL_PATH")
        ).first { it.exists() }
    }

    private fun methodBody(full: String, startAnchor: String): String {
        val startIdx = full.indexOf(startAnchor)
        assertTrue("$startAnchor 方法必须存在", startIdx >= 0)
        val braceStart = full.indexOf('{', startIdx)
        assertTrue("$startAnchor 方法必须有方法体", braceStart >= 0)
        var depth = 0
        var endIdx = -1
        for (i in braceStart until full.length) {
            when (full[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) {
                        endIdx = i + 1
                        break
                    }
                }
            }
        }
        assertTrue("$startAnchor 方法体必须完整闭合", endIdx > 0)
        return full.substring(startIdx, endIdx)
    }

    @Test
    fun `chat image renderer wires face pipeline detectFace and optimize without hardcoded null faceData`() {
        val full = sourceFile.readText()
        assertFalse("不得出现 faceData = null", full.contains("faceData = null"))
        assertTrue(full.contains("faceDetector: FaceDetector"))
        assertTrue(full.contains("userSettingsRepository: UserSettingsRepository?"))
        assertTrue(full.contains("@Volatile") && full.contains("facePipelineConfigured"))

        val aiOpt = methodBody(full, "suspend fun aiOptimize(")
        assertTrue(aiOpt.contains("optimizeUseCase.optimize("))
        assertFalse(aiOpt.contains("fastOptimize"))

        val ensure = methodBody(full, "suspend fun ensureFacePipeline()")
        assertTrue(ensure.contains("roiStageConfigFlow.first()"))
        assertTrue(ensure.contains("landmarkStageConfigFlow.first()"))
        assertTrue(ensure.contains("updatePipelineConfig"))

        val detect = methodBody(full, "suspend fun detectFace(")
        assertTrue(detect.contains("detectPhoto(bitmap, lensFacing = 1)"))
        assertTrue(detect.contains("FaceDataConverter.fromLandmarks106("))
        assertTrue(detect.contains("runCatching") && detect.contains("Logger.w") && detect.contains(".getOrNull()"))

        val render = methodBody(full, "suspend fun renderRecipe(")
        val cropIdx = render.indexOf("applyCrop")
        val ensureIdx = render.indexOf("ensureFacePipeline()")
        val detectIdx = render.indexOf("detectFace(cropped)")
        val gpuIdx = render.indexOf("applyGpuEffects(")
        assertTrue(cropIdx >= 0 && ensureIdx > cropIdx && detectIdx > cropIdx && detectIdx < gpuIdx)
        assertTrue(render.contains("applyGpuEffects(cropped, recipe, faceData)"))
    }

    companion object {
        private const val SRC_REL_PATH = "src/main/java/com/mamba/picme/features/chat/ChatImageRenderer.kt"
    }
}
