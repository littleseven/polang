import XCTest
import SharedKit
@testable import PoLang

@MainActor
final class ChatTurnDeliveryTests: XCTestCase {
    private var directory: URL!
    private var history: ChatHistoryStore!
    private var store: ChatConversationStore!

    override func setUp() {
        super.setUp()
        directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        history = ChatHistoryStore(directory: directory)
        store = ChatConversationStore(
            history: history,
            artifacts: IosAgentComposition.shared.artifactStore)
    }

    override func tearDown() {
        if let directory { try? FileManager.default.removeItem(at: directory) }
        store = nil
        super.tearDown()
    }

    func testBeijingPhotoSearchDeliversOneNativeArtifactAfterInvalidFinalResponse() async throws {
        let delivery = ChatTurnDelivery(store: store)
        try await delivery.begin(context: makeContext(intent: .viewPhotos), query: "北京照片")
        delivery.onToolResult(
            toolName: "search_media",
            resultText: "找到 103 张「北京」的照片（数据句柄 handle: scan/a1b2c3d4e5f6）")

        let messageId = try await delivery.finish(
            text: "not a valid final program", deliverables: ["VIEW_PHOTOS"],
            reasoning: [], sources: [], performance: nil)

        let messages = try XCTUnwrap(history.loadMessages(sessionId: "session-1"))
        XCTAssertEqual(messages.count, 1)
        XCTAssertEqual(messageId, "agent_turn-1")
        XCTAssertEqual(messages[0].parts.count, 1)
        let ref = try XCTUnwrap(messages[0].parts[0] as? MessagePartArtifactRef)
        XCTAssertEqual(ref.presentationHint, RendererHint.nativePhotoGrid.name)
        let artifact = try await IosAgentComposition.shared.artifactStore.artifact(artifactId: ref.artifactId)
        XCTAssertEqual(artifact?.kind, .photoSet)
        try await IosAgentComposition.shared.artifactStore.deleteSession(sessionId: "session-1")
    }

    func testSameSlotHtmlCorrectionReplacesOneCommittedTurn() async throws {
        let delivery = ChatTurnDelivery(store: store)
        try await delivery.begin(context: makeContext(intent: .renderRichHtml), query: "HTML card")

        let firstId = try await delivery.publishHtml(html: "<p>first</p>", summary: "First", display: nil)
        let secondId = try await delivery.publishHtml(html: "<p>second</p>", summary: "Second", display: nil)

        XCTAssertEqual(firstId, secondId)
        let messages = try XCTUnwrap(history.loadMessages(sessionId: "session-1"))
        XCTAssertEqual(messages.count, 1)
        let ref = try XCTUnwrap(messages[0].parts[0] as? MessagePartArtifactRef)
        let revision = try await IosAgentComposition.shared.artifactStore.revision(
            artifactId: ref.artifactId, revisionId: ref.revisionId)
        XCTAssertEqual((revision?.content as? ArtifactContentText)?.value, "<p>second</p>")
        try await IosAgentComposition.shared.artifactStore.deleteSession(sessionId: "session-1")
    }

    func testCancelledTurnDoesNotCommitTransientDraft() async throws {
        let delivery = ChatTurnDelivery(store: store)
        try await delivery.begin(context: makeContext(intent: .renderRichHtml), query: "HTML card")
        let task = Task {
            try await delivery.publishChart(svg: "<svg/>")
        }
        task.cancel()
        await delivery.clear()

        XCTAssertTrue(history.loadMessages(sessionId: "session-1").isEmpty)
    }

    private func makeContext(intent: IntentId) -> TurnContext {
        TurnContext(
            turnId: "turn-1", sessionId: "session-1", origin: .text, intent: intent,
            runtimeOwner: .local, traceId: nil, replyLanguage: .simplifiedChinese)
    }
}
