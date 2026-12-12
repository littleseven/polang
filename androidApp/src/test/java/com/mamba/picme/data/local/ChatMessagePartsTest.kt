package com.mamba.picme.data.local

import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.MessagePartsCodec
import com.mamba.picme.domain.chat.ModelInputItem
import com.mamba.picme.domain.chat.ModelInputRole
import com.mamba.picme.domain.chat.PartState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * parts-first 持久接缝（[decodeParts] / [toModelInputItems]）JVM 单测 + 全仓写接缝守卫。
 */
class ChatMessagePartsTest {

    @Test
    fun `decodeParts reads partsJson with corrupt fallback and toModelInputItems derives role and context`() {
        val valid = ChatMessageEntity(
            id = "m1", sessionId = "s", type = "text", role = "agent", content = "投影正文", timestamp = 1L,
            partsJson = MessagePartsCodec.encode(listOf(MessagePart.Text("p0", "parts 原文", PartState.DONE))),
        )
        assertEquals(listOf(MessagePart.Text("p0", "parts 原文", PartState.DONE)), valid.decodeParts())
        assertEquals(listOf(ModelInputItem.TextMessage(ModelInputRole.ASSISTANT, "parts 原文")), valid.toModelInputItems())

        val user = valid.copy(id = "u", role = "user")
        assertEquals(listOf(ModelInputItem.TextMessage(ModelInputRole.USER, "parts 原文")), user.toModelInputItems())

        val corrupt = ChatMessageEntity(
            id = "m2", sessionId = "s", type = "tool_chart", role = "agent", content = "<svg/>", timestamp = 1L,
            partsJson = "{broken",
        )
        assertEquals(listOf(MessagePart.Text("p0", "<svg/>", PartState.DONE)), corrupt.decodeParts())
        assertEquals(listOf(MessagePart.Text("p0", "<svg/>", PartState.DONE)), corrupt.copy(partsJson = "  ").decodeParts())
    }

    @Test
    fun `all chat message writes go through the parts-first seam`() {
        val mainSrc = File("src/main/java/com/mamba/picme")
        assertTrue("守卫需在 :androidApp 模块根目录运行", mainSrc.isDirectory)
        val offenders = mutableListOf<String>()
        mainSrc.walkTopDown()
            .filter { file -> file.isFile && file.extension == "kt" }
            .filter { file -> file.name != "ChatMessageDao.kt" && file.name != "ChatMessageParts.kt" }
            .forEach { file ->
                file.readText().lineSequence().forEachIndexed { index, line ->
                    if (".insertMessage(" in line || ".insertMessages(" in line) {
                        offenders += "${file.relativeTo(mainSrc)}:${index + 1} → ${line.trim()}"
                    }
                }
            }
        if (offenders.isNotEmpty()) {
            fail("chat_messages 写入绕过 parts-first 接缝（D1a）：\n" + offenders.joinToString("\n"))
        }
    }
}
