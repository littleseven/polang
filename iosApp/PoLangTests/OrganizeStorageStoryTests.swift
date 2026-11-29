import XCTest
@testable import PoLang

/// 空间去哪了（organize.yaml §2.storage）：三段互斥（照片不含截图 / 视频不含录屏 / 截图含录屏）、
/// 来源账本（Top3 不含 OTHER）、来源列表开关判据。
final class OrganizeStorageStoryTests: XCTestCase {

    private typealias F = OrganizeTestFixtures

    func testThreeSegmentsAreMutuallyExclusiveAndSumToTotal() {
        let story = OrganizeStorageStory.of([
            F.item("p1", sizeBytes: 100),
            F.item("shot", sizeBytes: 30, isScreenshot: true),
            F.item("v1", isVideo: true, sizeBytes: 200),
            F.item("rec", isVideo: true, sizeBytes: 50, isScreenRecording: true),
        ])
        XCTAssertEqual(130, story.photoBytes, "照片总账含截图照片")
        XCTAssertEqual(250, story.videoBytes, "视频总账含录屏")
        XCTAssertEqual(80, story.screenshotBytes, "截图含录屏")
        XCTAssertEqual(30, story.screenshotPhotoBytes)
        XCTAssertEqual(100, story.photoPartBytes, "照片不含截图")
        XCTAssertEqual(200, story.videoPartBytes, "视频不含录屏")
        XCTAssertEqual(80, story.screenshotPartBytes)
        XCTAssertEqual(380, story.totalBytes)
        XCTAssertEqual(1.0, story.sharesOf(story.photoPartBytes)
            + story.sharesOf(story.videoPartBytes)
            + story.sharesOf(story.screenshotPartBytes), accuracy: 1e-9)
        XCTAssertTrue(story.hasStackedBar)
    }

    func testUnknownSizesGiveZeroSharesAndNoStackedBar() {
        let story = OrganizeStorageStory.of([F.item("p1", sizeBytes: 0)])
        XCTAssertEqual(0, story.totalBytes)
        XCTAssertEqual(0, story.sharesOf(0), accuracy: 1e-9)
        XCTAssertFalse(story.hasStackedBar)
    }

    func testSourceLedgersSortByBytesDescAndTop3ExcludesOther() {
        let story = OrganizeStorageStory.of([
            F.item("o1", sizeBytes: 500),   // 无路径 → OTHER（最大账本，Top3 仍不含它）
            F.item("wx", sizeBytes: 300, relativePath: "Pictures/WeChat/a.jpg"),
            F.item("wa", sizeBytes: 200, relativePath: "Pictures/WhatsApp/a.jpg"),
            F.item("tg", sizeBytes: 100, relativePath: "Pictures/Telegram/a.jpg"),
            F.item("qq", sizeBytes: 50, relativePath: "Pictures/QQ/a.jpg"),
        ])
        XCTAssertEqual([.other, .wechat, .whatsapp, .telegram, .qq], story.sourceLedgers.map(\.source))
        XCTAssertEqual([500, 300, 200, 100, 50], story.sourceLedgers.map(\.bytes))
        XCTAssertEqual([.wechat, .whatsapp, .telegram], story.topSourceLedgers.map(\.source), "Top3 不含 OTHER")
        XCTAssertEqual([.wechat, .whatsapp, .telegram, .qq], story.namedSourceLedgers.map(\.source))
        XCTAssertTrue(OrganizeStorageStory.shouldShowSourceListEntry(story.sourceLedgers), "含 OTHER 共 5 > 3")
        XCTAssertFalse(OrganizeStorageStory.shouldShowSourceListEntry(Array(story.sourceLedgers.prefix(3))))
    }

    func testZeroByteSourcesAreNotListed() {
        let story = OrganizeStorageStory.of([
            F.item("cam", sizeBytes: 100, relativePath: "DCIM/Camera/a.jpg"),
            F.item("wx", sizeBytes: 0, relativePath: "Pictures/WeChat/a.jpg"),
        ])
        XCTAssertEqual([.camera], story.sourceLedgers.map(\.source))
        XCTAssertEqual(1, story.sourceLedgers[0].count)
    }
}
