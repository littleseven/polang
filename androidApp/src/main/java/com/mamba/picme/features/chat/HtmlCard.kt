package com.mamba.picme.features.chat

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color as AndroidColor
import android.os.Build
import android.util.LruCache
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.RequiresApi
import com.mamba.picme.core.common.Logger
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.foundation.gestures.forEachGesture
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.mamba.picme.R
import com.mamba.picme.domain.chat.HtmlCardDisplayMode
import com.mamba.picme.domain.chat.HtmlCardMeta
import kotlin.math.abs
import kotlin.math.roundToInt

/** 卡片态最小高度。 */
internal val CARD_MIN_HEIGHT = 120.dp

/** 测高完成前的占位高度（接近常见卡片高度，减少跳动）。 */
private val CARD_PLACEHOLDER_HEIGHT = 280.dp

/** 建议单卡内容高度占屏高比例（inline 卡可读性建议值，组合根注入 prompt 用，非硬上限）。 */
const val CARD_MAX_HEIGHT_FRACTION = 0.66f

/**
 * 卡片内容区水平 chrome（列表边距 + 卡片内边距 + 气泡余量，dp 近似值）；
 * 组合根注入渲染环境时用 `屏宽 dp - 该值` 估算卡片内容区最大宽度。
 */
const val CARD_HORIZONTAL_CHROME_DP = 48

/**
 * 测高结果进程级缓存（key = 消息 id）：LazyColumn 划出视口的列表项会被回收，
 * 滑回来时重组复位成占位高 → 重测高 → 高度动画，多张卡片在滑动途中边滚边变高即「上下抖动」。
 * 缓存越出单个列表项的 remember 生命周期，卡片重回视口直接以最终高度出现，零高度动画。
 * 勿用 html.hashCode() 为 key——32 位哈希存在碰撞面，不同卡片串高度互相污染。
 */
private val measuredHeightCache = LruCache<String, Int>(64)

/**
 * 形态终判进程级缓存（key 语义同 [measuredHeightCache]）：displayMode 的持久化（metadata）依赖宿主
 * 回写，而任务卡明示「HTML 是渲染期产物」不落库——列表回收后 displayMode 复位 null，
 * 重回视口重走「待测高占位/inline 高 → 重判 FULLPAGE → 跳预览高」链，滑动中反复回收即高度来回跳变。
 * 缓存终判结果（ FULLPAGE 含判定时的测高），回屏直接以终判形态出现，零重判零跳变。
 */
private val displayModeCache = LruCache<String, HtmlCardDisplayMode>(64)

/** 高度更新最小幅度（CSS px ≈ dp）：低于此值的测高抖动（小数取整等）直接忽略，不触发动画。 */
private const val HEIGHT_UPDATE_THRESHOLD_PX = 2

/**
 * 聊天里的 HTML 组件卡片：WebView 渲染自包含 HTML（LLM `render_html` 产物，
 * 落库前已过 [HtmlCardSanitizer]）。
 *
 * 沙箱策略（渲染对象为不可信的 LLM 产物）：
 * - **零 JS 桥接**（不 addJavascriptInterface）——JS 拿不到任何原生对象，最高防线不动；
 * - 禁文件/内容访问、禁 DOM Storage、无缓存；本地相册媒体只经 [LocalMediaWebViewAssets]
 *   白名单域注入（`media://{id}` 契约，媒体域与页面跨源——JS 可显示图片但读不到字节）；
 *   预制 JS 库（ECharts 等）只经 [LocalWebViewLibs] 声明式注入——卡内写
 *   `<meta name="polang-lib" content="echarts">`，渲染期展开为内联 script 嵌入 assets 源码；
 * - 远程资源（img/CSS 等）放行加载（暂时放开安全限制，表现力优先）；
 * - `<a>` 外链点击**不在卡片内导航**：回调 `onOpenLink` 由宿主打开全屏落地页
 *   （[HtmlLinkPreviewOverlay]）查看；卡片内其余元素（按钮/Tab/手风琴等 JS 交互）
 *   直接在卡片内生效。
 *
 * **双形态**（分流判定见 [HtmlCardDisplay]）：
 * - **Inline 卡**（短卡，displayMode=INLINE）：动态测高 + 完全撑开——卡片高度 = 内容全高
 *   （≥ [CARD_MIN_HEIGHT]），自身永不竖滚，滚动全交外层 LazyColumn；加载后注入
 *   ResizeObserver 监听 body，交互撑高（手风琴/Tab）经 console 约定通道持续跟随。
 *   **判定 INLINE 后不再重新分流**（交互撑高保持 inline，避免交互中跳变）。
 * - **Fullpage 预览卡**（长卡，displayMode=FULLPAGE）：固定高 ≈0.5 × 可用屏高，
 *   WebView 真实渲染上半部，底部 120dp 渐隐遮罩 + 「点击查看完整内容」提示条；
 *   透明触控层消费点击（→ [onOpenFullpage] 全屏查看器）、不消费竖拖（LazyColumn 正常接管）；
 *   WebView 不可聚焦不可点击（JS 仍运行，仅触摸不到达）；不参与 ResizeObserver 高度跟随。
 *   渲染失败（onRenderProcessGone/加载错误）→ 原生封面兜底（summary + 提示条），点击仍进全屏。
 *
 * 分流判定结果（displayMode + 测高）随消息 metadata 持久化，会话重开/列表回收后形态不跳变；
 * 不落库的调用方（任务卡）由进程级 [displayModeCache] 兜底跨回收粘滞。
 *
 * **滑动防抖**（inline 卡）：测高结果按 [cacheKey]（消息 id）进程级缓存（重回视口零高度动画）+
 * 列表滑动途中冻结高度更新（滚停后一次性应用）+ 小于 [HEIGHT_UPDATE_THRESHOLD_PX]px 的抖动忽略；
 * console 上报的高度在视图未完成首次布局（width=0，CSS 视口宽度为 0 文本极限换行测出虚高）时丢弃——
 * 三者共同消除「滑动中卡片先显示大片空白再收起」的抖动。滚动条一律隐藏。
 *
 * **任务卡复用**：[cardColor]/[cardShape]/[cardTonalElevation]/
 * [contentPadding] 外观参数化（渐隐遮罩目标色随 [cardColor]，Light/Dark 运行时安全）；
 * [onInlineCardTap] 非空时 INLINE 态叠透明触控层（同预览卡手法）——WebView 禁触摸/聚焦，
 * 整卡点击回调宿主（任务卡展开/收起），竖拖仍落回 LazyColumn；适用前提是卡内 HTML 无交互元素。
 */
