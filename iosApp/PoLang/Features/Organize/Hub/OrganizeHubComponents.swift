import SwiftUI
import UIKit

// MARK: - 整理首页 v3 共享组件（organize.yaml §2 各区块复用件）
// 卡底 / 区块头 / 行分隔 / 异步缩略图 / Flow 布局 / 类目图标块 / 页面级字阶与派生色。
// 颜色全部派生自 scheme 语义色 + OrganizeHubTokens 定值 alpha，不引入新 token。

extension SchemeColors {
    /// 卡内说明文字：onSurface × 0.62（spec §2 secondary_text）
    var organizeSecondaryText: Color { onSurface.opacity(OrganizeHubTokens.secondaryTextAlpha) }
    /// 进度轨道：onSurface × 0.12
    var organizeProgressTrack: Color { onSurface.opacity(OrganizeHubTokens.progressTrackAlpha) }
    /// 行尾 chevron / CANCELLED 状态点：onSurface × 0.45
    var organizeChevron: Color { onSurface.opacity(OrganizeHubTokens.chevronAlpha) }
}

/// spec §2 字阶：caption 13 / item title 15 SemiBold / section title 17 SemiBold / Hero 36 Bold。
enum OrganizeHubFont {
    static let caption = Font.system(size: OrganizeHubTokens.captionSize)
    static let captionSemibold = Font.system(size: OrganizeHubTokens.captionSize, weight: .semibold)
    static let itemTitle = Font.system(size: OrganizeHubTokens.itemTitleSize, weight: .semibold)
    static let sectionTitle = Font.system(size: OrganizeHubTokens.sectionTitleSize, weight: .semibold)
    static let heroNumber = Font.system(size: OrganizeHubTokens.heroNumberSize, weight: .bold)
}

// MARK: - 卡底 / 分隔

/// OrganizeHubCard：surfaceContainer 底 + 圆角 16（spec §2 card）。
struct OrganizeHubCardBackground: ViewModifier {
    @Environment(\.colorScheme) private var cs

    func body(content: Content) -> some View {
        content
            .background(appScheme(cs).surfaceContainer)
            .clipShape(AppShapes.lg)
    }
}

extension View {
    func organizeHubCard() -> some View { modifier(OrganizeHubCardBackground()) }
}

/// 行分隔线 1dp outlineVariant（spec §2 suggestions.card.row_divider / recent.card.row_divider）。
struct OrganizeRowDivider: View {
    @Environment(\.colorScheme) private var cs

    var body: some View {
        Rectangle()
            .fill(appScheme(cs).outlineVariant)
            .frame(height: 1)
    }
}

// MARK: - 区块头

/// 区块头：标题 + 右侧动作文字（caption primary，如「全部类目 ›」「任务中心 ›」）。
struct OrganizeSectionHeader: View {
    let titleKey: String
    var actionKey: String? = nil
    var action: (() -> Void)? = nil
    @Environment(\.colorScheme) private var cs

    var body: some View {
        let s = appScheme(cs)
        HStack(alignment: .firstTextBaseline) {
            Text(L(titleKey))
                .font(OrganizeHubFont.sectionTitle)
                .foregroundColor(s.onSurface)
            Spacer()
            if let actionKey, let action {
                Button(action: action) {
                    Text(L(actionKey))
                        .font(OrganizeHubFont.caption)
                        .foregroundColor(s.primary)
                        .lineLimit(1)
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("organize_hub_action_\(actionKey)")
            }
        }
    }
}

// MARK: - 异步缩略图

/// 缩略图（Coil size 360 / crossfade false 的 iOS 等效：3x targetSize、无渐变；
/// placeholder surfaceVariant）。[PRIVACY] ThumbnailLoader 内 isNetworkAccessAllowed=false。
struct OrganizeHubThumb: View {
    let uri: String
    let size: CGSize
    let cornerRadius: CGFloat
    @State private var image: UIImage?
    @Environment(\.colorScheme) private var cs

    var body: some View {
        Group {
            if let image {
                Image(uiImage: image).resizable().scaledToFill()
            } else {
                Rectangle().fill(appScheme(cs).surfaceVariant)
            }
        }
        .frame(width: size.width, height: size.height)
        .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
        .task(id: uri) {
            image = await ThumbnailLoader.shared.thumbnail(
                for: uri, size: CGSize(width: size.width * 3, height: size.height * 3))
        }
    }
}

/// 通栏封面（瓷贴顶图：固定高、宽撑满、crop 裁切；nil uri 或未解码 → surfaceVariant 占位）。
struct OrganizeTileCoverImage: View {
    let uri: String?
    let height: CGFloat
    @State private var image: UIImage?
    @Environment(\.colorScheme) private var cs

    var body: some View {
        ZStack {
            Rectangle().fill(appScheme(cs).surfaceVariant)
            if let image {
                Image(uiImage: image).resizable().scaledToFill()
            }
        }
        .frame(height: height)
        .frame(maxWidth: .infinity)
        .clipped()
        .task(id: uri) {
            guard let uri else {
                image = nil
                return
            }
            // 封面宽度随屏宽变化，取 2x 常见宽度上限（~ 400pt）足够清晰
            image = await ThumbnailLoader.shared.thumbnail(for: uri, size: CGSize(width: 800, height: 320))
        }
    }
}

// MARK: - Flow 布局（对齐 Compose FlowRow：按整体单元折行，子项绝不逐字竖排）

struct OrganizeFlowLayout: Layout {
    let hSpacing: CGFloat
    let vSpacing: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? .infinity
        var x: CGFloat = 0
        var y: CGFloat = 0
        var rowHeight: CGFloat = 0
        for subview in subviews {
            let size = subview.sizeThatFits(.unspecified)
            if x > 0, x + size.width > width {
                x = 0
                y += rowHeight + vSpacing
                rowHeight = 0
            }
            x += size.width + hSpacing
            rowHeight = max(rowHeight, size.height)
        }
        return CGSize(width: proposal.width ?? (x > 0 ? x - hSpacing : 0), height: y + rowHeight)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var x = bounds.minX
        var y = bounds.minY
        var rowHeight: CGFloat = 0
        for subview in subviews {
            let size = subview.sizeThatFits(.unspecified)
            if x > bounds.minX, x + size.width > bounds.maxX {
                x = bounds.minX
                y += rowHeight + vSpacing
                rowHeight = 0
            }
            subview.place(at: CGPoint(x: x, y: y), proposal: ProposedViewSize(size))
            x += size.width + hSpacing
            rowHeight = max(rowHeight, size.height)
        }
    }
}

// MARK: - 类目图标块（spec §2b category_card.row1_title.icon_block / 瓷贴 NEEDS_SCAN 灰底封面）

/// 灰底（surfaceVariant）+ 类目图标；size = 块边长，iconSize = 图标字号。
struct OrganizeCategoryIconBlock: View {
    let category: OrganizeCategory
    let size: CGFloat
    let iconSize: CGFloat
    var cornerRadius: CGFloat = AppRadius.button
    @Environment(\.colorScheme) private var cs

    var body: some View {
        let s = appScheme(cs)
        ZStack {
            RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                .fill(s.surfaceVariant)
            Image(systemName: organizeCategoryIconName(category))
                .font(.system(size: iconSize))
                .foregroundColor(s.onSurfaceVariant)
        }
        .frame(width: size, height: size)
    }
}
