import SwiftUI
import SharedKit

struct ArtifactPresenter: View {
    let messageId: String
    let ref: MessagePartArtifactRef
    var onMediaPreview: (String, Bool) -> Void = { _, _ in }
    var onOpenHtmlFullpage: (String, String?) -> Void = { _, _ in }
    var onOpenHtmlLink: (URL) -> Void = { _ in }
    var onOpenHtmlMedia: (Int64) -> Void = { _ in }
    var onHtmlDisplayFinalized: (String, HtmlCardDisplayMode, Int32?) -> Void = { _, _, _ in }
    var onOpenUiViewStateChange: (String, String) -> Void = { _, _ in }
    var onOpenUiPhotoTap: (String, [String]) -> Void = { _, _ in }
    var onOpenUiCustomAction: (String, String?) -> Void = { _, _ in }
    var onOpenUiReady: () -> Void = {}
    var onOpenUiToAssistant: (String) -> Void = { _ in }
    var gachaInteractive = false
    var gachaSelectedIndex: Int?
    var gachaRerolling = false
    var onGachaSelection: (Int) -> Void = { _ in }
    var onGachaReroll: () -> Void = {}
    var onGachaConfirm: () -> Void = {}
    var onGachaCardTap: (String?) -> Void = { _ in }
    var onMcpMetadataChange: (String, String, [String: String]) -> Void = { _, _, _ in }
    var onOpenCleanupReminder: (MessagePartCleanupReminder) -> Void = { _ in }

    @StateObject private var model = ArtifactPresenterModel()

    var body: some View {
        content
            .task(id: "\(ref.artifactId):\(ref.revisionId)") {
                await model.load(ref)
            }
    }

    @ViewBuilder private var content: some View {
        if let snapshot = model.snapshot {
            presented(snapshot)
        } else if model.failed {
            fallback
        } else {
            ProgressView()
                .accessibilityIdentifier("chat_artifact_loading")
        }
    }

    @ViewBuilder private func presented(_ snapshot: ArtifactPresenterModel.Snapshot) -> some View {
        switch snapshot.renderer {
        case .nativePhotoGrid, .openui:
            if snapshot.text != nil {
                OpenUiCardView(
                    part: snapshot.openUiPart(ref),
                    onViewStateChange: { onOpenUiViewStateChange(messageId, $0) },
                    onPhotoTap: onOpenUiPhotoTap,
                    onToAssistant: onOpenUiToAssistant,
                    onCustomAction: onOpenUiCustomAction,
                    onReady: onOpenUiReady)
            } else {
                fallback
            }
        case .html:
            if let text = snapshot.text {
                HtmlCardView(
                    messageId: messageId,
                    part: MessagePartHtmlCard(
                        partId: ref.partId, html: text, meta: snapshot.htmlMeta(ref), state: .outputAvailable),
                    meta: snapshot.htmlMeta(ref),
                    onOpenFullpage: onOpenHtmlFullpage,
                    onOpenLink: onOpenHtmlLink,
                    onOpenMedia: onOpenHtmlMedia,
                    onDisplayFinalized: { onHtmlDisplayFinalized(messageId, $0, $1) })
            } else {
                fallback
            }
        case .chart:
            if let text = snapshot.text {
                ChartSvgCard(svg: text)
            } else {
                fallback
            }
        case .nativeMedia, .nativeEditResult:
            if let uri = snapshot.reference {
                MessageBubble(message: snapshot.mediaMessage(messageId, uri), onMediaPreview: onMediaPreview)
            } else {
                fallback
            }
        case .optimizeCandidates:
            if let group = snapshot.optimizeGroup {
                GachaCandidateStrip(
                    payload: group,
                    selectedIndex: gachaSelectedIndex,
                    interactive: gachaInteractive,
                    rerolling: gachaRerolling,
                    onSelection: onGachaSelection,
                    onReroll: onGachaReroll,
                    onConfirm: onGachaConfirm,
                    onCardTap: onGachaCardTap)
            } else {
                fallback
            }
        case .cleanupPlan:
            ArtifactSummaryCard(summary: snapshot.cleanupPlan?.notice?.name ?? snapshot.artifact.fallbackSummary)
        case .cleanupReport:
            ArtifactSummaryCard(summary: snapshot.cleanupReport?.resultSummary ?? snapshot.artifact.fallbackSummary)
        case .cleanupReminder:
            if let part = snapshot.cleanupReminder {
                CleanupReminderPartBlock(part: part) { onOpenCleanupReminder(part) }
            } else {
                ArtifactSummaryCard(summary: snapshot.cleanupReminderSummary)
            }
        case .browserSnapshot:
            if let browser = snapshot.browserPart {
                BrowserSnapshotArtifactCard(part: browser)
            } else {
                fallback
            }
        case .mcpApps:
            if let app = snapshot.interactiveApp {
                McpAppSandboxView(
                    part: app,
                    onMetadataChange: { onMcpMetadataChange(messageId, ref.artifactId, $0) })
            } else {
                fallback
            }
        case nil:
            fallback
        }
    }

    private var fallback: some View {
        Text(ref.fallbackSummary)
            .font(.callout)
            .foregroundStyle(.secondary)
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityIdentifier("chat_artifact_fallback")
    }
}

private struct ArtifactSummaryCard: View {
    let summary: String

    var body: some View {
        Text(summary)
            .font(.callout)
            .foregroundStyle(Color(.label))
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(Spacing.md)
            .background(Color(.secondarySystemBackground))
            .clipShape(RoundedRectangle(cornerRadius: AppRadius.card))
            .accessibilityIdentifier("chat_artifact_summary")
    }
}

