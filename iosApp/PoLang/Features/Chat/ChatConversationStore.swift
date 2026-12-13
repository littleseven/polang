import Foundation
import SharedKit

@MainActor
final class ChatConversationStore: NSObject, ConversationStore {
    private let history: ChatHistoryStore
    private let artifacts: ArtifactStore
    var onChange: (String) -> Void = { _ in }

    init(history: ChatHistoryStore, artifacts: ArtifactStore) {
        self.history = history
        self.artifacts = artifacts
        super.init()
    }

    func appendUser(sessionId: String, text: String) async throws -> String {
        try await appendUserParts(
            sessionId: sessionId,
            parts: [MessagePartText(partId: "p0", markdown: text, state: .done)])
    }

    func appendUserParts(sessionId: String, parts: [MessagePart]) async throws -> String {
        let id = "user_\(UUID().uuidString)"
        let text = parts.compactMap { ($0 as? MessagePartText)?.markdown }.joined(separator: "\n")
        let image = parts.compactMap { ($0 as? MessagePartImage)?.ref }.first
        var messages = history.loadMessages(sessionId: sessionId)
        messages.append(ChatMessage.make(
            id: id, type: image == nil ? .text : .imageText, content: text, role: .user,
            imageUri: image, parts: parts))
        try save(sessionId: sessionId, messages: messages)
        return id
    }

    func appendAgentText(sessionId: String, text: String, modelUsed: String?) async throws -> String {
        let id = "agent_notice_\(UUID().uuidString)"
        var messages = history.loadMessages(sessionId: sessionId)
        messages.append(ChatMessage.make(
            id: id, type: .text, content: text, role: .assistant, modelUsed: modelUsed,
            parts: [MessagePartText(partId: "p0", markdown: text, state: .done)]))
        try save(sessionId: sessionId, messages: messages)
        return id
    }

    func commitTurn(presentation: TurnPresentation, drafts: [ArtifactDraft]) async throws -> String {
        guard drafts.allSatisfy({
            $0.sessionId == presentation.sessionId && $0.originTurnId == presentation.turnId
        }) else { throw ChatConversationStoreError.invalidTurn }
        do {
            for draft in drafts { _ = try await artifacts.commit(draft: draft) }
            var messages = history.loadMessages(sessionId: presentation.sessionId)
            let text = presentation.parts.compactMap { part -> String? in
                if let text = part as? MessagePartText { return text.markdown }
                return (part as? MessagePartArtifactRef)?.fallbackSummary
            }.joined(separator: "\n\n")
            let message = ChatMessage.make(
                id: presentation.messageId, type: .text, content: text,
                role: .assistant, modelUsed: presentation.modelUsed ?? "artifact",
                timestamp: presentation.timestamp?.int64Value ?? Int64(Date().timeIntervalSince1970 * 1000),
                performance: presentation.performance, parts: presentation.parts)
            if let index = messages.firstIndex(where: { $0.id == presentation.messageId }) {
                messages[index] = message
            } else {
                messages.append(message)
            }
            try save(sessionId: presentation.sessionId, messages: messages)
            return presentation.messageId
        } catch {
            let referenced = Set(history.loadMessages(sessionId: presentation.sessionId).flatMap { message in
                message.parts.compactMap { ($0 as? MessagePartArtifactRef)?.artifactId }
            })
            try? await artifacts.deleteUnreferenced(
                turnId: presentation.turnId, referencedArtifactIds: referenced)
            throw error
        }
    }

    func replaceParts(messageId: String, parts: [MessagePart]) async throws -> String {
        for sessionId in sessionIds {
            var messages = history.loadMessages(sessionId: sessionId)
            guard let index = messages.firstIndex(where: { $0.id == messageId }) else { continue }
            messages[index] = messages[index].with(parts: parts)
            try save(sessionId: sessionId, messages: messages)
            return messageId
        }
        throw ChatConversationStoreError.missingMessage
    }

    func replaceArtifact(messageId: String, draft: ArtifactDraft) async throws -> String {
        _ = try await artifacts.commit(draft: draft)
        var messages = history.loadMessages(sessionId: draft.sessionId)
        guard let index = messages.firstIndex(where: { $0.id == messageId }) else {
            throw ChatConversationStoreError.missingMessage
        }
        let parts = messages[index].parts.map { part -> MessagePart in
            guard let ref = part as? MessagePartArtifactRef, ref.artifactId == draft.artifactId else { return part }
            return MessagePartArtifactRef(
                partId: ref.partId, artifactId: ref.artifactId, revisionId: draft.revisionId,
                fallbackSummary: draft.fallbackSummary, presentationHint: draft.rendererHint.name)
        }
        messages[index] = messages[index].with(parts: parts)
        try save(sessionId: draft.sessionId, messages: messages)
        return messageId
    }

    func readArtifact(messageId: String) async throws -> ArtifactDraft? {
        for sessionId in sessionIds {
            guard let message = history.loadMessages(sessionId: sessionId).first(where: { $0.id == messageId }),
                  let ref = message.parts.compactMap({ $0 as? MessagePartArtifactRef }).first,
                  let artifact = try await artifacts.artifact(artifactId: ref.artifactId),
                  let revision = try await artifacts.revision(artifactId: ref.artifactId, revisionId: ref.revisionId),
                  let trust = [ArtifactTrustDomain.firstParty, .thirdParty].first(where: { $0.name == artifact.owner }) else { continue }
            return ArtifactDraft(
                artifactId: artifact.artifactId, sessionId: artifact.sessionId, kind: artifact.kind,
                slot: "existing", revisionId: revision.revisionId, content: revision.content,
                rendererHint: artifact.rendererHint, fallbackSummary: artifact.fallbackSummary,
                trustDomain: trust, originTurnId: artifact.originTurnId, taskId: artifact.taskId,
                metadata: revision.metadata)
        }
        return nil
    }

