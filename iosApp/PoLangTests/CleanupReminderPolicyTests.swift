import XCTest
@testable import PoLang

final class CleanupReminderPolicyTests: XCTestCase {
    private let now: Int64 = 1_800_000_000_000
    private let day: Int64 = 86_400_000

    func testFirstReminderNeedsTenItemsOrFiftyMiB() {
        XCTAssertTrue(CleanupReminderPolicy.shouldCreate(current: summary(count: 10, bytes: 0), previous: nil, lastCompletedAt: nil, executing: false, now: now))
        XCTAssertTrue(CleanupReminderPolicy.shouldCreate(current: summary(count: 1, bytes: 50 * 1_048_576), previous: nil, lastCompletedAt: nil, executing: false, now: now))
        XCTAssertFalse(CleanupReminderPolicy.shouldCreate(current: summary(count: 9, bytes: 49 * 1_048_576), previous: nil, lastCompletedAt: nil, executing: false, now: now))
    }

    func testLaterReminderNeedsDeltaAndRespectsCooldownAndExecution() {
        let previous = summary(count: 100, bytes: 100 * 1_048_576)
        XCTAssertFalse(CleanupReminderPolicy.shouldCreate(current: summary(count: 109, bytes: previous.reclaimBytes), previous: previous, lastCompletedAt: nil, executing: false, now: now))
        XCTAssertFalse(CleanupReminderPolicy.shouldCreate(current: summary(count: 120, bytes: previous.reclaimBytes), previous: previous, lastCompletedAt: now - 6 * day, executing: false, now: now))
        XCTAssertFalse(CleanupReminderPolicy.shouldCreate(current: summary(count: 120, bytes: previous.reclaimBytes), previous: previous, lastCompletedAt: nil, executing: true, now: now))
    }

    private func summary(count: Int, bytes: Int64) -> CleanupRoutineSummary {
        CleanupRoutineSummary(
            cycleId: "2026-W51",
            candidateCount: count,
            reclaimBytes: bytes,
            newCandidateCount: count,
            deltaBytes: bytes,
            topSources: [.wechat],
            analyzedAt: now
        )
    }
}
