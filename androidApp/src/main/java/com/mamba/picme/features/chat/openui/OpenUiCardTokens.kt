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
import com.mamba.picme.core.designsystem.OpenUiCardTokens as OpenUiTokenValues
import com.mamba.picme.core.designsystem.Spacing
import com.mamba.picme.domain.chat.openui.OpenUiTextRole

/**
 * OpenUI 卡内视觉 token（设计语言 `docs/08-UI-SPECS/OPENUI_CARD_DESIGN_LANGUAGE.md`）。
 *
 * 原始视觉值由 design-tokens.json 的 openUiCard 组生成（core.designsystem.OpenUiCardTokens）；
 * 本对象保留 OpenUI 语义角色到 Compose 的映射，A2uiCardTokens 仅只读复用少量历史几何值。
 *
 * v16（2026-11-30，「克制的深色」风格模板）：字阶七级归一（§2）、表面阶梯 + hairline（§1.2）、
 * 图表标题 / 标签统一入口（[OpenUiChartHeading] / [OpenUiChartLabelText]）。文件级
 * [LocalOpenUiInCard] 上下文标记 + 卡内 CAPTION 换色规则（[isSecondaryCaption] 判定 /
 * [OpenUiSecondaryCaptionText] 唯一渲染入口）——数值由 OpenUiCardTokensTest 钉住。
 */
object OpenUiCardTokens {

    // ── 字阶（§2 七级：DISPLAY 28 / HEADLINE 17 / SUBHEAD 14 / BODY 14 / CAPTION 12 / MICRO 11） ──

    /**
     * DISPLAY 大数字（§2：StatRow / StatItem 数字与独立 Text DISPLAY 同源，28sp Bold + tnum 等宽数字
     * 让多栏数字纵向对齐）。
     */
    val displayStyle: TextStyle
        @Composable get() = MaterialTheme.typography.displaySmall.copy(
            fontSize = OpenUiTokenValues.displayFontSize,
            fontWeight = FontWeight.Bold,
            lineHeight = OpenUiTokenValues.displayLineHeight,
            fontFeatureSettings = "tnum",
        )

    @Composable
    fun textStyle(role: OpenUiTextRole?): TextStyle = when (role) {
        OpenUiTextRole.HEADLINE -> MaterialTheme.typography.titleLarge.copy(
            fontSize = OpenUiTokenValues.headlineFontSize,
            fontWeight = FontWeight.SemiBold,
            lineHeight = OpenUiTokenValues.headlineLineHeight,
        )
        OpenUiTextRole.SUBHEAD -> MaterialTheme.typography.titleSmall.copy(
            fontSize = OpenUiTokenValues.subheadFontSize,
            fontWeight = FontWeight.SemiBold,
            lineHeight = OpenUiTokenValues.subheadLineHeight,
        )
        OpenUiTextRole.BODY,
        null -> MaterialTheme.typography.bodyMedium.copy(
            fontSize = OpenUiTokenValues.bodyFontSize,
            lineHeight = OpenUiTokenValues.bodyLineHeight,
        )
        OpenUiTextRole.CAPTION -> MaterialTheme.typography.labelSmall.copy(
            fontSize = OpenUiTokenValues.captionFontSize,
            lineHeight = OpenUiTokenValues.captionLineHeight,
        )
        OpenUiTextRole.DISPLAY -> displayStyle
    }

