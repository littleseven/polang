import SwiftUI
import MarkdownUI

// MARK: - OpenUI 卡内皮肤（设计语言 OPENUI_CARD_DESIGN_LANGUAGE.md v16「克制的深色」，§1.2 / §2 / §3.1 / §5）

// MARK: - 卡内上下文（§2.1：Android LocalOpenUiInCard / OpenUiInCardScope 的 SwiftUI 等价）

private struct OpenUiInCardKey: EnvironmentKey {
    static let defaultValue = false
}

extension EnvironmentValues {
    /// 「画在 OpenUI 卡表面上」：Card 分支对子级 provide true；Modal 弹窗内容显式 provide false。
    /// 读到 true 时切换卡内 Markdown 字阶（= BODY 14/22）与次级色（onSurface × 0.62；v16 起 CAPTION 字阶不再升档）。
    var openUiInCard: Bool {
        get { self[OpenUiInCardKey.self] }
        set { self[OpenUiInCardKey.self] = newValue }
    }
}

private struct OpenUiChartCompactKey: EnvironmentKey {
    static let defaultValue = false
}

extension EnvironmentValues {
    /// 「图表画在 ChartGrid 里」（§3.1）：ChartGrid 对子级 provide true，其内图表标题降为 MICRO 11 次级色。
    var openUiChartCompact: Bool {
        get { self[OpenUiChartCompactKey.self] }
        set { self[OpenUiChartCompactKey.self] = newValue }
    }
}

/// 卡内上下文作用域：`inCard: true` = 卡面（Card 子级 / 直渲 Card children 的宿主），`false` = 显式脱离（Modal）。
struct OpenUiInCardScope<Content: View>: View {
    var inCard: Bool = true
    @ViewBuilder let content: () -> Content

    var body: some View {
        content()
            .environment(\.openUiInCard, inCard)
    }
}

/// 仅在卡内提供 true，非卡内不改写继承值（Card 内嵌 Column 的子级仍须保持卡内上下文）。
struct OpenUiInCardIfModifier: ViewModifier {
    let inCard: Bool

    func body(content: Content) -> some View {
        if inCard {
            content.environment(\.openUiInCard, true)
        } else {
            content
        }
    }
}

extension OpenUiTokens {
    /// 次级文字色：卡内 onSurface × 0.62（v14），卡外 onSurfaceVariant（iOS secondaryLabel）。
    static func secondaryText(inCard: Bool, scheme: SchemeColors) -> Color {
        inCard ? scheme.onSurface.opacity(secondaryTextAlpha) : Color(.secondaryLabel)
    }
}

// MARK: - 卡内 CAPTION 唯一执行点（§2.1）

/// 卡内说明文字唯一渲染入口：role = CAPTION 且未声明 colorRole → 卡内 Caption 12/18 + onSurface × 0.62（v16 字阶不再升档，
/// 卡外 12/18 + secondaryLabel）；显式 colorRole（含 SURFACE）→ 颜色按原映射不改。`micro` = true 改 MICRO 11/16
/// （StatRow 标签 / 图表轴标签与图例）。Text CAPTION / CardHeader·InlineHeader 副题 / Label / 小号 TextContent /
/// 卡不可用兜底文案全部经它，新组件勿再手写「字阶 + 颜色」二选一。
struct OpenUiSecondaryCaptionText: View {
    let text: String
    var colorRole: String? = nil
    var maxLines: Int? = nil
    var micro: Bool = false

    @Environment(\.openUiInCard) private var inCard
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let secondary = OpenUiTokens.isSecondaryCaption(role: "CAPTION", colorRole: colorRole)
        let scale = micro ? OpenUiTokens.microScale : OpenUiTokens.captionScale(inCard: false)
        Text(text)
            .font(OpenUiTokens.font(size: scale.size))
            .lineSpacing(scale.lineHeight - scale.size)
            .foregroundColor(secondary
                             ? OpenUiTokens.secondaryText(inCard: inCard, scheme: appScheme(colorScheme))
                             : secondaryFallbackColor)
            .fixedSize(horizontal: false, vertical: true)
            .lineLimit(maxLines)
    }

    /// 未命中次级规则：显式 colorRole → 映射色；未声明 → 弱色（Android onSurfaceVariant 同径）。
    private var secondaryFallbackColor: Color {
        if let colorRole { return OpenUiTokens.colorRole(colorRole, scheme: appScheme(colorScheme)) }
        return Color(.secondaryLabel)
    }
}

