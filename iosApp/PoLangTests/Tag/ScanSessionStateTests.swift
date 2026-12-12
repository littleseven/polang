import XCTest
@testable import PoLang

final class ScanSessionStateTests: XCTestCase {
    func testLegalTransitions() {
        let cases: [(ScanSessionState, ScanSessionEvent, ScanSessionState)] = [
            (.idle, .start, .running),
            (.running, .pause, .pausing),
            (.running, .cancel, .cancelling),
            (.running, .complete, .completed),
            (.pausing, .pauseAcknowledged, .paused),
            (.paused, .resume, .running),
            (.cancelling, .cancelAcknowledged, .cancelled),
        ]
        for (state, event, expected) in cases {
            XCTAssertEqual(state.transition(event), expected, "\(state) + \(event)")
        }
    }

    func testTerminalStatesAreStickyAndIllegalTransitionsReturnNil() {
        for ev in ScanSessionEvent.allCases {
            XCTAssertNil(ScanSessionState.cancelled.transition(ev),
                         "cancelled 不应响应 \(ev)")
            XCTAssertNil(ScanSessionState.completed.transition(ev),
                         "completed 不应响应 \(ev)")
        }
        XCTAssertNil(ScanSessionState.idle.transition(.pause))
        XCTAssertNil(ScanSessionState.paused.transition(.pause))
    }

    func testIsTerminalAndLocalizedStateKey() {
        XCTAssertTrue(ScanSessionState.completed.isTerminal)
        XCTAssertTrue(ScanSessionState.cancelled.isTerminal)
        XCTAssertFalse(ScanSessionState.running.isTerminal)

        let keys: [(ScanSessionState, String)] = [
            (.idle, "scan_state_idle"),
            (.running, "scan_state_running"),
            (.pausing, "scan_state_pausing"),
            (.paused, "scan_state_paused"),
            (.cancelling, "scan_state_cancelling"),
            (.completed, "scan_state_completed"),
            (.cancelled, "scan_state_cancelled"),
        ]
        for (state, key) in keys {
            XCTAssertEqual(state.localizationKey, key, "\(state)")
        }
    }
}