    /**
     * MICRO 11/16（§2 第七级；渲染器内部字阶，不是 LLM 可选 role）：图表轴标签 / 图例、StatRow 标签、
     * Tag 文字、输入框标签。
     */
    @Composable
    fun microStyle(): TextStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = OpenUiTokenValues.microFontSize,
        lineHeight = OpenUiTokenValues.microLineHeight,
    )

    /** Banner 通栏题图标题（模块标题档，20sp SemiBold / 行高 28；组件内建，不是 LLM 可选 role）。 */
    val bannerTitleStyle: TextStyle
        @Composable get() = MaterialTheme.typography.titleLarge.copy(
            fontSize = OpenUiTokenValues.bannerTitleFontSize,
            fontWeight = FontWeight.SemiBold,
            lineHeight = OpenUiTokenValues.bannerTitleLineHeight,
        )

    // ── 间距阶梯（官方七档 t-shirt scale → Spacing） ──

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

    // ── Divider（§1.2 hairline：1dp outlineVariant，颜色由渲染侧取 colorScheme.outlineVariant） ──

    val dividerThickness: Dp = OpenUiTokenValues.dividerThickness

    // ── Image（12dp 圆角） ──

    val imageCornerRadius: Dp = OpenUiTokenValues.imageCornerRadius

    /** HORIZONTAL List 内 Image 条目宽（无界宽上下文兜底尺寸）。 */
    val horizontalImageWidth: Dp = OpenUiTokenValues.horizontalImageWidth

    // ── 图表细节（§3） ──

    /** BarChart 柱端圆角（topStart/topEnd）。 */
    val barCornerRadius: Dp = OpenUiTokenValues.barCornerRadius

    /** 多系列 / 官方形态柱图满高柱道底色 alpha（onSurface × alpha）。单系列 v14 起去柱道。 */
    val barTrackAlpha: Float = OpenUiTokenValues.barTrackAlpha

    /** 有选中态时未选中柱透明度（v16：0.30，未选中柱退成「柱道」质感，选中柱成为一屏唯一强调落点）。 */
    val barUnselectedAlpha: Float = OpenUiTokenValues.barUnselectedAlpha

    /** PieChart 环形描边宽（donut，中心承载总值）。 */
    val pieRingWidth: Dp = OpenUiTokenValues.pieRingWidth

    // ── Tabs 分段控件（§5：S2 容器 + hairline + S3 选中块提亮，不用 primary） ──

    val tabsContainerPadding: Dp = OpenUiTokenValues.tabsContainerPadding
    val tabsItemGap: Dp = OpenUiTokenValues.tabsItemGap
    val tabsItemPaddingH: Dp = Spacing.md
    val tabsItemPaddingV: Dp = OpenUiTokenValues.tabsItemPaddingV
    val tabsCornerRadius: Dp = OpenUiTokenValues.tabsCornerRadius

    // ── 控件 / 行几何（§5） ──

    /** 控件圆角（Button / 输入框，样板「8 · 按钮、输入框、小控件」）。 */
    val controlCornerRadius: Dp = OpenUiTokenValues.controlCornerRadius

    /** 列表行（ListItem）圆角与内边距（样板列表行：S2 底 + hairline、圆角 12、内边距 12）。 */
    val listRowCornerRadius: Dp = OpenUiTokenValues.listRowCornerRadius
    val listRowPadding: Dp = OpenUiTokenValues.listRowPadding

    /** FollowupBar 追问行内边距（14 / 12，v11 重设计沿用）。 */
    val followupRowPaddingH: Dp = OpenUiTokenValues.followupRowPaddingH
    val followupRowPaddingV: Dp = OpenUiTokenValues.followupRowPaddingV

    /** Tag 胶囊内边距与 soft 底 alpha（样板：内边距 10/6，状态色 × 0.12 底）。 */
    val tagPaddingH: Dp = OpenUiTokenValues.tagPaddingH
    val tagPaddingV: Dp = OpenUiTokenValues.tagPaddingV
    val tagSoftAlpha: Float = OpenUiTokenValues.tagSoftAlpha

    /**
     * 图表 6 色相离散色板（§1.1 数据色，v16 主色优先）：前三色 = 正典帧环图三色（绿 primary /
     * 琥珀 / 灰），后三色蓝 / 紫 / 青为 ≥4 系列保留。PieChart / LineChart 全板轮转；
     * 单系列 BarChart 柱色不走本板（直接读 colorScheme.primary，v14 决定 D1）。
     */
    val chartPalette: List<Color> = listOf(
        OpenUiTokenValues.chartPrimary,
        OpenUiTokenValues.chartAmber,
        OpenUiTokenValues.chartGray,
        OpenUiTokenValues.chartBlue,
        OpenUiTokenValues.chartPurple,
        OpenUiTokenValues.chartCyan,
    )
    val chartSingleSeries: Color get() = chartPalette.first()

    // ── 卡内次级文字（v14）：onSurface × 0.62，落在 surfaceContainer 卡底上 Dark / Light 对比度均 ≥ 4.5:1 ──

    val secondaryTextAlpha: Float = OpenUiTokenValues.secondaryTextAlpha

    /**
     * 卡内次级文字颜色 = onSurface × [secondaryTextAlpha]：CAPTION 标签、轴标签、StatRow 标签、
     * Callout 正文 / NEUTRAL 语义色共用，随卡底取色，不再用 onSurfaceVariant。
     */
    @Composable
    fun secondaryText(): Color = MaterialTheme.colorScheme.onSurface.copy(alpha = secondaryTextAlpha)

    /**
     * StatRow / StatItem 数字字阶：与 [displayStyle] 同源（Bold / 字距 0 / tnum 等宽数字），
     * 28sp / 行高 36 = DISPLAY。纯值可单测。
     */
    val statValueStyle: TextStyle = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = OpenUiTokenValues.statValueFontSize,
        lineHeight = OpenUiTokenValues.statValueLineHeight,
        letterSpacing = 0.sp,
        fontFeatureSettings = "tnum",
    )

    /** Stat 数字自动缩放下限（TextAutoSize.StepBased：长数字超宽时 28sp 逐级缩到 20sp，仍单行）。 */
    val statAutoSizeMin: TextUnit = OpenUiTokenValues.statAutoSizeMin

    /** Stat 数字自动缩放步长。 */
    val statAutoSizeStep: TextUnit = OpenUiTokenValues.statAutoSizeStep

    /** StatRow 格间细分隔线高（垂直居中，outlineVariant hairline）。 */
    val statDividerHeight: Dp = OpenUiTokenValues.statDividerHeight

    /** StatRow 格间细分隔线厚度。 */
    val statDividerThickness: Dp = OpenUiTokenValues.statDividerThickness

    /** StatRow 每格左右内边距（分隔线两侧留白）。 */
    val statCellPadding: Dp = OpenUiTokenValues.statCellPadding

    /** StatRow 整体上下呼吸。 */
    val statRowVerticalPadding: Dp = OpenUiTokenValues.statRowVerticalPadding

    /** Callout 左缘语义色竖导轨宽（Callout / TextCallout 共用表面 [OpenUiCalloutSurface]）。 */
    val calloutRailWidth: Dp = OpenUiTokenValues.calloutRailWidth

    /** Callout 共用表面圆角（AppShapes 无 12dp 整角档）。 */
    val calloutCornerRadius: Dp = OpenUiTokenValues.calloutCornerRadius

    /** Callout 内容内边距（横 14 / 纵 12，v16 对帧；start 自导轨右缘起算）。 */
    val calloutContentPaddingH: Dp = OpenUiTokenValues.calloutContentPaddingH
    val calloutContentPaddingV: Dp = OpenUiTokenValues.calloutContentPaddingV

    /** Callout 标题行：18dp 语义色图标与标题文字的间距。 */
    val calloutIconTitleGap: Dp = OpenUiTokenValues.calloutIconTitleGap

    /** Callout 标题行与正文间距（v16：6）。 */
    val calloutBodyGap: Dp = OpenUiTokenValues.calloutBodyGap

    /** Callout 无标题形态图标与正文间距。 */
    val calloutNoTitleGap: Dp = OpenUiTokenValues.calloutNoTitleGap

    /** Callout 动作行文字字阶：Caption 12 / 行高 18 SemiBold（颜色 primary；P1 恒无动作，P2 接 actionLabel / action）。 */
    val calloutActionStyle: TextStyle = TextStyle(
        fontSize = OpenUiTokenValues.calloutActionFontSize,
        lineHeight = OpenUiTokenValues.calloutActionLineHeight,
        fontWeight = FontWeight.SemiBold,
    )

    /** Progress 轨道高（v16：4dp）。 */
    val progressHeight: Dp = OpenUiTokenValues.progressHeight

    /** Progress 轨道 / 填充圆角（v16：2dp）。 */
    val progressCornerRadius: Dp = OpenUiTokenValues.progressCornerRadius

    /**
     * 单系列柱图画布高（柱最大高度，v16：84dp）；柱下轴标签带
     * （A2uiCardTokens.barLabelHeight 20dp）不变，柱区 Row 高 = 轴标签带 + 本值（barChartBarHeight 取本值）。
     */
    val barPlotHeight: Dp = OpenUiTokenValues.barPlotHeight

    /**
     * 卡内 CAPTION 次级态判定（纯函数）：[inCard]（= [LocalOpenUiInCard].current）且 role == CAPTION
     * 且未显式声明 colorRole。命中 → 颜色 [secondaryText]（v16 起字阶不再升档，卡内外同为 Caption 12/18）；
     * 未命中一律维持现状——卡外 CAPTION + onSurfaceVariant，显式 colorRole → 映射色（含 SURFACE
     * 这一弱色角色），非 CAPTION 不受影响。规则的唯一执行点是 [OpenUiSecondaryCaptionText]。
     */
    fun isSecondaryCaption(inCard: Boolean, role: OpenUiTextRole?, colorRole: OpenUiColorRole?): Boolean =
        inCard && role == OpenUiTextRole.CAPTION && colorRole == null

    /** 卡外 Markdown 正文字阶 16sp / 行高 24（与对话气泡同字号，现状维持）。 */
    private val outOfCardMarkdownStyle: TextStyle = TextStyle(
        fontSize = OpenUiTokenValues.markdownFontSize,
        lineHeight = OpenUiTokenValues.markdownLineHeight,
    )

    /** 卡内 Markdown 正文字阶 = BODY 14sp / 行高 22（v16 七级归一，卡内正文不再是视觉主体）。 */
    private val inCardMarkdownStyle: TextStyle = TextStyle(
        fontSize = OpenUiTokenValues.bodyFontSize,
        lineHeight = OpenUiTokenValues.bodyLineHeight,
    )

    /**
     * Markdown 正文字阶切换（纯函数，入参 = [LocalOpenUiInCard].current）：`false` → 卡外 16sp / 行高 24，
     * `true` → 卡内 14sp / 行高 22。只含字号 / 行高，供 `AgentMarkdown` 的 `fontSize` / `lineHeight`
     * 形参取值。
     */
    fun markdownTypography(inCard: Boolean): TextStyle = if (inCard) inCardMarkdownStyle else outOfCardMarkdownStyle
}

