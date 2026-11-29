import XCTest
@testable import PoLang

final class ChatMediaPreviewTargetTests: XCTestCase {
    func testFilePreviewUsesModificationDateInsteadOfEpoch() throws {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try Data([1]).write(to: url)
        let modified = Date(timeIntervalSince1970: 1_700_000_000)
        try FileManager.default.setAttributes([.modificationDate: modified], ofItemAtPath: url.path)
        defer { try? FileManager.default.removeItem(at: url) }

        let target = ChatMediaPreviewResolver.target(uris: [url.path], clicked: url.path)

        XCTAssertEqual(target?.items.first?.captureDate, Int64(modified.timeIntervalSince1970 * 1000))
    }

    func testEditableResultMetadataReachesPreviewTarget() {
        let target = ChatMediaPreviewResolver.target(
            uris: ["/tmp/generated.jpg"], clicked: "/tmp/generated.jpg",
            editableResultUris: ["/tmp/generated.jpg"])
        XCTAssertEqual(target?.editableResultUris, ["/tmp/generated.jpg"])
        XCTAssertNil(ChatMediaPreviewResolver.target(
            uris: [], clicked: "", editableResultUris: []))
    }
}
