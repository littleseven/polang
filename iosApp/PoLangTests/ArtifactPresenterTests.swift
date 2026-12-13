import XCTest
import SharedKit
@testable import PoLang

@MainActor
final class ArtifactPresenterTests: XCTestCase {
    func testNativePhotoSetRestoresOpenUiProgramAndViewState() {
        let snapshot = makeSnapshot(
            kind: .photoSet,
            hint: .nativePhotoGrid,
            content: ArtifactContentText(value: "root = Card([])", mimeType: "application/x-openui"),
            metadata: ["viewState": "page=2", "langVersion": "2"])

        let part = snapshot.openUiPart(makeRef())
        XCTAssertEqual(part.program, "root = Card([])")
        XCTAssertEqual(part.viewState, "page=2")
        XCTAssertEqual(part.langVersion?.int32Value, 2)
        XCTAssertEqual(snapshot.renderer, .nativePhotoGrid)
    }

    func testThirdPartyCannotEscalateToNativeRenderer() {
        let snapshot = makeSnapshot(
            kind: .mcpApp,
            hint: .nativePhotoGrid,
            owner: ArtifactTrustDomain.thirdParty.name,
            content: ArtifactContentReference(ref: "result-1", mimeType: "application/json", hash: nil))

        XCTAssertEqual(snapshot.renderer, .mcpApps)
    }

    func testUnknownOwnerFailsClosed() {
        let snapshot = makeSnapshot(
            kind: .html,
            hint: .html,
            owner: "unrecognized",
            content: ArtifactContentText(value: "<p>hello</p>", mimeType: "text/html"))

        XCTAssertNil(snapshot.renderer)
    }

    func testHtmlMetadataRestoresDisplayDecision() {
        let snapshot = makeSnapshot(
            kind: .html,
            hint: .html,
            content: ArtifactContentText(value: "<p>hello</p>", mimeType: "text/html"),
            metadata: ["displayMode": "FULLPAGE", "measuredHeightPx": "900", "summary": "Example"])

        let meta = snapshot.htmlMeta(makeRef())
        XCTAssertEqual(meta.displayMode, .fullpage)
        XCTAssertEqual(meta.measuredHeightPx, 900)
        XCTAssertEqual(meta.summary, "Example")
    }

    func testOptimizeCleanupBrowserAndMcpPayloadsRestore() {
        let group = OptimizeCandidateGroup(
            sourceImageUri: "file:///source.jpg", scene: "portrait", recommendedIndex: 0,
            candidates: [OptimizeCandidateGroup.Candidate(
                direction: "base", thumbPath: "file:///0.jpg", nimaScore: nil, rejected: false)],
            usedFingerprints: [], drawIndex: 0)
        let optimize = makeSnapshot(
            kind: .optimizeCandidates,
            hint: .optimizeCandidates,
            content: ArtifactContentText(
                value: ArtifactPayloadCodec.shared.encodeOptimizeCandidates(group: group),
                mimeType: "application/json"))
        XCTAssertEqual(optimize.optimizeGroup, group)

        let report = MessagePartCleanupReport(
            partId: "p0", planId: "plan-1", freedBytes: 1024, trashedCount: 2,
            selectedCount: 3, byCategory: ["DUPLICATE": 2], completedAt: 123)
        let cleanup = makeSnapshot(
            kind: .cleanupReport,
            hint: .cleanupReport,
            content: ArtifactContentText(value: MessagePartsCodec.shared.encodePart(part: report), mimeType: "application/json"))
        XCTAssertEqual(cleanup.cleanupReport, report)

        let browser = MessagePartBrowserLive(
            partId: "p0", sessionId: "browser-1", state: .outputAvailable,
            currentUrl: "https://example.com", pageTitle: "Example", frameJpegBase64: nil,
            actions: [], actionCount: 0, resultSummary: "done", errorReason: nil)
        let browserSnapshot = makeSnapshot(
            kind: .browserSnapshot,
            hint: .browserSnapshot,
            content: ArtifactContentText(value: MessagePartsCodec.shared.encodePart(part: browser), mimeType: "application/json"))
        XCTAssertEqual(browserSnapshot.browserPart, browser)

        let app = MessagePartInteractiveApp(
            partId: "p0", toolCallId: "mcp-1", serverId: "weather", toolName: "weather",
            internalToolName: "mcp_weather__weather", resourceUri: "ui://weather/app",
            resourceHash: "abc", argumentsJson: "{}", inputSchemaJson: "{}",
            resultText: "sunny", resultSnapshotId: "result-1", modelContextText: nil,
            state: .outputAvailable, displayMode: .inline, measuredHeightPx: nil,
            summary: "sunny", serverOrigin: "https://weather.example")
        let draft = McpArtifactDraftFactory.shared.create(context: makeContext(), part: app)
        let mcp = makeSnapshot(
            kind: .mcpApp,
            hint: .mcpApps,
            owner: ArtifactTrustDomain.thirdParty.name,
            content: ArtifactContentReference(ref: "result-1", mimeType: "application/json", hash: nil),
            metadata: draft.metadata)
        XCTAssertEqual(mcp.interactiveApp, app)
    }