/**
 * 「当前是否渲染在卡面内」上下文标记：语义是「画在卡表面上」，不是「在 Card 节点之下」——提供方一律经
 * [OpenUiInCardScope]：① [OpenUiNodeRenderer] 的 Card 分支（子级 provide `true`，Card 自身在外）；
 * ② 解包根 Card 直渲 children 的宿主（EngineerTaskOpenUiCard 内联信息区 / 全屏查看器：卡壳是宿主原生
 * Surface，不经过 Card 分支，须自行包作用域）。卡外恒为缺省 `false`（Modal 弹窗即便嵌在 Card 里也显式
 * provide false）。卡内组件据此切换次级色（[OpenUiCardTokens.secondaryText]）与 Markdown 字阶
 * （[OpenUiCardTokens.markdownTypography]），无需新增父级参数。
 */
val LocalOpenUiInCard = staticCompositionLocalOf { false }

/**
 * 「当前图表画在 ChartGrid 里」上下文标记（v16 §3.1）：ChartGrid 分支 provide `true`，其内的图表标题
 * 降为 MICRO 11 次级色（正典帧 `pattern-stats-report` 迷你图）；缺省 `false` = 独立图表，卡内标题为
 * SUBHEAD 14（正典帧「按月新增」分区标题档）。只影响 [OpenUiChartHeading]。
 */
