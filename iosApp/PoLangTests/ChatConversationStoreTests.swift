import XCTest
import SharedKit
@testable import PoLang

@MainActor
final class ChatConversationStoreTests: XCTestCase {
    private var directory: URL!
    private var history: ChatHistoryStore!
    private let sessionId = "conversation-test"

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

    func testRepeatedTurnCommitProducesOneStableMessageAndRestoresArtifact() async throws {
        let store = ChatConversationStore(history: history, artifacts: IosAgentComposition.shared.artifactStore)
        let presentation = makePresentation(text: "initial")
        let draft = makeDraft(revisionId: "r1", text: "root = Card([])")

        let firstId = try await store.commitTurn(presentation: presentation, drafts: [draft])
        let secondId = try await store.commitTurn(presentation: presentation, drafts: [draft])

        XCTAssertEqual(firstId, "agent_turn-1")
        XCTAssertEqual(secondId, firstId)
        let messages = history.loadMessages(sessionId: sessionId)
        XCTAssertEqual(messages.count, 1)
        XCTAssertEqual(messages[0].id, firstId)
        XCTAssertEqual((messages[0].parts[0] as? MessagePartText)?.markdown, "initial")
        XCTAssertEqual((messages[0].parts[1] as? MessagePartArtifactRef)?.artifactId, draft.artifactId)
        let restored = try await IosAgentComposition.shared.artifactStore.revision(
            artifactId: draft.artifactId, revisionId: draft.revisionId)
        XCTAssertEqual((restored?.content as? ArtifactContentText)?.value, "root = Card([])")
        try await IosAgentComposition.shared.artifactStore.deleteSession(sessionId: sessionId)
    }

    func testAppendUserAndAgentTextUseTheSameBoundary() async throws {
        let store = ChatConversationStore(history: history, artifacts: IosAgentComposition.shared.artifactStore)

        _ = try await store.appendUser(sessionId: sessionId, text: "北京照片")
        _ = try await store.appendAgentText(sessionId: sessionId, text: "hello", modelUsed: nil)

        let messages = history.loadMessages(sessionId: sessionId)
        XCTAssertEqual(messages.map { $0.role }, [.user, .agent])
        XCTAssertEqual(messages.map { $0.content }, ["北京照片", "hello"])
    }

    func testMetadataUpdateCreatesNewRevisionAndKeepsMessageIdentity() async throws {
        let store = ChatConversationStore(history: history, artifacts: IosAgentComposition.shared.artifactStore)
        let draft = makeDraft(revisionId: "r1", text: "root = Card([])")
        let presentation = TurnPresentation(
            turnId: "turn-1", sessionId: sessionId,
            parts: [MessagePartArtifactRef(
                partId: "p0", artifactId: draft.artifactId, revisionId: "r1",
                fallbackSummary: "summary", presentationHint: "OPENUI")],
            performance: nil)
        _ = try await store.commitTurn(presentation: presentation, drafts: [draft])

        _ = try await store.updateArtifactMetadata(
            messageId: presentation.messageId, artifactId: draft.artifactId, updates: ["viewState": "page=2"])

        let message = try XCTUnwrap(history.loadMessages(sessionId: sessionId).first)
        let ref = try XCTUnwrap(message.parts[0] as? MessagePartArtifactRef)
        XCTAssertEqual(message.id, presentation.messageId)
        XCTAssertNotEqual(ref.revisionId, "r1")
        let revision = try await IosAgentComposition.shared.artifactStore.revision(
            artifactId: draft.artifactId, revisionId: ref.revisionId)
        XCTAssertEqual(revision?.metadata["viewState"], "page=2")
        try await IosAgentComposition.shared.artifactStore.deleteSession(sessionId: sessionId)
    }

    private func makePresentation(text: String) -> TurnPresentation {
        TurnPresentation(
            turnId: "turn-1", sessionId: sessionId,
            parts: [
                MessagePartText(partId: "p0", markdown: text, state: .done),
                MessagePartArtifactRef(
                    partId: "p1", artifactId: "artifact-turn-1", revisionId: "r1",
                    fallbackSummary: "summary", presentationHint: "OPENUI"),
            ],
            performance: nil)
    }

    private func makeDraft(revisionId: String, text: String) -> ArtifactDraft {
        ArtifactDraft(
            artifactId: "artifact-turn-1", sessionId: sessionId, kind: .genui,
            slot: "response", revisionId: revisionId,
            content: ArtifactContentText(value: text, mimeType: "application/x-openui"),
            rendererHint: .openui, fallbackSummary: "summary", trustDomain: .firstParty,
            originTurnId: "turn-1", taskId: nil, metadata: [:])
    }
}