@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod") // 双形态状态机单函数收口；待重构：拆 Inline/Fullpage 子 composable
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun HtmlCard(
    html: String,
    modifier: Modifier = Modifier,
    /** 双形态元数据（display 声明 / 持久化终判 / 测高 / summary）；null = 旧消息，按未声明 inline 待测高处理。 */
    meta: HtmlCardMeta? = null,
    /** 测高缓存 key（消息 id，1:1 绑定 html 内容；勿用 html hashCode——32 位哈希有碰撞面）。 */
    cacheKey: String = html,
    /** 分流阈值基准视口高（dp，须对 IME 不变——宿主上报时加回 IME inset；键盘收缩视口会把 inline 卡误判 FULLPAGE 并持久化）；≤0 时退回整屏高（偏大保守，不误伤长卡判定）。 */
    viewportHeightDp: Int = 0,
    /** 预览卡限高基准视口高（dp，即时视口，随键盘收缩合理）；≤0 时退回 [viewportHeightDp]。 */
    previewViewportHeightDp: Int = 0,
    isListScrolling: Boolean = false,
    onOpenLink: ((String) -> Unit)? = null,
    /**
     * 卡内本地媒体缩略图点击 → 宿主打开原生预览：宿主注入 JS 把点击转
     * `polang-media-view://{id}` 导航，沙箱拦截后回调此（零 JS 桥接不变）。
     * 仅 INLINE 态可达（预览卡触控层消费点击，进全屏查看器后由查看器侧同机制接管）。
     */
    onOpenMedia: ((Long) -> Unit)? = null,
    /** 预览卡点击 / 兜底封面点击 → 宿主打开全屏查看器（[HtmlFullpageViewer]）。 */
    onOpenFullpage: (() -> Unit)? = null,
    /** 端侧终判完成回调（宿主持久化 displayMode + 测高到消息 metadata）；仅在首次判定时触发。 */
    onDisplayModeResolved: (HtmlCardDisplayMode, Int?) -> Unit = { _, _ -> },
    /** 卡底色（渐隐遮罩目标色随此）；默认 surface——HTML_CARD 分支历史行为。 */
    cardColor: Color = MaterialTheme.colorScheme.surface,
    /** 卡外形；默认 12dp 圆角。带原生动作条的任务卡传「顶圆底直」形状续接。 */
    cardShape: Shape = RoundedCornerShape(12.dp),
    /** 卡色调海拔；任务卡传 0（底色即 surfaceContainer，无需 tonal 叠加）。 */
    cardTonalElevation: Dp = 1.dp,
    /** WebView 与卡缘的内边距；任务卡模板自带 body padding 时传 0。 */
    contentPadding: Dp = 8.dp,
    /**
     * INLINE 态整卡点击回调（任务卡展开/收起）。非空时 WebView 禁触摸/聚焦并叠透明触控层
     * （同预览卡手法）——仅适用于卡内 HTML 无交互元素的场景（任务卡纯展示）。
     */
    onInlineCardTap: (() -> Unit)? = null,
    /** INLINE 触控层的 onClickLabel（无障碍）。 */
    inlineTapLabel: String? = null,
    /**
     * 外层 Pager 横滑锁（手势期禁页面切换）：交互态卡片（非预览态）内按下置 true、
     * 抬手/取消置 false。宿主据此关闭 HorizontalPager 的 userScrollEnabled——
     * 确定性消除卡内横滑与页面切换的手势竞争（consume 竞态方案的兜底替代）。
     */
    onPagerSwipeLock: ((Boolean) -> Unit)? = null,
) {
    val configuration = LocalConfiguration.current
    val effectiveViewportHeightDp =
        if (viewportHeightDp > 0) viewportHeightDp else configuration.screenHeightDp
    val thresholdPx = (effectiveViewportHeightDp * HtmlCardDisplay.FULLPAGE_THRESHOLD_FRACTION).roundToInt()
    val effectivePreviewViewportHeightDp =
        if (previewViewportHeightDp > 0) previewViewportHeightDp else effectiveViewportHeightDp
    val previewHeight = (effectivePreviewViewportHeightDp * HtmlCardDisplay.PREVIEW_HEIGHT_FRACTION)
        .roundToInt().dp.coerceAtLeast(CARD_MIN_HEIGHT)

    // 形态终判：进程级终判缓存（任务卡等不落库调用方的跨回收粘滞）> 持久化值 > display=fullpage
    // 免测高直判 > null（待测高）。remember key 用 cacheKey 而非 html：默认 cacheKey=html 行为等价；
    // 任务卡显式形态域 key（taskcard:<id>:exp|col）下 html 每秒级刷新（耗时字段）不复位终判链。
    var displayMode by remember(cacheKey) {
        mutableStateOf(
            displayModeCache.get(cacheKey)
                ?: meta?.displayMode
                ?: if (HtmlCardDisplay.isDeclaredFullpage(meta?.display)) {
                    HtmlCardDisplayMode.FULLPAGE
                } else {
                    null
                }
        )
    }
    // display=fullpage 直判的回写终判（免测高；宿主按已有值幂等跳过重复落库）
    LaunchedEffect(cacheKey) {
        if (meta?.displayMode == null && displayMode == HtmlCardDisplayMode.FULLPAGE) {
            displayModeCache.put(cacheKey, HtmlCardDisplayMode.FULLPAGE)
            onDisplayModeResolved(HtmlCardDisplayMode.FULLPAGE, null)
        }
    }

    // 内容测高（CSS px ≈ dp，模板已注入 viewport meta width=device-width）；cacheKey 变化时复位，
    // 初值取进程级缓存 / 持久化测高——重回视口（含进程重建）的卡片直接以最终高度出现，不走占位高度动画
    var measuredHeightDp by remember(cacheKey) {
        mutableIntStateOf(
            measuredHeightCache.get(cacheKey)
                ?: meta?.measuredHeightPx?.takeIf { px -> px > 0 }
                ?: -1
        )
    }
    // 滑动途中冻结高度更新（列表项边滚边变高是滑动抖动主因），最新值挂起，滚动停止后一次性应用
    var pendingHeightDp by remember(cacheKey) { mutableIntStateOf(-1) }
    val currentIsScrolling by rememberUpdatedState(isListScrolling)
    // 预览态渲染失败（onRenderProcessGone/主帧加载错误）→ 原生封面兜底
    var renderFailed by remember(cacheKey) { mutableStateOf(false) }

    // inline 卡完全撑开：高度 = 内容全高（≥ [CARD_MIN_HEIGHT]）、不内滚，
    // 竖直滚动全交外层列表——WebView 永不竖滚，与 LazyColumn 的手势冲突从根上消失
    val targetHeight = if (measuredHeightDp > 0) {
        measuredHeightDp.dp.coerceAtLeast(CARD_MIN_HEIGHT)
    } else {
        CARD_PLACEHOLDER_HEIGHT
    }
    val animatedHeight by animateDpAsState(targetValue = targetHeight, label = "htmlCardHeight")

    LaunchedEffect(isListScrolling) {
        if (!isListScrolling && pendingHeightDp > 0) {
            measuredHeightDp = pendingHeightDp
            measuredHeightCache.put(cacheKey, pendingHeightDp)
            pendingHeightDp = -1
        }
    }

    /** inline 卡测高应用（含滑动冻结/抖动阈值/缓存）；FULLPAGE 判定后不再调用。 */
    fun applyMeasuredHeight(px: Int) {
        val last = measuredHeightCache.get(cacheKey) ?: -1
        if (abs(px - last) >= HEIGHT_UPDATE_THRESHOLD_PX) {
            if (currentIsScrolling) {
                pendingHeightDp = px
            } else {
                measuredHeightDp = px
                measuredHeightCache.put(cacheKey, px)
            }
        }
    }

    val isFullpage = displayMode == HtmlCardDisplayMode.FULLPAGE
    val viewFullLabel = stringResource(R.string.html_card_view_full)
    Surface(
        shape = cardShape,
        color = cardColor,
        tonalElevation = cardTonalElevation,
        modifier = modifier.fillMaxWidth()
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (!(isFullpage && renderFailed)) {
                HtmlWebView(
                    html = html,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (isFullpage) previewHeight else animatedHeight)
                        // 预览卡高度恒定、触控层吃掉手势，无需嵌套滚动让渡
                        .then(
                            if (isFullpage) {
                                Modifier
                            } else {
                                Modifier.nestedScroll(rememberNestedScrollInteropConnection())
                            }
                        )
                        .padding(contentPadding),
                    measureEnabled = !isFullpage,
                    previewMode = isFullpage || onInlineCardTap != null,
                    onContentHeightCssPx = { px ->
                        when (displayMode) {
                            // 首次测高 → 混合分流判定（display 声明 × 测高 × 阈值），终判回写持久化
                            null -> {
                                val decided = HtmlCardDisplay.resolveDisplayMode(
                                    declaredDisplay = meta?.display,
                                    measuredHeightPx = px,
                                    fullpageThresholdPx = thresholdPx
                                )
                                displayMode = decided
                                displayModeCache.put(cacheKey, decided)
                                onDisplayModeResolved(decided, px)
                                if (decided == HtmlCardDisplayMode.INLINE) applyMeasuredHeight(px)
                            }
                            // INLINE 判定后高度跟随（手风琴/Tab 撑高保持 inline，不再重新分流）
                            HtmlCardDisplayMode.INLINE -> applyMeasuredHeight(px)
                            // FULLPAGE 不参与高度跟随（高度恒定）
                            HtmlCardDisplayMode.FULLPAGE -> Unit
                        }
                    },
                    onOpenLink = onOpenLink,
                    onOpenMedia = onOpenMedia,
                    onRenderFailed = { renderFailed = true },
                    onPagerSwipeLock = onPagerSwipeLock
                )
            }
            if (isFullpage) {
                if (renderFailed) {
                    // 渲染失败兜底：原生封面（summary + 提示条），点击仍进全屏（降级链 §9.2）
                    HtmlPreviewFallbackCover(
                        summary = meta?.summary,
                        onClick = { onOpenFullpage?.invoke() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(previewHeight)
                    )
                } else {
                    // 底部渐隐遮罩（向卡底色渐隐，运行时取色，天然适配 Light/Dark）
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(HtmlCardDisplay.PREVIEW_FADE_HEIGHT_DP.dp)
                            .align(Alignment.BottomCenter)
                            .background(
                                Brush.verticalGradient(
                                    0f to Color.Transparent,
                                    1f to cardColor
                                )
                            )
                    )
                    HtmlPreviewHintBar(modifier = Modifier.align(Alignment.BottomCenter))
                    // 触控层：消费点击（→ 全屏查看器），不消费竖拖（LazyColumn 越过 touch slop 后正常接管）；
                    // clickable(indication = null) 自带 Role.Button 语义（TalkBack 可激活）且无水波纹
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(previewHeight)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClickLabel = viewFullLabel
                            ) { onOpenFullpage?.invoke() }
                    )
                }
            }
            if (!isFullpage && onInlineCardTap != null) {
                // INLINE 态整卡触控层（任务卡展开/收起）：同预览卡手法——只消费点击，
                // 竖拖落回 LazyColumn；高度跟随 inline 卡动画高度（WebView 已禁触摸/聚焦）
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(animatedHeight)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClickLabel = inlineTapLabel
                        ) { onInlineCardTap.invoke() }
                )
            }
        }
    }
}

