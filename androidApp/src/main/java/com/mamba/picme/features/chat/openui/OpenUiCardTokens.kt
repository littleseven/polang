package com.mamba.picme.features.chat.openui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mamba.picme.core.designsystem.Spacing
import com.mamba.picme.domain.chat.openui.OpenUiTextRole

/**
 * OpenUI 卡内视觉 token（M4，spec《2026-10-25-openui-visual-m4-design》§1.1/§1.2）。
 *
 * A2UI 线是对比实验对照组、样式冻结——本组 token 是 OpenUI 渲染器专属样式面，
 * 与 OpenUiStyleMapper/A2uiCardTokens 零样式共享（后者仅只读复用几何尺寸与枚举解析）。
 *
 * v14（2026-11-29，spec《openui-card-refinement-design》）：文末「v14 卡精致化」分节 + 文件级
 * [LocalOpenUiInCard] 上下文标记 + 卡内 CAPTION 规则三件（[isSecondaryCaption] 判定 / [captionTextStyle]
 * 字阶合成 / [OpenUiSecondaryCaptionText] 唯一渲染入口）——卡内字阶 / 次级色 token，数值由
 * OpenUiCardTokensTest 钉住。
 */
object OpenUiCardTokens {

    // ── 字阶（spec §1.1：HEADLINE 20sp/Bold、SUBHEAD 15sp/SemiBold、BODY 14sp、CAPTION 12sp） ──

    /**
     * DISPLAY 大数字（设计规范 §2：stat tile 统计数值专用，32sp Bold + tnum 等宽数字
     * 让多栏数字纵向对齐）。OpenUI 专属 role（OpenUiTextRole 四值之外，A2UI 对照组冻结）。
     */
    val displayStyle: TextStyle
        @Composable get() = MaterialTheme.typography.displaySmall.copy(
            fontSize = 32.sp,
            fontWeight = FontWeight.Bold,
            lineHeight = 38.sp,
            fontFeatureSettings = "tnum",
        )

