import Foundation
import SharedKit

@MainActor
struct LegacyArtifactMigration {
    let store: ArtifactStore

    func migrateSession(history: ChatHistoryStore, sessionId: String) async throws {
        let messages = history.loadMessages(sessionId: sessionId)
        var changed = false
        var migratedMessages = messages
        for (messageIndex, message) in messages.enumerated() {
            var parts = message.parts
            for (partIndex, part) in message.parts.enumerated() {
                guard !(part is MessagePartArtifactRef),
                      let draft = draft(message: message, part: part, sessionId: sessionId) else { continue }
                _ = try await store.commit(draft: draft)
                parts[partIndex] = MessagePartArtifactRef(
                    partId: part.partId, artifactId: draft.artifactId, revisionId: draft.revisionId,
                    fallbackSummary: draft.fallbackSummary, presentationHint: draft.rendererHint.name)
                changed = true
            }
            migratedMessages[messageIndex] = message.with(parts: parts)
        }
        if changed {
            guard history.saveMessages(sessionId: sessionId, messages: migratedMessages) else {
                throw ChatConversationStoreError.writeFailed
            }
        }
    }

    private func draft(message: ChatMessage, part: MessagePart, sessionId: String) -> ArtifactDraft? {
        let kind: ArtifactKind
        let hint: RendererHint
        let content: ArtifactContent
        var summary = message.content
        var metadata: [String: String] = [:]
        var trust = ArtifactTrustDomain.firstParty

        switch part {
        case let value as MessagePartChart:
            kind = .chart
            hint = .chart
            content = ArtifactContentText(value: value.svg, mimeType: "image/svg+xml")
            summary = "Chart"
        case let value as MessagePartHtmlCard:
            kind = .html
            hint = .html
            content = ArtifactContentText(value: value.html, mimeType: "text/html")
            summary = value.meta.summary ?? "HTML"
            if let display = value.meta.display { metadata["display"] = display }
            if let mode = value.meta.displayMode { metadata["displayMode"] = mode.name }
            if let height = value.meta.measuredHeightPx { metadata["measuredHeightPx"] = String(height.int32Value) }
        case let value as MessagePartOpenUiCard:
            kind = .genui
            hint = .openui
            content = ArtifactContentText(value: value.program, mimeType: "application/x-openui")
            summary = value.fallbackSummary
            if let viewState = value.viewState { metadata["viewState"] = viewState }
            if let version = value.langVersion { metadata["langVersion"] = String(version.int32Value) }
        case let value as MessagePartOptimizeCandidates:
            kind = .optimizeCandidates
            hint = .optimizeCandidates
            content = ArtifactContentText(
                value: ArtifactPayloadCodec.shared.encodeOptimizeCandidates(group: value.group),
                mimeType: "application/json")
            summary = value.group.scene
        case let value as MessagePartEditResult:
            kind = .editResult
            hint = .nativeEditResult
            content = ArtifactContentReference(ref: value.ref ?? "", mimeType: "image/*", hash: nil)
            summary = value.description_
            metadata["description"] = value.description_
            metadata["suggestions"] = value.suggestions.joined(separator: "\n")
            metadata["saved"] = String(value.saved)
        case let value as MessagePartImage:
            guard message.role == .assistant else { return nil }
            kind = .media
            hint = .nativeMedia
            content = ArtifactContentReference(ref: value.ref, mimeType: "image/*", hash: nil)
            summary = value.ref
            metadata["saved"] = String(value.saved)
        case let value as MessagePartCleanupPlan:
            kind = .cleanupPlan
            hint = .cleanupPlan
            content = ArtifactContentReference(
                ref: value.planId, mimeType: "application/x-cleanup-plan", hash: nil)
            summary = value.notice?.name ?? value.planId
            metadata["planId"] = value.planId
            if let notice = value.notice { metadata["notice"] = notice.name }
        case let value as MessagePartCleanupReport:
            kind = .cleanupReport
            hint = .cleanupReport
            content = ArtifactContentText(
                value: MessagePartsCodec.shared.encodePart(part: value), mimeType: "application/x-cleanup-report")
            summary = "\(value.trashedCount) · \(value.freedBytes)"
            metadata["planId"] = value.planId
        case let value as MessagePartBrowserLive:
            kind = .browserSnapshot
            hint = .browserSnapshot
            content = ArtifactContentText(
                value: MessagePartsCodec.shared.encodePart(part: value), mimeType: "application/x-browser-snapshot")
            summary = value.resultSummary ?? value.errorReason ?? value.pageTitle
        case let value as MessagePartInteractiveApp:
            kind = .mcpApp
            hint = .mcpApps
            content = ArtifactContentReference(
                ref: value.resultSnapshotId, mimeType: "application/json", hash: nil)
            summary = value.summary ?? value.resultText
            trust = value.serverId == "polang" && value.serverOrigin == "local://polang" ? .firstParty : .thirdParty
            metadata = [
                "partId": value.partId,
                "toolCallId": value.toolCallId,
                "serverId": value.serverId,
                "serverOrigin": value.serverOrigin,
                "toolName": value.toolName,
                "internalToolName": value.internalToolName,
                "resourceUri": value.resourceUri,
                "resourceHash": value.resourceHash,
                "argumentsJson": value.argumentsJson,
                "inputSchemaJson": value.inputSchemaJson,
                "resultText": value.resultText,
                "resultSnapshotId": value.resultSnapshotId,
                "displayMode": value.displayMode.name,
            ]
            if let text = value.modelContextText { metadata["modelContextText"] = text }
            if let height = value.measuredHeightPx { metadata["measuredHeightPx"] = String(height.int32Value) }
            if let appSummary = value.summary { metadata["summary"] = appSummary }
        default:
            return nil
        }
        return ArtifactDraft(
            artifactId: "legacy:\(message.id):\(part.partId)", sessionId: sessionId,
            kind: kind, slot: "legacy-\(part.partId)", revisionId: "r1", content: content,
            rendererHint: hint, fallbackSummary: summary, trustDomain: trust,
            originTurnId: "legacy-\(message.id)", taskId: nil, metadata: metadata)
    }
}