/** 预览卡底部居中提示条「点击查看完整内容」（primary 色）。 */
@Composable
private fun HtmlPreviewHintBar(modifier: Modifier = Modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .padding(bottom = 10.dp)
            .background(
                MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                RoundedCornerShape(16.dp)
            )
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.UnfoldMore,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = stringResource(R.string.html_card_view_full),
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 预览卡渲染失败的原生兜底封面：失败说明 + summary（如有）+ 提示条，点击仍进全屏查看器。 */
@Composable
private fun HtmlPreviewFallbackCover(
    summary: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClickLabel = stringResource(R.string.html_card_view_full)
        ) { onClick() }
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Text(
                text = stringResource(R.string.html_card_preview_failed),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium
            )
            if (!summary.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = summary,
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        HtmlPreviewHintBar(modifier = Modifier.align(Alignment.CenterHorizontally))
        Spacer(modifier = Modifier.height(10.dp))
    }
}

/**
 * 卡片沙箱 WebView。内容变化（[html] 变化）才重载，避免重组时闪烁重渲染。
 *
 * [measureEnabled]：false（预览卡）时不注入测高 JS 与 ResizeObserver（高度恒定，无跟随需求）。
 * [previewMode]：预览态——WebView 不可聚焦/不可点击（JS 仍运行，仅触摸不到达）。
 * [onContentHeightCssPx]：页面加载完成后回测内容高度（CSS px，≈ dp）。
 * 经 `evaluateJavascript` 出站求值实现——不构成 JS 桥接（JS 无法反向调用原生）。
 * [onOpenLink]：`<a>` http(s) 外链点击回调（卡片自身永不导航），由宿主打开落地页。
 * [onRenderFailed]：渲染进程消亡 / 主帧加载错误回调（预览卡据此外显原生兜底封面）。
 */
