package com.mamba.picme.features.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatImageRendererDecodeBitmapTest {

    private val sourceFile: java.io.File by lazy {
        val moduleDir = java.io.File(System.getProperty("user.dir") ?: ".")
        listOf(
            java.io.File(moduleDir, SRC_REL_PATH),
            java.io.File(moduleDir.parentFile, "app/$SRC_REL_PATH"),
            java.io.File(moduleDir.parentFile?.parentFile, "app/$SRC_REL_PATH"),
        ).first { it.exists() }
    }

    private fun decodeBitmapBody(): String {
        val full = sourceFile.readText()
        val startIdx = full.indexOf("private fun decodeBitmap")
        assertTrue("decodeBitmap 方法必须存在", startIdx >= 0)
        val braceStart = full.indexOf('{', startIdx)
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
        assertTrue("decodeBitmap 方法体必须完整闭合", endIdx > 0)
        return full.substring(startIdx, endIdx)
    }

    @Test
    fun `decodeBitmap enforces single-stream byte reuse and URI LruCache invariants`() {
        val full = sourceFile.readText()
        val body = decodeBitmapBody()

        assertTrue(body.split("openInputStream").size - 1 <= 1)
        assertTrue(body.split("readBytes()").size - 1 == 1)
        assertTrue(body.split("decodeByteArray").size - 1 == 2)
        assertFalse(body.contains("decodeStream"))

        assertTrue(full.contains("LruCache<String, Bitmap>"))
        assertTrue(full.contains("override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount"))
        val getIdx = body.indexOf("bitmapCache.get")
        val streamIdx = body.indexOf("openInputStream")
        assertTrue(getIdx >= 0 && (streamIdx == -1 || getIdx < streamIdx))
        assertTrue(body.contains("bitmapCache.put"))
    }
}

private const val SRC_REL_PATH = "src/main/java/com/mamba/picme/features/chat/ChatImageRenderer.kt"
