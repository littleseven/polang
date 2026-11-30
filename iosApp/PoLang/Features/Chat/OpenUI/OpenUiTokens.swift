import SwiftUI

/// 字号 / 行高对（v14 卡内外字阶切换的可测纯值）。
struct OpenUiTypeScale: Equatable {
    let size: CGFloat
    let lineHeight: CGFloat

    var font: Font { OpenUiTokens.font(size: size) }
}

// MARK: - OpenUI 卡内视觉 token（对齐 androidApp OpenUiCardTokens，PARITY 双端同刻度）

/// 字阶 / 间距阶梯 / 图表色板 / 分隔线 / 圆角 / tone 色板 / 图标 SF Symbols 映射。
/// 原始视觉值 SSOT = design-tokens.json 的 openUiCard 组，双端 OpenUiCardTokens 由 codegen 生成；
/// 本文件只保留 OpenUI 语义角色到 SwiftUI 的映射。
enum OpenUiTokens {

    static func scaledUIFont(size: CGFloat, weight: UIFont.Weight = .regular,
                             category: UIContentSizeCategory? = nil) -> UIFont {
        let base = UIFont.systemFont(ofSize: size, weight: weight)
        if let category {
            let traits = UITraitCollection(preferredContentSizeCategory: category)
            return UIFontMetrics.default.scaledFont(for: base, compatibleWith: traits)
        }
        return UIFontMetrics.default.scaledFont(for: base)
    }

    static func font(size: CGFloat, weight: Font.Weight = .regular, design: Font.Design = .default) -> Font {
        let uiWeight: UIFont.Weight = switch weight {
        case .ultraLight: .ultraLight
        case .thin: .thin
        case .light: .light
        case .medium: .medium
        case .semibold: .semibold
        case .bold: .bold
        case .heavy: .heavy
        case .black: .black
        default: .regular
        }
        let base = design == .monospaced
            ? UIFont.monospacedSystemFont(ofSize: size, weight: uiWeight)
            : UIFont.systemFont(ofSize: size, weight: uiWeight)
        return Font(UIFontMetrics.default.scaledFont(for: base))
    }

    // ── 字阶（v16 七级，§2：HEADLINE 17/SemiBold、SUBHEAD 14/SemiBold、BODY 14/22、CAPTION 12/18、DISPLAY 28 Bold tnum；
    //    MICRO 11/16 与 Banner 标题 20/28 为组件内建档，不是 LLM 可选 role） ──

    static func font(role: String?) -> Font {
        switch role {
        case "HEADLINE": return OpenUiTokens.font(size: OpenUiCardTokens.headlineFontSize, weight: .semibold)
        case "SUBHEAD": return OpenUiTokens.font(size: OpenUiCardTokens.subheadFontSize, weight: .semibold)
        case "CAPTION": return OpenUiTokens.font(size: OpenUiCardTokens.captionFontSize)
        case "DISPLAY": return OpenUiTokens.font(size: OpenUiCardTokens.displayFontSize, weight: .bold).monospacedDigit()
        default: return OpenUiTokens.font(size: OpenUiCardTokens.bodyFontSize)
        }
    }

    static func lineHeight(role: String?) -> CGFloat {
        switch role {
        case "HEADLINE": return OpenUiCardTokens.headlineLineHeight
        case "SUBHEAD": return OpenUiCardTokens.subheadLineHeight
        case "CAPTION": return OpenUiCardTokens.captionLineHeight
        case "DISPLAY": return OpenUiCardTokens.displayLineHeight
        default: return OpenUiCardTokens.bodyLineHeight
        }
    }

    // ── 间距阶梯（七档 t-shirt scale + legacy 别名，8pt 网格） ──

    static func spacing(_ raw: String?) -> CGFloat {
        switch raw {
        case "none": return 0
        case "xs", "COMPACT": return Spacing.xs
        case "s": return Spacing.sm
        case "l", "COMFORTABLE": return Spacing.lg
        case "xl": return Spacing.xl
        case "2xl": return Spacing.xxl
        default: return Spacing.md // m / STANDARD / 缺省 / 未知
        }
    }