@SuppressLint("SetJavaScriptEnabled") // 表现力来源；零桥接，JS 拿不到原生对象
@Composable
private fun HtmlWebView(
    html: String,
    modifier: Modifier = Modifier,
    measureEnabled: Boolean = true,
    previewMode: Boolean = false,
    onContentHeightCssPx: ((Int) -> Unit)? = null,
    onOpenLink: ((String) -> Unit)? = null,
    onOpenMedia: ((Long) -> Unit)? = null,
    onRenderFailed: (() -> Unit)? = null,
    onPagerSwipeLock: ((Boolean) -> Unit)? = null
) {
    // lambda 每次重组都是新实例，用 rememberUpdatedState 防抖 pointerInput 重启
    val currentSwipeLock by rememberUpdatedState(onPagerSwipeLock)
    // 回调/measureEnabled 走 rememberUpdatedState 活派发：
    // WebViewClient/WebChromeClient 只在 factory 安装一次，而 HtmlCard 侧状态按 cacheKey
    // remember（任务卡 taskcard:<id>:exp|col 切换时产生新状态对象）——直接捕获首个闭包会让
    // 后续测高全部写入被替换的旧状态/旧 key（展开测高污染 col 缓存 → 收起后大片空白且永不自愈）；
    // trampoline 读取的 State 实例跨重组稳定，保证测高永远落到当前 cacheKey 的活状态上。
    val currentMeasureEnabled by rememberUpdatedState(measureEnabled)
    val currentMeasureCallback by rememberUpdatedState(onContentHeightCssPx)
    val currentOpenLink by rememberUpdatedState(onOpenLink)
    val currentOpenMedia by rememberUpdatedState(onOpenMedia)
    val currentRenderFailed by rememberUpdatedState(onRenderFailed)

    AndroidView(
        modifier = modifier
            .pointerInput(previewMode) {
                // 外层 Pager 横滑锁（确定性方案，替代 consume 竞态）：
                // 交互态卡片内按下即禁 HorizontalPager 页面切换，抬手/取消恢复——
                // 卡内横滑组件（图片轮播/横滚 Tab）由 WebView 原生滚动接管，
                // 页面切换手势在卡片上被整体忽略（产品要求）。
                // 不 consume 任何事件：WebView 点击/横滑/JS 交互全部原生直达；
                // 竖直滚动仍由 ChatHtmlWebView.onTouchEvent 让渡给 LazyColumn。
                // 预览态（previewMode）WebView 本就不可触摸，无需锁。
                if (previewMode) return@pointerInput
                forEachGesture {
                    awaitPointerEventScope {
                        // Initial pass（外→内）等按下，尽早锁
                        val down = awaitPointerEvent(PointerEventPass.Initial)
                        if (down.changes.none { it.changedToDown() }) return@awaitPointerEventScope

                        currentSwipeLock?.invoke(true)
                        try {
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                            } while (event.changes.any { it.pressed })
                        } finally {
                            // 抬手/手势取消/重组——任何路径都必须解锁，防 Pager 永久卡死
                            currentSwipeLock?.invoke(false)
                        }
                    }
                }
            },
        factory = { context ->
            ChatHtmlWebView(context).apply {
                applyCardSandbox(
                    measureEnabled = { currentMeasureEnabled },
                    onContentHeightCssPx = { px -> currentMeasureCallback?.invoke(px) },
                    onOpenLink = { url -> currentOpenLink?.invoke(url) },
                    onOpenMedia = { id -> currentOpenMedia?.invoke(id) },
                    onRenderFailed = { currentRenderFailed?.invoke() },
                )
                loadHtmlOnce(html)
            }
        },
        update = { webView ->
            // 预览态禁触摸/聚焦（JS 仍运行）；inline 态恢复默认可交互
            webView.isFocusable = !previewMode
            webView.isClickable = !previewMode
            if (webView.tag != html) {
                webView.loadHtmlOnce(html)
            }
        },
        onRelease = { webView ->
            webView.stopLoading()
            webView.destroy()
        }
    )
}

