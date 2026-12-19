package com.mamba.picme.features.chat

import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import com.mamba.picme.core.common.Logger
import java.io.ByteArrayInputStream

/** 预制库白名单域（RFC 2606 保留 TLD，永不真实解析；拦截失效即 DNS 失败，不会误触真实站点）。 */
internal const val LIB_HOST = "polang-lib.invalid"

/**
 * HTML 卡预制 JS 库声明式注入层。
 *
 * 契约：LLM 在 render_html 的 html 里写 `<meta name="polang-lib" content="echarts">`
 * 声明依赖（meta 标签过 [HtmlCardSanitizer] 不被剔除——只剔 meta refresh）；渲染期
 * [injectDeclaredLibs] 把声明展开为**内联** `<script>`（assets 源码直接嵌入，版本随 APK
 * 钉死，离线可用）。三道闸保证 LLM 无法借此引入任意脚本：
 * 1. 声明名 → 资产是**闭集映射**（[LIBS]），未知库名静默忽略；
 * 2. 直接手写 `<script src=...>` 会被 sanitizer 整段剔除，声明式是唯一通路；
 * 3. 注入只发生在渲染期，落库 HTML 保持 meta 契约形态，展开机制演进不影响已存消息。
 *
 * 为何内联而非白名单域 `<script src>` + [intercept]：2026-12-04 真机（WebView 153）
 * 实测，拦截供给的响应对**动态插入** script 可正常加载（145ms），对**解析阻塞** script
 * 永久挂起（页面永不 paint、onPageFinished 不触发、整卡空白）——与资产压缩形态、
 * 流类型、显式状态行/放行头均无关，是内核消费路径缺陷。内联零网络请求彻底绕开。
 * [intercept] 保留为遗留通路（旧版 HTML 若仍带 src 引用可兜底）。
 */
object LocalWebViewLibs {

    /** 预制库定义：[urlPath] 白名单域路径（遗留拦截用），[assetPath] assets 内路径。 */
    private data class LibDef(val urlPath: String, val assetPath: String, val mime: String) {
        val url: String get() = "https://$LIB_HOST$urlPath"
    }

    /** 支持的预制库闭集：声明名 → 定义。echarts = 5.6.0 全量 min 构建（约 1MB）。 */
    private val LIBS: Map<String, LibDef> = mapOf(
        "echarts" to LibDef(
            urlPath = "/echarts/echarts.min.js",
            assetPath = "polang-lib/echarts.min.js",
            mime = "application/javascript"
        )
    )

    private const val META_NAME = "polang-lib"
    private const val HTTP_OK = 200