    func testCommittedArtifactLoadsThroughSkieAndMissingRevisionDegrades() async throws {
        let id = "ios-presenter-\(UUID().uuidString)"
        let store = IosAgentComposition.shared.artifactStore
        let draft = ArtifactDraft(
            artifactId: id, sessionId: "ios-presenter-test", kind: .genui, slot: "response",
            revisionId: "r1", content: ArtifactContentText(value: "root = Card([])", mimeType: "application/x-openui"),
            rendererHint: .openui, fallbackSummary: "Recovered", trustDomain: .firstParty,
            originTurnId: "turn-1", taskId: nil, metadata: [:])
        _ = try await store.commit(draft: draft)
        defer { Task { try? await store.deleteSession(sessionId: "ios-presenter-test") } }

        let model = ArtifactPresenterModel()
        await model.load(MessagePartArtifactRef(
            partId: "p0", artifactId: id, revisionId: "r1", fallbackSummary: "Recovered", presentationHint: nil))
        XCTAssertEqual(model.snapshot?.text, "root = Card([])")

        await model.load(MessagePartArtifactRef(
            partId: "p0", artifactId: id, revisionId: "missing", fallbackSummary: "Recovered", presentationHint: nil))
        XCTAssertTrue(model.failed)
        XCTAssertNil(model.snapshot)
    }

    private func makeSnapshot(
        kind: ArtifactKind,
        hint: RendererHint,
        owner: String = ArtifactTrustDomain.firstParty.name,
        content: ArtifactContent,
        metadata: [String: String] = [:]
    ) -> ArtifactPresenterModel.Snapshot {
        let artifact = Artifact(
            artifactId: "a", sessionId: "s", kind: kind, title: "title", owner: owner,
            originTurnId: "turn-1", taskId: nil, currentRevisionId: "r1",
            createdAt: 1, updatedAt: 1, deleted: false, rendererHint: hint, fallbackSummary: "summary")
        let revision = ArtifactRevision(
            artifactId: "a", revisionId: "r1", parentRevisionId: nil, sequence: 1,
            content: content, editSetId: nil, sessionLogId: nil, contentHash: "hash",
            createdAt: 1, metadata: metadata)
        return ArtifactPresenterModel.Snapshot(artifact: artifact, revision: revision)
    }

    private func makeRef() -> MessagePartArtifactRef {
        MessagePartArtifactRef(partId: "p0", artifactId: "a", revisionId: "r1", fallbackSummary: "summary", presentationHint: nil)
    }

    private func makeContext() -> TurnContext {
        TurnContext(
            turnId: "turn-1", sessionId: "s", origin: .text, intent: .openQa,
            runtimeOwner: .local, traceId: nil, replyLanguage: .english)
    }
}