    @Composable
    fun textStyle(role: OpenUiTextRole?): TextStyle = when (role) {
        OpenUiTextRole.HEADLINE -> MaterialTheme.typography.titleLarge.copy(
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            lineHeight = 26.sp,
        )
        OpenUiTextRole.SUBHEAD -> MaterialTheme.typography.titleSmall.copy(
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 21.sp,
        )
        OpenUiTextRole.BODY,
        null -> MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp)
        OpenUiTextRole.CAPTION -> MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp, lineHeight = 16.sp)
    }

    // ── 间距阶梯（spec §1.1：组件间默认 sm(8)→md(12)；Section 前 md→lg(16)） ──

    /**
     * 容器间距统一映射（2026-11-01 间距词汇统一批次）：官方 thesysdev/openui 七档
     * t-shirt scale → Spacing 阶梯（none/xs/s/m/l/xl/2xl → 0/4/8/12/16/24/32dp，8pt
     * 网格）；Row/Column/Card/Grid/List 的 spacing、Stack.gap、Spacer.size 共用本函数
     * 单一映射。legacy 别名（A2UI 词汇）COMPACT/STANDARD/COMFORTABLE → xs/m/l 保持
     * 存量卡视觉不变；未知值回退 m（半信任输入防御）。OpenUIComponentGallery 直读。
     */
    fun spacingDpOf(raw: String?): Dp = when (raw) {
        "none" -> 0.dp
        "xs", "COMPACT" -> Spacing.xs
        "s" -> Spacing.sm
        "l", "COMFORTABLE" -> Spacing.lg
        "xl" -> Spacing.xl
        "2xl" -> Spacing.xxl
        else -> Spacing.md // m / STANDARD / 缺省 / 未知
    }

    /** Section（SUBHEAD 标题/图表/表格）起头前间距。 */
    val sectionGap: Dp = Spacing.lg

    // ── Divider（spec §1.1：厚度 0.5dp、onSurface alpha 0.08） ──

    val dividerThickness: Dp = 0.5.dp
    const val dividerAlpha: Float = 0.08f

    // ── Image（spec §1.1：直角 → 12dp 圆角） ──

    val imageCornerRadius: Dp = 12.dp

    /** HORIZONTAL List 内 Image 条目宽（无界宽上下文兜底尺寸）。 */
    val horizontalImageWidth: Dp = 200.dp

    // ── 图表细节（设计规范 §3：柱端圆角/柱道/环形饼图） ──

    /** BarChart 柱端圆角（topStart/topEnd）。 */
    val barCornerRadius: Dp = 4.dp

    /** BarChart 满高柱道底色 alpha（onSurface × alpha，给稀疏数据以结构感）。v14 起仅多系列 / 官方形态柱图沿用，单系列去柱道。 */
    const val barTrackAlpha: Float = 0.06f

    /** PieChart 环形描边宽（donut，中心承载总值）。 */
    val pieRingWidth: Dp = 26.dp

    // ── Tabs 胶囊分段控件（spec §1.3） ──

    val tabsContainerPadding: Dp = Spacing.xs
    val tabsItemPaddingH: Dp = Spacing.md
    val tabsItemPaddingV: Dp = 6.dp

    /**
     * 图表 6 色相离散色板（spec §1.2：蓝/橙/绿/紫/红/青，Material 300 系 tone——
     * 深底可读、luminance 适中）。数据可视化分类色是静态数据色而非主题语义色，收口于此。
     * PieChart/LineChart 用全板轮转；板首色（蓝，[chartSingleSeries]）v14 起不再是单系列 BarChart 柱色
     * （改 colorScheme.primary，spec《openui-card-refinement-design》§10 D1），色板与该取值保持不动。
     */
    val chartPalette: List<Color> = listOf(
        Color(0xFF64B5F6), // 蓝 Blue 300
        Color(0xFFFFB74D), // 橙 Orange 300
        Color(0xFF81C784), // 绿 Green 300
        Color(0xFFBA68C8), // 紫 Purple 300
        Color(0xFFE57373), // 红 Red 300
        Color(0xFF4DD0E1), // 青 Cyan 300
    )
    val chartSingleSeries: Color get() = chartPalette.first()

    // ── v14 卡精致化（2026-11-29，spec《openui-card-refinement-design》§3 字阶 / §4 皮肤表） ──

    /** 卡内次级文字 alpha：onSurface × 0.62（[secondaryText]），取代写死的 onSurfaceVariant——卡底 surfaceContainer 上 Dark / Light 对比度均 ≥ 4.5:1。 */
    const val secondaryTextAlpha: Float = 0.62f

    /** Callout 正文 alpha（onSurface × 0.8）。 */
    const val calloutBodyAlpha: Float = 0.8f

    /** Progress 轨道 alpha（onSurface × 0.12，取代 surfaceVariant 轨道）。 */
    const val progressTrackAlpha: Float = 0.12f

    /**
     * 卡内次级文字颜色 = onSurface × [secondaryTextAlpha]：CAPTION 标签、轴标签、StatRow 标签、
     * Callout NEUTRAL 语义色共用，随卡底取色，不再用 onSurfaceVariant。
     */
    @Composable
    fun secondaryText(): Color = MaterialTheme.colorScheme.onSurface.copy(alpha = secondaryTextAlpha)

    /**
     * StatRow / StatItem 数字字阶：与 [displayStyle] 同源（Bold / 字距 0 / tnum 等宽数字），
     * 28sp / 行高 34（原 32sp）。纯值可单测；[displayStyle]（独立 Text DISPLAY）不在本批变更面。
     */
    val statValueStyle: TextStyle = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = 0.sp,
        fontFeatureSettings = "tnum",
    )

    /** Stat 数字自动缩放下限（TextAutoSize.StepBased：长数字超宽时 28sp 逐级缩到 20sp，仍单行）。 */
    val statAutoSizeMin: TextUnit = 20.sp

    /** Stat 数字自动缩放步长。 */
    val statAutoSizeStep: TextUnit = 2.sp

    /** StatRow 格间细分隔线高（垂直居中，outlineVariant）。 */
    val statDividerHeight: Dp = 36.dp

    /** StatRow 格间细分隔线厚度。 */
    val statDividerThickness: Dp = 1.dp

    /** StatRow 每格左右内边距（分隔线两侧留白）。 */
    val statCellPadding: Dp = 8.dp

    /** StatRow 整体上下呼吸（原渲染侧写死 `padding(vertical = 2.dp)`，v14 评审修复收口为 token）。 */
    val statRowVerticalPadding: Dp = 2.dp

    /** Callout 左缘语义色竖导轨宽（Callout / TextCallout 共用表面 [OpenUiCalloutSurface]）。 */
    val calloutRailWidth: Dp = 3.dp

    /** Callout 共用表面圆角（原 Callout 硬编码 12dp、TextCallout AppShapes.card 8dp；AppShapes 无 12dp 整角档）。 */
    val calloutCornerRadius: Dp = 12.dp

    /** Callout 标题行：18dp 语义色图标与标题文字的间距。 */
    val calloutIconTitleGap: Dp = 6.dp

    /** Callout 动作行文字字阶：13sp / 行高 18 SemiBold（颜色 primary；P1 恒无动作，P2 接 actionLabel / action）。 */
    val calloutActionStyle: TextStyle = TextStyle(
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.SemiBold,
    )

    /** Progress 轨道高（原 4dp）。 */
    val progressHeight: Dp = 6.dp

    /** Progress 轨道 / 填充圆角（原 2dp）。 */
    val progressCornerRadius: Dp = 3.dp

    /**
     * 单系列柱图画布高（柱最大高度，原 barAreaHeight − barLabelHeight = 100dp）；柱下轴标签带
     * （A2uiCardTokens.barLabelHeight 20dp）不变，柱区 Row 高 = 轴标签带 + 本值（barChartBarHeight 取本值）。
     */
    val barPlotHeight: Dp = 72.dp

    /**
     * 卡内 CAPTION 字阶 13sp / 行高 17（原 12/16，卡内读不清统一提一档）。只含字号 / 行高，
     * 字体族 / 字重 / 字距随基准字阶（合成见 [captionTextStyle]）。卡外 CAPTION 的 12/16 只在
     * [textStyle] 的 CAPTION 分支定义一次，不再另设纯值。
     */
    val inCardCaptionStyle: TextStyle = TextStyle(fontSize = 13.sp, lineHeight = 17.sp)

    /**
     * CAPTION 字阶合成（纯函数）：`inCard` = true → [base] 叠 [inCardCaptionStyle]（merge 只写字号 / 行高，
     * base 的字重 / 字距 / 字体族保留）；false → [base] 原样返回。卡内 CAPTION 以 [textStyle] CAPTION 分支
     * （主题 labelSmall 12/16）为 base——与卡外同一基准，叠出 13/17；组合期完整字阶见 [inCardCaptionTextStyle]。
     */
    fun captionTextStyle(base: TextStyle, inCard: Boolean): TextStyle =
        if (inCard) base.merge(inCardCaptionStyle) else base

    /**
     * 卡内 CAPTION 完整字阶（组合期取主题）：与卡外同一基准——[textStyle] CAPTION 分支（主题 labelSmall 12/16）
     * 经 [captionTextStyle] 叠 [inCardCaptionStyle]（13/17），等价 `labelSmall.copy(fontSize = 13.sp, lineHeight = 17.sp)`
     * （字重 / 字距 / 字体族随 labelSmall）。纯值 [inCardCaptionStyle] 只含字号 / 行高（供 JUnit 钉值）；渲染现场
     * 一律取本属性——merge 只写一处，唯一消费方是 [OpenUiSecondaryCaptionText]。
     */
    val inCardCaptionTextStyle: TextStyle
        @Composable get() = captionTextStyle(textStyle(OpenUiTextRole.CAPTION), inCard = true)

    /** 卡外 Markdown 正文字阶 16sp / 行高 24（与对话气泡同字号，现状维持）。 */
    private val outOfCardMarkdownStyle: TextStyle = TextStyle(fontSize = 16.sp, lineHeight = 24.sp)

    /** 卡内 Markdown 正文字阶 15sp / 行高 22（卡内正文不再是视觉主体）。 */
    private val inCardMarkdownStyle: TextStyle = TextStyle(fontSize = 15.sp, lineHeight = 22.sp)

    /**
     * 卡内 CAPTION 次级态判定（纯函数）：[inCard]（= [LocalOpenUiInCard].current）且 role == CAPTION
     * 且未显式声明 colorRole。命中 → 字阶 [inCardCaptionTextStyle]、颜色用 [secondaryText]；未命中一律
     * 维持现状——卡外 CAPTION 12/16 + onSurfaceVariant，显式 colorRole → 12/16 + 映射色（含 SURFACE
     * 这一弱色角色），非 CAPTION 不受影响。规则的唯一执行点是 [OpenUiSecondaryCaptionText]（Text 组件
     * CAPTION 路径、单系列柱图标题、CardHeader / InlineHeader 副题、Label、TextContent 小号、StatRow 标签、
     * 卡不可用兜底文案全部经它）。
     */
    fun isSecondaryCaption(inCard: Boolean, role: OpenUiTextRole?, colorRole: OpenUiColorRole?): Boolean =
        inCard && role == OpenUiTextRole.CAPTION && colorRole == null

    /**
     * Markdown 正文字阶切换（纯函数，入参 = [LocalOpenUiInCard].current）：`false` → 卡外 16sp / 行高 24，
     * `true` → 卡内 15sp / 行高 22。只含字号 / 行高，供 `AgentMarkdown` 的 `fontSize` / `lineHeight`
     * 形参取值。
     */
    fun markdownTypography(inCard: Boolean): TextStyle = if (inCard) inCardMarkdownStyle else outOfCardMarkdownStyle
}

