import XCTest
@testable import PoLang

final class ChatMediaHandleTests: XCTestCase {
    func testHandleIdParsingAcceptsSupportedAndRejectsMalformed() {
        let id = "012345abcdef"
        let accepted = [id, "scan/\(id)", "handle: scan/\(id)", "local://scan/\(id)#photos", "local://scan/\(id)#videos"]
        for spelling in accepted {
            XCTAssertEqual(ChatMediaHandle.id(from: spelling), id, "spelling=\(spelling)")
        }
        for malformed in ["", "scan/not-a-handle", "local://people/012345abcdef#photos", "../012345abcdef"] {
            XCTAssertNil(ChatMediaHandle.id(from: malformed), "应拒绝：\(malformed)")
        }
    }

    func testProgramHandlesAndPayloadDecodeKeepDeclarationOrder() {
        let program = "a = local://scan/012345abcdef#photos\n" +
            "b = local://scan/fedcba321001#videos\n" +
            "c = local://scan/012345abcdef#photos"
        XCTAssertEqual(ChatMediaHandle.ids(in: program), ["012345abcdef", "fedcba321001"], "保序 + 去重")

        let payload = #"[{"id":11,"captureDate":1000},{"id":22,"captureDate":2000,"mediaType":"VIDEO"}]"#
        let entries = ChatMediaHandle.entries(from: payload)
        XCTAssertEqual(entries.map(\.id), [11, 22])
        XCTAssertEqual(entries.map(\.mediaType), ["PHOTO", "VIDEO"], "缺 mediaType 默认 PHOTO")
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
