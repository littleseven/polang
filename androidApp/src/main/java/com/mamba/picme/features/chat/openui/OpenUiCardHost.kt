package com.mamba.picme.features.chat.openui

import android.util.LruCache
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mamba.picme.BuildConfig
import com.mamba.picme.R
import com.mamba.picme.core.common.Logger
import com.mamba.picme.data.local.HandleLookup
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.openui.GalleryHistogramBuilder
import com.mamba.picme.domain.chat.openui.OpenUiAction
import com.mamba.picme.domain.chat.openui.OpenUiContract
import com.mamba.picme.domain.chat.openui.OpenUiLibrary
import com.mamba.picme.domain.chat.openui.OpenUiResult
import com.mamba.picme.domain.chat.openui.OpenUiSession
import com.mamba.picme.domain.chat.openui.OpenUiTextRole
import com.mamba.picme.domain.chat.openui.OpenUiToolNotFoundException
import com.mamba.picme.domain.chat.openui.OpenUiToolResolver
import com.mamba.picme.domain.chat.openui.OpenUiValue
import com.mamba.picme.domain.chat.openui.ScanPhotoEntry
import com.mamba.picme.domain.chat.openui.ScanPhotoProjection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

/**
 * data_genui_program 卡的渲染宿主：一颗 session 一张卡。
 *
 * 三态：解析中 → OpenUiCardLoading；handle 失败/prepare Failed → OpenUiCardDegraded(fallbackSummary)
 * （宁缺毋滥口径）；Rendered → OpenUiNodeRenderer 递归渲染。
 *
 * Query("local_handle", ...) 经 [HandleLookup] 端侧补全数据（隐私闸对偶：GenUI 只生成骨架
 * 不生成数据）；任一 handle 缺失/不可解析 → 置 handleFailed 并抛异常（engine 回退 defaults），
 * prepare 后统判降级。viewState 键值对（`name=value;…`，`selected=<label>` 为其子集）
 * 解码全部 Str 标量种初始 state。
 *
 * 用户交互（@Set/@Reset）本地消费不出端（不变式），任意 Str state 变化经
 * [onViewStateChange] 持久化写回 part。@ToAssistant 上行：经
 * [onToAssistant] 以用户消息发进会话（CardHeader「查看全部」等卡内回话入口），
 * 第二参 context（官方 payload 语义）原样透传宿主。
 *
 * 动作三通道（详见 OpenUiActionChannels.kt）：
 * 本地操作 = @Set/@Reset/@OpenUrl + 自定义动作（[onCustomAction]，官方 custom action
 * 事件模型——library 注册名、渲染层不执行、整颗事件抛宿主）；访问 API =
 * Mutation + @Run（[writeTools] 白名单写工具，engine 执行、失败中断动作链 + toast
 * 兜底）；访问 Agent = @ToAssistant。组合 `Action([...])` 整链交宿主顺序执行。
 */