private fun WebView.loadHtmlOnce(html: String) {
    // tag 直接持有 html 全文做重载判等（曾用 hashCode，32 位哈希碰撞会漏重载/串卡）
    tag = html
    // media://{id} 本地媒体引用 → 白名单拦截域 URL（渲染期重写，落库 HTML 保持契约形态）；
    // <meta name="polang-lib"> 预制库声明 → 内联 script 嵌入 assets 源码（渲染期注入，同源契约）
    loadDataWithBaseURL(
        null,
        LocalWebViewLibs.injectDeclaredLibs(
            context,
            wrapHtmlDocument(LocalMediaWebViewAssets.rewriteMediaRefs(html))
        ),
        "text/html",
        "utf-8",
        null
    )
}

/**
 * 聊天卡片专用 WebView 的嵌套滚动策略。inline 卡已完全撑开（无高度上限、自身不滚动），
 * 手势按**方向**分流：
 * - **水平主导**（|dx|>|dy|，越过 touch slop 后判定）：整条手势流留 WebView——
 *   滑杆/轮播等 JS 拖拽控件是 touch 事件驱动而非滚动驱动（canScrollHorizontally 为 false），
 *   一旦 MOVE 返回 false，LazyColumn 会因微小竖直分量抢走手势流（WebView 收 CANCEL、
 *   滑杆中断），所以水平手势必须全程由 WebView 持有；
 * - **竖直主导**：内容不可竖滚（常态）→ MOVE 返回 false 让渡 LazyColumn 接管手势流
 *   （WebView 嵌 LazyColumn 的标准做法；手动 dispatchNestedPreScroll 在 Compose interop
 *   链路上不可靠，几乎滑不动）；内容可竖滚（异常兜底）→
 *   保持 isNestedScrollingEnabled=false，WebView 自滚、父链无感知；
 * - **未定相**（slop 内）：事件先交 WebView（滑杆小位移也要即时响应），判定后才可能让渡。
 *
 * 水平方向与外层 HorizontalPager 的竞争由 Compose 层 onPagerSwipeLock 解决
 * （按下即禁 userScrollEnabled，见 HtmlWebView）；本类不处理页面切换冲突。
 */
