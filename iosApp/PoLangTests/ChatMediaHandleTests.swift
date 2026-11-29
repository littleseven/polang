import XCTest
@testable import PoLang

final class ChatMediaHandleTests: XCTestCase {
    func testAcceptsSupportedHandleSpellings() {
        let id = "012345abcdef"
        XCTAssertEqual(ChatMediaHandle.id(from: id), id)
        XCTAssertEqual(ChatMediaHandle.id(from: "scan/\(id)"), id)
        XCTAssertEqual(ChatMediaHandle.id(from: "handle: scan/\(id)"), id)
        XCTAssertEqual(ChatMediaHandle.id(from: "local://scan/\(id)#photos"), id)
        XCTAssertEqual(ChatMediaHandle.id(from: "local://scan/\(id)#videos"), id)
    }

    func testRejectsMalformedOrAmbiguousHandles() {
        XCTAssertNil(ChatMediaHandle.id(from: ""))
        XCTAssertNil(ChatMediaHandle.id(from: "scan/not-a-handle"))
        XCTAssertNil(ChatMediaHandle.id(from: "local://people/012345abcdef#photos"))
        XCTAssertNil(ChatMediaHandle.id(from: "../012345abcdef"))
    }

    func testProgramHandlesKeepDeclarationOrderAndDeduplicate() {
        let program = "a = local://scan/012345abcdef#photos\n" +
            "b = local://scan/fedcba321001#videos\n" +
            "c = local://scan/012345abcdef#photos"
        XCTAssertEqual(ChatMediaHandle.ids(in: program), ["012345abcdef", "fedcba321001"])
    }

    func testPayloadDecodeKeepsEntryOrderAndDefaultsToPhoto() {
        let payload = #"[{"id":11,"captureDate":1000},{"id":22,"captureDate":2000,"mediaType":"VIDEO"}]"#
        let entries = ChatMediaHandle.entries(from: payload)
        XCTAssertEqual(entries.map(\.id), [11, 22])
        XCTAssertEqual(entries.map(\.mediaType), ["PHOTO", "VIDEO"])
        XCTAssertEqual(entries.map(\.captureDate), [1000, 2000])
        XCTAssertTrue(ChatMediaHandle.entries(from: "not-json").isEmpty)
    }

    func testChatPrivateFilePathsAreRecognized() {
        XCTAssertEqual(ChatMediaPath.path(from: "/tmp/chat.jpg"), "/tmp/chat.jpg")
        XCTAssertEqual(ChatMediaPath.path(from: "file:///tmp/chat%20one.jpg"), "/tmp/chat one.jpg")
        XCTAssertNil(ChatMediaPath.path(from: "ABCD-LOCAL-IDENTIFIER"))
        XCTAssertNil(ChatMediaPath.path(from: "https://example.com/a.jpg"))
    }
}
