package com.mamba.picme.features.chat.mcp

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpAppSandboxGuardTest {
    @Test
    fun mcpContainerUsesOnlyAuditedWebMessageBridge() {
        val source = File("src/main/java/com/mamba/picme/features/chat/mcp/McpAppWebView.kt").readText()

        assertFalse(source.contains("addJavascriptInterface("))
        assertFalse(source.contains("LocalMediaWebViewAssets"))
        assertTrue(source.contains("WebViewCompat.addWebMessageListener"))
        assertTrue(source.contains("allowFileAccess = false"))
        assertTrue(source.contains("allowContentAccess = false"))
        assertTrue(source.contains("domStorageEnabled = false"))
        assertTrue(source.contains("cacheMode = WebSettings.LOAD_NO_CACHE"))
        assertTrue(source.contains(".setDomain(\"mcp-app-host.invalid\")"))
        assertTrue(source.contains("doOnLayout"))
    }

    @Test
    fun shellUsesSandboxedIframeWithoutSameOrigin() {
        val shell = File("src/main/assets/mcp_app_shell.html").readText()

        assertTrue(shell.contains("sandbox=\"allow-scripts\""))
        assertFalse(shell.contains("allow-same-origin"))
        assertTrue(shell.contains("event.origin !== \"null\""))
        assertTrue(shell.contains("event.source !== appFrame.contentWindow"))
        assertTrue(shell.contains("JSON.parse(message)"))
        assertTrue(shell.contains("appFrame.style.height = height + 'px'"))
    }
}