/**
 * 「当前是否渲染在卡面内」上下文标记：语义是「画在卡表面上」，不是「在 Card 节点之下」——提供方一律经
 * [OpenUiInCardScope]：① [OpenUiNodeRenderer] 的 Card 分支（子级 provide `true`，Card 自身在外）；
 * ② 解包根 Card 直渲 children 的宿主（EngineerTaskOpenUiCard 内联信息区 / 全屏查看器：卡壳是宿主原生
 * Surface，不经过 Card 分支，须自行包作用域）。卡外恒为缺省 `false`（Modal 弹窗即便嵌在 Card 里也显式
 * provide false）。卡内组件据此切换字阶（[OpenUiCardTokens.inCardCaptionTextStyle] /
 * [OpenUiCardTokens.markdownTypography]）与颜色（[OpenUiCardTokens.secondaryText]），无需新增父级参数。
 */
val LocalOpenUiInCard = staticCompositionLocalOf { false }

/**
 * 卡面内作用域：在 [content] 上 provide [LocalOpenUiInCard] = true。Card 分支与解包根 Card 的宿主共用，
 * 新增「直渲 Card children」的宿主时必须包本作用域，否则其下每个子级都读到 false、整张卡吃不到卡内
 * 字阶 / 次级色（v14 评审修复 A：任务卡 OpenUI 信息区曾因此恒为卡外样式）。
 */
