package com.mamba.picme.domain.artifact

import com.mamba.picme.agent.core.model.context.ReplyLanguage
import com.mamba.picme.domain.chat.openui.OpenUiContract
import com.mamba.picme.domain.chat.openui.OpenUiTurnNativeContract
import com.mamba.picme.domain.turn.TurnContext

object PhotoSetArtifactFactory {
    const val SLOT = "primary_photo_set"
    private const val INITIAL_GRID_SIZE = 6

    fun create(
        context: TurnContext,
        query: String,
        total: Int,
        handle: String,
    ): ArtifactDraft {
        require(total > 0) { "A photo artifact requires a non-empty result" }
        val parsed = requireNotNull(OpenUiContract.parseLocalHandle(handle)) { "Invalid local photo handle" }
        require(parsed.fragment == OpenUiContract.FRAGMENT_PHOTOS) { "Photo artifact requires #photos" }
        val title = query.trim().ifBlank { photoLabel(context.replyLanguage) }
        val artifactId = "photo-${context.turnId}"
        val photos = (0 until minOf(total, INITIAL_GRID_SIZE)).joinToString(", ") { index -> "photos[$index].id" }
        val program = buildString {
            append("photos = Query(\"local_handle\", { handle: \"")
            append(handle)
            append("\" }, [])\n")
            append("root = Card([CardHeader(\"")
            append(OpenUiTurnNativeContract.escapeOpenUiString(title))
            append("\", subtitle = \"")
            append(countLabel(total, context.replyLanguage))
            append("\", actionLabel = \"")
            append(viewAllLabel(context.replyLanguage))
            append("\", action = @Navigate(\"scan_photos\", \"")
            append(parsed.id)
            append("\")), PhotoGrid(photos = [")
            append(photos)
            append("], columns = 3)])")
        }
        return ArtifactDraft(
            artifactId = artifactId,
            sessionId = context.sessionId,
            kind = ArtifactKind.PHOTO_SET,
            slot = SLOT,
            revisionId = "r1",
            content = ArtifactContent.Text(program, "application/x-openui"),
            rendererHint = RendererHint.NATIVE_PHOTO_GRID,
            fallbackSummary = "$title · ${countLabel(total, context.replyLanguage)}",
            trustDomain = ArtifactTrustDomain.FIRST_PARTY,
            originTurnId = context.turnId,
            taskId = null,
        )
    }

    private fun photoLabel(language: ReplyLanguage): String = when (language) {
        ReplyLanguage.SIMPLIFIED_CHINESE -> "照片"
        ReplyLanguage.TRADITIONAL_CHINESE -> "照片"
        ReplyLanguage.ENGLISH -> "Photos"
        ReplyLanguage.SPANISH -> "Fotos"
        ReplyLanguage.FRENCH -> "Photos"
    }

    private fun countLabel(total: Int, language: ReplyLanguage): String = when (language) {
        ReplyLanguage.SIMPLIFIED_CHINESE -> "$total 张"
        ReplyLanguage.TRADITIONAL_CHINESE -> "$total 張"
        ReplyLanguage.ENGLISH -> if (total == 1) "1 photo" else "$total photos"
        ReplyLanguage.SPANISH -> if (total == 1) "1 foto" else "$total fotos"
        ReplyLanguage.FRENCH -> if (total == 1) "1 photo" else "$total photos"
    }

    private fun viewAllLabel(language: ReplyLanguage): String = when (language) {
        ReplyLanguage.SIMPLIFIED_CHINESE -> "查看全部"
        ReplyLanguage.TRADITIONAL_CHINESE -> "查看全部"
        ReplyLanguage.ENGLISH -> "View all"
        ReplyLanguage.SPANISH -> "Ver todo"
        ReplyLanguage.FRENCH -> "Tout voir"
    }
}
