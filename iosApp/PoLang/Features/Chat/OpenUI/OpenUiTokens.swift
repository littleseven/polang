import SwiftUI

/// 字号 / 行高对（v14 卡内外字阶切换的可测纯值）。
struct OpenUiTypeScale: Equatable {
    let size: CGFloat
    let lineHeight: CGFloat

    var font: Font { .system(size: size) }
}

// MARK: - OpenUI 卡内视觉 token（对齐 androidApp OpenUiCardTokens，PARITY 双端同刻度）

/// 字阶 / 间距阶梯 / 图表色板 / 分隔线 / 圆角 / tone 色板 / 图标 SF Symbols 映射。
/// 视觉细节 SSOT = Android 定稿 tokens；iOS 侧为镜像常量（与 ChatBubbleTokens 同层，不进
/// design-tokens.json 生成物——OpenUI 渲染器专属样式面，双端各自收口）。
enum OpenUiTokens {

    // ── 字阶（HEADLINE 20/Bold、SUBHEAD 15/SemiBold、BODY 14、CAPTION 12、DISPLAY 32 Bold tnum） ──

    static func font(role: String?) -> Font {
        switch role {
        case "HEADLINE": return .system(size: 20, weight: .bold)
        case "SUBHEAD": return .system(size: 15, weight: .semibold)
        case "CAPTION": return .system(size: 12)
        case "DISPLAY": return .system(size: 32, weight: .bold).monospacedDigit()
        default: return .system(size: 14)
        }
    }

    static func lineHeight(role: String?) -> CGFloat {
        switch role {
        case "HEADLINE": return 26
        case "SUBHEAD": return 21
        case "CAPTION": return 16
        case "DISPLAY": return 38
        default: return 20
        }
    }

    // ── 间距阶梯（七档 t-shirt scale + legacy 别名，8pt 网格） ──

    static func spacing(_ raw: String?) -> CGFloat {
        switch raw {
        case "none": return 0
        case "xs", "COMPACT": return 4
        case "s": return 8
        case "l", "COMFORTABLE": return 16
        case "xl": return 24
        case "2xl": return 32
        default: return 12 // m / STANDARD / 缺省 / 未知
        }
    }

    // ── 细节 token ──

    static let dividerAlpha: Double = 0.08
    static let imageCornerRadius: CGFloat = 12
    static let barCornerRadius: CGFloat = 4
    static let barTrackAlpha: Double = 0.06
    static let pieRingWidth: CGFloat = 26
    static let photoGridGap: CGFloat = 2
    static let photoGridCornerRadius: CGFloat = 12
    static let avatarRowSize: CGFloat = 56
    static let timelineThumbSize: CGFloat = 48
    static let listLeadingImageSize: CGFloat = 48

    // ── v14 卡内皮肤 token（设计语言 OPENUI_CARD_DESIGN_LANGUAGE.md §2 / §3.1 / §5，Android OpenUiCardTokens 镜像） ──

    static let cardPadding: CGFloat = 16
    /// 分区起头（SUBHEAD 字阶 Text / 图表 / Table）前距升到至少 16。
    static let sectionMinGap: CGFloat = 16
    /// 卡内次级文字 = onSurface × 0.62（onSurfaceVariant 落在 surfaceContainer 卡底仅 3.49:1 读不清）。
    static let secondaryTextAlpha: Double = 0.62
    static let calloutCornerRadius: CGFloat = 12
    static let calloutRailWidth: CGFloat = 3
    static let calloutIconSize: CGFloat = 18
    static let calloutTitleGap: CGFloat = 6
    static let calloutBodyGap: CGFloat = 4
    static let calloutNoTitleGap: CGFloat = 8
    static let calloutBodyAlpha: Double = 0.8
    static let progressHeight: CGFloat = 6
    static let progressCornerRadius: CGFloat = 3
    static let progressTrackAlpha: Double = 0.12
    static let statValueLineHeight: CGFloat = 34
    static let statAutoSizeMin: CGFloat = 20
    static let statAutoSizeStep: CGFloat = 2
    static let statDividerHeight: CGFloat = 36
    static let statDividerThickness: CGFloat = 1
    static let statCellPaddingH: CGFloat = 8
    static let statVerticalPadding: CGFloat = 2
    static let statLabelGap: CGFloat = 2
    static let barPlotHeight: CGFloat = 72
    static let barLabelHeight: CGFloat = A2uiCardTokens.barLabelHeight
    static let barGap: CGFloat = A2uiCardTokens.barGap
    static let barUnselectedAlpha: Double = A2uiCardTokens.barUnselectedAlpha
    /// 轴标签定宽（单行不折行）；首尾按越界量向图表内收。
    static let barLabelWidth: CGFloat = 68
    /// 标签抽稀：桶数 > 12 时按 ceil(count / 8) 间隔抽稀（A2UI 时代沿用规则），选中桶与末桶恒显示。
    static let barLabelThinThreshold = 12
    static let barLabelTargetCount = 8

