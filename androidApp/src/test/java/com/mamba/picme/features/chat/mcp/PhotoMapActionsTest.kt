package com.mamba.picme.features.chat.mcp

import com.mamba.picme.domain.chat.MessagePart
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoMapActionsTest {
    private val part = MessagePart.InteractiveApp(
        partId = "p0",
        toolCallId = "call-1",
        serverId = "polang",
        toolName = "show_photo_map",
        internalToolName = "mcp_polang__show_photo_map",
        resourceUri = "ui://polang/photo-map/v1.html",
        resourceHash = "hash",
        argumentsJson = "{}",
        resultText = "2 photos",
        resultSnapshotId = "result-1",
    )

    @Test
    fun localPartAcceptsExactRegionLink() {
        assertTrue(PhotoMapActions.isLocalRegionLink(part, "https://gallery.polang.invalid/regions/cell:100:200"))
    }

    @Test
    fun thirdPartyOrForgedLinksAreRejected() {
        assertFalse(PhotoMapActions.isLocalRegionLink(part.copy(serverId = "weathersg"), "https://gallery.polang.invalid/regions/cell:100:200"))
        assertFalse(PhotoMapActions.isLocalRegionLink(part, "https://evil.test/regions/cell:100:200"))
        assertFalse(PhotoMapActions.isLocalRegionLink(part, "https://gallery.polang.invalid/regions/cell:100:200?x=1"))
    }
}
