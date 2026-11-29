import Foundation
import CoreGraphics

/// 索引就绪度状态带投影（organize.yaml §2 index_strip）。
struct OrganizeIndexReadiness: Equatable {
    /// 0...99（完成时投影返回 nil，不渲染）
    let percent: Int
    /// 扫描会话活跃（含暂停）→「索引中 / 查看」；空闲 →「索引就绪 / 继续扫描」
    let isRunning: Bool

    var labelKey: String { isRunning ? "org_index_running" : "org_index_ready" }
    var actionKey: String { isRunning ? "org_index_view" : "org_index_continue" }
}

/// 整理相关用户任务种类（spec §2 recent：TAG_SCAN / DEDUP_SCAN；M2 后加 CLEANUP_EXECUTE）。
enum OrganizeRecentTaskKind: String, Equatable {
    case tagScan = "TAG_SCAN"
    case dedupScan = "DEDUP_SCAN"
    case modelDownload = "MODEL_DOWNLOAD"

    var isOrganize: Bool { self != .modelDownload }

    /// displayName 缺省时的标题键（与任务中心卡片同契约）。
    var titleKey: String? {
        switch self {
        case .tagScan: return "user_task_title_tag_scan"
        case .dedupScan: return "user_task_title_dedup_scan"
        case .modelDownload: return "user_task_title_model_download"
        }
    }
}

/// 任务状态（shared UserTaskStatus 的 Swift 镜像，供纯投影与单测不依赖 Kotlin 对象）。
enum OrganizeTaskStatus: String, Equatable {
    case pending, running, paused, completed, failed, cancelled

    /// 进行中（PENDING/RUNNING/PAUSED，对齐 shared UserTaskMapping.isActive）
    var isActive: Bool {
        switch self {
        case .pending, .running, .paused: return true
        case .completed, .failed, .cancelled: return false
        }
    }

    var statusKey: String { "user_task_status_\(rawValue)" }
}

/// 「最近」区块行模型。
struct OrganizeRecentTask: Equatable, Identifiable {
    let id: String
    let kind: OrganizeRecentTaskKind
    let displayName: String?
    let status: OrganizeTaskStatus
    let progressText: String?
    let updatedAt: Int64

    /// 标题：displayName（体系自带名）?: kind 默认标题键。
    var titleKey: String? { displayName?.isEmpty == false ? nil : kind.titleKey }
}

/// 瓷贴点击去向。
enum OrganizeTileAction: Equatable {
    case swipeReview
    case monthPicker
    case category(OrganizeCategory)
    case allCategories
    case scan
}

/// 瓷贴封面：照片（nil = surfaceVariant 占位）或灰底 + 图标。
enum OrganizeTileCover: Equatable {
    case photo(String?)
    case greyIcon(String)
}

/// 瓷贴副文：固定文案键或「N 项 · 大小」。
enum OrganizeTileSubtitle: Equatable {
    case key(String)
    case meta(count: Int, bytes: Int64)
}

/// 「自己整理」瓷贴（spec §2 tools.tiles，顺序固定）。
struct OrganizeTile: Equatable, Identifiable {
    let action: OrganizeTileAction
    let titleKey: String
    let subtitle: OrganizeTileSubtitle
    let cover: OrganizeTileCover
    /// NEEDS_SCAN 引导格（灰底 + 类目图标 +「需先扫描」，点击切扫描 Tab）
    let needsScan: Bool
    /// 瓷贴总数为奇数时「更多类目」独占末行补满
    var spansRow: Bool = false

    var id: String {
        switch action {
        case .swipeReview: return "quick_tidy"
        case .monthPicker: return "month_review"
        case .category(let category): return category.rawValue
        case .allCategories: return "more"
        case .scan: return "scan"
        }
    }

    var subtitleKey: String? {
        if case .key(let key) = subtitle { return key }
        return nil
    }

    var coverUri: String? {
        if case .photo(let uri) = cover { return uri }
        return nil
    }
}

/// 整理首页 v3 纯投影：封面 / Hero 拼贴 / 索引带 / 最近任务 / 瓷贴清单（全部可直测，零 UI 依赖）。
enum OrganizeHubProjections {

    /// 瓷贴中承载完整类目的三格（TILE_CATEGORIES 声明序）。
    static let tileCategories: [OrganizeCategory] = [.duplicates, .screenContent, .largeFiles]

    // MARK: - 封面

    /// 最新一张非截图照片（封面一律忽略截图：最新一张常是应用自身的暗色截图）；
    /// captureDate 相同按 uri 字典序取小求稳定；无候选 → nil。
    static func newestPhotoUri(_ items: [OrganizeItem]) -> String? {
        items
            .filter { !$0.isVideo && !$0.isScreenshot }
            .max { lhs, rhs in
                if lhs.captureDate != rhs.captureDate { return lhs.captureDate < rhs.captureDate }
                return lhs.uri > rhs.uri
            }?.uri
    }

    /// 滑动整理封面：LOW_QUALITY_PHOTOS 首张预览 → LOW_QUALITY_PORTRAITS 首张预览 → 最新一张非截图照片。
    static func quickTidyCoverOf(board: OrganizeBoard, items: [OrganizeItem]) -> String? {
        quickTidyCoverOf(board: board, fallbackCover: newestPhotoUri(items))
    }

    static func quickTidyCoverOf(board: OrganizeBoard, fallbackCover: String?) -> String? {
        func firstPreview(_ category: OrganizeCategory) -> String? {
            board.categories.first { $0.category == category }?.previewUris.first
        }
        return firstPreview(.lowQualityPhotos) ?? firstPreview(.lowQualityPortraits) ?? fallbackCover
    }

