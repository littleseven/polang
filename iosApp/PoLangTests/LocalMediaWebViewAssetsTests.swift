import XCTest
import WebKit
@testable import PoLang

private final class FakeMediaSchemeTask: NSObject, WKURLSchemeTask {
    let request: URLRequest
    var response: URLResponse?
    var receivedData = Data()
    var failure: Error?
    let finished = XCTestExpectation(description: "scheme task finished")
    let failed = XCTestExpectation(description: "scheme task failed")

    init(url: URL) {
        request = URLRequest(url: url)
        finished.assertForOverFulfill = false
        failed.assertForOverFulfill = false
    }

    func didReceive(_ response: URLResponse) { self.response = response }
    func didReceive(_ data: Data) { receivedData.append(data) }
    func didFinish() { finished.fulfill() }
    func didFailWithError(_ error: Error) {
        failure = error
        failed.fulfill()
    }
}

final class LocalMediaWebViewAssetsTests: XCTestCase {
    func testMediaIdsSupportPositiveAndNegativeValuesOnly() {
        XCTAssertEqual(LocalMediaWebViewAssets.mediaId(from: URL(string: "media://123")!), 123)
        XCTAssertEqual(LocalMediaWebViewAssets.mediaId(from: URL(string: "media://-456")!), -456)
        XCTAssertNil(LocalMediaWebViewAssets.mediaId(from: URL(string: "media://not-a-number")!))
        XCTAssertNil(LocalMediaWebViewAssets.mediaId(from: URL(string: "https://123")!))
    }

    func testMediaScriptTurnsVideosIntoPreviewablePosters() {
        XCTAssertTrue(LocalMediaWebViewAssets.mediaScript.contains("video[src^=\"media://\"]"))
        XCTAssertTrue(LocalMediaWebViewAssets.mediaScript.contains("polang-media-view://"))
        XCTAssertTrue(LocalMediaWebViewAssets.mediaScript.contains("replaceWith"))
    }

    func testSchemeHandlerDeliversResolvedImageBytes() {
        let url = URL(string: "media://123")!
        let task = FakeMediaSchemeTask(url: url)
        let payload = LocalMediaPayload(data: Data([1, 2, 3]), mimeType: "image/jpeg")
        let handler = LocalMediaSchemeHandler(
            resolve: { id in id == 123 ? "asset-1" : nil },
            load: { localId in localId == "asset-1" ? payload : nil })

        handler.webView(WKWebView(), start: task)

        wait(for: [task.finished], timeout: 1)
        XCTAssertEqual(task.receivedData, payload.data)
        XCTAssertEqual(task.response?.mimeType, "image/jpeg")
        XCTAssertNil(task.failure)
    }

    func testUnknownMediaFailsWithoutFinishing() {
        let task = FakeMediaSchemeTask(url: URL(string: "media://999")!)
        let handler = LocalMediaSchemeHandler(
            resolve: { _ in nil },
            load: { _ in nil })

        handler.webView(WKWebView(), start: task)

        wait(for: [task.failed], timeout: 1)
        XCTAssertNotNil(task.failure)
        XCTAssertTrue(task.receivedData.isEmpty)
    }
}
