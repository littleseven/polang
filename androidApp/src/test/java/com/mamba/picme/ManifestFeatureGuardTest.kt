package com.mamba.picme

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Test

class ManifestFeatureGuardTest {

    @Test
    fun `specialUse floating chat is absent from manifest and settings`() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val settings = File("src/main/java/com/mamba/picme/features/settings/SettingsScreen.kt").readText()

        assertFalse(manifest.contains("FOREGROUND_SERVICE_SPECIAL_USE"))
        assertFalse(manifest.contains("FloatingChatBubbleService"))
        assertFalse(settings.contains("floating_chat_"))
    }
}