    private val META_TAG_REGEX = Regex("<meta\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val LIB_NAME_ATTR_REGEX =
        Regex("""name\s*=\s*["']polang-lib["']""", RegexOption.IGNORE_CASE)
    private val CONTENT_ATTR_REGEX =
        Regex("""content\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE)
    private val HEAD_OPEN_REGEX = Regex("<head[^>]*>", RegexOption.IGNORE_CASE)
    private val BODY_OPEN_REGEX = Regex("<body[^>]*>", RegexOption.IGNORE_CASE)

    /**
     * 渲染期展开声明（生产入口）：库源码经 assets 读取（进程内缓存，~1MB/库），
     * 嵌入位置与幂等语义见 [injectDeclaredLibs] 测试接缝。
     */
    fun injectDeclaredLibs(context: Context, html: String): String =
        injectDeclaredLibs(html) { name -> LIBS[name]?.let { def -> libSource(context, def) } }

    /**
     * 渲染期展开声明（测试接缝，[libSource] 供给库源码）：`<head>` 开标签后注入内联
     * `<script>`（同步执行，卡内后续 inline script 可直接用 echarts 全局）；无 `<head>`
     * 退 `<body>` 前，再退文档最前。幂等——marker 注释 `/*polang-lib:NAME*/` 已在文档中
     * 时不重复注入（同一 html 重复处理/多 meta 声明同一库均不叠加）。源码读取失败退化为
     * 空 script 体（页面照常渲染，图表缺库不初始化，不阻塞整卡）。
     */
    internal fun injectDeclaredLibs(html: String, libSource: (String) -> String?): String {
        val names = declaredLibs(html)
            .filter { LIBS.containsKey(it) }
            .filterNot { html.contains(libMarker(it)) }
        if (names.isEmpty()) return html
        val tags = names.joinToString("") { name ->
            "<script>${libMarker(name)}${libSource(name).orEmpty()}</script>"
        }
        HEAD_OPEN_REGEX.find(html)
            ?.let { return html.replaceRange(it.range.last + 1, it.range.last + 1, tags) }
        BODY_OPEN_REGEX.find(html)
            ?.let { return html.replaceRange(it.range.first, it.range.first, tags) }
        return tags + html
    }

    /** 内联注入的幂等 marker（注释形态，对 JS 执行无副作用）。 */
    internal fun libMarker(name: String) = "/*polang-lib:$name*/"

    /**
     * 解析全部 `<meta name="polang-lib" content="...">` 声明（content 逗号/空格分隔多库），
     * 闭集过滤 + 去重保序；无声明或全部未知 → 空表。属性顺序（name/content 先后）不敏感。
     */
    internal fun declaredLibs(html: String): List<String> {
        if (!html.contains(META_NAME)) return emptyList()
        val result = LinkedHashSet<String>()
        META_TAG_REGEX.findAll(html)
            .map { it.value }
            .filter { LIB_NAME_ATTR_REGEX.containsMatchIn(it) }
            .mapNotNull { CONTENT_ATTR_REGEX.find(it)?.groupValues?.get(1) }
            .flatMap { it.split(',', ' ') }
            .map { it.trim().lowercase() }
            .filterTo(result) { LIBS.containsKey(it) }
        return result.toList()
    }

    /** 预制库注入 URL（遗留拦截通路断言与 skill 契约共用口径）。 */
    internal fun libUrl(name: String): String? = LIBS[name]?.url

    /**
     * WebViewClient.shouldInterceptRequest 钩子（遗留通路）：命中预制库 URL → assets 字节；
     * 其余请求返回 null 放行（本地媒体/远程资源行为不变）。
     *
     * 仅供**动态** script 场景兜底——解析阻塞 script 的拦截响应在 WebView 153 真机永久
     * 挂起（见类头 kdoc），生产注入已改内联，正常不再产生该 URL 的请求。显式状态行 +
     * 放行头是动态场景能加载成功的前提（裸三参构造的响应会被内核拒收）。
     */
    fun intercept(context: Context, request: WebResourceRequest): WebResourceResponse? {
        val uri = request.url ?: return null
        if (!uri.host.equals(LIB_HOST, ignoreCase = true)) return null
        val path = uri.path ?: return null
        val lib = LIBS.values.firstOrNull { it.urlPath == path } ?: return null
        val source = libSource(context, lib)
        if (source == null) {
            Logger.w(TAG, "bundled lib asset unreadable: ${lib.assetPath}")
            return null
        }
        return WebResourceResponse(
            lib.mime,
            "utf-8",
            ByteArrayInputStream(source.toByteArray(Charsets.UTF_8))
        ).apply {
            setStatusCodeAndReasonPhrase(HTTP_OK, "OK")
            responseHeaders = mapOf(
                "Access-Control-Allow-Origin" to "*",
                "Cache-Control" to "no-cache",
            )
        }
    }

    /** 库源码读取（进程内缓存；assets 已 aapt noCompress("js") 免解压，直读直存）。 */
    private fun libSource(context: Context, def: LibDef): String? =
        libSourceCache[def.assetPath]
            ?: runCatching {
                context.applicationContext.assets.open(def.assetPath).use { it.readBytes() }
                    .toString(Charsets.UTF_8)
            }.getOrNull()?.also {
                libSourceCache[def.assetPath] = it
                Logger.i(TAG, "bundled lib loaded: ${def.assetPath} (${it.length} chars)")
            }

    private val libSourceCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    private const val TAG = "PoLang:WebViewLibs"
}
