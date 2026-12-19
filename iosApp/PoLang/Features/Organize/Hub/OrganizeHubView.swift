import SwiftUI
import UIKit

// MARK: - 整理中心 hub 屏 v3（spec organize.yaml §2 hub v3，2026-11-29）
// 布局：column_scrollable + padding 16 + 区块间距 20：
//   Hero（可安全清理）→ 清理建议 → 索引就绪度状态带 → 自己整理封面瓷贴 → 空间去哪了 → 最近 → 隐私 caption。
// 六张完整类目卡下移到 §2b 全部类目页（OrganizeAllCategoriesView）。
// [PRIVACY] 全部数值来自端侧管线（OrganizeRepository → OrganizeCategorizer / CleanupSuggestions），媒体零上传。

/// ScrollViewReader 锚点（清理建议 APP_NOISE 行 → 展开来源列表并滚动到空间卡）。
enum OrganizeHubScrollTarget {
    static let storage = "organize_hub_storage"
}

struct OrganizeHubView: View {
    /// VM 由容器（OrganizeHomeView）持有，hub 视图重建不重启回填链与订阅。
    @ObservedObject var vm: OrganizeHubViewModel

    /// 类目详情（READY 态瓷贴 / 清理建议过期截图与大文件行）→ OrganizeCategoryScreen（§3）。
    let onOpenCategory: (OrganizeCategory) -> Void
    /// 「滑动整理」瓷贴 → SwipeReviewScreen（§5）；monthStart = -1 全量建队，否则该月建队。
    let onOpenSwipeReview: (_ monthStart: Int64) -> Void
    /// 「按月回顾」瓷贴 → 月份选择器。
    let onOpenMonthPicker: () -> Void
    /// NEEDS_SCAN 引导格 / 索引带点击 → 切「扫描」Tab（onOpenScan；不预选扫描项，spec §8 裁剪项）。
    let onOpenScan: () -> Void
    /// 「更多类目」瓷贴 / 区块头「全部类目 ›」→ 全部类目页（§2b）。
    let onOpenAllCategories: () -> Void
    let onStartAiCleanup: () -> Void
    let onOpenRoutine: () -> Void
    let onOpenSource: (OrganizeAppSource) -> Void
    /// 「任务中心 ›」/ 最近行 → 任务中心。
    let onOpenTaskCenter: () -> Void

    /// 来源列表展开态（与清理建议 APP_NOISE 行共用；清理建议行会把展开态置真）。
    @State private var sourcesExpanded = false
    @StateObject private var routine = CleanupRoutineCoordinator.shared
    @Environment(\.colorScheme) private var cs

    init(vm: OrganizeHubViewModel,
         onOpenCategory: @escaping (OrganizeCategory) -> Void,
         onOpenSwipeReview: @escaping (Int64) -> Void,
         onOpenMonthPicker: @escaping () -> Void,
         onOpenScan: @escaping () -> Void,
         onOpenAllCategories: @escaping () -> Void,
         onStartAiCleanup: @escaping () -> Void,
         onOpenRoutine: @escaping () -> Void,
         onOpenSource: @escaping (OrganizeAppSource) -> Void,
         onOpenTaskCenter: @escaping () -> Void) {
        self.vm = vm
        self.onOpenCategory = onOpenCategory
        self.onOpenSwipeReview = onOpenSwipeReview
        self.onOpenMonthPicker = onOpenMonthPicker
        self.onOpenScan = onOpenScan
        self.onOpenAllCategories = onOpenAllCategories
        self.onStartAiCleanup = onStartAiCleanup
        self.onOpenRoutine = onOpenRoutine
        self.onOpenSource = onOpenSource
        self.onOpenTaskCenter = onOpenTaskCenter
    }

