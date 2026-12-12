package com.mamba.picme.features.chat

import com.mamba.picme.domain.chat.ChatMessageType
import com.mamba.picme.domain.chat.ModelInputRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImagePreviewPagesBuilderTest {

    private fun msg(
        id: String,
        imageUri: String? = null,
        type: ChatMessageType = ChatMessageType.IMAGE,
        saved: Boolean = false,
        role: ModelInputRole = ModelInputRole.ASSISTANT
    ) = ChatMessageUi(
        id = id,
        type = type,
        role = role,
        content = "",
        imageUri = imageUri,
        imageSaved = saved
    )

    @Test
    fun `buildImagePreviewPages filters preserves flags and resolves indexOfPage`() {
        assertTrue(buildImagePreviewPages(listOf(msg("t1", type = ChatMessageType.TEXT, role = ModelInputRole.USER))).isEmpty())

        val pages = buildImagePreviewPages(
            listOf(
                msg("t1", type = ChatMessageType.TEXT, role = ModelInputRole.USER),
                msg("u1", imageUri = "content://a", type = ChatMessageType.IMAGE, role = ModelInputRole.USER),
                msg("a1", imageUri = "file://e1", type = ChatMessageType.EDIT_RESULT, saved = true),
                msg("a2", imageUri = "file://e2", type = ChatMessageType.IMAGE),
                msg("t2", type = ChatMessageType.TEXT),
            )
        )
        assertEquals(listOf("u1", "a1", "a2"), pages.map { it.messageId })
        assertEquals(listOf(false, true, true), pages.map { it.isEditableResult })
        assertTrue(pages[1].isSaved)
        assertEquals(1, indexOfPage(pages, "a1"))
        assertEquals(0, indexOfPage(pages, "missing"))
    }
}