val LocalOpenUiChartCompact = staticCompositionLocalOf { false }

/**
 * 卡面内作用域：在 [content] 上 provide [LocalOpenUiInCard] = true。Card 分支与解包根 Card 的宿主共用，
 * 新增「直渲 Card children」的宿主时必须包本作用域，否则其下每个子级都读到 false、整张卡吃不到卡内
 * 次级色（v14 评审修复 A：任务卡 OpenUI 信息区曾因此恒为卡外样式）。
 */
@Composable
internal fun OpenUiInCardScope(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalOpenUiInCard provides true, content)
}

/**
 * 卡内 CAPTION 说明文字的唯一渲染入口（v14 评审修复 C：原 Text 组件 / 本函数 / 单系列柱图标题三处各写一遍
 * if/else）——Text 组件的 CAPTION 路径（OpenUiNodeRenderer）、CardHeader / InlineHeader 副题、Label、
 * 小号 TextContent、StatRow 标签、卡不可用兜底文案全部经此。规则 = [OpenUiCardTokens.isSecondaryCaption]：
 * 卡内（[LocalOpenUiInCard]）且未显式声明 [colorRole] → 颜色 [OpenUiCardTokens.secondaryText]；未命中一律
 * 维持现状——颜色：显式 colorRole 一律胜出（含 SURFACE 这一弱色角色）→ [OpenUiStyleMapper.color] 映射色，
 * 未声明 → onSurfaceVariant。字阶 = CAPTION 12/18（v16 起卡内外同阶）；[micro] = true 时改用 MICRO 11/16
 * （StatRow 标签 / 图表轴标签与图例，§2 第七级）。读 [LocalOpenUiInCard] 而非假定恒在卡内（渲染层不依赖该前提）。
 * [maxLines] / [overflow] 缺省同 Text（不限行、Clip），StatRow 标签传单行省略号。
 */