private class ChatHtmlWebView(context: Context) : WebView(context) {

    private enum class GesturePhase { UNDECIDED, HORIZONTAL, VERTICAL }

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var gesturePhase = GesturePhase.UNDECIDED

    init {
        isNestedScrollingEnabled = false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                gesturePhase = GesturePhase.UNDECIDED
            }
            MotionEvent.ACTION_MOVE -> {
                if (gesturePhase == GesturePhase.UNDECIDED) {
                    val dx = event.x - downX
                    val dy = event.y - downY
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        gesturePhase =
                            if (abs(dx) > abs(dy)) GesturePhase.HORIZONTAL else GesturePhase.VERTICAL
                        if (gesturePhase == GesturePhase.HORIZONTAL) {
                            // 对传统 ViewGroup 父链的兜底（对 Compose 无效，无害）
                            parent?.requestDisallowInterceptTouchEvent(true)
                        }
                    }
                    // 未定相：WebView 先持有流（滑杆小位移即时响应），让渡发生在判定之后
                    return super.onTouchEvent(event)
                }
                if (gesturePhase == GesturePhase.HORIZONTAL) {
                    // 水平主导：整条流留 WebView，LazyColumn 不得因竖直分量抢走（滑杆中断根因）
                    return super.onTouchEvent(event)
                }
                // 竖直主导：内容不可竖滚 → 让渡 LazyColumn
                val canScrollVertically = canScrollVertically(-1) || canScrollVertically(1)
                if (!canScrollVertically) return false
            }
        }
        return super.onTouchEvent(event)
    }
}

/**
 * 把 HTML 片段包进完整文档：注入 viewport meta（width=device-width → 1 CSS px ≈ 1 dp，
 * 测高与排版都有确定基准）与响应式 reset（防 LLM 产物固定宽度撑爆卡片）。
 * 已是完整文档（含 `<html`）时原样加载，不重复包裹。
 */
internal fun wrapHtmlDocument(html: String): String {
    if (html.contains("<html", ignoreCase = true)) return html
    return """<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width, initial-scale=1.0">""" +
        """<style>html,body{margin:0;padding:0}body{display:flow-root;overflow-wrap:break-word}""" +
        """img,video,canvas{max-width:100%;height:auto}svg,table,pre{max-width:100%}</style>""" +
        """</head><body>$html</body></html>"""
}

/** 内容测高 JS：body 内容盒高度为准（getBoundingClientRect，不受 viewport 高度污染）；为 0 时回退 scrollHeight。 */
private const val MEASURE_HEIGHT_JS =
    "(function(){var b=document.body;if(!b)return 0;" +
        "var h=Math.ceil(b.getBoundingClientRect().height);" +
        "if(h>0)return h;" +
        "var d=document.documentElement;" +
        "return Math.max(b.scrollHeight,d?d.scrollHeight:0);})()"

/** 高度变化上报的 console 约定前缀（见 [HEIGHT_WATCHER_JS]）。 */
private const val HEIGHT_CONSOLE_PREFIX = "__polang_card_height:"

/**
 * 缩略图点击预览 JS（宿主注入——非 LLM 产物）：给白名单域本地媒体
 * （`polang-media.invalid/media/{id}`，[LocalMediaWebViewAssets.rewriteMediaRefs] 重写产物）
 * 的 img/video 绑 click → `location.href = polang-media-view://{id}`，原生
 * `shouldOverrideUrlLoading` 拦截后回调宿主开原生预览。mutation 兜底覆盖 JS 动态
 * 拼接的媒体节点；`data-polang-pv` 防重复绑定。经 `evaluateJavascript` 注入，
 * 无任何原生对象暴露（零桥接不变）。卡片沙箱与全屏查看器共用。
 */
