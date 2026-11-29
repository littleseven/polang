import SwiftUI
import SharedKit

struct CloudAgentStepsTimeline: View {
    let steps: [AgentStepUi]
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            ForEach(steps, id: \.stepId) { step in
                HStack(alignment: .center, spacing: 6) {
                    indicator(for: step.status)
                        .frame(width: 12, height: 12)
                    Text(label(for: step))
                        .font(.system(size: 13))
                        .foregroundColor(appScheme(colorScheme).onSurfaceVariant)
                        .lineLimit(1)
                        .truncationMode(.tail)
                }
                .accessibilityElement(children: .combine)
            }
        }
        .accessibilityIdentifier("cloud_agent_steps_timeline")
    }

    @ViewBuilder
    private func indicator(for status: AgentStepStatus) -> some View {
        let scheme = appScheme(colorScheme)
        switch status {
        case .running:
            TimelineRunningIndicator(color: scheme.tertiary)
        case .success:
            Text("✓")
                .font(.system(size: 13, weight: .semibold))
                .foregroundColor(scheme.primary)
        case .failed:
            Text("⚠")
                .font(.system(size: 13))
                .foregroundColor(scheme.error)
        default:
            EmptyView()
        }
    }

    private func label(for step: AgentStepUi) -> String {
        guard step.status == .failed else { return step.label }
        return "\(step.label) — \(L("cloud_agent_step_failed_hint"))"
    }
}

private struct TimelineRunningIndicator: View {
    let color: Color
    @State private var spinning = false

    var body: some View {
        Circle()
            .trim(from: 0.12, to: 0.88)
            .stroke(color, lineWidth: 1.5)
            .rotationEffect(.degrees(spinning ? 360 : 0))
            .animation(.linear(duration: 0.8).repeatForever(autoreverses: false), value: spinning)
            .onAppear { spinning = true }
            .onDisappear { spinning = false }
    }
}
