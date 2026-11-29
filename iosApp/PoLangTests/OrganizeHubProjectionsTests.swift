import XCTest
@testable import PoLang

/// 整理首页 v3 纯投影（organize.yaml §2）：封面口径（忽略截图）/ Hero 拼贴 / 索引带显隐 /
/// 瓷贴清单与顺序 / 最近任务过滤排序。
final class OrganizeHubProjectionsTests: XCTestCase {

    private typealias F = OrganizeTestFixtures
    private var now: Int64 { F.now }

    // MARK: - 封面

    func testNewestPhotoUriIgnoresScreenshotsAndVideos() {
        let newest = OrganizeHubProjections.newestPhotoUri([
            F.item("old", captureDate: now - 10_000),
            F.item("shot", captureDate: now - 1_000, isScreenshot: true),
            F.item("video", isVideo: true, captureDate: now - 500),
            F.item("newest", captureDate: now - 100),
        ])
        XCTAssertEqual("newest", newest)
        XCTAssertNil(OrganizeHubProjections.newestPhotoUri([
            F.item("shot", isScreenshot: true), F.item("v", isVideo: true),
        ]))
    }

    func testQuickTidyCoverPrefersLowQualityPhotosThenPortraitsThenNewest() {
        let items = [
            F.item("plain", captureDate: now - 100),
            F.item("blur", captureDate: now - 200, sizeBytes: 500, blurScore: 10),
            F.item("face", captureDate: now - 300, sizeBytes: 300, hasFace: true, faceQualityScore: 0.1),
        ]
        let board = OrganizeCategorizer.board(items, now: now)
        XCTAssertEqual("blur", OrganizeHubProjections.quickTidyCoverOf(board: board, items: items))

        let portraitOnly = items.filter { $0.uri != "blur" }
        let board2 = OrganizeCategorizer.board(portraitOnly, now: now)
        XCTAssertEqual("face", OrganizeHubProjections.quickTidyCoverOf(board: board2, items: portraitOnly))

        let plainOnly = items.filter { $0.uri == "plain" }
        let board3 = OrganizeCategorizer.board(plainOnly, now: now)
        XCTAssertEqual("plain", OrganizeHubProjections.quickTidyCoverOf(board: board3, items: plainOnly))
        XCTAssertNil(OrganizeHubProjections.quickTidyCoverOf(board: OrganizeCategorizer.board([], now: now), items: []))
    }

    func testHeroCollageDedupsCoversAndCapsAtThree() {
        let rows: [CleanupSuggestion] = [
            .init(kind: .exactDup, count: 1, bytes: 1, potentialBytes: 1, preselected: true, coverUri: "a", sources: []),
            .init(kind: .visualDup, count: 1, bytes: 1, potentialBytes: 1, preselected: true, coverUri: "a", sources: []),
            .init(kind: .staleScreenshot, count: 1, bytes: 1, potentialBytes: 1, preselected: true, coverUri: "b", sources: []),
            .init(kind: .appNoise, count: 1, bytes: 1, potentialBytes: 1, preselected: true, coverUri: nil, sources: [.wechat]),
            .init(kind: .largePhoto, count: 1, bytes: 0, potentialBytes: 1, preselected: false, coverUri: "c", sources: []),
        ]
        XCTAssertEqual(["a", "b", "c"], OrganizeHubProjections.heroCollageUris(rows))
    }

    func testMonthReviewCoverSkipsMonthsWhoseNewestIsOnlyScreenshots() {
        let months = [
            SwipeMonth(year: 2026, month: 11, count: 3, coverUri: nil, startMs: 1, endMs: 2),
            SwipeMonth(year: 2026, month: 10, count: 2, coverUri: "oct", startMs: 3, endMs: 4),
            SwipeMonth(year: 2026, month: 9, count: 1, coverUri: "sep", startMs: 5, endMs: 6),
        ]
        XCTAssertEqual("oct", OrganizeHubProjections.monthReviewCoverUri(months))
        XCTAssertNil(OrganizeHubProjections.monthReviewCoverUri([]))
    }

    // MARK: - 索引带

    func testIndexReadinessHiddenWhenCompleteOrLibraryEmpty() {
        XCTAssertNil(OrganizeHubProjections.indexReadinessOf(percent: 100, totalPhotos: 1_000, isRunning: false))
        XCTAssertNil(OrganizeHubProjections.indexReadinessOf(percent: 69, totalPhotos: 0, isRunning: true))
    }