internal const val MEDIA_VIEW_CLICK_JS =
    "(function(){function bind(){" +
        "var n=document.querySelectorAll('img[src*=\"${LocalMediaWebViewAssets.MEDIA_HOST}/media/\"]," +
            "video[src*=\"${LocalMediaWebViewAssets.MEDIA_HOST}/media/\"]');" +
        "for(var i=0;i<n.length;i++){var el=n[i];" +
        "if(el.getAttribute('data-polang-pv'))continue;" +
        "el.setAttribute('data-polang-pv','1');el.style.cursor='zoom-in';" +
        "el.addEventListener('click',function(e){" +
        "e.preventDefault();e.stopPropagation();" +
        "var m=(this.getAttribute('src')||'').match(/\\/media\\/(-?\\d+)/);" +
        "if(m)window.location.href='${LocalMediaWebViewAssets.MEDIA_VIEW_SCHEME}://'+m[1];});}}" +
        "bind();" +
        "if(window.__polangPvMo)return;window.__polangPvMo=true;" +
        "try{new MutationObserver(bind).observe(document.documentElement,{subtree:true,childList:true});}catch(e){}})()"

/**
 * 高度监听 JS：ResizeObserver 观察 body，内容高度变化（手风琴展开/Tab 切换/JS 动态排版）时
 * 经 console.log 上报——`onConsoleMessage` 是 JS→原生的单向被动通道（JS 拿不到任何原生对象，
 * 不破坏零桥接红线）。经 `evaluateJavascript` 注入，片段/完整文档均生效；老内核无 ResizeObserver
 * 时静默跳过，由首测 + 延迟复测兜底。`window.__polangHeightWatcher` 防重复注入。
 */
private const val HEIGHT_WATCHER_JS =
    "(function(){if(window.__polangHeightWatcher)return;window.__polangHeightWatcher=true;" +
        "var last=0;" +
        "function report(){var b=document.body;if(!b)return;" +
        "var h=Math.ceil(b.getBoundingClientRect().height);" +
        "if(h>0&&h!==last){last=h;console.log('$HEIGHT_CONSOLE_PREFIX'+h);}}" +
        "if(typeof ResizeObserver!=='undefined'){" +
        "try{new ResizeObserver(report).observe(document.body);}catch(e){}}" +
        "report();})()"

/** 上报内容高度；非法值（非数/≤0）静默忽略，保留占位高度。 */
private fun WebView.reportContentHeight(onContentHeightCssPx: (Int) -> Unit) {
    evaluateJavascript(MEASURE_HEIGHT_JS) { value ->
        value?.trim()?.toDoubleOrNull()?.toInt()?.let { px ->
            if (px > 0) onContentHeightCssPx(px)
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun WebView.applyCardSandbox(
    measureEnabled: () -> Boolean,
    onContentHeightCssPx: ((Int) -> Unit)?,
    onOpenLink: ((String) -> Unit)?,
    onOpenMedia: ((Long) -> Unit)?,
    onRenderFailed: (() -> Unit)?
) {
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = false
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.cacheMode = WebSettings.LOAD_NO_CACHE
    settings.mediaPlaybackRequiresUserGesture = true
    settings.setSupportZoom(false)
    // 滚动条永不显示（列表滚动时右侧滚动条闪现属视觉噪音）；超高内容仍可滚，只是无指示条
    isVerticalScrollBarEnabled = false
    isHorizontalScrollBarEnabled = false
    overScrollMode = View.OVER_SCROLL_NEVER
    setBackgroundColor(AndroidColor.TRANSPARENT)
    // console 约定通道：接收 [HEIGHT_WATCHER_JS] 的高度上报（其他 console 消息放行默认 logcat）。
    // 视图未完成首次布局（width=0）时丢弃上报——此时 CSS 视口宽度为 0，文本极限换行会测出虚高，
    // 采纳后卡片先撑成大片空白、布局完成后再收起到正确高度（滑动途中回收重组时的抖动根因）。
    webChromeClient = object : WebChromeClient() {
        override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
            val text = consoleMessage.message()
            if (!text.startsWith(HEIGHT_CONSOLE_PREFIX)) return false
            if (this@applyCardSandbox.width <= 0) return true
            text.removePrefix(HEIGHT_CONSOLE_PREFIX).toIntOrNull()?.let { px ->
                if (px > 0) onContentHeightCssPx?.invoke(px)
            }
            return true
        }
    }
    webViewClient = object : WebViewClient() {
        /**
         * 卡片自身永不导航（一律拦截）：http(s) 外链回调 [onOpenLink] 由宿主打开落地页；
         * `polang-media-view://{id}`（卡内注入 JS 的缩略图点击）回调 [onOpenMedia] 开原生预览；
         * 其他协议（tel:/mailto:/intent: 等）静默吞掉。
         */
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url?.toString() ?: return true
            val scheme = request.url.scheme?.lowercase()
            when (scheme) {
                "http", "https" -> onOpenLink?.invoke(url)
                LocalMediaWebViewAssets.MEDIA_VIEW_SCHEME ->
                    LocalMediaWebViewAssets.parseMediaViewId(url)?.let { id -> onOpenMedia?.invoke(id) }
            }
            return true
        }

        // 远程子资源（img/CSS 等）放行加载：暂时放开安全限制，表现力优先；
        // 零 JS 桥接 + 禁文件访问防线不变。

        /**
         * 本地白名单注入：预制 JS 库遗留通路（生产注入已改内联，正常不再产生该 URL 请求，
         * 见 [LocalWebViewLibs]）；本地媒体（ADR-016 D3 落地，`media://{id}` 引用
         * 已重写为白名单域 URL，见 [LocalMediaWebViewAssets]）→ MediaStore 开流；
         * 其余子资源返回 null 放行。
         */
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
            LocalWebViewLibs.intercept(view.context, request)
                ?: LocalMediaWebViewAssets.intercept(view.context, request)
                ?: super.shouldInterceptRequest(view, request)

        @RequiresApi(Build.VERSION_CODES.O)
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            onRenderFailed?.invoke()
            return true
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) {
                onRenderFailed?.invoke()
                return
            }
            // 预制库注入失败必须可见：图卡依赖 parser-blocking script，静默失败 = 整卡空白
            //（2026-12-04 云端 tool_html 图卡空白排查即靠此日志定位）
            if (request.url?.host?.equals(LIB_HOST, ignoreCase = true) == true) {
                Logger.w(
                    "PoLang:HtmlCard",
                    "lib subresource failed: ${request.url} code=${error.errorCode} desc=${error.description}"
                )
            }
        }

        override fun onReceivedHttpError(
            view: WebView,
            request: WebResourceRequest,
            errorResponse: WebResourceResponse
        ) {
            if (request.isForMainFrame) onRenderFailed?.invoke()
        }

        override fun onPageFinished(view: WebView, url: String?) {
            // 缩略图点击绑定先行注入（与测高无关，预览卡 WebView 不可触摸时为无害空跑）
            view.evaluateJavascript(MEDIA_VIEW_CLICK_JS, null)
            if (!measureEnabled()) return
            // 高度 watcher 与布局无关（ResizeObserver 注册即生效），先行注入；
            // 上报侧已对「布局完成前虚高」做丢弃（见 onConsoleMessage）
            view.evaluateJavascript(HEIGHT_WATCHER_JS, null)
            val callback = onContentHeightCssPx ?: return
            view.measureContentHeightWhenLaidOut(callback)
        }
    }
}

