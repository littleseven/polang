import SwiftUI

// MARK: - 全部类目页（organize.yaml §2b all_categories_page）
// 入口：首页「自己整理」区块头「全部类目 ›」+「更多类目」瓷贴。承接 v2 首页的完整类目卡（卡片内容零改动）。
// 复用宿主 board（看板 organizeBoard 由 organizeHub 派生），不另建 VM；needs_scan 卡点击 = 回首页并切「扫描」Tab。

struct OrganizeAllCategoriesView: View {
    let board: OrganizeBoard?
    let onBack: () -> Void
    let onOpenCategory: (OrganizeCategory) -> Void
    /// 引导卡（NEEDS_SCAN / iOS DUPLICATES 降级卡）点击：pop + organizeTabRequest = SCAN
    let onNeedsScan: () -> Void
    @Environment(\.colorScheme) private var cs

    /// 不排序：board.categories 声明序（= §1 pipeline.categories 声明序）；
    /// DUPLICATES 由上方固定卡承接，列表内不重复渲染；零命中且 READY 不渲染。
    private var cards: [CategoryBoard] {
        guard let board else { return [] }
        let order = Dictionary(uniqueKeysWithValues: OrganizeCategory.allCases.enumerated().map { ($1, $0) })
        return board.categories
            .filter { $0.category != .duplicates }
            .filter { !($0.totalCount == 0 && $0.coverage == .ready) }
            .sorted { (order[$0.category] ?? 0) < (order[$1.category] ?? 0) }
    }

    var body: some View {
        let s = appScheme(cs)
        VStack(spacing: 0) {
            AppTopBar(title: String(localized: "org_all_categories_title"), showsBackButton: true, onBack: onBack) {
                EmptyView()
            }
            if let board {
                ScrollView {
                    VStack(spacing: Spacing.md) {
                        // 固定重复卡钉首位（iOS：known_residuals 降级为引导卡，不展开去重配置三件套）
                        if let duplicates = board.categories.first(where: { $0.category == .duplicates }) {
                            OrganizeCategoryCardView(card: duplicates, onOpen: onNeedsScan, onNeedsScan: onNeedsScan)
                        }
                        ForEach(cards, id: \.category) { card in
                            OrganizeCategoryCardView(card: card, onOpen: { onOpenCategory(card.category) }, onNeedsScan: onNeedsScan)
                        }
                    }
                    .padding(Spacing.lg)
                }
            } else {
                ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .background(s.background.ignoresSafeArea())
        .accessibilityIdentifier("organize_all_categories")
    }
}

// MARK: - 月份选择器（organize.yaml §2 tools.month_picker：标题 + 月份行 + 取消）
// Android 为 AlertDialog 列表；iOS 以 sheet（medium/large detent）承载同一行结构。

struct OrganizeMonthPickerSheet: View {
    let months: [SwipeMonth]
    let onSelect: (SwipeMonth) -> Void
    let onCancel: () -> Void
    @Environment(\.colorScheme) private var cs

    var body: some View {
        let s = appScheme(cs)
        VStack(spacing: 0) {
            Text(String(localized: "swipe_month_pick_title"))
                .font(AppTypography.titleMedium.font)
                .fontWeight(AppTypography.WeightOverride.semibold)
                .foregroundColor(s.onSurface)
                .padding(.vertical, Spacing.lg)
                .frame(maxWidth: .infinity)
                .accessibilityIdentifier("organize_month_picker_title")
            OrganizeRowDivider()
            ScrollView {
                VStack(spacing: 0) {
                    ForEach(months) { month in
                        Button {
                            onSelect(month)
                        } label: {
                            HStack {
                                // swipeMonthLabel(year, month) + ' · ' + plural(swipe_month_photos, count)
                                Text("\(SwipeMonths.label(year: month.year, month: month.month)) · \(String.localizedStringWithFormat(L("swipe_month_photos"), month.count))")
                                    .font(AppTypography.bodyLarge.font)
                                    .foregroundColor(s.onSurface)
                                    .lineLimit(1)
                                Spacer()
                            }
                            .padding(.vertical, Spacing.md)
                            .padding(.horizontal, Spacing.lg)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("organize_month_picker_\(month.key)")
                    }
                }
            }
            OrganizeRowDivider()
            Button(action: onCancel) {
                Text(String(localized: "user_task_action_cancel"))
                    .font(AppTypography.labelLarge.font)
                    .foregroundColor(s.primary)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, Spacing.md)
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("organize_month_picker_cancel")
        }
        .background(s.surface.ignoresSafeArea())
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}