    /// MICRO 11/16：图表轴标签 / 图例、StatRow 标签、Tag 文字、输入框标签（§2 第七级）。
    static let microScale = OpenUiTypeScale(size: OpenUiCardTokens.microFontSize, lineHeight: OpenUiCardTokens.microLineHeight)
    /// Banner 通栏题图标题 20/28 SemiBold（模块标题档）。
    static let bannerTitleScale = OpenUiTypeScale(size: OpenUiCardTokens.bannerTitleFontSize, lineHeight: OpenUiCardTokens.bannerTitleLineHeight)

    /// 图表标题字阶（§3.1 唯一口径）：ChartGrid 内 → MICRO；卡内独立图表 → SUBHEAD 14 SemiBold；卡外 → CAPTION 12。
    static func chartTitleFont(compact: Bool, inCard: Bool) -> Font {
        switch true {
        case compact: return OpenUiTokens.font(size: microScale.size)
        case inCard: return OpenUiTokens.font(size: OpenUiCardTokens.subheadFontSize, weight: .semibold)
        default: return OpenUiTokens.font(size: OpenUiCardTokens.captionFontSize)
        }
    }

    static func chartTitleLineSpacing(compact: Bool, inCard: Bool) -> CGFloat {
        let scale: OpenUiTypeScale = compact ? microScale
            : (inCard ? OpenUiTypeScale(size: OpenUiCardTokens.subheadFontSize, lineHeight: OpenUiCardTokens.subheadLineHeight)
                      : OpenUiTypeScale(size: OpenUiCardTokens.captionFontSize, lineHeight: OpenUiCardTokens.captionLineHeight))
        return scale.lineHeight - scale.size
    }

    // ── 细节 token（v16 §1.2 / §5） ──

    /// hairline 分隔线厚度 1（颜色由渲染侧取 scheme.outlineVariant）。
    static let dividerThickness: CGFloat = OpenUiCardTokens.dividerThickness
    /// Tabs 分段控件：S2 容器 + hairline + 圆角 10 + 内边距 3 / 块间 2；选中块 S3 surfaceHigh 提亮。
    static let tabsContainerPadding: CGFloat = OpenUiCardTokens.tabsContainerPadding
    static let tabsItemGap: CGFloat = OpenUiCardTokens.tabsItemGap
    static let tabsItemPaddingH: CGFloat = Spacing.md
    static let tabsItemPaddingV: CGFloat = OpenUiCardTokens.tabsItemPaddingV
    static let tabsCornerRadius: CGFloat = OpenUiCardTokens.tabsCornerRadius
    /// 控件圆角 8（Button / 输入框）。
    static let controlCornerRadius: CGFloat = OpenUiCardTokens.controlCornerRadius
    /// 列表行 / 追问行：S2 底 + hairline + 圆角 12。
    static let listRowCornerRadius: CGFloat = OpenUiCardTokens.listRowCornerRadius
    static let listRowPadding: CGFloat = OpenUiCardTokens.listRowPadding
    static let followupRowPaddingH: CGFloat = OpenUiCardTokens.followupRowPaddingH
    static let followupRowPaddingV: CGFloat = OpenUiCardTokens.followupRowPaddingV
    /// Tag 胶囊：内边距 10/6，soft 底 = 状态色 × 0.12。
    static let tagPaddingH: CGFloat = OpenUiCardTokens.tagPaddingH
    static let tagPaddingV: CGFloat = OpenUiCardTokens.tagPaddingV
    static let tagSoftAlpha: Double = OpenUiCardTokens.tagSoftAlpha
    static let imageCornerRadius: CGFloat = OpenUiCardTokens.imageCornerRadius
    static let barCornerRadius: CGFloat = OpenUiCardTokens.barCornerRadius
    static let barTrackAlpha: Double = OpenUiCardTokens.barTrackAlpha
    static let pieRingWidth: CGFloat = OpenUiCardTokens.pieRingWidth
    static let photoGridGap: CGFloat = OpenUiCardTokens.photoGridGap
    static let photoGridCornerRadius: CGFloat = OpenUiCardTokens.photoGridCornerRadius
    static let avatarRowSize: CGFloat = OpenUiCardTokens.avatarRowSize
    static let timelineThumbSize: CGFloat = OpenUiCardTokens.timelineThumbSize
    static let listLeadingImageSize: CGFloat = OpenUiCardTokens.listLeadingImageSize