/**
 * 视图有尺寸后才测高：onPageFinished 可能先于首次布局（viewW=0 时 CSS 视口宽度为 0，
 * 文本极限换行导致测出虚高）；未布局则挂一次性 LayoutChangeListener 等首个有效尺寸。
 * 首测 + [MEASURE_RETRY_DELAY_MS] 延迟复测：覆盖内联 JS 布局 settle（动画/计数器初始渲染）后的高度变化。
 */
private fun WebView.measureContentHeightWhenLaidOut(onContentHeightCssPx: (Int) -> Unit) {
    if (width > 0 && height > 0) {
        reportContentHeight(onContentHeightCssPx)
        postDelayed({ if (width > 0) reportContentHeight(onContentHeightCssPx) }, MEASURE_RETRY_DELAY_MS)
    } else {
        addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(
                v: View, left: Int, top: Int, right: Int, bottom: Int,
                oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int
            ) {
                if (v.width > 0 && v.height > 0) {
                    v.removeOnLayoutChangeListener(this)
                    reportContentHeight(onContentHeightCssPx)
                    v.postDelayed(
                        { if (v.width > 0) reportContentHeight(onContentHeightCssPx) },
                        MEASURE_RETRY_DELAY_MS
                    )
                }
            }
        })
    }
}

private const val MEASURE_RETRY_DELAY_MS = 400L

/**
 * 外链落地页全屏浮层：卡片内 `<a>` 链接点击后以完整浏览器形态加载远程页面。
 *
 * 与卡片沙箱的差异：这里是通用 web 内容，启用 DOM Storage 保证兼容性；
 * **零 JS 桥接不变**（不 addJavascriptInterface）；允许浮层内页面跳转（用户已显式点链接进入）。
 * 返回键/关闭键由宿主（ChatScreen 的预览 BackHandler）收口，浮层自身不拦截。
 */
@SuppressLint("SetJavaScriptEnabled") // 通用 web 内容需要 JS；零桥接防线不变
@Composable
fun HtmlLinkPreviewOverlay(url: String?, onDismiss: () -> Unit) {
    if (url == null) return
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.close),
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
            Text(
                text = url,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        AndroidView(
            factory = { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    // 显式挂 client：页面内跳转留在浮层内，不甩给外部浏览器
                    webViewClient = WebViewClient()
                    loadUrl(url)
                }
            },
            update = { /* 单次加载，url 变化时浮层整体重组（remember key 在调用侧） */ },
            onRelease = { webView ->
                webView.stopLoading()
                webView.destroy()
            },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        )
    }
}