    func searchTextHistory(sessionId: String, query: String, limit: Int) async throws -> [ConversationHistoryEntry] {
        history.loadMessages(sessionId: sessionId)
            .filter { message in
                message.type == .text &&
                    (query.isEmpty || message.content.range(of: query, options: .caseInsensitive) != nil)
            }
            .sorted { $0.timestamp > $1.timestamp }
            .prefix(max(0, limit))
            .map {
                ConversationHistoryEntry(
                    role: $0.role == .user ? "user" : "agent",
                    content: $0.content, timestamp: $0.timestamp)
            }
    }

    func updateArtifactMetadata(
        messageId: String,
        artifactId: String,
        updates: [String: String]
    ) async throws -> String {
        guard let artifact = try await artifacts.artifact(artifactId: artifactId),
              let revision = try await artifacts.revision(
                artifactId: artifactId, revisionId: artifact.currentRevisionId),
              let trust = [ArtifactTrustDomain.firstParty, .thirdParty].first(where: { $0.name == artifact.owner }) else {
            throw ChatConversationStoreError.missingArtifact
        }
        let draft = ArtifactDraft(
            artifactId: artifact.artifactId, sessionId: artifact.sessionId, kind: artifact.kind,
            slot: "metadata", revisionId: "r-\(UUID().uuidString)", content: revision.content,
            rendererHint: artifact.rendererHint, fallbackSummary: artifact.fallbackSummary,
            trustDomain: trust, originTurnId: artifact.originTurnId, taskId: artifact.taskId,
            metadata: revision.metadata.merging(updates) { _, new in new })
        return try await replaceArtifact(messageId: messageId, draft: draft)
    }

    nonisolated func __appendUser(sessionId: String, text: String, completionHandler: @escaping (String?, Error?) -> Void) {
        Task { @MainActor in
            do { completionHandler(try await appendUser(sessionId: sessionId, text: text), nil) }
            catch { completionHandler(nil, error) }
        }
    }

    nonisolated func __appendUserParts(sessionId: String, parts: [MessagePart], completionHandler: @escaping (String?, Error?) -> Void) {
        Task { @MainActor in
            do { completionHandler(try await appendUserParts(sessionId: sessionId, parts: parts), nil) }
            catch { completionHandler(nil, error) }
        }
    }

    nonisolated func __appendAgentText(sessionId: String, text: String, modelUsed: String?, completionHandler: @escaping (String?, Error?) -> Void) {
        Task { @MainActor in
            do { completionHandler(try await appendAgentText(sessionId: sessionId, text: text, modelUsed: modelUsed), nil) }
            catch { completionHandler(nil, error) }
        }
    }

    nonisolated func __commitTurn(presentation: TurnPresentation, drafts: [ArtifactDraft], completionHandler: @escaping (String?, Error?) -> Void) {
        Task { @MainActor in
            do { completionHandler(try await commitTurn(presentation: presentation, drafts: drafts), nil) }
            catch { completionHandler(nil, error) }
        }
    }

    nonisolated func __replaceParts(messageId: String, parts: [MessagePart], completionHandler: @escaping (String?, Error?) -> Void) {
        Task { @MainActor in
            do { completionHandler(try await replaceParts(messageId: messageId, parts: parts), nil) }
            catch { completionHandler(nil, error) }
        }
    }

    nonisolated func __replaceArtifact(messageId: String, draft: ArtifactDraft, completionHandler: @escaping (String?, Error?) -> Void) {
        Task { @MainActor in
            do { completionHandler(try await replaceArtifact(messageId: messageId, draft: draft), nil) }
            catch { completionHandler(nil, error) }
        }
    }

    nonisolated func __searchTextHistory(
        sessionId: String,
        query: String,
        limit: Int32,
        completionHandler: @escaping ([ConversationHistoryEntry]?, Error?) -> Void
    ) {
        Task { @MainActor in
            do {
                completionHandler(
                    try await searchTextHistory(sessionId: sessionId, query: query, limit: Int(limit)), nil)
            } catch { completionHandler(nil, error) }
        }
    }

    nonisolated func __readArtifact(messageId: String, completionHandler: @escaping (ArtifactDraft?, Error?) -> Void) {
        Task { @MainActor in
            do { completionHandler(try await readArtifact(messageId: messageId), nil) }
            catch { completionHandler(nil, error) }
        }
    }

    nonisolated func __updateArtifactMetadata(messageId: String, artifactId: String, updates: [String: String], completionHandler: @escaping (String?, Error?) -> Void) {
        Task { @MainActor in
            do {
                completionHandler(try await updateArtifactMetadata(
                    messageId: messageId, artifactId: artifactId, updates: updates), nil)
            } catch { completionHandler(nil, error) }
        }
    }

    private var sessionIds: [String] {
        Array(Set(history.loadThreads().map(\.sessionId) + [ChatHistoryStore.defaultSessionId]))
    }

    private func save(sessionId: String, messages: [ChatMessage]) throws {
        guard history.saveMessages(sessionId: sessionId, messages: messages) else {
            throw ChatConversationStoreError.writeFailed
        }
        onChange(sessionId)
    }
}

enum ChatConversationStoreError: Error {
    case invalidTurn
    case missingMessage
    case missingArtifact
    case writeFailed
}
