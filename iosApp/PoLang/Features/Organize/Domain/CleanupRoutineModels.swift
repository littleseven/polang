import Foundation

enum CleanupCadence: String, Codable {
    case off = "OFF"
    case weekly = "WEEKLY"
    case monthly = "MONTHLY"
}

enum CleanupReminderActionState: String, Codable {
    case pending = "PENDING"
    case opened = "OPENED"
    case ignored = "IGNORED"
    case disabled = "DISABLED"
}

struct CleanupSchedule: Equatable, Codable {
    var cadence: CleanupCadence = .off
    var hour: Int = 20
    var minute: Int = 0
    var dayOfWeek: Int = 7
    var dayOfMonth: Int = 1

    var isValid: Bool {
        (0...23).contains(hour) && (0...59).contains(minute)
            && (1...7).contains(dayOfWeek) && (1...31).contains(dayOfMonth)
    }
}

struct CleanupRoutineSummary: Equatable, Codable {
    let cycleId: String
    let candidateCount: Int
    let reclaimBytes: Int64
    let newCandidateCount: Int
    let deltaBytes: Int64
    let topSources: [OrganizeAppSource]
    let analyzedAt: Int64
}

struct CleanupReminderRecord: Equatable, Codable {
    let summary: CleanupRoutineSummary
    var state: CleanupReminderActionState = .pending
    var deliveredCycleId: String?
}

enum CleanupRoutineSchedule {
    static func next(_ schedule: CleanupSchedule, now: Date, calendar: Calendar = .current) -> Date? {
        guard schedule.cadence != .off, schedule.isValid else { return nil }
        switch schedule.cadence {
        case .off:
            return nil
        case .weekly:
            let currentWeekday = calendar.component(.weekday, from: now)
            let targetWeekday = schedule.dayOfWeek == 7 ? 1 : schedule.dayOfWeek + 1
            let daysAhead = (targetWeekday - currentWeekday).advanced(by: 7) % 7
            guard let day = calendar.date(byAdding: .day, value: daysAhead, to: calendar.startOfDay(for: now)),
                  var candidate = calendar.date(bySettingHour: schedule.hour, minute: schedule.minute, second: 0, of: day) else { return nil }
            if candidate <= now {
                candidate = calendar.date(byAdding: .day, value: 7, to: candidate) ?? candidate
            }
            return candidate
        case .monthly:
            let components = calendar.dateComponents([.year, .month], from: now)
            guard components.year != nil, components.month != nil,
                  let dayRange = calendar.range(of: .day, in: .month, for: now) else { return nil }
            let day = min(schedule.dayOfMonth, dayRange.count)
            var candidateComponents = components
            candidateComponents.day = day
            candidateComponents.hour = schedule.hour
            candidateComponents.minute = schedule.minute
            candidateComponents.second = 0
            guard var candidate = calendar.date(from: candidateComponents) else { return nil }
            if candidate <= now {
                guard let nextMonth = calendar.date(byAdding: .month, value: 1, to: candidate),
                      let nextRange = calendar.range(of: .day, in: .month, for: nextMonth) else { return nil }
                let nextComponents = calendar.dateComponents([.year, .month], from: nextMonth)
                candidateComponents.year = nextComponents.year
                candidateComponents.month = nextComponents.month
                candidateComponents.day = min(schedule.dayOfMonth, nextRange.count)
                candidate = calendar.date(from: candidateComponents) ?? candidate
            }
            return candidate
        }
    }
}

enum CleanupReminderPolicy {
    static let minimumCount = 10
    static let minimumBytes: Int64 = 50 * 1_048_576
    static let completionCooldownMillis: Int64 = 7 * 86_400_000

    static func shouldCreate(
        current: CleanupRoutineSummary,
        previous: CleanupRoutineSummary?,
        lastCompletedAt: Int64?,
        executing: Bool,
        now: Int64
    ) -> Bool {
        if executing { return false }
        if let lastCompletedAt, now - lastCompletedAt < completionCooldownMillis { return false }
        let baselineCount = previous?.candidateCount ?? 0
        let baselineBytes = previous?.reclaimBytes ?? 0
        return current.candidateCount - baselineCount >= minimumCount
            || current.reclaimBytes - baselineBytes >= minimumBytes
    }
}
