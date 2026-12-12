package com.mamba.picme.features.chat.openui

import com.mamba.picme.domain.chat.openui.OpenUiContract
import com.mamba.picme.domain.chat.openui.OpenUiLibrary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenUiActionDispatchTest {

    @Test
    fun `action routes cover all engine actions custom actions and reject unknown names`() {
        OpenUiContract.ENGINE_ACTIONS.forEach { name ->
            assertNotEquals("$name 不得落 UNKNOWN", OpenUiActionRoute.UNKNOWN, openUiActionRouteOf(name))
        }

        mapOf(
            OpenUiContract.Actions.SET to OpenUiActionRoute.STATE_WRITE,
            OpenUiContract.Actions.RESET to OpenUiActionRoute.STATE_WRITE,
            OpenUiContract.Actions.OPEN_URL to OpenUiActionRoute.OPEN_URL,
            OpenUiContract.Actions.OPEN_PHOTO to OpenUiActionRoute.OPEN_PHOTO,
            OpenUiContract.Actions.TO_ASSISTANT to OpenUiActionRoute.TO_ASSISTANT,
            OpenUiContract.Actions.RUN to OpenUiActionRoute.RUN,
            OpenUiContract.Actions.WRAPPER to OpenUiActionRoute.UNKNOWN,
            "Explode" to OpenUiActionRoute.UNKNOWN,
            "" to OpenUiActionRoute.UNKNOWN,
        ).forEach { (name, expected) ->
            assertEquals("action=$name", expected, openUiActionRouteOf(name))
        }

        OpenUiLibrary.customActionNames.forEach { name ->
            assertEquals("$name 应落 CUSTOM", OpenUiActionRoute.CUSTOM, openUiActionRouteOf(name))
        }
        assertEquals(OpenUiActionRoute.CUSTOM, openUiActionRouteOf(OpenUiLibrary.CUSTOM_ACTION_NAVIGATE))
    }

    @Test
    fun `open url scheme gate allows http and https only`() {
        listOf("https://polang.net/x", "http://example.com", "HTTPS://polang.net/x", " https://polang.net/x ").forEach { url ->
            assertTrue("should allow $url", isOpenUrlAllowed(url))
        }
        listOf(
            "file:///etc/passwd",
            "intent://scan/#Intent;end",
            "market://details?id=x",
            "content://media/external/1",
            "javascript:alert(1)",
            "",
        ).forEach { url ->
            assertFalse("should block $url", isOpenUrlAllowed(url))
        }
    }
}
