import XCTest
@testable import PoLang

final class CloudAgentStepLabelsTests: XCTestCase {
    func testKnownAndUnknownToolKeys() {
        // 已知工具 → 整理过的本地化 key
        let known: [(String, String)] = [
            ("get_gallery_summary", "cloud_agent_step_gallery_summary"),
            ("search_media", "cloud_agent_step_search_media"),
            ("refine_media_search", "cloud_agent_step_refine_search"),
            ("run_gallery_script", "cloud_agent_step_run_script"),
            ("render_ui", "cloud_agent_step_compose_card"),
            ("render_ui_openui", "cloud_agent_step_compose_card"),
            ("render_html", "cloud_agent_step_build_page"),
        ]
        for (tool, key) in known {
            XCTAssertEqual(CloudAgentStepLabels.key(for: tool), key, "tool=\(tool)")
        }
        // 内部工具与未知工具不进时间线
        XCTAssertNil(CloudAgentStepLabels.key(for: "server_time"))
        XCTAssertNil(CloudAgentStepLabels.key(for: "unknown_future_tool"))
    }

    func testCancellationNotifyAndErrorNormalization() async {
        var tokens: [String] = []
        await CloudRoundCancellation.notify(token: "token-1") { token in
            tokens.append(token)
        }
        XCTAssertEqual(tokens, ["token-1"])

        // 通知失败为 best-effort：回调抛错不得外抛/崩溃
        struct ExpectedError: Error {}
        await CloudRoundCancellation.notify(token: "token-2") { _ in
            throw ExpectedError()
        }

        XCTAssertTrue(CloudRoundCancellation.normalized(URLError(.cancelled)) is CancellationError)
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
}
