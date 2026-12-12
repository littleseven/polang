package com.mamba.picme.domain.chat.mcp

object PhotoMapLinks {
    fun regionId(url: String): String? {
        if (!url.startsWith(REGION_PREFIX) || '?' in url || '#' in url) return null
        val id = url.removePrefix(REGION_PREFIX)
        return id.takeIf { it.isNotBlank() && it.all { char -> char.isLetterOrDigit() || char in ":_-" } }
    }
}

private const val REGION_PREFIX = "https://gallery.polang.invalid/regions/"
