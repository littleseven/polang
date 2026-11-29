import SwiftUI

// MARK: - 类目卡 v3（竖向分行，organize.yaml §2b category_card；2026-09-07 布局重设计）
// 首页 v3 起不再在 hub 直出，承载于「全部类目页」（§2b）；卡片内容零改动。

/// 类目卡度量（spec §2b category_card 数值）。
private enum CategoryCardMetrics {
    static let iconBlockSize: CGFloat = 40        // row1_title.icon_block.size
    static let iconBlockRadius: CGFloat = 10      // icon_block.corner_radius
    static let iconSize: CGFloat = 22             // icon_block.icon_size
    static let thumbSize: CGFloat = 44            // row4_thumbs.size
    static let thumbSpacing: CGFloat = 6          // row4_thumbs.spacing
    static let badgeHSpacing: CGFloat = 12        // row3_badges.flow.horizontal_spacing
    static let badgeVSpacing: CGFloat = 4         // row3_badges.flow.vertical_spacing
    static let previewLimit = 4                   // row4_thumbs.count
}

struct OrganizeCategoryCardView: View {
    let card: CategoryBoard
    let onOpen: () -> Void
    let onNeedsScan: () -> Void
    @Environment(\.colorScheme) private var cs

    /// 🔴 DUPLICATES iOS 裁剪（spec §8 known_residuals.ios_duplicates_card_downgrade）：按 NEEDS_SCAN
    /// 引导卡口径渲染（不产 summary / 可展开配置 / 徽标计数），点击切扫描 Tab。
    /// T8 dedup 扫描器落地后移除此 override，恢复 board 原生 coverage/计数渲染。
    private var needsScan: Bool {
        card.category == .duplicates || card.coverage == .needsScan
    }

    var body: some View {
        Button {
            if needsScan { onNeedsScan() } else { onOpen() }
        } label: {
            content
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier(
            needsScan
                ? "organize_needs_scan_card_\(card.category.rawValue)"
                : "organize_category_card_\(card.category.rawValue)")
    }

    @ViewBuilder
    private var content: some View {
        let s = appScheme(cs)
        VStack(alignment: .leading, spacing: Spacing.sm) {
            // row1：图标块 + 标题 + chevron（文字不与缩略图条竞争横向宽度）
            HStack(spacing: Spacing.md) {
                OrganizeCategoryIconBlock(
                    category: card.category,
                    size: CategoryCardMetrics.iconBlockSize,
                    iconSize: CategoryCardMetrics.iconSize,
                    cornerRadius: CategoryCardMetrics.iconBlockRadius)
                Text(L(card.category.organizeLabelKey))
                    .font(AppTypography.bodyLarge.font)
                    .fontWeight(.medium)
                    .foregroundColor(s.onSurface)
                    .lineLimit(1)
                    .truncationMode(.tail)
                    .frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: "chevron.right")
                    .font(.system(size: Spacing.md, weight: .medium))
                    .foregroundColor(s.onSurfaceVariant)
            }
            if needsScan {
                // 引导态副行（替代 row2~row4：无 meta / 徽标 / 缩略图）
                Text(String(localized: "org_needs_scan"))
                    .font(AppTypography.bodySmall.font)
                    .foregroundColor(s.primary)
                    .lineLimit(1)
            } else {
                row2Meta
                row3Badges
                row4Thumbs
            }
        }
        .padding(.horizontal, Spacing.md)
        .padding(.vertical, Spacing.md)
        // 引导态降档底色（不压整卡 alpha，标题 / 引导文案保持全不透明，WCAG AA）
        .background(needsScan ? s.surfaceContainerLow : s.surfaceContainer)
        .clipShape(AppShapes.card)
    }

    /// row2：meta（全量口径，含 protected）+ 右侧可释放（HIGH 非保护字节；DUPLICATES 已扣 keeper）。
    @ViewBuilder
    private var row2Meta: some View {
        let s = appScheme(cs)
        HStack(spacing: Spacing.sm) {
            Text(String(format: String(localized: "org_cat_meta"),
                        card.totalCount,
                        OrganizeByteFormat.string(card.totalBytes)))
                .font(AppTypography.bodySmall.font)
                .foregroundColor(s.onSurfaceVariant)
                .lineLimit(1)
                .truncationMode(.tail)
                .frame(maxWidth: .infinity, alignment: .leading)
            if card.highBytes > 0 {
                Text(String(format: String(localized: "org_cat_reclaim"),
                            OrganizeByteFormat.string(card.highBytes)))
                    .font(AppTypography.labelSmall.font)
                    .foregroundColor(s.primary)
                    .lineLimit(1)
                    .fixedSize(horizontal: true, vertical: false) // soft_wrap: false，绝不折行
            }
        }
    }

    /// row3：置信徽标（Flow 按徽标粒度整体折行；dot + 文案为不可拆整体单元）。
    @ViewBuilder
    private var row3Badges: some View {
        let s = appScheme(cs)
        if card.highCount > 0 || card.reviewCount > 0 || card.protectedCount > 0 {
            OrganizeFlowLayout(hSpacing: CategoryCardMetrics.badgeHSpacing, vSpacing: CategoryCardMetrics.badgeVSpacing) {
                if card.highCount > 0 {
                    badgeUnit(dot: .filled(s.primary), color: s.primary) {
                        Text(String(format: String(localized: "org_confidence_high"), card.highCount))
                    }
                }
                if card.reviewCount > 0 {
                    badgeUnit(dot: .outlined(s.primary), color: s.onSurfaceVariant) {
                        Text(String(format: String(localized: "org_confidence_review"), card.reviewCount))
                    }
                }
                if card.protectedCount > 0 {
                    // 纯文案无圆点
                    Text(String(format: String(localized: "org_protected_count"), card.protectedCount))
                        .font(AppTypography.labelSmall.font)
                        .foregroundColor(s.onSurfaceVariant)
                        .lineLimit(1)
                        .fixedSize(horizontal: true, vertical: false)
                }
            }
        }
    }

    private enum BadgeDotStyle {
        case filled(Color)
        case outlined(Color)

        @ViewBuilder
        var view: some View {
            switch self {
            case .filled(let color):
                Circle().fill(color)
            case .outlined(let color):
                Circle().strokeBorder(color, lineWidth: 1)
            }
        }
    }

    private func badgeUnit<Label: View>(
        dot: BadgeDotStyle,
        color: Color,
        @ViewBuilder label: () -> Label
    ) -> some View {
        HStack(spacing: BadgeTokens.tagDotLabelGap) {
            dot.view
                .frame(width: BadgeTokens.tagDotSize, height: BadgeTokens.tagDotSize)
            label()
                .font(AppTypography.labelSmall.font)
                .foregroundColor(color)
                .lineLimit(1)
                .fixedSize(horizontal: true, vertical: false)
        }
    }

    /// row4：缩略图条独占一行（前 4 张，crop 裁切填充）。
    @ViewBuilder
    private var row4Thumbs: some View {
        let uris = Array(card.previewUris.prefix(CategoryCardMetrics.previewLimit))
        if !uris.isEmpty {
            HStack(spacing: CategoryCardMetrics.thumbSpacing) {
                ForEach(uris, id: \.self) { uri in
                    OrganizeHubThumb(
                        uri: uri,
                        size: CGSize(width: CategoryCardMetrics.thumbSize, height: CategoryCardMetrics.thumbSize),
                        cornerRadius: AppRadius.small)
                }
            }
        }
    }
}
