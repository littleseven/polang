import SwiftUI

enum CleanupRoutinePresentation {
    static func entryLabel(schedule: CleanupSchedule, next: Date?) -> String {
        guard schedule.cadence != .off, let next else { return L("cleanup_routine_off") }
        let formatter = DateFormatter()
        formatter.locale = AppSettings.shared.locale
        formatter.dateStyle = .medium
        formatter.timeStyle = .short
        return String(format: L("cleanup_routine_next"), formatter.string(from: next))
    }
}

struct CleanupRoutineSheet: View {
    @ObservedObject var coordinator: CleanupRoutineCoordinator
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var cs
    @State private var cadence: CleanupCadence
    @State private var dayOfWeek: Int
    @State private var dayOfMonth: String
    @State private var hour: String
    @State private var minute: String

    init(coordinator: CleanupRoutineCoordinator) {
        self.coordinator = coordinator
        let schedule = coordinator.store.schedule
        _cadence = State(initialValue: schedule.cadence)
        _dayOfWeek = State(initialValue: schedule.dayOfWeek)
        _dayOfMonth = State(initialValue: String(schedule.dayOfMonth))
        _hour = State(initialValue: String(schedule.hour))
        _minute = State(initialValue: String(schedule.minute))
    }

    private var draft: CleanupSchedule? {
        guard let day = Int(dayOfMonth), let hour = Int(hour), let minute = Int(minute) else { return nil }
        let schedule = CleanupSchedule(
            cadence: cadence, hour: hour, minute: minute,
            dayOfWeek: dayOfWeek, dayOfMonth: day)
        return schedule.isValid ? schedule : nil
    }

    var body: some View {
        let s = appScheme(cs)
        NavigationStack {
            Form {
                Section {
                    Picker(L("cleanup_routine_cadence"), selection: $cadence) {
                        Text(L("cleanup_routine_weekly")).tag(CleanupCadence.weekly)
                        Text(L("cleanup_routine_monthly")).tag(CleanupCadence.monthly)
                        Text(L("cleanup_routine_off")).tag(CleanupCadence.off)
                    }
                    .pickerStyle(.segmented)
                }
                if cadence != .off {
                    Section {
                        if cadence == .weekly {
                            Picker(L("cleanup_routine_weekday"), selection: $dayOfWeek) {
                                ForEach(1...7, id: \.self) { day in
                                    Text(L("cleanup_weekday_\(day)")).tag(day)
                                }
                            }
                        } else {
                            TextField(L("cleanup_routine_day_of_month"), text: $dayOfMonth)
                                .keyboardType(.numberPad)
                        }
                        TextField(L("cleanup_routine_hour"), text: $hour).keyboardType(.numberPad)
                        TextField(L("cleanup_routine_minute"), text: $minute).keyboardType(.numberPad)
                    }
                    if draft == nil {
                        Text(L("cleanup_routine_invalid")).foregroundColor(s.error)
                    }
                }
                Section {
                    Text(L("cleanup_routine_safety"))
                        .font(AppTypography.bodySmall.font)
                        .foregroundColor(s.onSurfaceVariant)
                }
                Section {
                    Button(L("cleanup_routine_save")) {
                        guard let draft else { return }
                        coordinator.updateSchedule(draft)
                        dismiss()
                    }
                    .disabled(draft == nil)
                    if coordinator.store.schedule.cadence != .off {
                        Button(L("cleanup_routine_disable"), role: .destructive) {
                            coordinator.disable()
                            dismiss()
                        }
                    }
                }
            }
            .navigationTitle(L("cleanup_routine_title"))
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(L("cleanup_routine_cancel")) { dismiss() }
                }
            }
        }
    }
}
