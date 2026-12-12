package com.mamba.picme.features.chat.mcp

import com.mamba.picme.data.repository.McpAppArtifactRepository
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.mcp.PhotoMapIdentity
import com.mamba.picme.domain.chat.mcp.PhotoMapLinks
import com.mamba.picme.features.gallery.GalleryViewFilter
import com.mamba.picme.features.gallery.GalleryViewRequest

enum class PhotoMapLinkAction { LOCAL_REGION, EXTERNAL, REJECT }

object PhotoMapActions {
    fun isLocalRegionLink(part: MessagePart.InteractiveApp, url: String): Boolean =
        PhotoMapIdentity.isFirstParty(part) && PhotoMapLinks.regionId(url) != null

    fun classifyLink(part: MessagePart.InteractiveApp, url: String): PhotoMapLinkAction = when {
        isLocalRegionLink(part, url) -> PhotoMapLinkAction.LOCAL_REGION
        PhotoMapIdentity.isFirstParty(part) || hasInvalidHost(url) || !url.startsWith("https://") ->
            PhotoMapLinkAction.REJECT
        else -> PhotoMapLinkAction.EXTERNAL
    }

    private fun hasInvalidHost(url: String): Boolean {
        val host = url.removePrefix("https://").substringBefore('/').substringBefore('?').substringBefore('#')
            .substringBeforeLast(':').removeSuffix(".").lowercase()
        return host == "invalid" || host.endsWith(".invalid")
    }

    suspend fun galleryRequest(
        part: MessagePart.InteractiveApp,
        url: String,
        repository: McpAppArtifactRepository,
    ): GalleryViewRequest? {
        if (!isLocalRegionLink(part, url)) return null
        val regionId = PhotoMapLinks.regionId(url) ?: return null
        val region = repository.readPhotoRegion(part, regionId) ?: return null
        return GalleryViewRequest(filter = GalleryViewFilter.REGION, mediaIds = region.mediaIds)
    }
}
