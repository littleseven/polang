import Foundation
import SharedKit

enum LocalTurnOpenUiProjection {
    static let rollbackKey = "local_turn_openui_enabled"

    static var enabled: Bool {
        guard let stored = UserDefaults.standard.object(forKey: rollbackKey) as? NSNumber else {
            return true
        }
        return stored.boolValue
    }

    static func shouldPreview(text: String, enabled: Bool) -> Bool {
        enabled && OpenUiProgramSummary.shared.looksLikeProgramPrefix(text: text)
    }

    static func performance(metrics: StreamMetrics?) -> LlmPerformance? {
        guard let metrics else { return nil }
        let prompt = metrics.promptTokens?.int64Value ?? 0
        let completion = metrics.completionTokens?.int64Value ?? 0
        guard prompt > 0 || completion > 0 else { return nil }
        return LlmPerformance(
            promptLen: prompt,
            decodeLen: completion,
            prefillTimeMs: 0,
            decodeTimeMs: metrics.latencyMs,
            prefillSpeed: 0,
            decodeSpeed: metrics.latencyMs > 0
                ? Float(completion) / Float(metrics.latencyMs) * 1000
                : 0,
            usedSandbox: false,
            hybridLocalSteps: nil)
    }

    static func finalParts(
        summary: String,
        enabled: Bool,
        existingParts: [MessagePart]
    ) -> [MessagePart]? {
        guard enabled, OpenUiProgramSummary.shared.looksLikeProgram(content: summary) else {
            return nil
        }
        let preserved = existingParts.filter {
            $0 is MessagePartReasoning || $0 is MessagePartSourceUrl || $0 is MessagePartSourceDocument
        }
        let card = MessagePartOpenUiCard(
            partId: "p0",
            program: summary,
            fallbackSummary: OpenUiProgramSummary.shared.extractFallbackSummary(program: summary),
            viewState: nil,
            langVersion: KotlinInt(int: OpenUiContract.shared.LANG_VERSION))
        return preserved + [card]
    }
}
