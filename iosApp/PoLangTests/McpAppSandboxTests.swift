import XCTest
@testable import PoLang

final class McpAppSandboxTests: XCTestCase {
    func testSandboxUsesOpaqueIframeAndNoNativeMediaBridge() {
        let document = McpAppSandboxDocument.make(
            html: "<html><script>document.body.textContent='ok'</script></html>",
            metadata: [:])

        XCTAssertTrue(document.contains("sandbox=\"allow-scripts\""))
        XCTAssertFalse(document.contains("allow-same-origin"))
        XCTAssertTrue(document.contains("connect-src 'none'"))
        XCTAssertFalse(document.contains("content://"))
        XCTAssertFalse(document.contains("file://"))
        XCTAssertTrue(document.contains("mcp-app-host.invalid"))
    }

    func testToolInputAndResultAreEncodedBeforeEnteringSandbox() {
        let document = McpAppSandboxDocument.make(
            html: "<p>weather</p>", metadata: [:],
            toolInputJson: "{\"city\":\"北京\"}",
            toolResultJson: "{\"temperature\":20}")

        XCTAssertTrue(document.contains("ui/notifications/tool-input"))
        XCTAssertTrue(document.contains("ui/notifications/tool-result"))
        XCTAssertFalse(document.contains("{\"city\":\"北京\"}"))
    }

    func testDeclaredCspOriginsAreExplicitAndHttpsOnly() {
        let document = McpAppSandboxDocument.make(
            html: "<p>map</p>",
            metadata: [
                "ui": [
                    "csp": [
                        "resourceDomains": ["https://tiles.example", "file:///private"],
                        "connectDomains": ["https://api.example"],
                    ],
                ],
            ])

        XCTAssertTrue(document.contains("https://tiles.example"))
        XCTAssertTrue(document.contains("https://api.example"))
        XCTAssertFalse(document.contains("file:///private"))
    }

    func testResourceLookupStaysInsidePrivateCache() throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: root) }
        let store = McpAppResourceStore(root: root)
        try store.cacheResource(serverId: "weather", hash: "abc", html: "<p>sunny</p>", metadata: [:])

        XCTAssertEqual(try store.readResource(serverId: "weather", hash: "abc").html, "<p>sunny</p>")
        XCTAssertThrowsError(try store.readResource(serverId: "../escape", hash: "abc"))
        XCTAssertThrowsError(try store.readResource(serverId: "weather", hash: "../abc"))
    }
}
