package com.mamba.picme.features.chat.mcp

import android.annotation.SuppressLint
import android.os.Build
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.doOnLayout
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import com.mamba.picme.BuildConfig
import com.mamba.picme.agent.core.mcp.McpAppEffect
import com.mamba.picme.agent.core.mcp.McpAppsProtocol
import com.mamba.picme.agent.core.mcp.McpResource
import com.mamba.picme.agent.core.mcp.McpTool
import com.mamba.picme.core.common.Logger
import com.mamba.picme.domain.chat.McpAppDisplayMode
import java.io.ByteArrayInputStream
import kotlin.math.roundToInt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.json.JSONObject

private const val MCP_HOST_ORIGIN = "https://mcp-app-host.invalid"
private const val MAX_MCP_VIEW_MESSAGE_BYTES = 64 * 1024

data class McpAppCallbacks(
    val onResize: (Int) -> Unit,
    val onDisplayMode: (McpAppDisplayMode) -> Unit,
    val onOpenLink: (String) -> Unit,
    val onRenderFailed: () -> Unit,
)

data class McpAppViewConfig(
    val tool: McpTool,
    val arguments: JsonObject,
    val result: JsonObject,
    val toolCallId: String,
    val displayMode: McpAppDisplayMode,
)

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun McpAppWebView(
    resource: McpResource,
    config: McpAppViewConfig,
    callbacks: McpAppCallbacks,
    modifier: Modifier = Modifier,
) {
    val currentCallbacks = rememberUpdatedState(callbacks)

    AndroidView(
        modifier = modifier,
        factory = { context ->
            val controller = McpAppHostController(
                webView = WebView(context),
                resource = resource,
                config = config,
                onResize = { currentCallbacks.value.onResize(it) },
                onDisplayMode = { currentCallbacks.value.onDisplayMode(it) },
                onOpenLink = { currentCallbacks.value.onOpenLink(it) },
                onRenderFailed = { currentCallbacks.value.onRenderFailed() },
            )
            controller.webView.tag = controller
            controller.configure()
            controller.webView
        },
        update = { webView ->
            (webView.tag as? McpAppHostController)?.resize()
        },
        onRelease = { webView ->
            (webView.tag as? McpAppHostController)?.teardown()
            webView.stopLoading()
            webView.destroy()
        },
    )
}

private class McpAppHostController(
    val webView: WebView,
    private val resource: McpResource,
    private val config: McpAppViewConfig,
    private val onResize: (Int) -> Unit,
    private val onDisplayMode: (McpAppDisplayMode) -> Unit,
    private val onOpenLink: (String) -> Unit,
    private val onRenderFailed: () -> Unit,
) {
    private val protocol = McpAppsProtocol(
        tool = config.tool,
        arguments = config.arguments,
        result = config.result,
        toolCallId = config.toolCallId,
        initialDisplayMode = config.displayMode,
    )
    private var effectIndex = 0
    private var loaded = false

    fun configure() {
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        val assetLoader = WebViewAssetLoader.Builder()
            .setDomain("mcp-app-host.invalid")
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(webView.context))
            .build()
        val csp = McpAppCsp.from(resource.meta ?: JsonObject(emptyMap()))
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = false
        webView.settings.allowFileAccess = false
        webView.settings.allowContentAccess = false
        webView.settings.cacheMode = WebSettings.LOAD_NO_CACHE
        webView.settings.mediaPlaybackRequiresUserGesture = true
        webView.settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        webView.settings.setSupportZoom(true)
        webView.settings.builtInZoomControls = false
        webView.settings.displayZoomControls = false
        webView.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (request.url.host == "mcp-app-host.invalid") return assetLoader.shouldInterceptRequest(request.url)
                if (csp.allows(request.url.toString())) return null
                return WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (!loaded && url.startsWith(MCP_HOST_ORIGIN)) {
                    loaded = true
                    view.doOnLayout { loadApp() }
                }
            }

            @RequiresApi(Build.VERSION_CODES.O)
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                protocol.cancelled("render_process_gone")
                drainEffects()
                onRenderFailed()
                return true
            }
        }
        WebViewCompat.addWebMessageListener(
            webView,
            "PolangHost",
            setOf(MCP_HOST_ORIGIN),
        ) { _, message, sourceOrigin, isMainFrame, _ ->
            if (!isMainFrame || sourceOrigin.toString() != MCP_HOST_ORIGIN) return@addWebMessageListener
            val raw = message.data ?: return@addWebMessageListener
            if (raw.length > MAX_MCP_VIEW_MESSAGE_BYTES ||
                raw.toByteArray(Charsets.UTF_8).size > MAX_MCP_VIEW_MESSAGE_BYTES
            ) {
                Logger.w("PoLang:McpApp", "View RPC rejected: message too large")
                return@addWebMessageListener
            }
            runCatching { Json.parseToJsonElement(raw) as JsonObject }
                .getOrNull()
                ?.let(protocol::onMessage)
            drainEffects()
        }
        webView.loadUrl("$MCP_HOST_ORIGIN/assets/mcp_app_shell.html")
    }

    private fun loadApp() {
        val html = McpAppCsp.from(resource.meta ?: JsonObject(emptyMap())).inject(resource.text)
        webView.evaluateJavascript("PolangBridge.load(${JSONObject.quote(html)}, $cssHeight)", null)
        drainEffects()
    }

    fun resize() {
        if (webView.height > 0) webView.evaluateJavascript("PolangBridge.resize($cssHeight)", null)
    }

    private val cssHeight: Int
        get() = (webView.height / webView.resources.displayMetrics.density).roundToInt()

    private fun drainEffects() {
        while (effectIndex < protocol.outbound.size) {
            when (val effect = protocol.outbound[effectIndex++]) {
                is McpAppEffect.SendToView -> webView.evaluateJavascript(
                    "PolangBridge.fromNative(${JSONObject.quote(effect.message.toString())})",
                    null,
                )
                is McpAppEffect.Resize -> onResize(effect.heightPx)
                is McpAppEffect.SetDisplayMode -> onDisplayMode(effect.mode)
                is McpAppEffect.OpenLink -> onOpenLink(effect.url)
                is McpAppEffect.Reject -> Logger.w("PoLang:McpApp", "RPC rejected: ${effect.message}")
                is McpAppEffect.Audit -> Logger.d("PoLang:McpApp", "View RPC: ${effect.method}")
            }
        }
    }

    fun teardown() {
        protocol.teardown("view_recycled")
        drainEffects()
    }
}
