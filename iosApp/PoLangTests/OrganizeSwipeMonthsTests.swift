import XCTest
@testable import PoLang

/// 按月回顾（organize.yaml §2 tools.tiles.month_review + §5 admission.month_filter）：
/// 本地月份分桶（新→旧）、封面忽略截图、建队按 [start, end) 过滤。
final class OrganizeSwipeMonthsTests: XCTestCase {

    private typealias F = OrganizeTestFixtures
    private var cal: Calendar { F.gregorianShanghai }
    private var now: Int64 { F.now }

    func testBucketizeGroupsByLocalMonthNewestFirstWithNonScreenshotCover() {
        let months = SwipeMonths.bucketize([
            F.item("nov-early", captureDate: F.date(2026, 11, 2)),
            F.item("nov-late", captureDate: F.date(2026, 11, 28)),
            F.item("nov-shot", captureDate: F.date(2026, 11, 30), isScreenshot: true),
            F.item("oct-shot", captureDate: F.date(2026, 10, 20), isScreenshot: true),
            F.item("oct-shot-2", captureDate: F.date(2026, 10, 5), isScreenshot: true),
            // 视频与未知时间戳不入桶
            F.item("video", isVideo: true, captureDate: F.date(2026, 11, 5)),
            F.item("unknown", captureDate: 0),
            // 东八区 2026-11-01 00:30 = UTC 10-31 16:30，按本地时区归 11 月
            F.item("tz-edge", captureDate: F.date(2026, 11, 1, 0) + 30 * 60_000),
        ], now: now, calendar: cal)

        XCTAssertEqual([2026 * 100 + 11, 2026 * 100 + 10], months.map { $0.year * 100 + $0.month })
        let nov = months[0]
        XCTAssertEqual(4, nov.count, "含截图在内的照片张数（截图也算可回顾内容）")
        XCTAssertEqual("nov-late", nov.coverUri, "封面 = 该月最新一张非截图照片")
        XCTAssertEqual(F.date(2026, 11, 1, 0), nov.startMs)
        XCTAssertEqual(F.date(2026, 12, 1, 0), nov.endMs)
        let oct = months[1]
        XCTAssertEqual(2, oct.count)
        XCTAssertNil(oct.coverUri, "整月只有截图 → 无封面（由瓷贴层跳过取下一个有封面的月份）")
    }

    func testBucketizeEmptyWithoutDatedPhotos() {
        XCTAssertTrue(SwipeMonths.bucketize([F.item("v", isVideo: true), F.item("u", captureDate: 0)],
                                            now: now, calendar: cal).isEmpty)
    }

    func testRangeContainingUsesLocalCalendar() {
        let novStart = F.date(2026, 11, 1, 0)
        let range = SwipeMonths.rangeContaining(startMs: novStart, calendar: cal)
        XCTAssertEqual(novStart, range.startMs)
        XCTAssertEqual(F.date(2026, 12, 1, 0), range.endMs)
        XCTAssertEqual("2026-11", SwipeMonth.key(year: 2026, month: 11))
    }

    func testQueueBuilderMonthFilterKeepsOnlyThatMonth() {
        let novStart = F.date(2026, 11, 1, 0)
        let items = [
            F.item("nov-blur", captureDate: F.date(2026, 11, 10), blurScore: 10),
            F.item("nov-shot", captureDate: F.date(2026, 11, 12), isScreenshot: true),
            F.item("oct-plain", captureDate: F.date(2026, 10, 12)),
            F.item("dec-edge", captureDate: F.date(2026, 12, 1, 0)), // end 边界不含
        ]
        let range = SwipeMonths.rangeContaining(startMs: novStart, calendar: cal)
        let full = SwipeQueueBuilder.build(items, now: now)
        XCTAssertEqual(4, full.count)
        let novOnly = SwipeQueueBuilder.build(items, now: now, captureRange: range.startMs ..< range.endMs)
        XCTAssertEqual(["nov-shot", "nov-blur"], novOnly.map(\.uri), "桶序截图先于模糊，且只含该月")
    }
}