    // ── v14 字阶 / 规则纯函数 ──

    /// StatRow / StatItem 数字 28 Bold tnum（不再走 DISPLAY 32）。
    static func statValueScale() -> OpenUiTypeScale {
        OpenUiTypeScale(size: 28, lineHeight: statValueLineHeight)
    }

    /// CAPTION 字阶：卡外 12/16，卡内 13/17（§2.1）。
    static func captionScale(inCard: Bool) -> OpenUiTypeScale {
        inCard ? OpenUiTypeScale(size: 13, lineHeight: 17) : OpenUiTypeScale(size: 12, lineHeight: 16)
    }

    /// Markdown 正文字阶：卡外 16/24，卡内 15/22（§2）。
    static func markdownScale(inCard: Bool) -> OpenUiTypeScale {
        inCard ? OpenUiTypeScale(size: 15, lineHeight: 22) : OpenUiTypeScale(size: 16, lineHeight: 24)
    }

    /// 卡内 CAPTION 升档规则只命中「role = CAPTION 且未声明 colorRole」；ON_SURFACE 是 colorRole 缺省值 = 未声明。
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

    /// 图表 6 色相离散色板（蓝/橙/绿/紫/红/青，Material 300 系 tone——深底可读）。
    static let chartPalette: [Color] = [
        Color(red: 0x64 / 255, green: 0xB5 / 255, blue: 0xF6 / 255),
        Color(red: 0xFF / 255, green: 0xB7 / 255, blue: 0x4D / 255),
        Color(red: 0x81 / 255, green: 0xC7 / 255, blue: 0x84 / 255),
        Color(red: 0xBA / 255, green: 0x68 / 255, blue: 0xC8 / 255),
        Color(red: 0xE5 / 255, green: 0x73 / 255, blue: 0x73 / 255),
        Color(red: 0x4D / 255, green: 0xD0 / 255, blue: 0xE1 / 255),
    ]
    static var chartSingleSeries: Color { chartPalette[0] }

    // ── tone / variant 色板（Tag/Callout/TextCallout 等语义容器色） ──

    struct ToneColors { let fg: Color; let bg: Color }

    /// 语义 tone（统一收小写官方五档 + Callout 大写五档同色板）。
    static func tone(_ raw: String?) -> ToneColors {
        switch raw?.lowercased() {
        case "info":
            return ToneColors(fg: Color(red: 0x1B / 255, green: 0x6C / 255, blue: 0xE8 / 255),
                              bg: Color(red: 0x64 / 255, green: 0xB5 / 255, blue: 0xF6 / 255).opacity(0.18))
        case "success":
            return ToneColors(fg: Color(red: 0x2E / 255, green: 0x7D / 255, blue: 0x4F / 255),
                              bg: Color(red: 0x81 / 255, green: 0xC7 / 255, blue: 0x84 / 255).opacity(0.18))
        case "warning", "warn":
            return ToneColors(fg: Color(red: 0xB2 / 255, green: 0x6A / 255, blue: 0x00 / 255),
                              bg: Color(red: 0xFF / 255, green: 0xB7 / 255, blue: 0x4D / 255).opacity(0.20))
        case "error", "danger":
            return ToneColors(fg: Color(red: 0xC6 / 255, green: 0x28 / 255, blue: 0x28 / 255),
                              bg: Color(red: 0xEF / 255, green: 0x9A / 255, blue: 0x9A / 255).opacity(0.20))
        default: // neutral / NEUTRAL / 缺省
            return ToneColors(fg: Color(.label).opacity(0.75),
                              bg: Color(.secondarySystemBackground))
        }
    }

    /// colorRole（Text/Icon 语义色板：PRIMARY/SURFACE/ERROR/ON_SURFACE）。
    static func colorRole(_ raw: String?) -> Color {
        switch raw {
        case "PRIMARY": return .accentColor
        case "SURFACE": return Color(.secondarySystemBackground)
        case "ERROR": return .red
        default: return Color(.label)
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
