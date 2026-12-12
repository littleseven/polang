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
        assertTrue(source.contains("MAX_MCP_VIEW_MESSAGE_BYTES"))
        assertTrue(source.contains("displayMetrics.density"))
    }

    @Test
    fun fullscreenUsesSingleWebViewAndNeverRestoresAsModal() {
        val card = File("src/main/java/com/mamba/picme/features/chat/mcp/McpAppCard.kt").readText()
        val webView = File("src/main/java/com/mamba/picme/features/chat/mcp/McpAppWebView.kt").readText()

        assertTrue(card.contains("mutableStateOf(McpAppDisplayMode.INLINE)"))
        assertTrue(card.contains("if (displayMode == McpAppDisplayMode.INLINE)"))
        assertTrue(card.contains("Spacer("))
        assertTrue(card.contains("updateMode(McpAppDisplayMode.INLINE)"))
        assertTrue(card.contains("parseJsonObjectOrEmpty"))
        assertTrue(card.contains("onResize = { }"))
        assertTrue(card.contains("PhotoMapActions.classifyLink"))
        assertTrue(webView.contains("toolCallId = config.toolCallId"))
        assertTrue(webView.contains("initialDisplayMode = config.displayMode"))
    }

    @Test
    fun externalLinkRequiresNativeConfirmationAndSystemBrowser() {
        val card = File("src/main/java/com/mamba/picme/features/chat/mcp/McpAppCard.kt").readText()
        val chat = File("src/main/java/com/mamba/picme/features/chat/ChatScreen.kt").readText()

        assertTrue(card.contains("pendingLink"))
        assertTrue(card.contains("AlertDialog"))
        assertTrue(chat.contains("Intent.ACTION_VIEW"))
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
        assertTrue(shell.contains("65536"))
    }
}