/// 图表标题唯一渲染入口（§3.1，Bar / Pie / Line / Area 等全图表共用）：ChartGrid 内 → MICRO 11 次级色；
/// 卡内独立图表 → SUBHEAD 14 SemiBold onSurface（分区标题档）；卡外 → CAPTION 12 弱色。
struct OpenUiChartHeading: View {
    let text: String

    @Environment(\.openUiInCard) private var inCard
    @Environment(\.openUiChartCompact) private var compact
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        if compact {
            OpenUiSecondaryCaptionText(text: text, micro: true)
        } else {
            Text(text)
                .font(OpenUiTokens.chartTitleFont(compact: false, inCard: inCard))
                .lineSpacing(OpenUiTokens.chartTitleLineSpacing(compact: false, inCard: inCard))
                .foregroundColor(inCard ? appScheme(colorScheme).onSurface : Color(.secondaryLabel))
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}

// MARK: - Callout / TextCallout 共用左导轨表面（§5）

/// Callout tone（INFO/SUCCESS/WARNING/ERROR/NEUTRAL；TextCallout variant 小写同映射：danger→error、warn→warning、缺省 neutral）。
enum OpenUiCalloutTone {
    case info, success, warning, error, neutral

    init(_ raw: String?) {
        switch raw?.lowercased() {
        case "info": self = .info
        case "success": self = .success
        case "warning", "warn": self = .warning
        case "error", "danger": self = .error
        default: self = .neutral
        }
    }

    var systemImage: String {
        switch self {
        case .info, .neutral: return "info.circle"
        case .success: return "checkmark.circle"
        case .warning: return "exclamationmark.triangle"
        case .error: return "exclamationmark.circle"
        }
    }

    /// 语义色只用 StatusColor 四色；NEUTRAL → 卡内次级色。
    func color(inCard: Bool, scheme: SchemeColors) -> Color {
        switch self {
        case .info: return StatusColor.info
        case .success: return StatusColor.success
        case .warning: return StatusColor.warning
        case .error: return StatusColor.error
        case .neutral: return OpenUiTokens.secondaryText(inCard: inCard, scheme: scheme)
        }
    }
}

/// 左导轨提示块（v16 对帧 pattern-album-stats）：`surfaceVariant` 底 + 圆角 12 裁切 + 左缘 3pt 语义色竖条通高；
/// 内容内边距横 14 / 纵 12；有标题 = 标题行（18pt 语义色图标 + SUBHEAD 14 SemiBold onSurface，间距 6），其下 6pt 接正文
/// Caption 12 次级色通栏；无标题 = 图标与正文同行顶对齐（间距 8）；无标题且正文空白 → 整件不渲染。动作行为 P2 未实现。
struct OpenUiCalloutSurface: View {
    let title: String?
    /// 正文（避开 View.body 命名）
    let bodyText: String
    let tone: OpenUiCalloutTone

    @Environment(\.openUiInCard) private var inCard
    @Environment(\.colorScheme) private var colorScheme

    private var hasTitle: Bool { !(title ?? "").isEmpty }