@Composable
internal fun OpenUiInCardScope(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalOpenUiInCard provides true, content)
}

/**
 * 卡内 CAPTION 说明文字的唯一渲染入口（v14 评审修复 C：原 Text 组件 / 本函数 / 单系列柱图标题三处各写一遍
 * if/else）——Text 组件的 CAPTION 路径（OpenUiNodeRenderer）、单系列柱图标题、CardHeader / InlineHeader 副题、
 * Label、TextContent 小号、StatRow 标签、卡不可用兜底文案全部经此。规则 = [OpenUiCardTokens.isSecondaryCaption]：
 * 卡内（[LocalOpenUiInCard]）且未显式声明 [colorRole] → 字阶 [OpenUiCardTokens.inCardCaptionTextStyle] 13/17 +
 * [OpenUiCardTokens.secondaryText]；未命中一律维持现状——卡外 CAPTION 字阶（[OpenUiCardTokens.textStyle] 12/16），
 * 颜色：显式 colorRole 一律胜出（含 SURFACE 这一弱色角色）→ [OpenUiStyleMapper.color] 映射色，未声明 →
 * onSurfaceVariant。读 [LocalOpenUiInCard] 而非假定恒在卡内（渲染层不依赖该前提）。
 * [maxLines] / [overflow] 缺省同 Text（不限行、Clip），StatRow 标签传单行省略号。
 */
@Composable
internal fun OpenUiSecondaryCaptionText(
    text: String,
    modifier: Modifier = Modifier,
    colorRole: OpenUiColorRole? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val secondary = OpenUiCardTokens.isSecondaryCaption(
        inCard = LocalOpenUiInCard.current,
        role = OpenUiTextRole.CAPTION,
        colorRole = colorRole,
    )
    Text(
        text = text,
        style = if (secondary) OpenUiCardTokens.inCardCaptionTextStyle else OpenUiCardTokens.textStyle(OpenUiTextRole.CAPTION),
        color = when {
            secondary -> OpenUiCardTokens.secondaryText()
            colorRole == null -> MaterialTheme.colorScheme.onSurfaceVariant
            else -> OpenUiStyleMapper.color(colorRole)
        },
        maxLines = maxLines,
        overflow = overflow,
        modifier = modifier,
    )
}