    /// 按月回顾封面：swipeMonths（新→旧）中第一个真正有封面的月份；都没有 → nil。
    static func monthReviewCoverUri(_ months: [SwipeMonth]) -> String? {
        months.first { $0.coverUri != nil }?.coverUri
    }

    // MARK: - Hero 拼贴

    /// 建议行 coverUri 去重后取前 3（与 totalBytes 无关——仅列出行的封面也可用）。
    static func heroCollageUris(_ rows: [CleanupSuggestion]) -> [String] {
        var seen = Set<String>()
        return Array(rows.compactMap(\.coverUri).filter { seen.insert($0).inserted }.prefix(OrganizeHubTokens.collageLimit))
    }

    // MARK: - 索引带

    /// 索引未完成且库非空才渲染；完成 / 空库返回 nil。
    static func indexReadinessOf(percent: Int, totalPhotos: Int, isRunning: Bool) -> OrganizeIndexReadiness? {
        guard percent < 100, totalPhotos > 0 else { return nil }
        return OrganizeIndexReadiness(percent: max(0, percent), isRunning: isRunning)
    }

    // MARK: - 最近

    /// 整理相关任务（TAG_SCAN / DEDUP_SCAN），进行中优先、其余 updatedAt 降序，封顶 3。
    static func recentOrganizeTasks(_ tasks: [OrganizeRecentTask]) -> [OrganizeRecentTask] {
        Array(tasks
            .filter { $0.kind.isOrganize }
            .sorted { lhs, rhs in
                if lhs.status.isActive != rhs.status.isActive { return lhs.status.isActive }
                if lhs.updatedAt != rhs.updatedAt { return lhs.updatedAt > rhs.updatedAt }
                return lhs.id < rhs.id
            }
            .prefix(OrganizeHubTokens.recentTaskLimit))
    }

    // MARK: - 瓷贴清单

    /// 顺序固定：滑动整理 → 按月回顾（有月份才出）→ DUPLICATES / SCREEN_CONTENT / LARGE_FILES → 更多类目（恒末位）。
    /// - 零命中且 READY 的类目格不出；NEEDS_SCAN 保留（引导去扫描）。
    /// - DUPLICATES：iOS 去重数据面（T8）未落地，按 known_residuals.ios_duplicates_card_downgrade 恒为引导格；
    ///   T8 落地后删 override 恢复 READY 态原生渲染。
    static func organizeTilesOf(board: OrganizeBoard, swipeMonths: [SwipeMonth], fallbackCover: String?) -> [OrganizeTile] {
        var tiles: [OrganizeTile] = [
            OrganizeTile(
                action: .swipeReview,
                titleKey: "org_quick_tidy",
                subtitle: .key("org_tile_quick_tidy_sub"),
                cover: .photo(quickTidyCoverOf(board: board, fallbackCover: fallbackCover)),
                needsScan: false),
        ]
        if !swipeMonths.isEmpty {
            tiles.append(OrganizeTile(
                action: .monthPicker,
                titleKey: "swipe_month_entry",
                subtitle: .key("org_tile_month_sub"),
                cover: .photo(monthReviewCoverUri(swipeMonths)),
                needsScan: false))
        }
        for category in tileCategories {
            guard let card = board.categories.first(where: { $0.category == category }) else { continue }
            let titleKey = category.organizeLabelKey
            let icon = organizeCategoryIconName(category)
            if category == .duplicates {
                tiles.append(OrganizeTile(
                    action: .scan,
                    titleKey: titleKey,
                    subtitle: .key("org_needs_scan"),
                    cover: .greyIcon(icon),
                    needsScan: true))
                continue
            }
            if card.totalCount == 0 && card.coverage == .ready { continue }
            if card.coverage == .needsScan {
                tiles.append(OrganizeTile(
                    action: .scan,
                    titleKey: titleKey,
                    subtitle: .key("org_needs_scan"),
                    cover: .greyIcon(icon),
                    needsScan: true))
            } else {
                tiles.append(OrganizeTile(
                    action: .category(category),
                    titleKey: titleKey,
                    subtitle: .meta(count: card.totalCount, bytes: card.totalBytes),
                    cover: .photo(card.previewUris.first),
                    needsScan: false))
            }
        }
        tiles.append(OrganizeTile(
            action: .allCategories,
            titleKey: "org_tile_more",
            subtitle: .key("org_tile_more_sub"),
            cover: .greyIcon("square.grid.2x2"),
            needsScan: false))
        if tiles.count % OrganizeHubTokens.tileColumns == 1 {
            tiles[tiles.count - 1].spansRow = true
        }
        return tiles
    }
}

/// spec §1 类目图标（burst_mode / screenshot_monitor / description / face / blur_on / videocam）的 iOS 映射；
/// 平台差异 §8 allowed：图标形状可换 SF Symbols / mat_* 资产。供瓷贴灰底封面 / 全部类目页图标块共用。
func organizeCategoryIconName(_ category: OrganizeCategory) -> String {
    switch category {
    case .duplicates: return "rectangle.stack"            // burst_mode → 照片堆叠
    case .screenContent: return "macwindow.on.rectangle"   // screenshot_monitor
    case .documents: return "doc.text"                    // description
    case .lowQualityPortraits: return "face.dashed"        // face
    case .lowQualityPhotos: return "circle.dotted"         // blur_on → 点阵模糊
    case .largeFiles: return "video.fill"                  // videocam
    }
}
