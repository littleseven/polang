package com.mamba.picme.domain.chat.mcp

import com.mamba.picme.domain.chat.MessagePart

object PhotoMapLinks {
    fun regionId(url: String): String? {
        if (!url.startsWith(REGION_PREFIX) || '?' in url || '#' in url) return null
        val id = url.removePrefix(REGION_PREFIX)
        return id.takeIf { REGION_ID_REGEX.matches(it) }
    }
}

object PhotoMapIdentity {
    const val SERVER_ID = "polang"
    const val SERVER_ORIGIN = "local://polang"
    const val RESOURCE_URI = "ui://polang/photo-map/v1.html"

    fun isFirstParty(part: MessagePart.InteractiveApp): Boolean =
        part.serverId == SERVER_ID && part.serverOrigin == SERVER_ORIGIN && part.resourceUri == RESOURCE_URI
}

private const val REGION_PREFIX = "https://gallery.polang.invalid/regions/"
private val REGION_ID_REGEX = Regex("^cell:-?\\d+:-?\\d+$")