    // ── v14 卡内皮肤 token（设计语言 OPENUI_CARD_DESIGN_LANGUAGE.md §2 / §3.1 / §5，Android OpenUiCardTokens 镜像） ──

    static let cardPadding: CGFloat = OpenUiCardTokens.cardPadding
    /// 分区起头（SUBHEAD 字阶 Text / 图表 / Table）前距升到至少 16。
    static let sectionMinGap: CGFloat = Spacing.lg
    /// 卡内次级文字 = onSurface × 0.62（onSurfaceVariant 落在 surfaceContainer 卡底仅 3.49:1 读不清）。
    static let secondaryTextAlpha: Double = OpenUiCardTokens.secondaryTextAlpha
    static let calloutCornerRadius: CGFloat = OpenUiCardTokens.calloutCornerRadius
    static let calloutRailWidth: CGFloat = OpenUiCardTokens.calloutRailWidth
    static let calloutIconSize: CGFloat = OpenUiCardTokens.calloutIconSize
    static let calloutTitleGap: CGFloat = OpenUiCardTokens.calloutIconTitleGap
    static let calloutBodyGap: CGFloat = OpenUiCardTokens.calloutBodyGap
    static let calloutNoTitleGap: CGFloat = OpenUiCardTokens.calloutNoTitleGap
    /// Callout 内容内边距：横 14 / 纵 12（v16 对帧 pattern-album-stats）。
    static let calloutContentPaddingH: CGFloat = OpenUiCardTokens.calloutContentPaddingH
    static let calloutContentPaddingV: CGFloat = OpenUiCardTokens.calloutContentPaddingV
    static let progressHeight: CGFloat = OpenUiCardTokens.progressHeight
    static let progressCornerRadius: CGFloat = OpenUiCardTokens.progressCornerRadius
    static let statValueLineHeight: CGFloat = OpenUiCardTokens.statValueLineHeight
    static let statAutoSizeMin: CGFloat = OpenUiCardTokens.statAutoSizeMin
    static let statAutoSizeStep: CGFloat = OpenUiCardTokens.statAutoSizeStep
    static let statDividerHeight: CGFloat = OpenUiCardTokens.statDividerHeight
    static let statDividerThickness: CGFloat = OpenUiCardTokens.statDividerThickness
    static let statCellPaddingH: CGFloat = OpenUiCardTokens.statCellPadding
    static let statVerticalPadding: CGFloat = OpenUiCardTokens.statRowVerticalPadding
    static let statLabelGap: CGFloat = OpenUiCardTokens.statLabelGap
    static let barPlotHeight: CGFloat = OpenUiCardTokens.barPlotHeight
    static let barLabelHeight: CGFloat = A2uiCardTokens.barLabelHeight
    static let barGap: CGFloat = A2uiCardTokens.barGap
    /// 有选中态时未选中柱透明度（v16：0.30）。
    static let barUnselectedAlpha: Double = OpenUiCardTokens.barUnselectedAlpha
    /// 轴标签定宽（单行不折行）；首尾按越界量向图表内收。
    static let barLabelWidth: CGFloat = OpenUiCardTokens.barLabelWidth
    /// 标签抽稀：桶数 > 12 时按 ceil(count / 8) 间隔抽稀（A2UI 时代沿用规则），选中桶与末桶恒显示。
    static let barLabelThinThreshold = OpenUiCardTokens.barLabelThinThreshold
    static let barLabelTargetCount = OpenUiCardTokens.barLabelTargetCount

    // ── 字阶 / 规则纯函数 ──

    /// StatRow / StatItem 数字 = DISPLAY 28 Bold tnum / 行高 36。
    static func statValueScale() -> OpenUiTypeScale {
        OpenUiTypeScale(size: OpenUiCardTokens.statValueFontSize, lineHeight: statValueLineHeight)
    }

    /// CAPTION 字阶 12/18（v16 七级归一：卡内外同阶，卡内只换次级色；`inCard` 仅为调用方签名保留）。
    static func captionScale(inCard: Bool) -> OpenUiTypeScale {
        OpenUiTypeScale(size: OpenUiCardTokens.captionFontSize, lineHeight: OpenUiCardTokens.captionLineHeight)
    }