    var body: some View {
        let s = appScheme(cs)
        ScrollViewReader { proxy in
            ScrollView {
                VStack(spacing: OrganizeHubTokens.sectionGap) {
                    if let board = vm.board {
                        // board_contract.not_loaded：Hero / 建议 / 瓷贴 / 空间卡均不渲染（防 0 假数据）；
                        // 索引带与最近不依赖看板，恒渲染。
                        heroSection
                        if !vm.suggestions.rows.isEmpty {
                            suggestionsSection { target in
                                handleSuggestionTap(target, proxy: proxy)
                            }
                        }
                        routineEntry
                        indexStrip
                        tilesSection(board)
                        if let story = vm.story {
                            storageSection(story)
                                .id(OrganizeHubScrollTarget.storage)
                        }
                    } else {
                        indexStrip
                    }
                    if !vm.recentTasks.isEmpty {
                        recentSection
                    }
                    privacyCaption
                }
                .padding(OrganizeHubTokens.pagePadding)
            }
            .background(s.background.ignoresSafeArea())
        }
        .task { await vm.appear() }
    }

    // MARK: 1. Hero（可安全清理：CleanupSuggestions.totalBytes + 信任副文 + 缩略图拼贴）

    private var heroSection: some View {
        VStack(spacing: 0) {
            OrganizeHubHeroSection(suggestions: vm.suggestions)
                .padding(.bottom, OrganizeHubTokens.headerGap)
            HStack(spacing: Spacing.md) {
                if vm.suggestions.totalBytes > 0 {
                    Button(action: onStartAiCleanup) {
                        Text(L("org_ai_cleanup_cta"))
                            .font(AppTypography.labelLarge.font)
                            .foregroundColor(appScheme(cs).onPrimary)
                            .frame(maxWidth: .infinity)
                            .frame(height: OrganizeHubTokens.actionButtonHeight)
                            .background(appScheme(cs).primary)
                            .clipShape(Capsule())
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("organize_hub_ai_cleanup")
                }
                Button { onOpenSwipeReview(-1) } label: {
                    Text(L("org_manual_cleanup_cta"))
                        .font(AppTypography.labelLarge.font)
                        .foregroundColor(appScheme(cs).primary)
                        .lineLimit(1)
                        .truncationMode(.tail)
                        .frame(maxWidth: .infinity)
                        .frame(height: OrganizeHubTokens.actionButtonHeight)
                        .overlay(Capsule().stroke(appScheme(cs).primary, lineWidth: 1))
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("organize_hub_manual_cleanup")
            }
        }
        .accessibilityElement(children: .contain)
    }

    private var routineEntry: some View {
        Button(action: onOpenRoutine) {
            Text(CleanupRoutinePresentation.entryLabel(schedule: routine.store.schedule, next: routine.store.nextRunAt))
                .font(OrganizeHubFont.caption)
                .foregroundColor(appScheme(cs).primary)
                .frame(maxWidth: .infinity)
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("organize_hub_cleanup_routine")
    }

    // MARK: 2. 清理建议

    private func suggestionsSection(onTap: @escaping (CleanupSuggestionTarget) -> Void) -> some View {
        OrganizeSuggestionsSection(suggestions: vm.suggestions) { row in onTap(row.target) }
    }

    private func handleSuggestionTap(_ target: CleanupSuggestionTarget, proxy: ScrollViewProxy) {
        switch target {
        case .dedupSheet:
            // iOS 去重 2.0 扫描器 / 配置弹层未移植（spec §8 capability_matrix「dedup Config 展开卡」TODO）：
            // 与 DUPLICATES 瓷贴同口径引导去扫描 Tab。
            onOpenScan()
        case .category(let category):
            onOpenCategory(category)
        case .sourceList:
            sourcesExpanded = true
            DispatchQueue.main.async {
                withAnimation(.easeInOut(duration: AppMotion.fastMs / 1000)) {
                    proxy.scrollTo(OrganizeHubScrollTarget.storage, anchor: .top)
                }
            }
        }
    }

    // MARK: 3. 索引就绪度状态带（完成 / 空库不渲染）

    @ViewBuilder
    private var indexStrip: some View {
        if let readiness = vm.indexReadiness {
            OrganizeIndexStrip(readiness: readiness, onTap: onOpenScan)
        }
    }

    // MARK: 4. 自己整理（封面瓷贴）

    private func tilesSection(_ board: OrganizeBoard) -> some View {
        let tiles = OrganizeHubProjections.organizeTilesOf(
            board: board, swipeMonths: vm.swipeMonths, fallbackCover: vm.newestPhotoUri)
        return VStack(spacing: OrganizeHubTokens.headerGap) {
            OrganizeSectionHeader(titleKey: "org_tools_title", actionKey: "org_tools_all", action: onOpenAllCategories)
            OrganizeTileGrid(tiles: tiles) { action in
                switch action {
                case .swipeReview: onOpenSwipeReview(-1)
                case .monthPicker: onOpenMonthPicker()
                case .category(let category): onOpenCategory(category)
                case .allCategories: onOpenAllCategories()
                case .scan: onOpenScan()
                }
            }
        }
    }

    // MARK: 5. 空间去哪了

    private func storageSection(_ story: OrganizeStorageStory) -> some View {
        OrganizeStorageSection(
            story: story,
            sourcesExpanded: $sourcesExpanded,
            onOpenSource: { source in onOpenSource(source) })
    }

    // MARK: 6. 最近

    private var recentSection: some View {
        OrganizeRecentTasksSection(tasks: vm.recentTasks, onOpenTaskCenter: onOpenTaskCenter)
    }

    private var privacyCaption: some View {
        Text(String(localized: "org_privacy_note"))
            .font(AppTypography.bodySmall.font)
            .foregroundColor(appScheme(cs).onSurfaceVariant)
            .multilineTextAlignment(.center)
            .frame(maxWidth: .infinity)
            .accessibilityIdentifier("organize_hub_privacy")
    }
}

// MARK: - 1. Hero（OrganizeHubHero）

private struct OrganizeHubHeroSection: View {
    let suggestions: CleanupSuggestions
    @Environment(\.colorScheme) private var cs

    private var collageUris: [String] { OrganizeHubProjections.heroCollageUris(suggestions.rows) }

    var body: some View {
        let s = appScheme(cs)
        let hasCleanup = suggestions.totalBytes > 0
        HStack(alignment: .center, spacing: Spacing.md) {
            VStack(alignment: .leading, spacing: OrganizeHubTokens.heroNumberLineSpacing) {
                Text(String(localized: "org_cleanup_safe_label"))
                    .font(OrganizeHubFont.caption)
                    .foregroundColor(s.organizeSecondaryText)
                if hasCleanup {
                    Text(OrganizeByteFormat.string(suggestions.totalBytes))
                        .font(OrganizeHubFont.heroNumber)
                        .foregroundColor(s.primary)
                    Text(String(localized: "org_cleanup_trust"))
                        .font(AppTypography.bodySmall.font)
                        .foregroundColor(s.organizeSecondaryText)
                } else {
                    // 空结果：标签仍在；主数字 / 信任副文不渲染
                    Text(String(localized: "org_cleanup_empty"))
                        .font(OrganizeHubFont.itemTitle)
                        .foregroundColor(s.onSurface)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            // 拼贴与 totalBytes 无关——仅列出行的封面也可用
            if !collageUris.isEmpty {
                collage(collageUris)
            }
        }
        .padding(OrganizeHubTokens.cardPadding)
        .organizeHubCard()
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("organize_hub_hero")
    }

    /// 3 张 64 圆角 12 叠放（后 (40,10) / 中 (20,5) / 前 (0,0)，画布 108×78）；
    /// 不足 3 张靠前摆放（1 张 = 前位，2 张 = 中位 + 前位）。每张带 2dp 卡底色描边外框（68 / 圆角 13）。
    private func collage(_ uris: [String]) -> some View {
        let s = appScheme(cs)
        let placed = Array(uris.prefix(OrganizeHubTokens.collageLimit))
        let frame = OrganizeHubTokens.collageImageSize + OrganizeHubTokens.collageFrameInset * 2
        return ZStack(alignment: .topLeading) {
            // 先画后位再画前位：前位在上层
            ForEach(Array(placed.indices.reversed()), id: \.self) { index in
                OrganizeHubThumb(
                    uri: placed[index],
                    size: CGSize(width: OrganizeHubTokens.collageImageSize, height: OrganizeHubTokens.collageImageSize),
                    cornerRadius: OrganizeHubTokens.collageImageCorner)
                    .frame(width: frame, height: frame)
                    .background(s.surfaceContainer)
                    .clipShape(RoundedRectangle(cornerRadius: OrganizeHubTokens.collageFrameCorner, style: .continuous))
                    .offset(x: OrganizeHubTokens.collageOffsets[index].x,
                            y: OrganizeHubTokens.collageOffsets[index].y)
            }
        }
        .frame(
            width: OrganizeHubTokens.collageCanvas.width,
            height: OrganizeHubTokens.collageCanvas.height,
            alignment: .topLeading)
    }
}

// MARK: - 2. 清理建议（CleanupSuggestionsSection）

private struct OrganizeSuggestionsSection: View {
    let suggestions: CleanupSuggestions
    let onTap: (CleanupSuggestion) -> Void
    @Environment(\.colorScheme) private var cs

    var body: some View {
        VStack(spacing: OrganizeHubTokens.headerGap) {
            // 「方案详情 ›」仅 M2 接线后显示（spec §5.3），本批不渲染
            OrganizeSectionHeader(titleKey: "org_suggest_title")
            VStack(spacing: 0) {
                ForEach(Array(suggestions.rows.enumerated()), id: \.element.kind) { index, row in
                    if index > 0 { OrganizeRowDivider() }
                    rowView(row)
                }
            }
            .organizeHubCard()
        }
    }

    private func rowView(_ row: CleanupSuggestion) -> some View {
        let s = appScheme(cs)
        return Button {
            onTap(row)
        } label: {
            HStack(spacing: Spacing.md) {
                OrganizeHubThumb(
                    uri: row.coverUri ?? "",
                    size: OrganizeHubTokens.suggestionThumbSize,
                    cornerRadius: OrganizeHubTokens.suggestionThumbCorner)
                VStack(alignment: .leading, spacing: OrganizeHubTokens.tileTextSpacing) {
                    Text(L(row.kind.titleKey))
                        .font(OrganizeHubFont.itemTitle)
                        .foregroundColor(s.onSurface)
                        .lineLimit(1)
                    Text(subtitle(row))
                        .font(AppTypography.bodySmall.font)
                        .foregroundColor(s.organizeSecondaryText)
                        .lineLimit(2)
                        .multilineTextAlignment(.leading)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                // 预选行 = bytes（计入 Hero）primary；仅列出行 = potentialBytes 次级色
                Text(OrganizeByteFormat.string(row.displayBytes))
                    .font(AppTypography.bodyMedium.font)
                    .fontWeight(AppTypography.WeightOverride.semibold)
                    .foregroundColor(row.preselected ? s.primary : s.organizeSecondaryText)
                    .lineLimit(1)
                    .fixedSize(horizontal: true, vertical: false)
            }
            .padding(.leading, Spacing.md)
            .padding(.trailing, Spacing.lg)
            .padding(.vertical, Spacing.md)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("organize_hub_suggestion_\(row.kind.rawValue)")
    }

    /// 副文复数口径（org_suggest_sub_*）；APP_NOISE 来源名取 org_source_*，多来源以「 / 」串联。
    private func subtitle(_ row: CleanupSuggestion) -> String {
        switch row.kind {
        case .exactDup, .visualDup:
            return String.localizedStringWithFormat(L("org_suggest_sub_groups"), row.count)
        case .staleScreenshot:
            return String.localizedStringWithFormat(L("org_suggest_sub_years"), row.count)
        case .appNoise:
            let names = row.sources.map { L($0.labelKey) }.joined(separator: " / ")
            return String.localizedStringWithFormat(L("org_suggest_sub_source"), row.count, names)
        case .largePhoto:
            return String.localizedStringWithFormat(L("org_suggest_sub_large"), row.count)
        }
    }
}

// MARK: - 3. 索引就绪度状态带（IndexReadinessStrip）

private struct OrganizeIndexStrip: View {
    let readiness: OrganizeIndexReadiness
    let onTap: () -> Void
    @Environment(\.colorScheme) private var cs

    var body: some View {
        let s = appScheme(cs)
        Button(action: onTap) {
            HStack(spacing: OrganizeHubTokens.indexStripSpacing) {
                // 标签 + 百分比一行：与进度轨均分剩余宽（至多 50%）；百分比 fixedSize 永远完整，宽度不够时标签先省略
                HStack(spacing: OrganizeHubTokens.indexStripLabelPercentGap) {
                    Text(L(readiness.labelKey))
                        .font(OrganizeHubFont.caption)
                        .foregroundColor(s.organizeSecondaryText)
                        .lineLimit(1)
                        .truncationMode(.tail)
                    Text(String(format: L("org_index_percent"), readiness.percent))
                        .font(OrganizeHubFont.captionSemibold)
                        .foregroundColor(s.primary)
                        .lineLimit(1)
                        .fixedSize(horizontal: true, vertical: false)
                        .layoutPriority(1)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                GeometryReader { geo in
                    ZStack(alignment: .leading) {
                        Capsule().fill(s.organizeProgressTrack)
                        Capsule()
                            .fill(s.primary)
                            .frame(width: geo.size.width * CGFloat(readiness.percent) / 100)
                    }
                }
                .frame(height: OrganizeHubTokens.progressBarHeight)
                .frame(maxWidth: .infinity)
                .accessibilityLabel(Text("\(readiness.percent)%"))
                Text(L(readiness.actionKey))
                    .font(OrganizeHubFont.captionSemibold)
                    .foregroundColor(s.primary)
                    .lineLimit(1)
                    .fixedSize(horizontal: true, vertical: false)
            }
            .padding(.horizontal, OrganizeHubTokens.indexStripHPadding)
            .padding(.vertical, OrganizeHubTokens.indexStripVPadding)
            .background(s.surfaceContainer)
            .clipShape(AppShapes.panel)
            .contentShape(RoundedRectangle(cornerRadius: OrganizeHubTokens.indexStripCorner, style: .continuous))
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("organize_hub_index_strip")
    }
}

// MARK: - 4. 自己整理（OrganizeTileGrid：2 列封面瓷贴）

private struct OrganizeTileGrid: View {
    let tiles: [OrganizeTile]
    let onTap: (OrganizeTileAction) -> Void

    var body: some View {
        VStack(spacing: OrganizeHubTokens.tileSpacing) {
            ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                HStack(alignment: .top, spacing: OrganizeHubTokens.tileSpacing) {
                    ForEach(row) { tile in
                        OrganizeTileView(tile: tile) { onTap(tile.action) }
                    }
                }
                // 同行两格等高：行取理想高度，瓷贴 maxHeight 撑满拉齐（长文案语言标题两行时另一格拉齐）
                .fixedSize(horizontal: false, vertical: true)
            }
        }
    }

    /// 按两列分行；通栏瓷贴（「更多类目」补满末行）独占一行。
    private var rows: [[OrganizeTile]] {
        var rows: [[OrganizeTile]] = []
        var current: [OrganizeTile] = []
        for tile in tiles {
            if tile.spansRow {
                if !current.isEmpty { rows.append(current); current = [] }
                rows.append([tile])
                continue
            }
            current.append(tile)
            if current.count == OrganizeHubTokens.tileColumns {
                rows.append(current)
                current = []
            }
        }
        if !current.isEmpty { rows.append(current) }
        return rows
    }
}

private struct OrganizeTileView: View {
    let tile: OrganizeTile
    let onTap: () -> Void
    @Environment(\.colorScheme) private var cs

    var body: some View {
        let s = appScheme(cs)
        Button(action: onTap) {
            VStack(alignment: .leading, spacing: 0) {
                cover
                VStack(alignment: .leading, spacing: OrganizeHubTokens.tileTextSpacing) {
                    Text(L(tile.titleKey))
                        .font(OrganizeHubFont.itemTitle)
                        .foregroundColor(s.onSurface)
                        .lineLimit(2)
                        .multilineTextAlignment(.leading)
                    subtitle
                }
                .padding(.horizontal, OrganizeHubTokens.tileTextPaddingH)
                .padding(.top, OrganizeHubTokens.tileTextPaddingTop)
                .padding(.bottom, OrganizeHubTokens.tileTextPaddingBottom)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            .organizeHubCard()
            .contentShape(AppShapes.lg)
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier(tile.needsScan ? "organize_needs_scan_tile_\(tile.id)" : "organize_hub_tile_\(tile.id)")
    }

    @ViewBuilder
    private var cover: some View {
        switch tile.cover {
        case .photo(let uri):
            OrganizeTileCoverImage(uri: uri, height: OrganizeHubTokens.tileCoverHeight)
        case .greyIcon(let systemName):
            // 灰底 + 中性类目字形（泛指，不用某一具体类目的图标）/ 类目图标 28dp
            ZStack {
                Rectangle().fill(appScheme(cs).surfaceVariant)
                Image(systemName: systemName)
                    .font(.system(size: OrganizeHubTokens.tileGreyIconSize))
                    .foregroundColor(appScheme(cs).onSurfaceVariant)
            }
            .frame(height: OrganizeHubTokens.tileCoverHeight)
            .frame(maxWidth: .infinity)
        }
    }

    @ViewBuilder
    private var subtitle: some View {
        let s = appScheme(cs)
        switch tile.subtitle {
        case .key(let key):
            Text(L(key))
                .font(AppTypography.bodySmall.font)
                .foregroundColor(s.organizeSecondaryText)
                .lineLimit(1)
        case .meta(let count, let bytes):
            Text(String(format: String(localized: "org_cat_meta"), count, OrganizeByteFormat.string(bytes)))
                .font(AppTypography.bodySmall.font)
                .foregroundColor(s.organizeSecondaryText)
                .lineLimit(1)
        }
    }
}

// MARK: - 5. 空间去哪了（OrganizeStorageSection）

private struct OrganizeStorageSection: View {
    let story: OrganizeStorageStory
    @Binding var sourcesExpanded: Bool
    let onOpenSource: (OrganizeAppSource) -> Void
    @Environment(\.colorScheme) private var cs

    /// 堆叠条 / 图例同一清单：0 字节段不出
    private struct Segment: Identifiable {
        let kind: OrganizeStorageKind
        let bytes: Int64
        var id: OrganizeStorageKind { kind }
    }

    private var visibleKinds: [Segment] {
        OrganizeStorageKind.allCases.compactMap { kind in
            let bytes: Int64
            switch kind {
            case .photo: bytes = story.photoPartBytes
            case .video: bytes = story.videoPartBytes
            case .screenshot: bytes = story.screenshotPartBytes
            }
            return bytes > 0 ? Segment(kind: kind, bytes: bytes) : nil
        }
    }

    var body: some View {
        let s = appScheme(cs)
        VStack(spacing: OrganizeHubTokens.headerGap) {
            HStack(alignment: .firstTextBaseline) {
                Text(String(localized: "org_storage_title"))
                    .font(OrganizeHubFont.sectionTitle)
                    .foregroundColor(s.onSurface)
                Spacer()
                // 钉在 story 总账（含截图，不随三段互斥口径变）
                Text(String(format: String(localized: "org_storage_used"), OrganizeByteFormat.string(story.totalBytes)))
                    .font(OrganizeHubFont.caption)
                    .foregroundColor(s.organizeSecondaryText)
                    .lineLimit(1)
            }
            VStack(alignment: .leading, spacing: Spacing.md) {
                // 三段全 0 = 所有尺寸未知：堆叠条 + 图例 + 其后分隔线整体不出
                if story.hasStackedBar {
                    stackedBar
                    legend
                    OrganizeRowDivider()
                }
                if !story.topSourceLedgers.isEmpty {
                    sourceRows
                }
                if sourcesExpanded || OrganizeStorageStory.shouldShowSourceListEntry(story.sourceLedgers) {
                    sourcesToggle
                }
                if sourcesExpanded, !story.sourceLedgers.isEmpty {
                    sourceList
                }
                // iOS：无 Android 预分析调度器（preAnalysisScheduler），story 进页即算——「上次分析 / 立即分析」脚注不渲染
            }
            .padding(OrganizeHubTokens.cardPadding)
            .organizeHubCard()
        }
    }

    /// 堆叠条：高 10 圆角 5，段间距 2，占比 = sharesOf(各段字节)（段宽按扣掉间距后的可用宽分摊）。
    private var stackedBar: some View {
        GeometryReader { geo in
            let gapTotal = OrganizeHubTokens.stackedSegmentGap * CGFloat(max(visibleKinds.count - 1, 0))
            let available = max(0, geo.size.width - gapTotal)
            HStack(spacing: OrganizeHubTokens.stackedSegmentGap) {
                ForEach(visibleKinds) { entry in
                    Rectangle()
                        .fill(OrganizeDataColors.color(for: entry.kind))
                        .frame(width: max(0, available * CGFloat(story.sharesOf(entry.bytes))))
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: OrganizeHubTokens.stackedBarCorner, style: .continuous))
        }
        .frame(height: OrganizeHubTokens.stackedBarHeight)
    }

    /// 图例：FlowRow 按项折行（项间距 14 / 行距 6；色点 6 + 文案间距 6）。
    private var legend: some View {
        OrganizeFlowLayout(
            hSpacing: OrganizeHubTokens.legendItemGap,
            vSpacing: OrganizeHubTokens.legendLineGap)
        {
            ForEach(visibleKinds) { entry in
                HStack(spacing: OrganizeHubTokens.legendDotTextGap) {
                    Circle()
                        .fill(OrganizeDataColors.color(for: entry.kind))
                        .frame(width: OrganizeHubTokens.legendDotSize, height: OrganizeHubTokens.legendDotSize)
                    Text("\(L(entry.kind.labelKey)) \(OrganizeByteFormat.string(entry.bytes))")
                        .font(OrganizeHubFont.caption)
                        .foregroundColor(appScheme(cs).onSurface)
                        .lineLimit(1)
                        .truncationMode(.tail)
                }
            }
        }
    }

    /// 来源 Top3（不含 OTHER）bytes 降序：来源名 + 迷你进度条（相对第一名）+ 数值右对齐定宽 76。
    private var sourceRows: some View {
        let top = story.topSourceLedgers
        let first = top.first?.bytes ?? 1
        return VStack(spacing: OrganizeHubTokens.sourceRowSpacing) {
            ForEach(top, id: \.source) { ledger in
                Button {
                    onOpenSource(ledger.source)
                } label: {
                    sourceRow(ledger, relativeTo: first)
                }
                .buttonStyle(.plain)
                .accessibilityElement(children: .combine)
                .accessibilityIdentifier("organize_hub_source_\(ledger.source.rawValue)")
            }
        }
    }

    private func sourceRow(_ ledger: OrganizeSourceLedger, relativeTo first: Int64) -> some View {
        let s = appScheme(cs)
        return HStack(spacing: OrganizeHubTokens.sourceRowSpacing) {
            Text(L(ledger.source.labelKey))
                .font(AppTypography.bodyMedium.font)
                .foregroundColor(s.onSurface)
                .lineLimit(1)
            GeometryReader { geo in
                ZStack(alignment: .leading) {
                    Capsule().fill(s.organizeProgressTrack)
                    Capsule()
                        .fill(OrganizeDataColors.photo)
                        .frame(width: geo.size.width * CGFloat(ledger.bytes) / CGFloat(max(first, 1)))
                }
            }
            .frame(height: OrganizeHubTokens.progressBarHeight)
            Text(OrganizeByteFormat.string(ledger.bytes))
                .font(OrganizeHubFont.caption)
                .foregroundColor(s.organizeSecondaryText)
                .lineLimit(1)
                .frame(width: OrganizeHubTokens.sourceValueWidth, alignment: .trailing)
        }
        .padding(.vertical, OrganizeHubTokens.sourceRowVPadding)
        .contentShape(Rectangle())
    }

    private var sourcesToggle: some View {
        let s = appScheme(cs)
        return Button {
            withAnimation(.easeInOut(duration: AppMotion.fastMs / 1000)) {
                sourcesExpanded.toggle()
            }
        } label: {
            Text(L(sourcesExpanded ? "org_sources_collapse" : "org_sources_view_all"))
                .font(OrganizeHubFont.caption)
                .foregroundColor(s.primary)
                .lineLimit(1)
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier(sourcesExpanded ? "organize_hub_sources_collapse" : "organize_hub_sources_expand")
    }

    /// 完整来源列表（含 OTHER）：图标 18 + 名称 bodyMedium + org_cat_meta bodySmall + chevron。
    private var sourceList: some View {
        let s = appScheme(cs)
        return VStack(alignment: .leading, spacing: Spacing.sm) {
            Text(String(localized: "org_sources_title"))
                .font(AppTypography.titleSmall.font)
                .foregroundColor(s.organizeSecondaryText)
            ForEach(story.sourceLedgers, id: \.source) { ledger in
                Button {
                    onOpenSource(ledger.source)
                } label: {
                    HStack(spacing: Spacing.sm) {
                        Image(systemName: ledger.source.iconSystemName)
                            .font(.system(size: OrganizeHubTokens.sourceListIconSize))
                            .foregroundColor(s.onSurfaceVariant)
                        Text(L(ledger.source.labelKey))
                            .font(AppTypography.bodyMedium.font)
                            .foregroundColor(s.onSurface)
                        Spacer(minLength: Spacing.sm)
                        Text(String(format: String(localized: "org_cat_meta"),
                                    ledger.count,
                                    OrganizeByteFormat.string(ledger.bytes)))
                            .font(AppTypography.bodySmall.font)
                            .foregroundColor(s.onSurfaceVariant)
                            .lineLimit(1)
                        Image(systemName: "chevron.right")
                            .font(.system(size: Spacing.md, weight: .medium))
                            .foregroundColor(s.organizeChevron)
                    }
                    .padding(.horizontal, Spacing.xs)
                    .padding(.vertical, Spacing.sm)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityElement(children: .combine)
                .accessibilityIdentifier("organize_hub_source_row_\(ledger.source.rawValue)")
            }
        }
    }
}

extension OrganizeAppSource {
    /// 来源行图标（spec §8 allowed：图标形状可换 SF Symbols）。
    var iconSystemName: String {
        switch self {
        case .camera: return "camera"
        case .wechat, .qq, .whatsapp, .telegram, .messenger, .line, .kakaoTalk, .zalo, .viber, .signal:
            return "message"
        case .instagram, .snapchat: return "camera.on.rectangle"
        case .douyin, .kuaishou, .tiktok: return "play.rectangle"
        case .xiaohongshu, .weibo, .facebook, .x, .pinterest: return "rectangle.grid.1x2"
        case .download: return "arrow.down.circle"
        case .screenshots: return "camera.viewfinder"
        case .other: return "folder"
        }
    }
}

// MARK: - 6. 最近（RecentOrganizeTasksSection）

private struct OrganizeRecentTasksSection: View {
    let tasks: [OrganizeRecentTask]
    let onOpenTaskCenter: () -> Void
    @Environment(\.colorScheme) private var cs

    var body: some View {
        VStack(spacing: OrganizeHubTokens.headerGap) {
            OrganizeSectionHeader(titleKey: "org_recent_title", actionKey: "org_recent_all", action: onOpenTaskCenter)
            VStack(spacing: 0) {
                ForEach(Array(tasks.enumerated()), id: \.element.id) { index, task in
                    if index > 0 { OrganizeRowDivider() }
                    row(task)
                }
            }
            .organizeHubCard()
        }
    }

    /// 状态点：PENDING/RUNNING → success；PAUSED → warningAmber；FAILED → error；COMPLETED → info；CANCELLED → onSurface × 0.45。
    private func dotColor(_ status: OrganizeTaskStatus) -> Color {
        switch status {
        case .pending, .running: return StatusColor.success
        case .paused: return StatusColor.warningAmber
        case .failed: return StatusColor.error
        case .completed: return StatusColor.info
        case .cancelled: return appScheme(cs).organizeChevron
        }
    }

    private func row(_ task: OrganizeRecentTask) -> some View {
        let s = appScheme(cs)
        let statusText = L(task.status.statusKey)
        let subtitle = task.progressText.map { "\(statusText) · \($0)" } ?? statusText
        return Button(action: onOpenTaskCenter) {
            HStack(spacing: Spacing.md) {
                Circle()
                    .fill(dotColor(task.status))
                    .frame(width: OrganizeHubTokens.recentDotSize, height: OrganizeHubTokens.recentDotSize)
                VStack(alignment: .leading, spacing: OrganizeHubTokens.tileTextSpacing) {
                    Text(task.titleKey.map { L($0) } ?? (task.displayName ?? ""))
                        .font(AppTypography.bodyMedium.font)
                        .foregroundColor(s.onSurface)
                        .lineLimit(1)
                    Text(subtitle)
                        .font(AppTypography.bodySmall.font)
                        .foregroundColor(s.organizeSecondaryText)
                        .lineLimit(1)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: "chevron.right")
                    .font(.system(size: Spacing.md, weight: .medium))
                    .foregroundColor(s.organizeChevron)
            }
            .padding(.horizontal, OrganizeHubTokens.recentRowHPadding)
            .padding(.vertical, OrganizeHubTokens.recentRowVPadding)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("organize_hub_recent_row_\(task.id)")
    }
}