@Composable
internal fun OpenUiSecondaryCaptionText(
    text: String,
    modifier: Modifier = Modifier,
    colorRole: OpenUiColorRole? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    micro: Boolean = false,
) {
    val secondary = OpenUiCardTokens.isSecondaryCaption(
        inCard = LocalOpenUiInCard.current,
        role = OpenUiTextRole.CAPTION,
        colorRole = colorRole,
    )
    Text(
        text = text,
        style = if (micro) OpenUiCardTokens.microStyle() else OpenUiCardTokens.textStyle(OpenUiTextRole.CAPTION),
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

/**
 * 图表标题唯一渲染入口（v16 §3.1，Bar / Pie / Line / Area 等全图表共用；ChartGrid 内经
 * [LocalOpenUiChartCompact] 降档）：ChartGrid 内 → MICRO 11 次级色；卡内独立图表 → SUBHEAD 14 SemiBold
 * `onSurface`（分区标题档）；卡外 → CAPTION 12 onSurfaceVariant。
 */
@Composable
internal fun OpenUiChartHeading(text: String, modifier: Modifier = Modifier) {
    val compact = LocalOpenUiChartCompact.current
    val inCard = LocalOpenUiInCard.current
    when {
        compact -> OpenUiSecondaryCaptionText(text, modifier, micro = true)
        inCard -> Text(
            text = text,
            style = OpenUiCardTokens.textStyle(OpenUiTextRole.SUBHEAD),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = modifier,
        )
        else -> Text(
            text = text,
            style = OpenUiCardTokens.textStyle(OpenUiTextRole.CAPTION),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier,
        )
    }
}
