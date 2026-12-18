import XCTest
@testable import PoLang

final class OrganizeAppSourceCatalogTests: XCTestCase {
    private typealias F = OrganizeTestFixtures
    private let day: Int64 = 86_400_000

    func testCatalogCoversTwentyApprovedApps() {
        let expected: Set<OrganizeAppSource> = [
            .wechat, .qq, .douyin, .xiaohongshu, .kuaishou, .weibo,
            .whatsapp, .telegram, .instagram, .messenger, .facebook, .tiktok,
            .snapchat, .x, .pinterest, .signal, .line, .kakaoTalk, .zalo, .viber,
        ]
        XCTAssertEqual(expected, Set(OrganizeAppSource.allCases.filter(\.isChatApp)))
    }

    func testPackageAndAliasResolutionDoesNotSubstringMatch() {
        XCTAssertEqual(.whatsapp, OrganizeAppSource.of(relativePath: "DCIM/WhatsApp/Media/WhatsApp Images").source)
        XCTAssertEqual(.other, OrganizeAppSource.of(relativePath: "Pictures/MYQQFILES").source)
        XCTAssertEqual(.download, OrganizeAppSource.of(relativePath: "Downloads").source)
        XCTAssertEqual(.qq, OrganizeAppSource.of(relativePath: "Android/media/com.tencent.mobileqq/Tencent/QQfile_recv").source)
    }

    func testOriginDistinguishesReceivedSentSavedAndUnknown() {
        XCTAssertEqual(.received, OrganizeAppSource.of(relativePath: "WhatsApp/Media/WhatsApp Images").origin)
        XCTAssertEqual(.sentCopy, OrganizeAppSource.of(relativePath: "WhatsApp/Media/WhatsApp Images/Sent").origin)
        XCTAssertEqual(.saved, OrganizeAppSource.of(relativePath: "Pictures/Instagram").origin)
        XCTAssertEqual(.unknown, OrganizeAppSource.of(relativePath: "Android/media/com.zhiliaoapp.musically/new-cache").origin)
    }

    func testReceivedWaitsNinetyDaysAndSavedNeverPreselects() {
        let now = F.now
        let recent = F.item("recent", captureDate: now - 89 * day, sizeBytes: 100,
                            relativePath: "WhatsApp/Media/WhatsApp Images/recent.jpg")
        let old = F.item("old", captureDate: now - 90 * day, sizeBytes: 100,
                         relativePath: "WhatsApp/Media/WhatsApp Images/old.jpg")
        let viewed = F.item("viewed", captureDate: now - 100 * day, sizeBytes: 100,
                            relativePath: "WhatsApp/Media/WhatsApp Images/viewed.jpg", lastViewedAt: now - day)
        let saved = F.item("saved", captureDate: now - 100 * day, sizeBytes: 100,
                           relativePath: "Pictures/Instagram/saved.jpg")
        XCTAssertFalse(CleanupSourcePolicy.shouldPreselect(recent, now: now))
        XCTAssertTrue(CleanupSourcePolicy.shouldPreselect(old, now: now))
        XCTAssertFalse(CleanupSourcePolicy.shouldPreselect(viewed, now: now))
        XCTAssertFalse(CleanupSourcePolicy.shouldPreselect(saved, now: now))
    }

    func testSentRequiresNonSentSurvivorAndKeeperPrefersOriginal() {
        let sent = F.item("sent", captureDate: F.now - 100 * day, sizeBytes: 300,
                          relativePath: "WhatsApp/Media/WhatsApp Images/Sent/sent.jpg",
                          exactDupGroupSize: 2, exactDupGroupKey: "g1")
        let original = F.item("original", captureDate: F.now - 100 * day, sizeBytes: 100,
                              relativePath: "DCIM/Camera/original.jpg",
                              exactDupGroupSize: 2, exactDupGroupKey: "g1")
        XCTAssertFalse(CleanupSourcePolicy.shouldPreselect(sent, now: F.now))
        XCTAssertTrue(CleanupSourcePolicy.shouldPreselect(sent, now: F.now, hasNonSentSurvivor: true))

        let suggestions = CleanupSuggestions.of([sent, original], now: F.now)
        let exact = try! XCTUnwrap(suggestions.rows.first { $0.kind == .exactDup })
        XCTAssertEqual(300, exact.bytes, "非 Sent 原件必须保留，Sent 副本进入默认删除候选")
    }

    func testUnknownPhotoKitMetadataIsConservative() {
        let item = F.item("icloud", captureDate: F.now - 100 * day, sizeBytes: 100)
        let resolved = OrganizeAppSource.of(item: item)
        XCTAssertEqual(.other, resolved.source)
        XCTAssertEqual(.unknown, resolved.origin)
        XCTAssertFalse(CleanupSourcePolicy.shouldPreselect(item, now: F.now))
    }
}