// LongMethod/CyclomaticComplexMethod 为存量豁免（自 baseline 移入代码：
// onPhotoClick 签名变更致 baseline ID 失配，门禁冻结新增豁免故改此可见口径；
// 收敛路径 = 动作分发/渲染接管继续向独立件拆分）
@Suppress("LongParameterList", "LongMethod")
@Composable
fun OpenUiCardHost(
    part: MessagePart.OpenUiCard,
    handleLookup: HandleLookup,
    photoResolver: OpenUiPhotoResolver,
    onViewStateChange: (viewState: String) -> Unit,
    modifier: Modifier = Modifier,
    onPhotoClick: (uris: List<String>, initialIndex: Int) -> Unit = { _, _ -> },
    onToAssistant: (text: String, context: OpenUiValue?) -> Unit = { _, _ -> },
    onCustomAction: (name: String, args: List<OpenUiValue>) -> Unit = { _, _ -> },
    writeTools: OpenUiToolResolver? = null,
) {
    // 键粒度收窄为 partId+program：viewState 回流只变
    // viewState 字段，不再重建 session——此前以整颗 part 为键，卡内任意 $selected 写入
    // 都会触发 Room 回流→session 重建→其他交互 state（表单文本/开关）全丢。
    // viewState 仅在首次构建时解码为 initialState 填槽（恢复语义不变）。
    // writeTools 经 rememberUpdatedState 入 produceState：重组换引用不重建 session
    val currentWriteTools by rememberUpdatedState(writeTools)
    val cacheKey = preparedCardCacheKey(part.partId, part.program)
    val resolution by produceState<OpenUiResolution?>(
        initialValue = preparedCardCache.get(cacheKey),
        part.partId,
        part.program,
    ) {
        // LazyColumn 回收重回：缓存命中即终态呈现，不重付 prepare（解析 + handle 取数），
        // 也不再经过 null → LoadingIndicator → 卡片的塌缩-撑开跳变
        if (value is OpenUiResolution.Ready) return@produceState
        var handleFailed = false
        val tools = OpenUiToolResolver { name, args ->
            if (name == OpenUiContract.TOOL_LOCAL_HANDLE) {
                val resolved = resolveLocalHandle(handleLookup, args)
                if (resolved is HandleResolution.Ok) {
                    resolved.value
                } else {
                    handleFailed = true
                    throw OpenUiHandleException((resolved as HandleResolution.Err).reason)
                }
            } else {
                // Mutation 写工具（白名单接线见 OpenUiWriteTools）；未接线即工具缺失，
                // engine 记 tool-not-found 并置 mutation status=error
                currentWriteTools?.call(name, args) ?: throw OpenUiToolNotFoundException(name)
            }
        }
        // viewState 泛化（同 Y4）：全部键值对映射回 $name → Str 填槽（旧格式
        // "selected=<label>" 是其一阶子集，旧数据恢复行为不变）
        val initialState = OpenUiContract.decodeViewState(part.viewState)
            .map { (name, value) -> "\$$name" to OpenUiValue.Str(value) }
            .toMap()
        val session = OpenUiSession(
            program = part.program,
            tools = tools,
            initialState = initialState,
        )
        val result = session.prepare()
        // 可观测性：Rendered 也可能携带非致命错误（如 inline-reserved 导致组件静默丢弃），
        // 必须打出来——真机柱图消失事故即因缺此日志难以定位
        val errors = when (result) {
            is OpenUiResult.Rendered -> result.errors
            is OpenUiResult.Failed -> result.errors
        }
        if (errors.isNotEmpty()) {
            Logger.w(
                "Chat",
                "OpenUI 卡 prepare 错误(${errors.size}): " + errors.joinToString("; ") { error ->
                    "${error.code}@${error.statementId}: ${error.message}"
                },
            )
        }
        value = when {
            handleFailed -> OpenUiResolution.Degraded
            result is OpenUiResult.Rendered -> OpenUiResolution.Ready(session)
            else -> OpenUiResolution.Degraded
        }.also { resolved ->
            // 仅缓存 Ready：Degraded（handle 缺失）每次重查，数据恢复后可自愈
            if (resolved is OpenUiResolution.Ready) preparedCardCache.put(cacheKey, resolved)
        }
    }
    // 协议版本协商（OpenUiContract.LANG_VERSION）：服务端程序语言版本高于本端 → 卡顶部
    // 细提示行（旧 server 无字段 = null 不提示）；非 OpenUI 回合零影响（仅本卡消费方）
    val newerLang = (part.langVersion ?: OpenUiContract.LANG_VERSION) > OpenUiContract.LANG_VERSION
    Column(modifier = modifier) {
        if (newerLang) {
            OpenUiLangNewerHintRow()
            Spacer(modifier = Modifier.height(8.dp))
        }
        when (val current = resolution) {
            null -> OpenUiCardLoading()
            OpenUiResolution.Degraded -> OpenUiCardDegraded(part.fallbackSummary)
            is OpenUiResolution.Ready -> key(part.partId) {
                if (BuildConfig.DEBUG) {
                    // debug 徽标 overlay：显性标注此卡由 OpenUI 协议驱动，
                    // 点击开程序原文查看器
                    Box {
                        OpenUiReadyContent(
                            session = current.session,
                            photoResolver = photoResolver,
                            handleLookup = handleLookup,
                            programText = part.program,
                            onViewStateChange = onViewStateChange,
                            onPhotoClick = onPhotoClick,
                            onToAssistant = onToAssistant,
                            onCustomAction = onCustomAction,
                            initialViewState = part.viewState,
                        )
                        OpenUiDebugBadge(
                            partId = part.partId,
                            program = part.program,
                            modifier = Modifier.align(Alignment.BottomEnd),
                        )
                    }
                } else {
                    OpenUiReadyContent(
                        session = current.session,
                        photoResolver = photoResolver,
                        handleLookup = handleLookup,
                        programText = part.program,
                        onViewStateChange = onViewStateChange,
                        modifier = Modifier,
                        onPhotoClick = onPhotoClick,
                        onToAssistant = onToAssistant,
                        onCustomAction = onCustomAction,
                        initialViewState = part.viewState,
                    )
                }
            }
        }
    }
}