    var body: some View {
        if !hasTitle && bodyText.isEmpty {
            EmptyView()
        } else {
            let scheme = appScheme(colorScheme)
            let tint = tone.color(inCard: inCard, scheme: scheme)
            HStack(alignment: .top, spacing: 0) {
                Rectangle()
                    .fill(tint)
                    .frame(width: OpenUiTokens.calloutRailWidth)
                    .accessibilityHidden(true)
                Group {
                    if hasTitle {
                        VStack(alignment: .leading, spacing: OpenUiTokens.calloutBodyGap) {
                            HStack(alignment: .center, spacing: OpenUiTokens.calloutTitleGap) {
                                calloutIcon(tint)
                                Text(title ?? "")
                                    .font(OpenUiTokens.font(size: OpenUiCardTokens.subheadFontSize, weight: .semibold))
                                    .foregroundColor(scheme.onSurface)
                                    .fixedSize(horizontal: false, vertical: true)
                            }
                            calloutBody(scheme)
                        }
                    } else {
                        HStack(alignment: .top, spacing: OpenUiTokens.calloutNoTitleGap) {
                            calloutIcon(tint)
                            calloutBody(scheme)
                        }
                    }
                }
                .padding(.horizontal, OpenUiTokens.calloutContentPaddingH)
                .padding(.vertical, OpenUiTokens.calloutContentPaddingV)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .fixedSize(horizontal: false, vertical: true)
            .background(scheme.surfaceVariant)
            .clipShape(RoundedRectangle(cornerRadius: OpenUiTokens.calloutCornerRadius, style: .continuous))
        }
    }

    private func calloutIcon(_ tint: Color) -> some View {
        Image(systemName: tone.systemImage)
            .font(OpenUiTokens.font(size: OpenUiTokens.calloutIconSize))
            .foregroundColor(tint)
            .frame(width: OpenUiTokens.calloutIconSize, height: OpenUiTokens.calloutIconSize)
            .accessibilityHidden(true)
    }

    private func calloutBody(_ scheme: SchemeColors) -> some View {
        let scale = OpenUiTokens.captionScale(inCard: false)
        return Text(bodyText)
            .font(OpenUiTokens.font(size: scale.size))
            .lineSpacing(scale.lineHeight - scale.size)
            .foregroundColor(OpenUiTokens.secondaryText(inCard: true, scheme: scheme))
            .fixedSize(horizontal: false, vertical: true)
    }
}

// MARK: - 卡内 Markdown（§2：卡内正文 = BODY 14/22；卡外沿用 ChatView MarkdownText 16/24）

extension Theme {
    /// 自 `.polangChat` 派生，只覆盖正文基准字号与段落行距——标题/代码/表格等相对字阶随基准缩放。
    static func openUiInCard(text: Color, link: Color) -> Theme {
        let scale = OpenUiTokens.markdownScale(inCard: true)
        return polangChat(text: text, link: link)
            .text {
                ForegroundColor(text)
                FontSize(scale.size)
            }
            .paragraph { configuration in
                configuration.label
                    .fixedSize(horizontal: false, vertical: true)
                    .relativeLineSpacing(.em((scale.lineHeight - scale.size) / scale.size))
                    .markdownMargin(top: .em(0), bottom: .em(0.5))
            }
    }
}

/// 卡内 Markdown 正文：解析 gating 与 ChatView.MarkdownText 同口径（≤1500 字同步，超阈异步 + 80ms 防抖）。
struct OpenUiInCardMarkdown: View {
    let text: String

    private static let syncLimit = 1500
    private static let debounceNs: UInt64 = 80_000_000

    @Environment(\.colorScheme) private var colorScheme
    @State private var asyncContent: MarkdownContent? = nil

    var body: some View {
        let scheme = appScheme(colorScheme)
        let theme = Theme.openUiInCard(text: scheme.onSurface, link: scheme.primary)
        if text.count <= Self.syncLimit {
            Markdown(MarkdownContent(text))
                .markdownTheme(theme)
        } else {
            Group {
                if let asyncContent {
                    Markdown(asyncContent)
                        .markdownTheme(theme)
                } else {
                    Text(text)
                        .font(OpenUiTokens.font(size: OpenUiTokens.markdownScale(inCard: true).size))
                }
            }
            .task(id: text) {
                try? await Task.sleep(nanoseconds: Self.debounceNs)
                guard !Task.isCancelled else { return }
                asyncContent = MarkdownContent(text)
            }
        }
    }
}
