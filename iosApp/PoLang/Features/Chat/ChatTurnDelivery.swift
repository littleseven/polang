import Foundation
import SharedKit

@MainActor
final class ChatTurnDelivery {
    private let store: ChatConversationStore
    private var buffer = TurnArtifactBuffer()
    private let projector = TurnProjector()
    private var context: TurnContext?
    private var query = ""
    private var photoResult: (total: Int, handle: String)?

    init(store: ChatConversationStore) {
        self.store = store
    }

    var activeContext: TurnContext? { context }
    var currentMessageId: String? { context.map { "agent_\($0.turnId)" } }

    func begin(context: TurnContext, query: String) {
        buffer = TurnArtifactBuffer()
        self.context = context
        self.query = query
        photoResult = nil
    }

    func onToolResult(toolName: String, resultText: String) {
        guard toolName == "search_media" || toolName == "refine_media_search",
              let handle = firstMatch(#"handle:\s*scan/([A-Za-z0-9_-]+)"#, in: resultText),
              let count = firstMatch(#"(?:找到|在上一轮结果内找到)\s*(\d+)\s*张"#, in: resultText),
              let total = Int(count) else { return }
        photoResult = total > 0 ? (total, "local://scan/\(handle)#photos") : nil
    }

    func shouldRejectHtml() -> Bool {
        let normalized = query.lowercased()
        let photoRequest = ["照片", "图片", "相册", "photo", "image", "foto", "imagen"].contains { normalized.contains($0) }
        let explicitHtml = ["html", "沙箱", "交互页"].contains { normalized.contains($0) }
        return photoRequest && !explicitHtml
    }

    func publish(_ draft: ArtifactDraft) async throws -> String {
        try Task.checkCancellation()
        guard context != nil else { throw ChatTurnDeliveryError.noActiveTurn }
        try await buffer.put(draft: draft)
        return try await projectAndCommit()
    }

    func publishHtml(html: String, summary: String?, display: String?) async throws -> String {
        try await publish(StandardArtifactDraftFactory.shared.html(
            context: try requireContext(), html: html, summary: summary, display: display))
    }

    func publishChart(svg: String) async throws -> String {
        try await publish(StandardArtifactDraftFactory.shared.chart(context: try requireContext(), svg: svg))
    }

    func publishMedia(uri: String, saved: Bool) async throws -> String {
        try await publish(StandardArtifactDraftFactory.shared.media(
            context: try requireContext(), uri: uri, saved: saved))
    }

    func publishEditResult(uri: String, description: String, suggestions: [String], saved: Bool = false) async throws -> String {
        try await publish(StandardArtifactDraftFactory.shared.editResult(
            context: try requireContext(), uri: uri, description: description, suggestions: suggestions, saved: saved))
    }

    func publishOptimize(messageId: String, group: OptimizeCandidateGroup) async throws -> String {
        try await publish(StandardArtifactDraftFactory.shared.optimize(
            context: try requireContext(), messageId: messageId, group: group))
    }

    func replaceOptimize(messageId: String, group: OptimizeCandidateGroup) async throws -> String {
        guard let current = try await store.readArtifact(messageId: messageId) else { return messageId }
        let context = TurnContext(
            turnId: current.originTurnId, sessionId: current.sessionId, origin: .task,
            intent: .editImage, runtimeOwner: .local, traceId: nil, replyLanguage: .english)
        let generated = StandardArtifactDraftFactory.shared.optimize(
            context: context, messageId: messageId, group: group)
        let replacement = ArtifactDraft(
            artifactId: current.artifactId, sessionId: current.sessionId, kind: current.kind,
            slot: current.slot, revisionId: generated.revisionId, content: generated.content,
            rendererHint: current.rendererHint, fallbackSummary: generated.fallbackSummary,
            trustDomain: current.trustDomain, originTurnId: current.originTurnId,
            taskId: current.taskId, metadata: generated.metadata)
        return try await store.replaceArtifact(messageId: messageId, draft: replacement)
    }

    func replaceArtifact(messageId: String, draft: ArtifactDraft) async throws -> String {
        try await store.replaceArtifact(messageId: messageId, draft: draft)
    }

    func commit(_ projection: CloudProjectionResult) async throws -> String {
        try await store.commitTurn(presentation: projection.presentation, drafts: projection.drafts)
    }

    func finish(
        text: String,
        deliverables: [String],
        reasoning: [MessagePartReasoning],
        sources: [MessagePartSourceUrl],
        performance: LlmPerformance?,
        allowGenUi: Bool = true
    ) async throws -> String {
        let context = try requireContext()
        if deliverables.contains(where: { $0 == IntentId.viewPhotos.name || $0 == IntentId.refineResults.name }),
           let photoResult {
            let draft = PhotoSetArtifactFactory.shared.create(
                context: context, query: query, total: Int32(photoResult.total), handle: photoResult.handle)
            try await buffer.put(draft: draft)
            return try await projectAndCommit(
                text: nil, reasoning: reasoning, sources: sources, performance: performance,
                slots: [PhotoSetArtifactFactory.shared.SLOT])
        }
        if allowGenUi && OpenUiProgramSummary.shared.looksLikeProgram(content: text) {
            try await buffer.put(draft: StandardArtifactDraftFactory.shared.genui(context: context, program: text))
        }
        let isProgram = allowGenUi && OpenUiProgramSummary.shared.looksLikeProgram(content: text)
        return try await projectAndCommit(
            text: text.isEmpty || isProgram ? nil : text,
            reasoning: reasoning, sources: sources, performance: performance)
    }

    func clear() async {
        try? await buffer.clear()
        context = nil
        photoResult = nil
    }

    private func projectAndCommit(
        text: String? = nil,
        reasoning: [MessagePartReasoning] = [],
        sources: [MessagePartSourceUrl] = [],
        performance: LlmPerformance? = nil,
        slots: [String]? = nil
    ) async throws -> String {
        let drafts = try await buffer.drafts()
        let orderedSlots = slots ?? drafts.map(\.slot)
        let policy = orderedSlots.isEmpty
            ? DeliveryPolicy.companion.singleSlot(slot: "empty")
            : DeliveryPolicy.companion.slots(orderedSlots: orderedSlots)
        let presentation = try await projector.project(
            context: requireContext(), policy: policy, buffer: buffer,
            textParts: text.map { [MessagePartText(partId: "txt-0", markdown: $0, state: .done)] } ?? [],
            sources: sources.map { $0 as MessagePart }, performance: performance, reasoning: reasoning)
        return try await store.commitTurn(presentation: presentation, drafts: drafts)
    }

    private func requireContext() throws -> TurnContext {
        guard let context else { throw ChatTurnDeliveryError.noActiveTurn }
        return context
    }

    private func firstMatch(_ pattern: String, in text: String) -> String? {
        guard let regex = try? NSRegularExpression(pattern: pattern),
              let match = regex.firstMatch(in: text, range: NSRange(text.startIndex..., in: text)),
              match.numberOfRanges > 1,
              let range = Range(match.range(at: 1), in: text) else { return nil }
        return String(text[range])
    }
}

enum ChatTurnDeliveryError: Error {
    case noActiveTurn
}
