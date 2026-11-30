import Foundation
import Combine
import SharedKit

/// 整理首页 v3 hub ViewModel（spec organize.yaml §2 board_contract + data_sources）。
/// - 看板 / 清理建议 / 空间叙事 / 月份桶 / 封面兜底：同一次 items 快照、同一次 classifyAll 产出
///   （`reload()` 内 Task.detached 离主线程算）；board == nil = 未加载 → Hero / 建议 / 瓷贴 / 空间卡不渲染（防 0 假数据）。
/// - 索引带：与扫描 Tab 成果面板的环同一总进度（LibraryCompletion）；进页与扫描起止时读库，不轮询。
/// - 最近：`AppContainer.userTaskRegistry.tasks` 合并流（TAG_SCAN / DEDUP_SCAN）。
/// VM 由 OrganizeHomeView 容器级持有：回填链与任务流订阅全局只跑一条（防 hub 视图重建并发双循环）。
@MainActor
final class OrganizeHubViewModel: ObservableObject {
    @Published private(set) var board: OrganizeBoard?
    @Published private(set) var suggestions: CleanupSuggestions = .empty
    @Published private(set) var story: OrganizeStorageStory?
    @Published private(set) var swipeMonths: [SwipeMonth] = []
    /// 最新一张非截图照片（瓷贴封面兜底）
    @Published private(set) var newestPhotoUri: String?
    /// nil = 索引完成 / 空库 → 状态带不渲染
    @Published private(set) var indexReadiness: OrganizeIndexReadiness?
    @Published private(set) var recentTasks: [OrganizeRecentTask] = []
    @Published private(set) var isLoading = false

    private let repository: OrganizeRepository
    private let registry: UserTaskRegistry
    private let scanEvents: AnyPublisher<ScanEvent, Never>
    /// onAppear 驱动的首载任务（board → 回填 → board 刷新），防重复触发。
    private var startTask: Task<Void, Never>?
    private var tasksWatch: Task<Void, Never>?
    private var scanCancellable: AnyCancellable?
    private var latestStats: ScanDbStats?
    private var lastStatsRefreshAt = Date.distantPast

    /// 扫描进行中每张图一个 progress 事件：库级统计读库节流下限。
    private static let statsRefreshThrottle: TimeInterval = 2

    /// 默认依赖在 MainActor 隔离的 init 体内解析：默认参数表达式按非隔离上下文求值，
    /// 直接引用 MainActor 单例在 Swift 6 语言模式下报错。
    init(repository: OrganizeRepository = .shared,
         registry: UserTaskRegistry? = nil,
         scanEvents: AnyPublisher<ScanEvent, Never>? = nil) {
        self.repository = repository
        self.registry = registry ?? AppContainer.shared.userTaskRegistry
        self.scanEvents = scanEvents ?? TagScanStatusCenter.shared.events.eraseToAnyPublisher()
    }

    deinit {
        tasksWatch?.cancel()
        startTask?.cancel()
    }

    /// 瓷贴清单（纯投影，渲染时派生）。
    var tiles: [OrganizeTile] {
        guard let board else { return [] }
        return OrganizeHubProjections.organizeTilesOf(
            board: board, swipeMonths: swipeMonths, fallbackCover: newestPhotoUri)
    }

    /// hub 首次出现：构建看板 → 空闲时回填质量信号 → 回填后重建看板
    /// （blur/exposure 覆盖度可能翻牌 NEEDS_SCAN→READY，LOW_QUALITY_PHOTOS 卡随之显形）。
    /// 错峰由 repository 内建（活跃 tag 扫描会话跳过/让路），此处直调。
    func start() {
        guard startTask == nil else { return }
        startTask = Task { [weak self] in
            guard let self else { return }
            await self.reload()
            await self.repository.runQualitySignalBackfill()
            await self.reload()
        }
    }

    /// hub 视图每次出现（.task）：首载走 start() 全链；重入只重建看板
    /// （切扫描 Tab 回来 / 二级页删除返回后，信号/数据可能已更新）。
    func appear() async {
        startObserving()
        if startTask == nil {
            start()
        } else {
            await reload()
        }
    }