    func testIndexReadinessRunningAndIdleVariants() {
        let running = OrganizeHubProjections.indexReadinessOf(percent: 69, totalPhotos: 1_000, isRunning: true)!
        XCTAssertEqual(69, running.percent)
        XCTAssertTrue(running.isRunning)
        XCTAssertEqual("org_index_running", running.labelKey)
        XCTAssertEqual("org_index_view", running.actionKey)

        let idle = OrganizeHubProjections.indexReadinessOf(percent: 42, totalPhotos: 1_000, isRunning: false)!
        XCTAssertFalse(idle.isRunning)
        XCTAssertEqual("org_index_ready", idle.labelKey)
        XCTAssertEqual("org_index_continue", idle.actionKey)
    }

    // MARK: - 最近任务

    func testRecentTasksFilterOrganizeKindsActiveFirstThenUpdatedAtDescLimit3() {
        func task(_ id: String, _ kind: OrganizeRecentTaskKind, _ status: OrganizeTaskStatus,
                   _ updatedAt: Int64, name: String? = nil, progress: String? = nil) -> OrganizeRecentTask {
            OrganizeRecentTask(id: id, kind: kind, displayName: name, status: status,
                               progressText: progress, updatedAt: updatedAt)
        }
        let recent = OrganizeHubProjections.recentOrganizeTasks([
            task("model", .modelDownload, .running, 900),            // 非整理类 → 剔除
            task("tag-old", .tagScan, .completed, 100, progress: "10/20"),
            task("tag-running", .tagScan, .running, 200, name: "全库打标", progress: "128/500"),
            task("dedup-paused", .dedupScan, .paused, 150),
            task("tag-failed", .tagScan, .failed, 950),              // 非活跃，时间最新
            task("dedup-cancelled", .dedupScan, .cancelled, 50),     // 超出 limit 3 被截断
        ])
        XCTAssertEqual(["tag-running", "dedup-paused", "tag-failed"], recent.map(\.id))
        XCTAssertEqual("全库打标", recent[0].displayName)
        XCTAssertEqual("128/500", recent[0].progressText)
        XCTAssertTrue(recent[0].status.isActive)
        XCTAssertFalse(recent[2].status.isActive)
    }

    // MARK: - 瓷贴清单

    func testTilesFollowFixedOrderWithMoreLastAndSpanWhenOdd() {
        let items = [
            F.item("blur", sizeBytes: 500, blurScore: 10),
            F.item("shot", sizeBytes: 100, isScreenshot: true),
        ]
        let board = OrganizeCategorizer.board(items, now: now)
        let months = [SwipeMonth(year: 2026, month: 11, count: 2, coverUri: "nov", startMs: 1, endMs: 2)]
        let tiles = OrganizeHubProjections.organizeTilesOf(board: board, swipeMonths: months, fallbackCover: "fb")

        XCTAssertEqual([.swipeReview, .monthPicker, .scan, .category(.screenContent), .allCategories],
                       tiles.map(\.action))
        XCTAssertEqual("blur", tiles[0].coverUri, "滑动整理封面 = 低质量类目首张预览")
        XCTAssertEqual("org_quick_tidy", tiles[0].titleKey)
        XCTAssertEqual("nov", tiles[1].coverUri)
        XCTAssertEqual("org_tile_month_sub", tiles[1].subtitleKey)
        XCTAssertTrue(tiles[2].needsScan, "DUPLICATES 在 iOS 按 known_residuals 降级为「需先扫描」引导格")
        XCTAssertEqual("org_needs_scan", tiles[2].subtitleKey)
        XCTAssertEqual(.category(.screenContent), tiles[3].action)
        XCTAssertEqual(OrganizeTileSubtitle.meta(count: 1, bytes: 100), tiles[3].subtitle)
        XCTAssertEqual("shot", tiles[3].coverUri)
        XCTAssertEqual(.greyIcon("square.grid.2x2"), tiles[4].cover)
        XCTAssertTrue(tiles[4].spansRow, "瓷贴总数为奇数时「更多类目」独占末行")
        XCTAssertFalse(tiles[0].spansRow)
    }

    func testTilesHideZeroHitReadyCategoriesAndMonthTileWithoutMonths() {
        let items = [F.item("plain"), F.item("shot", isScreenshot: true)]
        let board = OrganizeCategorizer.board(items, now: now)
        let tiles = OrganizeHubProjections.organizeTilesOf(board: board, swipeMonths: [], fallbackCover: "plain")
        XCTAssertEqual([.swipeReview, .scan, .category(.screenContent), .allCategories], tiles.map(\.action),
                       "DOCUMENTS/LARGE_FILES 零命中 READY 不出格；无月份无「按月回顾」")
        XCTAssertEqual("plain", tiles[0].coverUri, "回退最新一张非截图照片")
        XCTAssertEqual("shot", tiles[2].coverUri)
        XCTAssertFalse(tiles[3].spansRow, "偶数格不通栏")
        XCTAssertEqual(.greyIcon("square.grid.2x2"), tiles[3].cover)
    }
}