private struct BrowserSnapshotArtifactCard: View {
    let part: MessagePartBrowserLive

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.sm) {
            if let frame = part.frameJpegBase64,
               let data = Data(base64Encoded: frame),
               let image = UIImage(data: data) {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFit()
                    .accessibilityLabel(part.pageTitle)
            }
            Text(part.pageTitle.isEmpty ? part.currentUrl : part.pageTitle)
                .font(.headline)
            if let summary = part.resultSummary ?? part.errorReason, !summary.isEmpty {
                Text(summary)
                    .font(.callout)
                    .foregroundStyle(.secondary)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(Spacing.md)
        .background(Color(.secondarySystemBackground))
        .clipShape(RoundedRectangle(cornerRadius: AppRadius.card))
        .accessibilityIdentifier("chat_browser_snapshot")
    }
}

@MainActor
final class ArtifactPresenterModel: ObservableObject {
    struct Snapshot {
        let artifact: Artifact
        let revision: ArtifactRevision

        var renderer: RendererHint? { ArtifactPresentationPolicy.shared.rendererFor(artifact: artifact) }
        var text: String? { (revision.content as? ArtifactContentText)?.value }
        var reference: String? { (revision.content as? ArtifactContentReference)?.ref }
        var optimizeGroup: OptimizeCandidateGroup? { text.flatMap { ArtifactPayloadCodec.shared.optimizeCandidates(text: $0) } }
        var cleanupReport: MessagePartCleanupReport? { text.flatMap { ArtifactPayloadCodec.shared.cleanupReport(text: $0) } }
        var cleanupReminderSummary: String { revision.metadata["summary"] ?? artifact.fallbackSummary }
        var cleanupReminder: MessagePartCleanupReminder? {
            guard let cycleId = revision.metadata["cycleId"],
                  let count = revision.metadata["candidateCount"].flatMap(Int32.init),
                  let bytes = revision.metadata["reclaimBytes"].flatMap(Int64.init),
                  let analyzedAt = revision.metadata["analyzedAt"].flatMap(Int64.init) else { return nil }
            let sources = revision.metadata["topSources"]?.split(separator: ",").map(String.init) ?? []
            return MessagePartCleanupReminder(
                partId: revision.metadata["partId"] ?? revision.revisionId, cycleId: cycleId, candidateCount: count,
                reclaimBytes: bytes, topSources: sources, analyzedAt: analyzedAt)
        }
        var browserPart: MessagePartBrowserLive? { text.flatMap { ArtifactPayloadCodec.shared.browserSnapshot(text: $0) } }
        var interactiveApp: MessagePartInteractiveApp? {
            ArtifactPayloadCodec.shared.interactiveApp(
                partId: revision.metadata["partId"] ?? revision.revisionId,
                metadata: revision.metadata)
        }
        var cleanupPlan: MessagePartCleanupPlan? {
            guard let planId = revision.metadata["planId"] else { return nil }
            return MessagePartCleanupPlan(partId: revision.revisionId, planId: planId, notice: nil)
        }

        func openUiPart(_ ref: MessagePartArtifactRef) -> MessagePartOpenUiCard {
            MessagePartOpenUiCard(
                partId: ref.partId,
                program: text ?? "",
                fallbackSummary: ref.fallbackSummary,
                viewState: revision.metadata["viewState"],
                langVersion: revision.metadata["langVersion"].flatMap { Int32($0) }.map { KotlinInt(int: $0) })
        }

        func htmlMeta(_ ref: MessagePartArtifactRef) -> HtmlCardMeta {
            let mode = revision.metadata["displayMode"].map {
                $0 == "FULLPAGE" ? HtmlCardDisplayMode.fullpage : HtmlCardDisplayMode.inline
            }
            return HtmlCardMeta(
                display: revision.metadata["display"],
                displayMode: mode,
                measuredHeightPx: revision.metadata["measuredHeightPx"]
                    .flatMap { Int32($0) }.map { KotlinInt(int: $0) },
                summary: revision.metadata["summary"] ?? ref.fallbackSummary)
        }

        func mediaMessage(_ messageId: String, _ uri: String) -> ChatMessage {
            let edit = artifact.kind == .editResult
            let description = revision.metadata["description"] ?? artifact.fallbackSummary
            return ChatMessage.make(
                id: messageId,
                type: edit ? .editResult : .image,
                content: edit ? description : uri,
                role: .assistant,
                imageUri: uri,
                imageSaved: revision.metadata["saved"] == "true",
                parts: [])
        }
    }

    @Published var snapshot: Snapshot?
    @Published var failed = false

    func load(_ ref: MessagePartArtifactRef) async {
        do {
            let store = IosAgentComposition.shared.artifactStore
            async let artifact = store.artifact(artifactId: ref.artifactId)
            async let revision = store.revision(artifactId: ref.artifactId, revisionId: ref.revisionId)
            let (resolvedArtifact, resolvedRevision) = try await (artifact, revision)
            try Task.checkCancellation()
            snapshot = if let resolvedArtifact, let resolvedRevision {
                Snapshot(artifact: resolvedArtifact, revision: resolvedRevision)
            } else {
                nil
            }
            failed = snapshot == nil
        } catch {
            snapshot = nil
            failed = true
        }
    }
}

private extension MessagePartCleanupReport {
    var resultSummary: String {
        "\(trashedCount) / \(selectedCount) · \(freedBytes)"
    }
}
