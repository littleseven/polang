import XCTest
@testable import PoLang

final class CleanupRoutineScheduleTests: XCTestCase {
    private func at(_ value: String, timeZone: TimeZone = TimeZone(identifier: "Asia/Shanghai")!) -> Date {
        let formatter = DateFormatter()
        formatter.dateFormat = "yyyy-MM-dd'T'HH:mm"
        formatter.timeZone = timeZone
        return formatter.date(from: value)!
    }

    func testMonthlyClampsToLastDayAndRollsYear() {
        let schedule = CleanupSchedule(cadence: .monthly, hour: 20, dayOfMonth: 31)
        let zone = TimeZone(identifier: "Asia/Shanghai")!
        let calendar = Calendar.withZone(zone)
        XCTAssertEqual(
            at("2026-02-28T20:00"),
            CleanupRoutineSchedule.next(schedule, now: at("2026-02-01T09:00"), calendar: calendar)
        )
        XCTAssertEqual(
            at("2027-01-31T20:00"),
            CleanupRoutineSchedule.next(schedule, now: at("2026-12-31T20:00"), calendar: calendar)
        )
    }

    func testWeeklyUsesIsoWeekdaysAndSkipsPastTime() {
        let schedule = CleanupSchedule(cadence: .weekly, hour: 20, dayOfWeek: 7)
        XCTAssertEqual(
            at("2026-12-20T20:00"),
            CleanupRoutineSchedule.next(schedule, now: at("2026-12-18T09:00"))
        )
        XCTAssertEqual(
            at("2026-12-27T20:00"),
            CleanupRoutineSchedule.next(schedule, now: at("2026-12-20T20:00"))
        )
    }

    func testDstTransitionAndOff() {
        let zone = TimeZone(identifier: "America/New_York")!
        let calendar = Calendar.withZone(zone)
        let schedule = CleanupSchedule(cadence: .weekly, hour: 9, dayOfWeek: 7)
        let next = CleanupRoutineSchedule.next(schedule, now: at("2026-11-06T12:00", timeZone: zone), calendar: calendar)
        XCTAssertEqual(at("2026-11-08T09:00", timeZone: zone), next)
        XCTAssertNil(CleanupRoutineSchedule.next(CleanupSchedule(), now: Date(), calendar: calendar))
    }
}

private extension Calendar {
    static func withZone(_ zone: TimeZone) -> Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = zone
        return calendar
    }
}