    /// 重建看板：一次 items 快照产出 board / suggestions / story / swipeMonths / 封面兜底
    /// （全量管线在 Task.detached(.utility) 离主线程跑），随后刷新索引带。
    func reload() async {
        isLoading = true
        let now = Self.nowMs()
        let items = await repository.loadItems()
        let (board, suggestions, story, months, newest) = await Task.detached(priority: .utility) {
            let classified = OrganizeCategorizer.classifyAll(items, now: now)
            return (
                OrganizeCategorizer.board(classified: classified, items: items),
                CleanupSuggestions.of(classified: classified, items: items, now: now),
                OrganizeStorageStory.of(items),
                SwipeMonths.bucketize(items, now: now, calendar: .current),
                OrganizeHubProjections.newestPhotoUri(items)
            )
        }.value
        self.board = board
        self.suggestions = suggestions
        self.story = story
        self.swipeMonths = months
        self.newestPhotoUri = newest
        isLoading = false
        await refreshIndexReadiness()
    }

    // MARK: - 索引带（与扫描 Tab 环同一总进度；进页与扫描起止时取一次，不轮询）

    func refreshIndexReadiness() async {
        let stats = await Task.detached(priority: .utility) { TagDatabase.shared.scanStats() }.value
        lastStatsRefreshAt = Date()
        applyIndexReadiness(stats: stats)
    }

    private func applyIndexReadiness(stats: ScanDbStats) {
        latestStats = stats
        let completion = LibraryCompletion(totalMedia: stats.totalMedia, remainingPass3: stats.remainingPass3)
        indexReadiness = OrganizeHubProjections.indexReadinessOf(
            percent: completion.percentRounded(),
            totalPhotos: stats.totalMedia,
            isRunning: TagScanOrchestrator.shared.isSessionActive)
    }

    // MARK: - 订阅（任务流 / 扫描事件），幂等

    private func startObserving() {
        guard tasksWatch == nil else { return }
        // SKIE 直消费（shared/AGENTS §1：StateFlow → AsyncSequence，Task 取消经 SKIE 双向传播）
        tasksWatch = Task { [weak self, registry] in
            for await tasks in registry.tasks {
                // CLEANUP_EXECUTE 的 iOS 镜像尚未跟随（ios-follow）：可失败映射 + compactMap 跳过，不阻断其余任务
                self?.recentTasks = OrganizeHubProjections.recentOrganizeTasks(tasks.compactMap(OrganizeRecentTask.init(task:)))
            }
        }
        scanCancellable = scanEvents.sink { [weak self] event in
            guard let self else { return }
            switch event {
            case .progress:
                // 每张图一个事件：先用最近一次统计刷新运行态标记（不闪回），库级统计按节流读库
                if let stats = self.latestStats { self.applyIndexReadiness(stats: stats) }
                if Date().timeIntervalSince(self.lastStatsRefreshAt) >= Self.statsRefreshThrottle {
                    Task { await self.refreshIndexReadiness() }
                }
            case .finished, .modelsNeeded:
                Task { await self.refreshIndexReadiness() }
            }
        }
    }

    private static func nowMs() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }
}

// MARK: - shared UserTask → Swift 镜像（纯投影不依赖 Kotlin 对象，单测直构造）

extension OrganizeRecentTask {
    /// `nil` = shared UserTaskKind 新增而 iOS 尚未跟随的种类（如 CLEANUP_EXECUTE，随 /ios-follow 补齐）。
    init?(task: UserTask) {
        guard let kind = OrganizeRecentTaskKind(task.kind) else { return nil }
        self.init(
            id: task.id,
            kind: kind,
            displayName: task.displayName,
            status: OrganizeTaskStatus(task.status),
            progressText: task.progressText,
            updatedAt: task.updatedAt)
    }
}

private extension OrganizeRecentTaskKind {
    init?(_ kind: UserTaskKind) {
        switch kind {
        case .tagScan: self = .tagScan
        case .dedupScan: self = .dedupScan
        case .modelDownload: self = .modelDownload
        case .cleanupExecute: return nil
        }
    }
}

private extension OrganizeTaskStatus {
    init(_ status: UserTaskStatus) {
        switch status {
        case .pending: self = .pending
        case .running: self = .running
        case .paused: self = .paused
        case .completed: self = .completed
        case .failed: self = .failed
        case .cancelled: self = .cancelled
        }
    }
}
