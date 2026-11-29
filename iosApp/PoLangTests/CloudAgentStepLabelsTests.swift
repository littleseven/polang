import XCTest
@testable import PoLang

final class CloudAgentStepLabelsTests: XCTestCase {
    func testKnownToolsUseCuratedLocalizationKeys() {
        XCTAssertEqual(CloudAgentStepLabels.key(for: "get_gallery_summary"), "cloud_agent_step_gallery_summary")
        XCTAssertEqual(CloudAgentStepLabels.key(for: "search_media"), "cloud_agent_step_search_media")
        XCTAssertEqual(CloudAgentStepLabels.key(for: "refine_media_search"), "cloud_agent_step_refine_search")
        XCTAssertEqual(CloudAgentStepLabels.key(for: "run_gallery_script"), "cloud_agent_step_run_script")
        XCTAssertEqual(CloudAgentStepLabels.key(for: "render_ui"), "cloud_agent_step_compose_card")
        XCTAssertEqual(CloudAgentStepLabels.key(for: "render_ui_openui"), "cloud_agent_step_compose_card")
        XCTAssertEqual(CloudAgentStepLabels.key(for: "render_html"), "cloud_agent_step_build_page")
    }

    func testInternalAndUnknownToolsStayOutOfTimeline() {
        XCTAssertNil(CloudAgentStepLabels.key(for: "server_time"))
        XCTAssertNil(CloudAgentStepLabels.key(for: "unknown_future_tool"))
    }

    func testCancellationNotifiesServerWithoutBlockingCaller() async {
        var tokens: [String] = []
        await CloudRoundCancellation.notify(token: "token-1") { token in
            tokens.append(token)
        }
        XCTAssertEqual(tokens, ["token-1"])
    }

    @MainActor
    func testRoundGuardRejectsStaleSessionAndGeneration() {
        let roundGuard = CloudRoundGuard()
        let first = roundGuard.begin(sessionId: "session-a")
        XCTAssertTrue(roundGuard.isCurrent(first))

        let second = roundGuard.begin(sessionId: "session-b")
        XCTAssertFalse(roundGuard.isCurrent(first))
        XCTAssertTrue(roundGuard.isCurrent(second))

        roundGuard.invalidate()
        XCTAssertFalse(roundGuard.isCurrent(second))
    }

    func testURLCancellationNormalizesToCancellationError() {
        let error = CloudRoundCancellation.normalized(URLError(.cancelled))
        XCTAssertTrue(error is CancellationError)
    }

    func testCancellationFailureIsBestEffort() async {
        struct ExpectedError: Error {}
        await CloudRoundCancellation.notify(token: "token-1") { _ in
            throw ExpectedError()
        }
        XCTAssertTrue(true)
    }
}
