import SwiftUI
import SharedKit

struct CleanupReminderPartBlock: View {
    let part: MessagePartCleanupReminder
    let onOpen: () -> Void
    @StateObject private var coordinator = CleanupRoutineCoordinator.shared
    @Environment(\.colorScheme) private var cs

    private var state: CleanupReminderActionState {
        coordinator.store.actionState(cycleId: part.cycleId)
    }

    var body: some View {
        let s = appScheme(cs)
        VStack(alignment: .leading, spacing: 0) {
            Text(L("cleanup_reminder_title"))
                .font(OrganizeHubFont.itemTitle)
                .foregroundColor(s.onSurface)
            Text(String(format: L("cleanup_reminder_summary"), Int(part.candidateCount), OrganizeByteFormat.string(part.reclaimBytes)))
                .font(AppTypography.bodySmall.font)
                .foregroundColor(s.onSurfaceVariant)
                .padding(.top, Spacing.xs)
            if !part.topSources.isEmpty {
                Text(part.topSources.compactMap { raw in
                    OrganizeAppSource(rawValue: raw.lowercased()).map { L($0.labelKey) }
                }.joined(separator: " / "))
                    .font(AppTypography.labelSmall.font)
                    .foregroundColor(s.onSurfaceVariant)
                    .padding(.top, Spacing.xs)
            }
            if state == .pending {
                Button(action: onOpen) {
                    Text(L("cleanup_reminder_open"))
                        .font(AppTypography.labelLarge.font)
                        .foregroundColor(s.onPrimary)
                        .frame(maxWidth: .infinity)
                        .frame(height: 40)
                        .background(s.primary)
                        .clipShape(AppShapes.panel)
                }
                .buttonStyle(.plain)
                .padding(.top, Spacing.sm)
                .accessibilityIdentifier("cleanup_reminder_open")
                HStack {
                    Button(L("cleanup_reminder_ignore")) { coordinator.markIgnored(cycleId: part.cycleId) }
                    Spacer()
                    Button(L("cleanup_reminder_disable")) { coordinator.disable(cycleId: part.cycleId) }
                }
                .font(AppTypography.bodySmall.font)
                .foregroundColor(s.primary)
                .padding(.top, Spacing.xs)
            } else {
                Text(L("cleanup_reminder_\(state.rawValue.lowercased())"))
                    .font(AppTypography.bodySmall.font)
                    .foregroundColor(s.onSurfaceVariant)
                    .padding(.top, Spacing.sm)
            }
        }
        .padding(Spacing.md)
        .background(s.surfaceContainer)
        .clipShape(AppShapes.lg)
        .overlay(AppShapes.lg.stroke(s.outlineVariant, lineWidth: 1))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("cleanup_reminder_card_\(part.cycleId)")
    }
}
