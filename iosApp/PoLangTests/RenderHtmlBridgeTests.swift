import XCTest
@testable import PoLang

final class RenderHtmlBridgeTests: XCTestCase {
    func testCardIsDeliveredBeforeObservationResumesTheAgent() {
        let delivered = expectation(description: "card and observation delivered")
        delivered.expectedFulfillmentCount = 2
        var events: [String] = []
        RenderHtmlBridge.onRenderHtml = { _ in
            events.append("card")
            delivered.fulfill()
        }
        defer { RenderHtmlBridge.onRenderHtml = nil }

        RenderHtmlBridge.shared.renderHtml(
            html: "<p>report</p>", summary: "report", display: nil) { _ in
                events.append("observation")
                delivered.fulfill()
            }

        wait(for: [delivered], timeout: 1)
        XCTAssertEqual(events, ["card", "observation"])
    }
}