    /// Markdown 正文字阶：卡外 16/24，卡内 = BODY 14/22（§2，v16 原 15/22 中间值退役）。
    static func markdownScale(inCard: Bool) -> OpenUiTypeScale {
        inCard
            ? OpenUiTypeScale(size: OpenUiCardTokens.bodyFontSize, lineHeight: OpenUiCardTokens.bodyLineHeight)
            : OpenUiTypeScale(size: OpenUiCardTokens.markdownFontSize, lineHeight: OpenUiCardTokens.markdownLineHeight)
    }

    /// 卡内 CAPTION 次级色规则只命中「role = CAPTION 且未声明 colorRole」；ON_SURFACE 是 colorRole 缺省值 = 未声明。
    static func isSecondaryCaption(role: String?, colorRole: String?) -> Bool {
        role == "CAPTION" && (colorRole == nil || colorRole == "ON_SURFACE")
    }

    /// 柱图选中态：selected 非空且命中某桶才算有选中（state 残留 / 预选写错 → 视同无选中，全部实色）。
    static func hasBarChartSelection(selected: String?, labels: [String]) -> Bool {
        guard let selected, !selected.isEmpty else { return false }
        return labels.contains(selected)
    }

    static func barChartLabelInterval(count: Int) -> Int {
        guard count > barLabelThinThreshold else { return 1 }
        return max(1, Int((Double(count) / Double(barLabelTargetCount)).rounded(.up)))
    }

    /// 实际抽稀间隔 = max(文档规则, 定宽标签在当前槽位宽下不重叠所需间隔)。
    static func barChartEffectiveLabelInterval(count: Int, slotWidth: CGFloat) -> Int {
        let documented = barChartLabelInterval(count: count)
        guard slotWidth > 0 else { return documented }
        return max(documented, Int((barLabelWidth / slotWidth).rounded(.up)), 1)
    }

    static func barChartVisibleLabelIndices(count: Int, interval: Int, selectedIndex: Int?) -> [Int] {
        guard count > 0 else { return [] }
        let step = max(1, interval)
        return (0..<count).filter { $0 % step == 0 || $0 == count - 1 || $0 == selectedIndex }
    }

    /// 首尾标签越界量：正值右移、负值左移、中间桶 0。
    static func barChartLabelEdgeInset(centerX: CGFloat, labelWidth: CGFloat, chartWidth: CGFloat) -> CGFloat {
        let half = labelWidth / 2
        let leftOverflow = half - centerX
        if leftOverflow > 0 { return leftOverflow }
        let rightOverflow = (centerX + half) - chartWidth
        if rightOverflow > 0 { return -rightOverflow }
        return 0
    }

    /// 分区起头判定：SUBHEAD 字阶的 Text / 图表族 / Table（CardHeader 不在此列）。
    static func isSectionStart(type: String, role: String?) -> Bool {
        if type == "Text" { return role == "SUBHEAD" }
        return sectionStartTypes.contains(type)
    }

    private static let sectionStartTypes: Set<String> = [
        "BarChart", "PieChart", "LineChart", "AreaChart", "HorizontalBarChart", "RadarChart",
        "RadialChart", "SingleStackedBarChart", "ScatterChart", "ChartGrid", "Table",
    ]

    static func sectionGap(base: CGFloat) -> CGFloat { max(base, sectionMinGap) }

    static func sectionTopPadding(base: CGFloat) -> CGFloat { max(0, sectionMinGap - base) }

    /// 图表 6 色相离散色板（v16 §1.1 主色优先：绿 primary / 琥珀 / 灰 = 正典帧环图三色，蓝 / 紫 / 青为 ≥4 系列保留）。
    static let chartPalette: [Color] = [
        OpenUiCardTokens.chartPrimary,
        OpenUiCardTokens.chartAmber,
        OpenUiCardTokens.chartGray,
        OpenUiCardTokens.chartBlue,
        OpenUiCardTokens.chartPurple,
        OpenUiCardTokens.chartCyan,
    ]
    static var chartSingleSeries: Color { chartPalette[0] }

