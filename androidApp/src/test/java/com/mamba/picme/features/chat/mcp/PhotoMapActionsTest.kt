package com.mamba.picme.features.chat.mcp

import com.mamba.picme.domain.chat.MessagePart
import org.junit.Assert.assertEquals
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
        serverOrigin = "local://polang",
    )

    @Test
    fun localPartAcceptsExactRegionLink() {
        assertTrue(PhotoMapActions.isLocalRegionLink(part, "https://gallery.polang.invalid/regions/cell:100:200"))
    }

    @Test
    fun thirdPartyOrForgedLinksAreRejected() {
        assertFalse(PhotoMapActions.isLocalRegionLink(part.copy(serverId = "weathersg"), "https://gallery.polang.invalid/regions/cell:100:200"))
        assertFalse(
            PhotoMapActions.isLocalRegionLink(
                part.copy(serverOrigin = "https://polang.attacker.example"),
                "https://gallery.polang.invalid/regions/cell:100:200",
            ),
        )
        assertFalse(PhotoMapActions.isLocalRegionLink(part.copy(resourceUri = "ui://attacker/map"), "https://gallery.polang.invalid/regions/cell:100:200"))
        assertFalse(PhotoMapActions.isLocalRegionLink(part, "https://evil.test/regions/cell:100:200"))
        assertFalse(PhotoMapActions.isLocalRegionLink(part, "https://gallery.polang.invalid/regions/cell:100:200?x=1"))
    }

    @Test
    fun reservedAndFirstPartyForgedLinksFailClosedWithoutExternalConfirmation() {
        val region = "https://gallery.polang.invalid/regions/cell:100:200"
        assertEquals(PhotoMapLinkAction.LOCAL_REGION, PhotoMapActions.classifyLink(part, region))
        assertEquals(PhotoMapLinkAction.REJECT, PhotoMapActions.classifyLink(part.copy(serverId = "weathersg"), region))
        assertEquals(PhotoMapLinkAction.REJECT, PhotoMapActions.classifyLink(part, "$region?x=1"))
        assertEquals(PhotoMapLinkAction.REJECT, PhotoMapActions.classifyLink(part, "https://evil.test/regions/cell:100:200"))
        assertEquals(PhotoMapLinkAction.REJECT, PhotoMapActions.classifyLink(part.copy(serverId = "weathersg"), "https://evil.invalid/phish"))
        assertEquals(PhotoMapLinkAction.REJECT, PhotoMapActions.classifyLink(part.copy(serverId = "weathersg"), "https://evil.INVALID/phish"))
        assertEquals(PhotoMapLinkAction.EXTERNAL, PhotoMapActions.classifyLink(part.copy(serverId = "weathersg"), "https://weather.com"))
    }
}
