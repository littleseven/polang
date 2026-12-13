import XCTest
import SharedKit
@testable import PoLang

@MainActor
final class LegacyArtifactMigrationTests: XCTestCase {
    private var directory: URL!
    private var history: ChatHistoryStore!

    override func setUp() {
        super.setUp()
        directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        history = ChatHistoryStore(directory: directory)
    }

    override func tearDown() {
        if let directory { try? FileManager.default.removeItem(at: directory) }
        history = nil
        super.tearDown()
    }

    func testMigratesAllLegacyArtifactKindsWithoutRerunningTools() async throws {
        let group = OptimizeCandidateGroup(
            sourceImageUri: "file:///source.jpg", scene: "portrait", recommendedIndex: 0,
            candidates: [], usedFingerprints: [], drawIndex: 0)
        let report = MessagePartCleanupReport(
            partId: "report", planId: "plan-1", freedBytes: 100, trashedCount: 1,
            selectedCount: 1, byCategory: [:], completedAt: 1)
        let browser = MessagePartBrowserLive(
            partId: "browser", sessionId: "b1", state: .outputAvailable,
            currentUrl: "https://example.com", pageTitle: "Example", frameJpegBase64: nil,
            actions: [], actionCount: 0, resultSummary: "done", errorReason: nil)
        let app = MessagePartInteractiveApp(
            partId: "app", toolCallId: "mcp-1", serverId: "weather", toolName: "weather",
            internalToolName: "mcp_weather__weather", resourceUri: "ui://weather/app",
            resourceHash: "abc", argumentsJson: "{}", inputSchemaJson: "{}", resultText: "sunny",
            resultSnapshotId: "result-1", modelContextText: nil, state: .outputAvailable,
            displayMode: .inline, measuredHeightPx: nil, summary: "sunny",
            serverOrigin: "https://weather.example")
        let parts: [MessagePart] = [
            MessagePartChart(partId: "chart", svg: "<svg/>", state: .outputAvailable),
            MessagePartHtmlCard(partId: "html", html: "<p>hello</p>", meta: HtmlCardMeta(), state: .outputAvailable),
            MessagePartOpenUiCard(partId: "openui", program: "root = Card([])", fallbackSummary: "Card", viewState: nil, langVersion: nil),
            MessagePartOptimizeCandidates(partId: "optimize", group: group),
            MessagePartEditResult(partId: "edit", ref: "file:///edit.jpg", description: "Done", suggestions: [], saved: false),
            MessagePartCleanupPlan(partId: "plan", planId: "plan-1", notice: nil),
            report,
            browser,
            app,
        ]
        history.saveMessages(sessionId: "s", messages: [
            ChatMessage.make(id: "m1", type: .text, role: .assistant, parts: parts),
            ChatMessage.make(id: "user", type: .image, role: .user, imageUri: "file:///user.jpg", parts: [
                MessagePartImage(partId: "image", ref: "file:///user.jpg", saved: false),
            ]),
        ])

        try await LegacyArtifactMigration(store: IosAgentComposition.shared.artifactStore).migrateSession(
            history: history, sessionId: "s")

        let migrated = history.loadMessages(sessionId: "s")
        XCTAssertEqual(migrated[0].parts.count, parts.count)
        XCTAssertTrue(migrated[0].parts.allSatisfy { $0 is MessagePartArtifactRef })
        XCTAssertTrue(migrated[1].parts[0] is MessagePartImage)
        let first = migrated[0].parts[0] as? MessagePartArtifactRef
        XCTAssertEqual(first?.artifactId, "legacy:m1:chart")
        let chart = try await IosAgentComposition.shared.artifactStore.revision(
            artifactId: "legacy:m1:chart", revisionId: "r1")
        XCTAssertEqual((chart?.content as? ArtifactContentText)?.value, "<svg/>")
        let restoredApp = try await IosAgentComposition.shared.artifactStore.revision(
            artifactId: "legacy:m1:app", revisionId: "r1")
        XCTAssertEqual(restoredApp?.metadata["resourceUri"], "ui://weather/app")

        try await LegacyArtifactMigration(store: IosAgentComposition.shared.artifactStore).migrateSession(
            history: history, sessionId: "s")
        XCTAssertEqual(history.loadMessages(sessionId: "s")[0].parts.count, parts.count)
        try await IosAgentComposition.shared.artifactStore.deleteSession(sessionId: "s")
    }
}
