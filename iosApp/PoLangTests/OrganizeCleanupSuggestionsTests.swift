import XCTest
@testable import PoLang

/// 整理首页 v3 Hero / 清理建议口径（organize.yaml §1.hero_formula_v3 + §2.suggestions.row_semantics；
/// 设计 spec 2026-11-28 §6.1）。Hero = Σ 预选行 bytes；行序 EXACT → VISUAL → STALE → APP_NOISE → LARGE_PHOTO。
final class OrganizeCleanupSuggestionsTests: XCTestCase {

    private typealias F = OrganizeTestFixtures
    private var now: Int64 { F.now }

    private func suggestions(_ items: [OrganizeItem]) -> CleanupSuggestions {
        CleanupSuggestions.of(items, now: now)
    }

    private func row(_ s: CleanupSuggestions, _ kind: CleanupSuggestionKind) -> CleanupSuggestion? {
        s.rows.first { $0.kind == kind }
    }

    // MARK: - 空输入

    func testEmptyItemsProduceNoRowsAndZeroTotal() {
        let s = suggestions([])
        XCTAssertTrue(s.rows.isEmpty)
        XCTAssertEqual(0, s.totalBytes)
    }

    // MARK: - EXACT_DUP

    func testExactDupDeductsLargestKeeperPerGroupAndCountsGroups() {
        let s = suggestions([
            F.item("a1", sizeBytes: 100, exactDupGroupSize: 3, exactDupGroupKey: "g1"),
            F.item("a2", sizeBytes: 300, exactDupGroupSize: 3, exactDupGroupKey: "g1"),
            F.item("a3", sizeBytes: 50, exactDupGroupSize: 3, exactDupGroupKey: "g1"),
            F.item("b1", sizeBytes: 10, exactDupGroupSize: 2, exactDupGroupKey: "g2"),
            F.item("b2", sizeBytes: 20, exactDupGroupSize: 2, exactDupGroupKey: "g2"),
        ])
        let r = row(s, .exactDup)!
        XCTAssertEqual(2, r.count, "count = 组数")
        XCTAssertEqual(150 + 10, r.bytes, "(100+300+50−300) + (10+20−20)")
        XCTAssertEqual(r.bytes, r.potentialBytes)
        XCTAssertTrue(r.preselected)
        XCTAssertEqual("a1", r.coverUri, "按 uri 字典序取首张")
        XCTAssertEqual(.dedupSheet, r.target)
        XCTAssertEqual(r.bytes, s.totalBytes)
        XCTAssertEqual([.exactDup], s.rows.map(\.kind))
    }

    func testExactDupIgnoresPartialGroupAndVideoOnlyGroups() {
        // 组成员只有一条在列（聚类输入部分列表）→ 不扣 keeper 也不进建议（守卫 group.count == exactDupGroupSize）
        // 视频永不进建议：含录屏在内一切视频在 of() 入口即滤除
        let s = suggestions([
            F.item("p1", sizeBytes: 100, exactDupGroupSize: 2, exactDupGroupKey: "g1"),
            F.item("v1", isVideo: true, sizeBytes: 100, exactDupGroupSize: 2, exactDupGroupKey: "g2"),
            F.item("v2", isVideo: true, sizeBytes: 100, exactDupGroupSize: 2, exactDupGroupKey: "g2"),
        ])
        XCTAssertTrue(s.rows.isEmpty)
        XCTAssertEqual(0, s.totalBytes)
    }

    // MARK: - VISUAL_DUP

    func testVisualDupDeductsKeeperPerClusterAndListsScreenshotClustersOnly() {
        let s = suggestions([
            // 普通照片簇：扣一张 keeper（字节最大者）
            F.item("b1", sizeBytes: 100, similarDupGroupSize: 3, similarDupGroupKey: "v1"),
            F.item("b2", sizeBytes: 200, similarDupGroupSize: 3, similarDupGroupKey: "v1"),
            F.item("b3", sizeBytes: 50, similarDupGroupSize: 3, similarDupGroupKey: "v1"),
            // 截图簇：仅列出，潜在量只进 potentialBytes
            F.item("s1", sizeBytes: 40, similarDupGroupSize: 2, similarDupGroupKey: "v2", isScreenshot: true),
            F.item("s2", sizeBytes: 60, similarDupGroupSize: 2, similarDupGroupKey: "v2", isScreenshot: true),
        ])
        let r = row(s, .visualDup)!
        XCTAssertEqual(2, r.count, "两个簇均计入簇数")
        XCTAssertEqual(150, r.bytes, "仅普通簇 (100+200+50−200)")
        XCTAssertEqual(150 + 40, r.potentialBytes, "含仅列出的截图簇（簇内仍扣一张 keeper）")
        XCTAssertTrue(r.preselected, "有可预选簇才预选")
        XCTAssertEqual(r.bytes, s.totalBytes, "Hero 只计预选字节")
        XCTAssertEqual(.dedupSheet, r.target)
    }

