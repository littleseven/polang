import XCTest
@testable import PoLang

final class CleanupPlanBuilderTests: XCTestCase {
    func testPlanGroupsByOriginAndOnlyPreselectsEligibleItems() {
        let day: Int64 = 86_400_000
        let now: Int64 = 1_800_000_000_000
        let received = OrganizeItem(
            uri: "received", captureDate: now - 100 * day, sizeBytes: 100,
            sourceAlbum: "WhatsApp Images", originalFilename: "received.jpg")
        let saved = OrganizeItem(
            uri: "saved", captureDate: now - 100 * day, sizeBytes: 200,
            sourceAlbum: "Instagram", originalFilename: "saved.jpg")
        let draft = CleanupDraftPlan.build(from: [received, saved], now: now)

        XCTAssertEqual(Set(["received"]), draft.preselectedUris)
        XCTAssertTrue(draft.sections.contains { $0.origin == .received && $0.items.map(\.uri) == ["received"] })
        XCTAssertTrue(draft.sections.contains { $0.origin == .saved && $0.items.map(\.uri) == ["saved"] })
        XCTAssertFalse(draft.sections.flatMap(\.items).contains { $0.isVideo })
    }

    func testDuplicateGroupsShareOneOriginSectionWithStableIdentity() {
        let now: Int64 = 1_800_000_000_000
        let items = ["a1", "a2", "b1", "b2"].map { uri in
            OrganizeItem(
                uri: uri, sizeBytes: 100, sourceAlbum: "Camera",
                exactDupGroupSize: 2, exactDupGroupKey: String(uri.prefix(1)))
        }
        let draft = CleanupDraftPlan.build(from: items, now: now)
        XCTAssertEqual(2, draft.preselectedUris.count)
        XCTAssertEqual(1, draft.sections.count)
        XCTAssertEqual(1, Set(draft.sections.map(\.id)).count)
    }
}