/**
 * 「新版内容格式」细提示行（协议版本协商）：卡片携带 langVersion 高于端侧
 * [OpenUiContract.LANG_VERSION] 时置卡顶，引导升级后完整查看；语义色弱提示不抢卡内容。
 */
@Composable
private fun OpenUiLangNewerHintRow(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.openui_lang_newer_hint),
        style = OpenUiCardTokens.textStyle(OpenUiTextRole.CAPTION),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .background(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(8.dp),
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

private sealed interface OpenUiResolution {
    data object Degraded : OpenUiResolution
    data class Ready(val session: OpenUiSession) : OpenUiResolution
}

/** 卡级全量照片 id 的 CompositionLocal：OpenUiReadyContent provide，PhotoGrid 任意嵌套读取。 */
internal val LocalOpenUiFullPhotoIds = compositionLocalOf { emptyList<Long>() }

/**
 * 进程级已备卡缓存（对齐 HtmlCard measuredHeightCache 先例）：LazyColumn 回收只销毁组合态
 * 不杀缓存，卡片重回视口时 produceState 初值即 Ready，首帧直接以终态高度出现——
 * 高度不必单独记忆，缓存住决定高度的产物（session）即可；附带保住卡内交互态
 *（表单文本/点选不随回收丢失）。仅缓存 Ready（16 条 LRU），Degraded 每次重查可自愈。
 */
private val preparedCardCache = LruCache<String, OpenUiResolution>(16)

/** 缓存键：partId 唯一但同 partId 内容可被 REPLACE 覆写，拼 program 哈希防陈旧命中。 */
private fun preparedCardCacheKey(partId: String, program: String): String =
    "$partId:${program.hashCode()}"

/** local_handle 取数结果（密封结果替代多 throw，detekt ThrowsCount）。 */
private sealed interface HandleResolution {
    data class Ok(val value: OpenUiValue) : HandleResolution
    data class Err(val reason: String) : HandleResolution
}

/** handle 任一环节失败信号：engine 捕获记 tool-error 回退 defaults，宿主统判降级。 */
private class OpenUiHandleException(reason: String) : Exception(reason)

/**
 * local_handle 工具实现：handle → HandleLookup payload → 按 domain + fragment 投影分流
 * （scan：空/histogram = 月桶统计卡；#photos = 照片 id 清单投影，图文混排卡）。
 * 任一环节失败返回 [HandleResolution.Err]（宿主侧置 handleFailed 并抛
 * [OpenUiHandleException]，engine 回退 defaults 后统判降级）。
 */
private suspend fun resolveLocalHandle(
    handleLookup: HandleLookup,
    args: Map<String, OpenUiValue>,
): HandleResolution {
    val handle = (args["handle"] as? OpenUiValue.Str)?.v
        ?: return HandleResolution.Err("local_handle 缺 handle 参数")
    val parsed = OpenUiContract.parseLocalHandle(handle)
        ?: return HandleResolution.Err("handle 不可解析：$handle")
    val payload = handleLookup.payloadOf(parsed.domain, parsed.id)
        ?: return HandleResolution.Err("handle 缺失：$handle")
    if (parsed.domain != OpenUiContract.DOMAIN_SCAN) {
        return HandleResolution.Err("未知 domain：${parsed.domain}")
    }
    val entries = runCatching { hostJson.decodeFromString<List<ScanPhotoEntry>>(payload) }
        .getOrElse { error ->
            if (error is CancellationException) throw error // 协程取消穿透
            return HandleResolution.Err("payload 不可解析：${error.message}")
        }
    return when (val fragment = parsed.fragment) {
        // 现状默认：月桶直方图（BarChart 统计卡）。
        // parseLocalHandle 已把空 fragment 归一为 null，"" 分支不存在
        null, "histogram" -> HandleResolution.Ok(
            OpenUiValue.Arr(
                GalleryHistogramBuilder.buildMonthly(entries).map { bucket ->
                    OpenUiValue.Obj(
                        mapOf(
                            "label" to OpenUiValue.Str(bucket.label),
                            "count" to OpenUiValue.Num(bucket.count.toDouble()),
                        )
                    )
                }
            )
        )
        // 图文混排：照片 id 清单投影（[{id, date}]，保持搜索相关度原序，cap 60 —— LLM 上下文
        // 保护；全量浏览走 allPhotoEntries 旁路（300 张也可全量翻看）
        OpenUiContract.FRAGMENT_PHOTOS -> HandleResolution.Ok(
            OpenUiValue.Arr(
                ScanPhotoProjection.toPhotoRefs(entries).map { ref ->
                    OpenUiValue.Obj(
                        mapOf(
                            "id" to OpenUiValue.Num(ref.id.toDouble()),
                            "date" to OpenUiValue.Str(ref.date),
                        )
                    )
                }
            )
        )
        // 视频清单投影：[{id, date}] 同照片形态，
        // 只取 mediaType=VIDEO 元素，渲染期经 photoResolver 双 id 空间解析 uri
        OpenUiContract.FRAGMENT_VIDEOS -> HandleResolution.Ok(
            OpenUiValue.Arr(
                ScanPhotoProjection.toVideoRefs(entries).map { ref ->
                    OpenUiValue.Obj(
                        mapOf(
                            "id" to OpenUiValue.Num(ref.id.toDouble()),
                            "date" to OpenUiValue.Str(ref.date),
                        )
                    )
                }
            )
        )
        else -> HandleResolution.Err("未知 fragment：$fragment")
    }
}

private val hostJson = Json { ignoreUnknownKeys = true }

// CyclomaticComplexMethod 存量豁免（同 OpenUiCardHost 头注：baseline → 代码内口径）
@Suppress("LongParameterList", "CyclomaticComplexMethod")
@Composable
private fun OpenUiReadyContent(
    session: OpenUiSession,
    photoResolver: OpenUiPhotoResolver,
    handleLookup: HandleLookup,
    programText: String,
    onViewStateChange: (viewState: String) -> Unit,
    modifier: Modifier = Modifier,
    onPhotoClick: (uris: List<String>, initialIndex: Int) -> Unit = { _, _ -> },
    onToAssistant: (text: String, context: OpenUiValue?) -> Unit = { _, _ -> },
    onCustomAction: (name: String, args: List<OpenUiValue>) -> Unit = { _, _ -> },
    initialViewState: String?,
) {
    // 响应式状态（对齐 androidx
    // bind 粒度订阅语义）：session.state 非 Compose 可观测（ADR-013 禁 compose 入 commonMain，
    // 边界转换只能宿主侧做），SnapshotStateMap 逐键增量同步换 per-key 读追踪——action 后
    // 只有订阅了变更键的节点重组，不再整表替换全量失效。
    val stateMap = remember(session) {
        mutableStateMapOf<String, OpenUiValue>().apply { putAll(session.state) }
    }
    var root by remember(session) { mutableStateOf(session.rootOrNull()) }
    // 会话全量照片 URI 预解析（与点击时按需解析共用
    // resolveCardFullPhotoUris 取数口径）：handle payload 原始全量 entries（Room 存完整
    // 搜索结果，60 cap 只在投影层）+ 投影 id 回退——PhotoGrid 只展示 12 张，点击任一照片
    // → 多页翻页预览展示全量（Google Photos 语义）。预热目的是点击零等待；未就绪时点击
    // 路径会按需同步解析（OPEN_PHOTO 分支），此预解析不保证先于首次点击完成
    // 全量 uri（OPEN_PHOTO 翻页集，含视频）与全量照片 id（PhotoGrid 分页用）
    // 一次取数计算，避免两条 produceState 重复 payloadOf 与分页条晚帧闪变
    val cardPhotoData by produceState<Pair<List<String>, List<Long>>>(
        initialValue = emptyList<String>() to emptyList(),
        session,
    ) {
        val projected = extractProjectedPhotoIds(session.state.values)
        val uris = resolveCardFullPhotoUris(
            handleLookup = handleLookup,
            photoResolver = photoResolver,
            programText = programText,
            projectedIds = projected,
        )
        val ids = resolveCardFullPhotoIds(
            handleLookup = handleLookup,
            programText = programText,
            projectedIds = projected,
        )
        value = uris to ids
    }
    val allSessionPhotoUris = cardPhotoData.first
    val fullSessionPhotoIds = cardPhotoData.second
    // 删除失效：预解析翻页集是静态快照，chat 预览上滑
    // 删除等通路成功后剔除死 uri——否则点其他照片进翻页会带着已删页（黑色页面）
    val deletedMediaUris by produceState<Set<String>>(initialValue = emptySet(), photoResolver) {
        photoResolver.deletedMediaUris.collect { value = it }
    }
    val liveSessionPhotoUris = allSessionPhotoUris.filter { uri -> uri !in deletedMediaUris }
    // 已发射 viewState 指纹（归一化后比对，同值不重复持久化；初值取 part 携带态的归一化，
    // 避免冷启动首轮 Set 同值时多写一次 Room）
    var lastEmittedViewState by remember(session) {
        mutableStateOf(OpenUiContract.encodeViewState(OpenUiContract.decodeViewState(initialViewState)))
    }
    // prepare 期错误已在装载日志打过；此计数器支撑 action 期增量观测（Y3 配套，见 dispatch）
    var seenErrorCount by remember(session) { mutableIntStateOf(session.lastErrors().size) }
    val uriHandler = LocalUriHandler.current
    // 动作链执行通道：Action([...]) 整链交宿主，@Run 异步执行
    // Mutation/重取 Query 且失败中断后续动作（官方：renderer 执行、失败中断链）；
    // Mutex 串行化——同卡两链并发点击不产生交错写
    val dispatchScope = rememberCoroutineScope()
    val dispatchMutex = remember(session) { Mutex() }
    val dispatchContext = LocalContext.current
    val apiFailureText = stringResource(R.string.openui_action_failed)
    // engine 变更后处理（@Set/@Reset 与 @Run 共用）：错误增量观测 + stateMap 同步 +
    // root 更新 + viewState 持久化
    fun afterEngineChange() {
        // action 期错误唯一观测出口（Y3 配套）：reevaluateSafely 崩溃兜底或重求期
        // 错误并入 lastErrors，增量打一条（prepare 期错误已在装载时打过）
        val latestErrors = session.lastErrors()
        if (latestErrors.size > seenErrorCount) {
            latestErrors.drop(seenErrorCount).forEach { error ->
                Logger.w("Chat", "OpenUI 卡 action 重求期错误: ${error.code}@${error.statementId}: ${error.message}")
            }
            seenErrorCount = latestErrors.size
        }
        stateMap.syncWith(session.state)
        // root 相等门控：绑定全保留为 Binding 的树在纯交互 action 后结构不变（data class
        // 结构化相等），不换引用即零树级重组（ComponentVal props 含 Map 非 stable 类型，
        // 不比等必全树重组）；烘焙引用场景树必变，照常更新
        val newRoot = session.rootOrNull()
        if (newRoot != root) root = newRoot
        // viewState 泛化：持久化全部 Str 标量 state 而不只
        // $selected——BarChart M4.2 自定义绑定变量（$month 等）的点选跨重建也能恢复；
        // produceState 键已收窄为 partId+program，回流不重建 session，无回流循环
        val encoded = OpenUiContract.encodeViewState(strStateSnapshot(session.state))
        if (encoded != lastEmittedViewState) {
            lastEmittedViewState = encoded
            onViewStateChange(encoded)
        }
    }
    // 单动作执行：返回 false = 中断链（@Run Mutation 失败，官方语义）；true = 继续
    suspend fun executeOne(action: OpenUiAction): Boolean = when (openUiActionRouteOf(action.name)) {
        OpenUiActionRoute.STATE_WRITE -> {
            session.applyAction(action)
            afterEngineChange()
            true
        }
        OpenUiActionRoute.RUN -> {
            val target = action.target
            if (target == null) {
                Logger.w("Chat", "OpenUI @Run 缺目标语句名，忽略并继续链")
                true
            } else {
                val ok = session.runToolAction(target)
                afterEngineChange()
                if (!ok) {
                    Logger.w("Chat", "OpenUI @Run($target) 执行失败，中断后续动作链")
                    Toast.makeText(dispatchContext, apiFailureText, Toast.LENGTH_SHORT).show()
                }
                ok
            }
        }
        // 官方 custom action 事件模型：渲染层不执行，整颗 {name, args} 事件抛宿主
        // （宿主按注册名路由——Navigate → 页面跳转，见 ChatScreen 接线）
        OpenUiActionRoute.CUSTOM -> {
            Logger.d("Chat", "OpenUI 自定义动作上行: ${action.name} args=${action.args.size}")
            onCustomAction(action.name, action.args)
            true
        }
        OpenUiActionRoute.OPEN_URL -> {
            (action.args.firstOrNull() as? OpenUiValue.Str)?.v?.let { url ->
                // scheme 闸：与 Image src 的 https 校验同族防御
                if (isOpenUrlAllowed(url)) {
                    runCatching { uriHandler.openUri(url) }
                } else {
                    Logger.w("Chat", "OpenUI @OpenUrl 非 http(s) 地址被拦截: $url")
                }
            }
            true
        }
        // Image 点击看大图（宿主动作，program 不可达——渲染层 resolved uri 直发，
        // 不出端不回落 program；ChatScreen 落 chat 内预览浮层）
        OpenUiActionRoute.OPEN_PHOTO -> {
            // 相册语义对齐：翻页集 = handle 全量命中集（「全屏翻看」
            // 同口径），初始页 = 点击项在全量有序集中的自然下标（双向翻页；替代 11-01 的
            // 「点击位移至首位」——旧口径向右滑无内容）。预解析（allSessionPhotoUris）已含
            // 点击项直接用；未就绪（冷启动负 id 反查需数秒，先于预解析完成点击会退化成
            // 网格子集）则点击时按需同步解析；仍不含点击项（已删除等）才退卡内 args 子集
            val clickedUri = (action.args.firstOrNull() as? OpenUiValue.Str)?.v
            val argUris = action.args.mapNotNull { arg -> (arg as? OpenUiValue.Str)?.v }
            dispatchScope.launch {
                val precomputed = liveSessionPhotoUris
                val fullUris = if (clickedUri != null && precomputed.contains(clickedUri)) {
                    precomputed
                } else {
                    resolveCardFullPhotoUris(
                        handleLookup = handleLookup,
                        photoResolver = photoResolver,
                        programText = programText,
                        projectedIds = extractProjectedPhotoIds(session.state.values),
                    )
                }
                when {
                    clickedUri != null && fullUris.contains(clickedUri) ->
                        onPhotoClick(fullUris, fullUris.indexOf(clickedUri))
                    argUris.isNotEmpty() -> onPhotoClick(argUris, 0)
                }
            }
            true
        }
        // @ToAssistant 上行：
        // 卡内回话入口（CardHeader「查看全部」缺省动作等）以用户消息发进会话；
        // 第二参 context（官方 payload 语义）原样透传宿主
        OpenUiActionRoute.TO_ASSISTANT -> {
            val text = (action.args.firstOrNull() as? OpenUiValue.Str)?.v.orEmpty()
            Logger.d("Chat", "OpenUI @ToAssistant 上行: $text")
            if (text.isNotBlank()) onToAssistant(text, action.args.getOrNull(1))
            true
        }
        // 未知动作告警降级不穿透（review Y2 同口径），不中断链
        OpenUiActionRoute.UNKNOWN -> {
            Logger.w("Chat", "OpenUI 未知动作: ${action.name}")
            true
        }
    }
    val dispatch: (List<OpenUiAction>) -> Unit = { actions ->
        dispatchScope.launch {
            dispatchMutex.withLock {
                for (action in actions) {
                    if (!executeOne(action)) break
                }
            }
        }
    }
    root?.let { component ->
        // 全量 id 经 CompositionLocal 下发：PhotoGrid 在任意容器（Box/List/Tabs/Stack…）
        // 嵌套下都能读到，免去逐层手工透传
        CompositionLocalProvider(LocalOpenUiFullPhotoIds provides fullSessionPhotoIds) {
            OpenUiNodeRenderer(
                node = component,
                state = stateMap,
                photoResolver = photoResolver,
                onAction = dispatch,
                modifier = modifier,
            )
        }
    }
}

/** dispatch 路由分类（纯函数，清单测试钉住与 [OpenUiContract.ENGINE_ACTIONS] 的覆盖关系）。 */
internal enum class OpenUiActionRoute {
    STATE_WRITE,
    OPEN_URL,
    OPEN_PHOTO,
    CUSTOM,
    TO_ASSISTANT,
    RUN,
    UNKNOWN,
}

internal fun openUiActionRouteOf(name: String): OpenUiActionRoute = when (name) {
    OpenUiContract.Actions.SET, OpenUiContract.Actions.RESET -> OpenUiActionRoute.STATE_WRITE
    OpenUiContract.Actions.OPEN_URL -> OpenUiActionRoute.OPEN_URL
    OpenUiContract.Actions.OPEN_PHOTO -> OpenUiActionRoute.OPEN_PHOTO
    OpenUiContract.Actions.TO_ASSISTANT -> OpenUiActionRoute.TO_ASSISTANT
    OpenUiContract.Actions.RUN -> OpenUiActionRoute.RUN
    in OpenUiLibrary.customActionNames -> OpenUiActionRoute.CUSTOM
    else -> OpenUiActionRoute.UNKNOWN
}

/** @OpenUrl scheme 闸：只放行 http/https，拦截 file://、intent://、market:// 等。 */
internal fun isOpenUrlAllowed(url: String): Boolean {
    // scheme 大小写不敏感（URI 规范）；容忍首参带空白
    val scheme = url.trim().substringBefore("://").lowercase()
    return scheme == "https" || scheme == "http"
}

/** viewState 持久化快照：store 中全部 Str 标量（选择态与表单文本同径；Bool/Num 不持久化）。 */
private fun strStateSnapshot(state: Map<String, OpenUiValue>): Map<String, String> =
    state.mapNotNull { (key, value) -> (value as? OpenUiValue.Str)?.v?.let { text -> key to text } }
        .toMap()

/**
 * 逐键增量同步：删消失键、写变更键、不动未变键——配合 SnapshotStateMap
 * 的 per-key 读追踪，只有订阅变更键的组合节点失效。整表替换（putAll 前 clear）会让所有
 * 订阅者全量失效，退化回旧的快照拷贝语义，禁那样写。
 */
internal fun MutableMap<String, OpenUiValue>.syncWith(latest: Map<String, OpenUiValue>) {
    (keys - latest.keys).forEach(::remove)
    latest.forEach { (key, value) ->
        if (this[key] != value) this[key] = value
    }
}