    func testVisualDupSkipsClusterIdenticalToExactGroupAndDoesNotDoubleKeeper() {
        // 精确组 {a1,a2} 同时也是一个相似簇 {a1,a2,b} 的子集：
        // 完全重复行已扣 keeper，视觉行只看剩余成员 b，不再多扣。
        let s = suggestions([
            F.item("a1", sizeBytes: 100, exactDupGroupSize: 2, similarDupGroupSize: 3,
                   exactDupGroupKey: "g1", similarDupGroupKey: "v1"),
            F.item("a2", sizeBytes: 100, exactDupGroupSize: 2, similarDupGroupSize: 3,
                   exactDupGroupKey: "g1", similarDupGroupKey: "v1"),
            F.item("ab", sizeBytes: 80, similarDupGroupSize: 3, similarDupGroupKey: "v1"),
            // 与精确组完全重合的簇 → 剔除
            F.item("c1", sizeBytes: 70, exactDupGroupSize: 2, similarDupGroupSize: 2,
                   exactDupGroupKey: "g2", similarDupGroupKey: "v2"),
            F.item("c2", sizeBytes: 70, exactDupGroupSize: 2, similarDupGroupSize: 2,
                   exactDupGroupKey: "g2", similarDupGroupKey: "v2"),
        ])
        let exact = row(s, .exactDup)!
        let visual = row(s, .visualDup)!
        XCTAssertEqual(100 + 70, exact.bytes, "(100+100−100) + (70+70−70)")
        XCTAssertEqual(1, visual.count, "只剩 {ab} 一个有效簇")
        XCTAssertEqual(80, visual.bytes, "ab 已由精确行扣过 keeper，不再扣")
        XCTAssertEqual("ab", visual.coverUri)
        XCTAssertEqual(exact.bytes + visual.bytes, s.totalBytes)
    }

    // MARK: - STALE_SCREENSHOT

    func testStaleScreenshotCountsOnlyPhotosOlderThanYearNotTakenByDupRows() {
        let year: Int64 = OrganizeThresholds.yearMillis
        let s = suggestions([
            F.item("stale", captureDate: now - year - 1, sizeBytes: 10, isScreenshot: true),
            F.item("fresh", captureDate: now - year + 1, sizeBytes: 20, isScreenshot: true),
            // captureDate = 0 未知时间戳：保守不判过期
            F.item("unknown", captureDate: 0, sizeBytes: 30, isScreenshot: true),
            // 被精确重复行取走的过期截图不再计入
            F.item("stale-dup", captureDate: now - year - 1, sizeBytes: 40, exactDupGroupSize: 2,
                   exactDupGroupKey: "g1", isScreenshot: true),
            F.item("stale-dup-2", captureDate: now - year - 1, sizeBytes: 40, exactDupGroupSize: 2,
                   exactDupGroupKey: "g1", isScreenshot: true),
            // 普通老照片不是截图
            F.item("old-photo", captureDate: now - year - 1, sizeBytes: 50),
        ])
        let r = row(s, .staleScreenshot)!
        XCTAssertEqual(1, r.count)
        XCTAssertEqual(10, r.bytes)
        XCTAssertEqual(r.bytes, r.potentialBytes)
        XCTAssertTrue(r.preselected)
        XCTAssertEqual(CleanupSuggestionTarget.category(.screenContent), r.target)
        XCTAssertEqual(10 + 40, s.totalBytes, "Hero = 过期截图 10 + 精确组 (40+40−40)")
    }

    // MARK: - APP_NOISE

    func testAppNoiseCountsIMSourcePhotosExcludingFavorites() {
        let s = suggestions([
            F.item("wx1", sizeBytes: 10, relativePath: "Pictures/WeChat/wx1.jpg"),
            F.item("wx2", sizeBytes: 20, relativePath: "Pictures/WeChat/wx2.jpg", isFavorite: true),
            F.item("wa1", sizeBytes: 30, relativePath: "Pictures/WhatsApp/Media/IMG1.jpg"),
            F.item("cam", sizeBytes: 40, relativePath: "DCIM/Camera/IMG2.jpg"),
        ])
        let r = row(s, .appNoise)!
        XCTAssertEqual(2, r.count)
        XCTAssertEqual(40, r.bytes)
        XCTAssertEqual([.wechat, .whatsapp], r.sources)
        XCTAssertTrue(r.preselected)
        XCTAssertEqual(.sourceList, r.target)
        XCTAssertEqual(40, s.totalBytes)
    }