    // ── tone / variant 色板（Tag/Callout/TextCallout 等语义容器色） ──

    struct ToneColors { let fg: Color; let bg: Color }

    /// 语义 tone（统一收小写官方五档 + Callout 大写五档同色板）。v16：状态色一律 soft 底（× [tagSoftAlpha]），
    /// neutral → S3 `surfaceHigh` 底 + `onSurfaceVariant`（样板「5 位人物」）。
    static func tone(_ raw: String?, scheme: SchemeColors) -> ToneColors {
        let alpha = tagSoftAlpha
        switch raw?.lowercased() {
        case "info":
            return ToneColors(fg: StatusColor.info, bg: StatusColor.info.opacity(alpha))
        case "success":
            return ToneColors(fg: StatusColor.success, bg: StatusColor.success.opacity(alpha))
        case "warning", "warn":
            return ToneColors(fg: StatusColor.warning, bg: StatusColor.warning.opacity(alpha))
        case "error", "danger":
            return ToneColors(fg: StatusColor.error, bg: StatusColor.error.opacity(alpha))
        default:
            return ToneColors(fg: scheme.onSurfaceVariant, bg: scheme.surfaceHigh)
        }
    }

    /// colorRole（Text/Icon 语义色板：PRIMARY/SURFACE/ERROR/ON_SURFACE）。
    static func colorRole(_ raw: String?, scheme: SchemeColors) -> Color {
        switch raw {
        case "PRIMARY": return scheme.primary
        case "SURFACE": return scheme.onSurfaceVariant
        case "ERROR": return scheme.error
        default: return scheme.onSurface
        }
    }

    // ── 图标名 → SF Symbols（59 枚举词表 OpenUiLibrary.iconNames 的 iOS 语义映射） ──

    static func systemImage(named name: String?) -> String {
        switch name {
        case "accountCircle": return "person.crop.circle"
        case "add": return "plus"
        case "arrowBack": return "chevron.left"
        case "arrowForward": return "chevron.right"
        case "attachFile": return "paperclip"
        case "calendarToday", "event": return "calendar"
        case "call": return "phone"
        case "camera": return "camera.fill"
        case "check": return "checkmark"
        case "close": return "xmark"
        case "delete": return "trash"
        case "download": return "arrow.down.circle"
        case "edit": return "pencil"
        case "error": return "exclamationmark.circle"
        case "fastForward": return "forward.fill"
        case "favorite": return "heart.fill"
        case "favoriteOff": return "heart"
        case "folder": return "folder"
        case "help": return "questionmark.circle"
        case "home": return "house"
        case "info": return "info.circle"
        case "locationOn": return "mappin"
        case "lock": return "lock"
        case "lockOpen": return "lock.open"
        case "mail": return "envelope"
        case "menu": return "line.3.horizontal"
        case "moreHoriz": return "ellipsis"
        case "moreVert": return "ellipsis"
        case "notifications": return "bell"
        case "notificationsOff": return "bell.slash"
        case "pause": return "pause.fill"
        case "payment": return "creditcard"
        case "person": return "person.fill"
        case "phone": return "phone.fill"
        case "photo": return "photo"
        case "play": return "play.fill"
        case "print": return "printer"
        case "refresh": return "arrow.clockwise"
        case "rewind": return "backward.fill"
        case "search": return "magnifyingglass"
        case "send": return "paperplane.fill"
        case "settings": return "gearshape"
        case "share": return "square.and.arrow.up"
        case "shoppingCart": return "cart"
        case "skipNext": return "forward.end.fill"
        case "skipPrevious": return "backward.end.fill"
        case "star": return "star.fill"
        case "starHalf": return "star.leadinghalf.filled"
        case "starOff": return "star"
        case "stop": return "stop.fill"
        case "upload": return "arrow.up.circle"
        case "visibility": return "eye"
        case "visibilityOff": return "eye.slash"
        case "volumeDown": return "speaker.wave.1"
        case "volumeMute", "volumeOff": return "speaker.slash"
        case "volumeUp": return "speaker.wave.3"
        case "warning": return "exclamationmark.triangle"
        default: return "circle"
        }
    }
}
