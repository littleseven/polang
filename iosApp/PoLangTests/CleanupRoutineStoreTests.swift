import XCTest
@testable import PoLang

@MainActor
final class CleanupRoutineStoreTests: XCTestCase {
    func testActionsAreIndependentAcrossCyclesAndSurviveStoreRecreation() {
        let suite = "CleanupRoutineStoreTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }
        let first = CleanupReminderRecord(summary: summary("2026-W50"))
        let second = CleanupReminderRecord(summary: summary("2026-W51"))
        let store = CleanupRoutineStore(defaults: defaults)
        store.savePending(first)
        store.markDelivered(cycleId: first.summary.cycleId)
        store.savePending(second)
        store.markDelivered(cycleId: second.summary.cycleId)
        store.setAction(.ignored, cycleId: first.summary.cycleId)

        let restored = CleanupRoutineStore(defaults: defaults)
        XCTAssertEqual(.ignored, restored.actionState(cycleId: first.summary.cycleId))
        XCTAssertEqual(.pending, restored.actionState(cycleId: second.summary.cycleId))
        XCTAssertEqual(second.summary.cycleId, restored.pending?.summary.cycleId)
        XCTAssertEqual(second.summary.cycleId, restored.pending?.deliveredCycleId)
    }

    func testDeliveredCycleCannotBePublishedTwice() {
        let suite = "CleanupRoutineStoreTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }
        let record = CleanupReminderRecord(summary: summary("2026-W51"))
        let store = CleanupRoutineStore(defaults: defaults)
        store.savePending(record)
        XCTAssertTrue(store.claimDelivery(cycleId: record.summary.cycleId))
        XCTAssertFalse(store.claimDelivery(cycleId: record.summary.cycleId))
    }

    private func summary(_ cycleId: String) -> CleanupRoutineSummary {
        CleanupRoutineSummary(
            cycleId: cycleId, candidateCount: 10, reclaimBytes: 100,
            newCandidateCount: 10, deltaBytes: 100,
            topSources: [.wechat], analyzedAt: 1)
    }
}
