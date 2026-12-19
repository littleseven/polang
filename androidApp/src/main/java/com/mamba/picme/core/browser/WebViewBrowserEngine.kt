package com.mamba.picme.core.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import com.mamba.picme.domain.browser.BrowserActionResult
import com.mamba.picme.domain.browser.BrowserElement
import com.mamba.picme.domain.browser.BrowserFrameResult
import com.mamba.picme.domain.browser.BrowserStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlin.coroutines.resume

/**
 * 内置浏览器引擎：进程内一块挂在 Activity content 最底层（被 UI 完全遮盖、始终 VISIBLE 以保持渲染）
 * 的 1280×720 [WebView]，承载单会话；全部动作在主线程执行，观看期间由定时泵软件绘制截帧推给 [BrowserFrameStream]。
 *
 * 关键约束：
 * - WebView 以 density=160 的配置上下文创建 → 视口 1280×720 CSS 像素 = 位图像素，帧与页面坐标 1:1；
 * - 不可聚焦（不抢窗口焦点、不弹 IME），桌面 UA 走桌面版页面；
 * - 弹窗页拦截、原生对话框自动 dismiss；CookieManager 持久化（登录态随 App 数据保留）。
 * - 公开 SDK 无 `captureBitmap`：帧走 `View.draw` 软件绘制（视频/WebGL 内容可能空白）。
 */
