import Foundation

@MainActor
final class CleanupRoutineStore {
    private enum Key {
        static let schedule = "cleanup_routine_schedule"
        static let nextRun = "cleanup_routine_next_run"
        static let pending = "cleanup_routine_pending"
        static let actions = "cleanup_routine_actions"
        static let lastReminder = "cleanup_routine_last_reminder"
        static let lastCompletedAt = "cleanup_routine_last_completed_at"
    }

    private let defaults: UserDefaults
    private let encoder = JSONEncoder()
    private let decoder = JSONDecoder()

    var schedule: CleanupSchedule {
        get { decode(CleanupSchedule.self, forKey: Key.schedule) ?? CleanupSchedule() }
        set { encode(newValue, forKey: Key.schedule) }
    }

    var nextRunAt: Date? {
        get { decode(Date.self, forKey: Key.nextRun) }
        set { encode(newValue, forKey: Key.nextRun) }
    }

    private(set) var pending: CleanupReminderRecord? {
        didSet { encode(pending, forKey: Key.pending) }
    }

    var lastReminderSummary: CleanupRoutineSummary? {
        decode(CleanupRoutineSummary.self, forKey: Key.lastReminder)
    }

    var lastCompletedAt: Int64? {
        defaults.object(forKey: Key.lastCompletedAt) == nil ? nil : Int64(defaults.double(forKey: Key.lastCompletedAt))
    }

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        pending = decode(CleanupReminderRecord.self, forKey: Key.pending)
    }

    func updateSchedule(_ value: CleanupSchedule, now: Date = Date(), calendar: Calendar = .current) {
        schedule = value
        nextRunAt = CleanupRoutineSchedule.next(value, now: now, calendar: calendar)
        if value.cadence == .off { nextRunAt = nil }
    }

    func scheduleNext(now: Date = Date(), calendar: Calendar = .current) {
        nextRunAt = CleanupRoutineSchedule.next(schedule, now: now, calendar: calendar)
    }

    func savePending(_ record: CleanupReminderRecord) {
        if pending?.summary.cycleId == record.summary.cycleId {
            let state = actionState(cycleId: record.summary.cycleId)
            pending = CleanupReminderRecord(summary: record.summary, state: state, deliveredCycleId: pending?.deliveredCycleId)
        } else {
            pending = record
        }
        encode(record.summary, forKey: Key.lastReminder)
    }

    func actionState(cycleId: String) -> CleanupReminderActionState {
        let states = decode([String: CleanupReminderActionState].self, forKey: Key.actions) ?? [:]
        return states[cycleId] ?? .pending
    }

    func setAction(_ state: CleanupReminderActionState, cycleId: String) {
        var states = decode([String: CleanupReminderActionState].self, forKey: Key.actions) ?? [:]
        states[cycleId] = state
        encode(states, forKey: Key.actions)
        if pending?.summary.cycleId == cycleId {
            pending?.state = state
        }
    }

    func claimDelivery(cycleId: String) -> Bool {
        guard pending?.summary.cycleId == cycleId,
              pending?.deliveredCycleId != cycleId,
              actionState(cycleId: cycleId) == .pending else { return false }
        pending?.deliveredCycleId = cycleId
        return true
    }

    func releaseDelivery(cycleId: String) {
        if pending?.summary.cycleId == cycleId { pending?.deliveredCycleId = nil }
    }

    func markDelivered(cycleId: String) {
        if pending?.summary.cycleId == cycleId { pending?.deliveredCycleId = cycleId }
    }

    func markCompleted(at: Int64) {
        defaults.set(at, forKey: Key.lastCompletedAt)
    }

    private func encode<T: Encodable>(_ value: T?, forKey key: String) {
        guard let value else { defaults.removeObject(forKey: key); return }
        defaults.set(try? encoder.encode(value), forKey: key)
    }

    private func decode<T: Decodable>(_ type: T.Type, forKey key: String) -> T? {
        guard let data = defaults.data(forKey: key) else { return nil }
        return try? decoder.decode(type, from: data)
    }
}
