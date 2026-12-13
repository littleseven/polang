package com.mamba.picme.domain.usecase

import com.mamba.picme.domain.artifact.ArtifactContent
import com.mamba.picme.domain.artifact.ArtifactKind
import com.mamba.picme.domain.chat.ConversationStore
import com.mamba.picme.domain.repository.ChatImageStore
import java.io.File
import java.util.UUID

class SaveChatEditResultUseCase(
    private val store: ChatImageStore,
    private val conversationStore: ConversationStore,
) {
    suspend fun execute(messageId: String): Result<String> = runCatching {
        val draft = requireNotNull(conversationStore.readArtifact(messageId)) { "消息不存在" }
        check(draft.kind == ArtifactKind.EDIT_RESULT || draft.kind == ArtifactKind.MEDIA) {
            "图片已过期，无法保存"
        }
        val content = requireNotNull(draft.content as? ArtifactContent.Reference) { "图片已过期，无法保存" }
        if (draft.metadata["saved"] == "true") {
            return Result.success(content.ref.takeIf { it.startsWith("content://") }.orEmpty())
        }
        check(content.ref.startsWith("file://")) { "图片已过期，无法保存" }
        val filePath = content.ref.removePrefix("file://")
        check(File(filePath).exists()) { "图片已过期，无法保存" }
        val contentUri = requireNotNull(store.copyToGallery(filePath)) { "保存到相册失败" }
        conversationStore.replaceArtifact(
            messageId,
            draft.copy(
                revisionId = "r-${UUID.randomUUID()}",
                content = content.copy(ref = contentUri),
                metadata = draft.metadata + ("saved" to "true"),
            ),
        )
        store.markSaved(filePath)
        contentUri
    }
}