    func testAppNoiseSkipsItemsAlreadyTakenByEarlierRows() {
        let s = suggestions([
            // 微信来源且在精确组 → 先到先得归完全重复行
            F.item("wx-dup", sizeBytes: 10, relativePath: "Pictures/WeChat/a.jpg",
                   exactDupGroupSize: 2, exactDupGroupKey: "g1"),
            F.item("wx-dup2", sizeBytes: 10, relativePath: "Pictures/WeChat/b.jpg",
                   exactDupGroupSize: 2, exactDupGroupKey: "g1"),
            F.item("wx-solo", sizeBytes: 20, relativePath: "Pictures/WeChat/c.jpg"),
        ])
        XCTAssertEqual(1, row(s, .appNoise)!.count)
        XCTAssertEqual(20, row(s, .appNoise)!.bytes)
    }

    // MARK: - LARGE_PHOTO

    func testLargePhotoIsListedOnlyAndNeverCountsTowardHero() {
        let s = suggestions([
            F.item("big", sizeBytes: 30_000_000, pixelArea: 60_000_000),
            F.item("stale", captureDate: now - OrganizeThresholds.yearMillis - 1, sizeBytes: 10, isScreenshot: true),
            // 大视频不进建议
            F.item("big-video", isVideo: true, sizeBytes: 500_000_000, pixelArea: nil),
        ])
        let r = row(s, .largePhoto)!
        XCTAssertEqual(1, r.count)
        XCTAssertEqual(0, r.bytes)
        XCTAssertEqual(30_000_000, r.potentialBytes)
        XCTAssertFalse(r.preselected)
        XCTAssertEqual(30_000_000, r.displayBytes, "仅列出行显示 potentialBytes")
        XCTAssertEqual(CleanupSuggestionTarget.category(.largeFiles), r.target)
        XCTAssertEqual(10, s.totalBytes, "Hero 不含大文件照片")
        XCTAssertEqual(10, row(s, .staleScreenshot)!.displayBytes)
    }

    // MARK: - 不进建议

    func testLowQualityCategoriesAndVideosNeverEnterSuggestions() {
        let s = suggestions([
            F.item("blurry", sizeBytes: 10, blurScore: 10),
            F.item("portrait", sizeBytes: 20, hasFace: true, faceQualityScore: 0.1),
            F.item("recording", isVideo: true, sizeBytes: 30, isScreenRecording: true),
            F.item("video", isVideo: true, sizeBytes: 40),
        ])
        XCTAssertTrue(s.rows.isEmpty)
        XCTAssertEqual(0, s.totalBytes)
    }

    // MARK: - 行序 / 对账

    func testRowsFollowConfidenceOrderAndZeroHitRowsAreRemoved() {
        let s = suggestions([
            F.item("a1", sizeBytes: 100, exactDupGroupSize: 2, exactDupGroupKey: "g1"),
            F.item("a2", sizeBytes: 100, exactDupGroupSize: 2, exactDupGroupKey: "g1"),
            F.item("b1", sizeBytes: 100, similarDupGroupSize: 2, similarDupGroupKey: "v1"),
            F.item("b2", sizeBytes: 100, similarDupGroupSize: 2, similarDupGroupKey: "v1"),
            F.item("stale", captureDate: now - OrganizeThresholds.yearMillis - 1, sizeBytes: 10, isScreenshot: true),
            F.item("wx", sizeBytes: 20, relativePath: "Pictures/WeChat/x.jpg"),
            F.item("big", sizeBytes: 30_000_000, pixelArea: 60_000_000),
        ])
        XCTAssertEqual([.exactDup, .visualDup, .staleScreenshot, .appNoise, .largePhoto], s.rows.map(\.kind))
        XCTAssertEqual(100 + 100 + 10 + 20, s.totalBytes)
        XCTAssertEqual(s.totalBytes, s.rows.filter(\.preselected).reduce(0) { $0 + $1.displayBytes },
                       "Hero = 预选行显示值之和（逐行对账）")

        let onlyStale = suggestions([
            F.item("stale", captureDate: now - OrganizeThresholds.yearMillis - 1, sizeBytes: 10, isScreenshot: true),
        ])
        XCTAssertEqual([.staleScreenshot], onlyStale.rows.map(\.kind))
    }
}