@MainThread
internal class WebViewBrowserEngine(
    private val activityProvider: () -> Activity?,
    private val scope: CoroutineScope,
    private val clock: () -> Long = SystemClock::uptimeMillis,
    private val navTimeoutMs: Long = NAV_TIMEOUT_MS,
    private val idleTimeoutMs: Long = IDLE_TIMEOUT_MS,
    private val hardCapMs: Long = HARD_CAP_MS,
    private val frameIntervalMs: Long = FRAME_INTERVAL_MS,
) : BrowserEngine, BrowserFrameStream {

    private class Session(val id: String, val view: WebView) {
        val lock = Mutex()
        var url = "about:blank"
        var title = ""
        var cssW = VIEWPORT_W
        var cssH = VIEWPORT_H
        var frameW = VIEWPORT_W
        var frameH = VIEWPORT_H
        var lastGoodFrame: String? = null
        var actionCount = 0
        var elements: List<JSONObject> = emptyList()
        var pageLoad: CompletableDeferred<Unit>? = null
        var awaitingStart = false // navigate() 自建的 deferred 等待首次 onPageStarted 认领，不被替换
        var loadGen = 0 // 每次 onPageStarted +1：settle 据此判断动作是否触发了导航
        var expectNavigation = false // 点击命中链接时 settle 用更长窗口等导航开始
        var createdAt = 0L
        var lastActivity = 0L
        var seq = 0
    }

    private val sessions = LinkedHashMap<String, Session>()
    private var reapJob: Job? = null
    private var pumpJob: Job? = null

    private val _frameEvents = MutableSharedFlow<BrowserFrameEvent>(extraBufferCapacity = 16)
    override val frameEvents: SharedFlow<BrowserFrameEvent> = _frameEvents.asSharedFlow()
    private val _disconnectEvents = MutableSharedFlow<BrowserDisconnectEvent>(extraBufferCapacity = 4)
    override val disconnectEvents: SharedFlow<BrowserDisconnectEvent> = _disconnectEvents.asSharedFlow()
    private val _watched = MutableStateFlow<Set<String>>(emptySet())
    override val connectedSessions: StateFlow<Set<String>> = _watched.asStateFlow()

    // ── BrowserEngine ─────────────────────────────────────────────────────

    override suspend fun open(url: String?, wantFrame: Boolean): BrowserActionResult = onMain {
        sessions.values.firstOrNull()?.let { return@onMain busy(it) }
        val activity = activityProvider() ?: return@onMain unavailable("no activity to host the WebView")
        val session = createSession(activity)
        try {
            if (!url.isNullOrBlank()) navigate(session, url) else refreshViewport(session)
            val frame = if (wantFrame) captureJpeg(session) else null
            ok(session, frame = frame)
        } catch (e: CancellationException) {
            destroy(session)
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "open failed: ${e.message}", e)
            destroy(session)
            failed("internal", e.message ?: "open failed")
        }
    }

    override suspend fun act(sessionId: String, body: JSONObject): BrowserActionResult = onMain {
        val session = sessions[sessionId] ?: return@onMain expired(sessionId)
        session.lock.withLock {
            val started = clock()
            session.lastActivity = started
            val loadGenBefore = session.loadGen
            session.expectNavigation = false
            try {
                ensureAttached(session)
                val action = body.optString("action")
                val (textExtract, elements) = performAction(session, action, body)
                session.actionCount += 1
                val wantsFrame = body.optBoolean("wantFrame") || action == "screenshot"
                val frame = if (wantsFrame) captureJpeg(session) else null
                if (action in SETTLE_ACTIONS) settle(session, loadGenBefore)
                ok(
                    session,
                    textExtract = textExtract,
                    elements = elements,
                    frame = frame,
                    actionMs = (clock() - started).toInt(),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: ActionFailed) {
                failed(e.code, e.reason, session)
            } catch (e: Exception) {
                Log.w(TAG, "action failed: ${e.message}", e)
                failed("internal", e.message ?: "action failed", session)
            }
        }
    }

    private suspend fun performAction(
        session: Session,
        action: String,
        body: JSONObject,
    ): Pair<String?, JSONArray?> {
        var textExtract: String? = null
        var elements: JSONArray? = null
        when (action) {
            "navigate" -> navigate(session, body.optString("url").ifBlank { "about:blank" })
            "click" -> click(session, body)
            "type" -> type(session, body)
            "extract" -> {
                val payload = extract(session)
                textExtract = payload.optString("text")
                elements = payload.optJSONArray("elements")
            }
            "screenshot" -> Unit
            "clickAt" -> clickAt(session, body)
            "typeText" -> insertText(session, body.optString("text"))
            "scroll" -> scroll(session, body)
            "drag" -> drag(session, body)
            "key" -> key(session, body.optString("key"))
            else -> throw ActionFailed("unknown_action", "unknown action: $action")
        }
        return textExtract to elements
    }

    override suspend fun frame(sessionId: String): BrowserFrameResult = onMain {
        val session = sessions[sessionId] ?: return@onMain BrowserFrameResult(
            status = BrowserStatus.SESSION_EXPIRED,
            errorCode = "session_expired",
        )
        session.lock.withLock {
            session.lastActivity = clock()
            val jpeg = try {
                ensureAttached(session)
                captureJpeg(session)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "frame capture failed: session=$sessionId", e)
                null
            }
            if (jpeg == null) {
                BrowserFrameResult(
                    status = BrowserStatus.ACTION_FAILED,
                    sessionId = sessionId,
                    errorCode = "screenshot_failed",
                    reason = "capture failed",
                )
            } else {
                BrowserFrameResult(
                    status = BrowserStatus.OK,
                    sessionId = sessionId,
                    currentUrl = session.url,
                    pageTitle = session.title,
                    frameJpegBase64 = jpeg,
                )
            }
        }
    }

    override suspend fun close(sessionId: String): BrowserActionResult = onMain {
        val session = sessions.remove(sessionId)
        if (session == null) {
            BrowserActionResult(status = BrowserStatus.OK, sessionId = sessionId, closed = false, actionCount = 0)
        } else {
            _watched.update { it - sessionId }
            val count = session.actionCount
            val last = session.lastGoodFrame
            destroy(session)
            if (sessions.isEmpty()) reapJob?.cancel()
            BrowserActionResult(status = BrowserStatus.OK, sessionId = sessionId, closed = true, actionCount = count, lastGoodFrame = last)
        }
    }

    // ── BrowserFrameStream ─────────────────────────────────────────────────

    override fun connect(sessionId: String) {
        if (sessions.containsKey(sessionId)) {
            _watched.update { it + sessionId }
            startPump()
        } else {
            _disconnectEvents.tryEmit(BrowserDisconnectEvent(sessionId, "session_expired"))
        }
    }

    override fun disconnect(sessionId: String) {
        _watched.update { it - sessionId } // 泵循环见观看集为空即退出
    }

    override fun disconnectAll() {
        _watched.value = emptySet()
    }

    /** 观看期间的推帧泵：主线程软件绘制 + Default 线程 JPEG 编码，固定节拍（页面静止时帧内容不变）。 */
    private fun startPump() {
        if (pumpJob?.isActive == true) return
        pumpJob = scope.launch {
            while (_watched.value.isNotEmpty()) {
                sessions.values.firstOrNull { it.id in _watched.value }?.let { pumpFrame(it) }
                delay(frameIntervalMs)
            }
        }
    }

    // ── session lifecycle ──────────────────────────────────────────────────

    @SuppressLint("SetJavaScriptEnabled")
    private fun createSession(activity: Activity): Session {
        val base = activity
        val config = Configuration(base.resources.configuration).apply { densityDpi = VIEWPORT_DENSITY_DPI }
        val context: Context = base.createConfigurationContext(config)
        val view = WebView(context)
        with(view.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            cacheMode = WebSettings.LOAD_DEFAULT
            mediaPlaybackRequiresUserGesture = true
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = false
            setSupportMultipleWindows(false)
            userAgentString = DESKTOP_UA
        }
        view.isFocusable = false
        view.isFocusableInTouchMode = false
        view.setBackgroundColor(0xFFFFFFFF.toInt())
        view.setLayerType(View.LAYER_TYPE_SOFTWARE, null) // 公开 SDK 无 captureBitmap：软件绘制截帧，图层固定软件模式保证一致
        // 双保险：已挂在 content 第 0 位被 UI 遮盖，再整体平移到屏幕外——任何半透明区域都不可能露出它；
        // 截帧走 view.draw(canvas) 与合成触摸走 dispatchTouchEvent 均用视图本地坐标，不受平移影响
        view.translationX = OFFSCREEN_TRANSLATION_X
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        view.layoutParams = ViewGroup.LayoutParams(VIEWPORT_W, VIEWPORT_H)
        val session = Session(UUID.randomUUID().toString().replace("-", ""), view)
        view.webViewClient = PageClient(session)
        view.webChromeClient = DialogClient()
        attach(session, activity)
        session.createdAt = clock()
        session.lastActivity = session.createdAt
        sessions[session.id] = session
        if (reapJob?.isActive != true) reapJob = scope.launch { reapLoop() }
        return session
    }

    private fun attach(session: Session, activity: Activity) {
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        if (session.view.parent !== content) {
            (session.view.parent as? ViewGroup)?.removeView(session.view)
        }
        if (session.view.parent == null) content.addView(session.view, 0) // index 0 = 被 UI 完全遮盖
    }

    private fun ensureAttached(session: Session) {
        activityProvider()?.let { attach(session, it) }
    }

    private fun destroy(session: Session) {
        (session.view.parent as? ViewGroup)?.removeView(session.view)
        runCatching { session.view.stopLoading() }
        runCatching { session.view.destroy() }
    }

    private suspend fun reapLoop() {
        while (scope.isActive) {
            delay(REAP_INTERVAL_MS)
            val now = clock()
            sessions.values.filter { now - it.lastActivity > idleTimeoutMs || now - it.createdAt > hardCapMs }
                .map { it.id }
                .forEach { id ->
                    Log.i(TAG, "reaping idle browser session $id")
                    close(id)
                }
            if (sessions.isEmpty()) return
        }
    }

    // ── actions ────────────────────────────────────────────────────────────

    private class ActionFailed(val code: String, val reason: String) : Exception(reason)

    private suspend fun navigate(session: Session, url: String) {
        val load = CompletableDeferred<Unit>()
        session.pageLoad = load
        session.awaitingStart = true
        session.view.loadUrl(url)
        withTimeoutOrNull(navTimeoutMs) { load.await() } // 超时不算失败：SPA/慢页继续用当前状态
        refreshViewport(session)
    }

    private suspend fun refreshViewport(session: Session) {
        session.url = session.view.url ?: session.url
        session.title = session.view.title.orEmpty()
        val info = evaluate(session, BrowserScripts.VIEWPORT_JS) as? String
        runCatching { JSONObject(info) }.getOrNull()?.let { o ->
            session.url = o.optString("url", session.url)
            session.title = o.optString("title", session.title)
            session.cssW = o.optInt("w", session.cssW)
            session.cssH = o.optInt("h", session.cssH)
        }
    }

    private suspend fun settle(session: Session, loadGenBefore: Int) {
        // 动作可能触发导航：移动网络下 onPageStarted 可能在点击后几百毫秒才到——先等导航开始（最多 1.5s），
        // 再等这次加载完成（没导航则 loadGen 不变、旧 deferred 已完成，立即返回）
        delay(SETTLE_DELAY_MS)
        val startDeadline = clock() + if (session.expectNavigation) NAV_START_WINDOW_LINK_MS else NAV_START_WINDOW_MS
        while (session.loadGen == loadGenBefore && clock() < startDeadline) delay(NAV_START_POLL_MS)
        session.pageLoad?.let { withTimeoutOrNull(SETTLE_WAIT_MS) { it.await() } }
        refreshViewport(session)
    }

    /** DOM 就绪前定位/取数会得到空结果：轮询 readyState（上限 5s，SPA 超时照常继续）。 */
    private suspend fun awaitDomReady(session: Session) {
        val deadline = clock() + READY_TIMEOUT_MS
        while (clock() < deadline) {
            val state = evaluate(session, BrowserScripts.READY_STATE_JS)
            if (state == "complete") return
            delay(READY_POLL_MS)
        }
    }

    private suspend fun extract(session: Session): JSONObject {
        awaitDomReady(session)
        val raw = evaluate(session, BrowserScripts.extractJs(MAX_ELEMENTS, MAX_EXTRACT_CHARS))
        val payload = runCatching { JSONObject(raw as? String ?: return@runCatching null) }.getOrNull()
            ?: throw ActionFailed("extract_failed", "page returned no content")
        val elements = payload.optJSONArray("elements") ?: JSONArray()
        session.elements = (0 until elements.length()).mapNotNull { elements.optJSONObject(it) }
        return payload
    }

    private fun target(body: JSONObject): Triple<Int?, String?, String?> {
        val index = if (body.has("index") && !body.isNull("index")) body.optInt("index").takeIf { it >= 0 } else null
        val text = body.optString("targetText").takeIf { it.isNotEmpty() }
        val selector = body.optString("selector").takeIf { it.isNotEmpty() }
        if (index == null && text == null && selector == null) throw ActionFailed("missing_target", "click/type 需要 index、targetText 或 selector 之一")
        return Triple(index, text, selector)
    }

    private fun notFound(body: JSONObject) = if (body.has("index")) {
        ActionFailed("stale_element", "元素序号无效或已过期，请重新 extract")
    } else {
        ActionFailed("element_not_found", "未找到匹配元素，请重新 extract 后用 index 定位")
    }

    private suspend fun locate(session: Session, body: JSONObject): JSONObject? {
        awaitDomReady(session)
        val (index, text, selector) = target(body)
        val raw = evaluate(session, BrowserScripts.locateJs(index, text, selector)) as? String ?: return null
        return runCatching { JSONObject(raw) }.getOrNull()
    }

    private suspend fun click(session: Session, body: JSONObject) {
        val rect = locate(session, body)
        if (rect == null) {
            val (index, text, selector) = target(body)
            val clicked = evaluate(session, BrowserScripts.jsClickJs(index, text, selector)) == true
            if (!clicked) throw notFound(body)
            return
        }
        val (x, y) = toView(session, rect.optDouble("x"), rect.optDouble("y"))
        touchTap(session.view, x, y)
        // 命中链接 → 大概率触发整页导航：onPageStarted 要等导航提交（移动网络 1~2s），settle 用长窗口等它；按钮/SPA 只给短窗口
        session.expectNavigation = rect.optBoolean("isLink")
    }

    private suspend fun type(session: Session, body: JSONObject) {
        val (index, text, selector) = target(body)
        val focused = evaluate(session, BrowserScripts.focusClearJs(index, text, selector)) == true
        if (!focused) throw notFound(body)
        insertText(session, body.optString("text"))
    }

    private suspend fun insertText(session: Session, text: String) {
        if (text.isNotEmpty()) evaluate(session, BrowserScripts.insertTextJs(text))
    }

    private suspend fun clickAt(session: Session, body: JSONObject) {
        val x = body.optDouble("x")
        val y = body.optDouble("y")
        if (x.isNaN() || y.isNaN()) throw ActionFailed("invalid_coords", "clickAt 需要有限数值 x/y")
        val cssPoint = BrowserScripts.frameToCss(x, y, session.cssW, session.frameW)
        val (vx, vy) = toView(session, cssPoint.first, cssPoint.second)
        touchTap(session.view, vx, vy)
    }

    private suspend fun scroll(session: Session, body: JSONObject) {
        val (dx, dy) = frameDelta(session, body)
        evaluate(session, BrowserScripts.scrollByJs(dx, dy))
    }

    private suspend fun drag(session: Session, body: JSONObject) {
        val from = frameDelta(session, JSONObject().put("dx", body.optDouble("fromX")).put("dy", body.optDouble("fromY")))
        val to = frameDelta(session, JSONObject().put("dx", body.optDouble("toX")).put("dy", body.optDouble("toY")))
        val invalidFrom = from.first.isNaN() || from.second.isNaN()
        val invalidTo = to.first.isNaN() || to.second.isNaN()
        if (invalidFrom || invalidTo) {
            throw ActionFailed("invalid_coords", "drag 需要有限数值 fromX/fromY/toX/toY")
        }
        val view = session.view
        val down = SystemClock.uptimeMillis()
        val (fx, fy) = toView(session, from.first, from.second)
        val (tx, ty) = toView(session, to.first, to.second)
        touch(view, MotionEvent.ACTION_DOWN, fx, fy, down)
        repeat(DRAG_STEPS) { i ->
            delay(DRAG_STEP_MS)
            val t = (i + 1).toFloat() / DRAG_STEPS
            touch(view, MotionEvent.ACTION_MOVE, fx + (tx - fx) * t, fy + (ty - fy) * t, down)
        }
        touch(view, MotionEvent.ACTION_UP, tx, ty, down)
    }

    private suspend fun key(session: Session, key: String) {
        if (key !in BrowserScripts.KEY_WHITELIST) throw ActionFailed("invalid_key", "key 仅支持: Enter / Tab / Escape")
        val code = when (key) {
            "Enter" -> KeyEvent.KEYCODE_ENTER
            "Tab" -> KeyEvent.KEYCODE_TAB
            else -> KeyEvent.KEYCODE_ESCAPE
        }
        val down = SystemClock.uptimeMillis()
        session.view.dispatchKeyEvent(KeyEvent(down, down, KeyEvent.ACTION_DOWN, code, 0))
        session.view.dispatchKeyEvent(KeyEvent(down, down, KeyEvent.ACTION_UP, code, 0))
    }

    /** 帧像素增量 → CSS 像素增量（帧按 [Session.frameW] 输出，视口 [Session.cssW] CSS 像素）。 */
    private fun frameDelta(session: Session, body: JSONObject): Pair<Double, Double> {
        val dx = if (body.isNull("dx")) 0.0 else body.optDouble("dx")
        val dy = if (body.isNull("dy")) 0.0 else body.optDouble("dy")
        return BrowserScripts.frameToCss(dx, dy, session.cssW, session.frameW)
    }

    /** CSS 像素 → WebView 视图坐标（density=160 上下文下恒等；回退路径按实际视图宽换算）。 */
    private fun toView(session: Session, cssX: Double, cssY: Double): Pair<Float, Float> {
        val scale = if (session.view.width > 0 && session.cssW > 0) session.view.width.toDouble() / session.cssW else 1.0
        return (cssX * scale).toFloat() to (cssY * scale).toFloat()
    }

    private fun touchTap(view: WebView, x: Float, y: Float) {
        val down = SystemClock.uptimeMillis()
        touch(view, MotionEvent.ACTION_DOWN, x, y, down)
        touch(view, MotionEvent.ACTION_UP, x, y, down)
    }

    private fun touch(view: WebView, action: Int, x: Float, y: Float, down: Long) {
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        view.dispatchTouchEvent(event)
        event.recycle()
    }

    private suspend fun evaluate(session: Session, js: String): Any? = withTimeoutOrNull(EVALUATE_TIMEOUT_MS) {
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            session.view.evaluateJavascript(js) { raw ->
                if (cont.isActive) cont.resume(BrowserScripts.unwrapEvaluate(raw))
            }
        }
    }

    // ── frames ─────────────────────────────────────────────────────────────

    private fun pumpFrame(session: Session) {
        if (session.id !in _watched.value || sessions[session.id] !== session) return
        val bitmap = captureBitmap(session) ?: return
        session.seq += 1
        val seq = session.seq
        scope.launch {
            val jpeg = withContext(Dispatchers.Default) { encodeJpeg(bitmap) }
            session.lastGoodFrame = jpeg
            _frameEvents.emit(BrowserFrameEvent(session.id, jpeg, seq, session.frameW, session.frameH))
        }
    }

    private suspend fun captureJpeg(session: Session): String? {
        val bitmap = captureBitmap(session) ?: return null
        val jpeg = withContext(Dispatchers.Default) { encodeJpeg(bitmap) }
        session.lastGoodFrame = jpeg
        return jpeg
    }

    /** 软件绘制截帧（density=160 上下文下视图即 1280×720，无需缩放）。 */
    private fun captureBitmap(session: Session): Bitmap? {
        if (session.view.width == 0) return null
        val raw = try {
            softwareCapture(session.view)
        } catch (e: Exception) {
            Log.w(TAG, "software capture failed: session=${session.id}", e)
            null
        } ?: return null
        val scaled = if (raw.width != VIEWPORT_W || raw.height != VIEWPORT_H) {
            Bitmap.createScaledBitmap(raw, VIEWPORT_W, VIEWPORT_H, true).also { if (it !== raw) raw.recycle() }
        } else raw
        session.frameW = VIEWPORT_W
        session.frameH = VIEWPORT_H
        return scaled
    }

    private fun softwareCapture(view: WebView): Bitmap {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        return bitmap
    }

    @WorkerThread
    private fun encodeJpeg(bitmap: Bitmap): String {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, FRAME_QUALITY, out)
        bitmap.recycle()
        return android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
    }

    // ── WebView clients ────────────────────────────────────────────────────

    private inner class PageClient(private val session: Session) : WebViewClient() {
        override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
            session.loadGen += 1
            if (session.awaitingStart) {
                session.awaitingStart = false // navigate() 自己建的 deferred 即本次加载，保留给 onPageFinished 完成
            } else {
                // 点击/表单/重定向触发的导航：换新 deferred，在途 settle 等的就是这次加载
                session.pageLoad?.complete(Unit)
                session.pageLoad = CompletableDeferred()
            }
            session.url = url ?: session.url
        }

        override fun onPageFinished(view: WebView, url: String?) {
            session.url = url ?: view.url ?: session.url
            session.title = view.title.orEmpty()
            session.pageLoad?.complete(Unit)
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean = false
    }

    private class DialogClient : WebChromeClient() {
        override fun onJsAlert(view: WebView, url: String?, message: String?, result: JsResult): Boolean {
            result.confirm()
            return true
        }

        override fun onJsConfirm(view: WebView, url: String?, message: String?, result: JsResult): Boolean {
            result.cancel()
            return true
        }

        override fun onJsPrompt(view: WebView, url: String?, message: String?, defaultValue: String?, result: android.webkit.JsPromptResult): Boolean {
            result.cancel()
            return true
        }

        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean = false
    }

    // ── result builders ────────────────────────────────────────────────────

    private fun ok(
        session: Session,
        textExtract: String? = null,
        elements: JSONArray? = null,
        frame: String? = null,
        actionMs: Int? = null,
    ) = BrowserActionResult(
        status = BrowserStatus.OK,
        sessionId = session.id,
        currentUrl = session.url,
        pageTitle = session.title,
        textExtract = textExtract,
        frameJpegBase64 = frame,
        elements = elements?.let { arr -> (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { e -> toElement(e) } } },
        actionMs = actionMs?.toLong(),
    )

    private fun toElement(e: JSONObject) = BrowserElement(
        index = e.optInt("index"),
        tag = e.optString("tag"),
        text = e.optString("text").takeIf { it.isNotEmpty() },
        href = e.optString("href").takeIf { it.isNotEmpty() },
        type = e.optString("type").takeIf { it.isNotEmpty() },
    )

    private fun busy(session: Session) = BrowserActionResult(
        status = BrowserStatus.SESSION_BUSY,
        sessionId = session.id,
        errorCode = "session_busy",
        reason = "active session exists, close it first",
    )

    private fun expired(sessionId: String) = BrowserActionResult(
        status = BrowserStatus.SESSION_EXPIRED,
        sessionId = sessionId,
        errorCode = "session_expired",
        reason = "session expired or unknown",
    )

    private fun unavailable(reason: String) = BrowserActionResult(
        status = BrowserStatus.BROWSER_UNAVAILABLE,
        errorCode = "no_activity",
        reason = reason,
    )

    private fun failed(code: String, reason: String, session: Session? = null) = BrowserActionResult(
        status = BrowserStatus.ACTION_FAILED,
        sessionId = session?.id,
        currentUrl = session?.url,
        pageTitle = session?.title,
        errorCode = code,
        reason = reason,
        lastGoodFrame = session?.lastGoodFrame,
    )

    private suspend inline fun <T> onMain(crossinline block: suspend () -> T): T = withContext(Dispatchers.Main.immediate) { block() }

    private companion object {
        const val TAG = "PoLang:BrowserEngine"
        const val VIEWPORT_DENSITY_DPI = 160
        const val VIEWPORT_W = 1280
        const val VIEWPORT_H = 720
        const val NAV_TIMEOUT_MS = 15_000L
        const val IDLE_TIMEOUT_MS = 120_000L
        const val HARD_CAP_MS = 600_000L
        const val REAP_INTERVAL_MS = 30_000L
        const val FRAME_INTERVAL_MS = 250L // ~4fps：软件绘制在主线程，节拍与开销折中
        const val FRAME_QUALITY = 60
        const val OFFSCREEN_TRANSLATION_X = -10_000f
        const val EVALUATE_TIMEOUT_MS = 5_000L
        const val READY_TIMEOUT_MS = 5_000L
        const val READY_POLL_MS = 100L
        const val SETTLE_DELAY_MS = 300L
        const val SETTLE_WAIT_MS = 5_000L
        const val NAV_START_WINDOW_MS = 800L
        const val NAV_START_WINDOW_LINK_MS = 5_000L
        const val NAV_START_POLL_MS = 50L
        const val DRAG_STEPS = 10
        const val DRAG_STEP_MS = 16L
        const val MAX_ELEMENTS = 60
        const val MAX_EXTRACT_CHARS = 4000
        val SETTLE_ACTIONS = setOf("click", "type", "key")
        const val DESKTOP_UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    }
}
