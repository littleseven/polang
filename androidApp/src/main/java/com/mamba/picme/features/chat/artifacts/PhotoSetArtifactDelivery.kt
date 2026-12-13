package com.mamba.picme.features.chat.artifacts

import com.mamba.picme.agent.core.intent.IntentId
import com.mamba.picme.domain.artifact.ArtifactDraft
import com.mamba.picme.domain.artifact.PhotoSetArtifactFactory
import com.mamba.picme.domain.turn.TurnContext

class PhotoSetArtifactDelivery {
    private var turn: TurnContext? = null
    private var query: String = ""
    private var result: PhotoResult? = null

    fun beginTurn(turn: TurnContext, text: String) {
        this.turn = turn
        query = text
        result = null
    }

    fun onToolResult(toolName: String, resultText: String) {
        if (toolName != "search_media" && toolName != "refine_media_search") return
        val handle = HANDLE_REGEX.find(resultText)?.groupValues?.get(1) ?: return
        val total = COUNT_REGEX.find(resultText)?.groupValues?.get(1)?.toIntOrNull() ?: return
        if (total <= 0) {
            result = null
            return
        }
        result = PhotoResult(total, "local://scan/$handle#photos")
    }

    fun clear() {
        turn = null
        query = ""
        result = null
    }

    fun shouldRejectHtml(): Boolean {
        val normalized = query.lowercase()
        val photoRequest = PHOTO_WORDS.any(normalized::contains)
        val explicitHtml = listOf("html", "沙箱", "交互页").any(normalized::contains)
        return photoRequest && !explicitHtml
    }

    fun draft(deliverables: Set<IntentId>): ArtifactDraft? {
        if (deliverables.none { it == IntentId.VIEW_PHOTOS || it == IntentId.REFINE_RESULTS }) return null
        val context = turn ?: return null
        val photo = result ?: return null
        return PhotoSetArtifactFactory.create(context, query, photo.total, photo.handle)
    }

    private data class PhotoResult(val total: Int, val handle: String)

    private companion object {
        val HANDLE_REGEX = Regex("handle:\\s*scan/([A-Za-z0-9_-]+)")
        val COUNT_REGEX = Regex("(?:找到|在上一轮结果内找到)\\s*(\\d+)\\s*张")
        val PHOTO_WORDS = listOf("照片", "图片", "相册", "photo", "image", "foto", "imagen")
    }
}
