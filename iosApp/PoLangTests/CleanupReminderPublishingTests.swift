import XCTest
import SharedKit
@testable import PoLang

@MainActor
final class CleanupReminderPublishingTests: XCTestCase {
    func testPendingPublishesOnceIntoCurrentSession() async throws {
        let suite = "CleanupReminderPublishingTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: directory) }
        let history = ChatHistoryStore(directory: directory)
        let store = CleanupRoutineStore(defaults: defaults)
        let summary = CleanupRoutineSummary(
            cycleId: "2026-W51", candidateCount: 12, reclaimBytes: 1024,
            newCandidateCount: 12, deltaBytes: 1024, topSources: [.wechat], analyzedAt: 100)
        store.savePending(CleanupReminderRecord(summary: summary))
        let coordinator = CleanupRoutineCoordinator(store: store, history: history)
        coordinator.setChatActive(true)

        coordinator.publishPending()
        coordinator.publishPending()
        await Task.yield()

        let messages = history.loadMessages(sessionId: ChatHistoryStore.defaultSessionId)
        XCTAssertEqual(1, messages.count)
        let part = try XCTUnwrap(messages.first?.parts.first as? MessagePartCleanupReminder)
        XCTAssertEqual("2026-W51", part.cycleId)
        XCTAssertEqual(Int32(12), part.candidateCount)
        coordinator.markIgnored(cycleId: part.cycleId)
        coordinator.publishPending()
        XCTAssertEqual(1, history.loadMessages(sessionId: ChatHistoryStore.defaultSessionId).count)
    }
}
