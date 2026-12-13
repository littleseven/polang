import SwiftUI
import WebKit
import SharedKit

struct McpAppResource {
    let html: String
    let metadata: [String: Any]
}

final class McpAppResourceStore {
    private let root: URL
    private let fileManager = FileManager.default

    init(root: URL? = nil) {
        self.root = root ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("mcp_apps", isDirectory: true)
    }

    func readResource(serverId: String, hash: String) throws -> McpAppResource {
        let base = try resourceBase(serverId: serverId, hash: hash)
        let htmlURL = base.appendingPathExtension("html")
        let data = try Data(contentsOf: htmlURL)
        guard data.count <= 8 * 1024 * 1024, let html = String(data: data, encoding: .utf8) else {
            throw McpAppResourceError.unavailable
        }
        let metadata = (try? Data(contentsOf: base.appendingPathExtension("meta.json")))
            .flatMap { try? JSONSerialization.jsonObject(with: $0) as? [String: Any] } ?? nil
        return McpAppResource(html: html, metadata: metadata ?? [:])
    }

    func readResult(snapshotId: String) throws -> String {
        guard Self.validKey(snapshotId) else { throw McpAppResourceError.invalidKey }
        let data = try Data(contentsOf: root.appendingPathComponent("results", isDirectory: true)
            .appendingPathComponent(snapshotId).appendingPathExtension("json"))
        guard data.count <= 4 * 1024 * 1024, let text = String(data: data, encoding: .utf8) else {
            throw McpAppResourceError.unavailable
        }
        return text
    }

    func cacheResource(serverId: String, hash: String, html: String, metadata: [String: Any]) throws {
        let base = try resourceBase(serverId: serverId, hash: hash)
        try fileManager.createDirectory(at: base.deletingLastPathComponent(), withIntermediateDirectories: true)
        guard let data = html.data(using: .utf8), data.count <= 8 * 1024 * 1024 else {
            throw McpAppResourceError.unavailable
        }
        try data.write(to: base.appendingPathExtension("html"), options: .atomic)
        try JSONSerialization.data(withJSONObject: metadata)
            .write(to: base.appendingPathExtension("meta.json"), options: .atomic)
    }

    private func resourceBase(serverId: String, hash: String) throws -> URL {
        guard Self.validKey(serverId), Self.validKey(hash) else { throw McpAppResourceError.invalidKey }
        return root.appendingPathComponent("resources", isDirectory: true)
            .appendingPathComponent("\(serverId)-\(hash)", isDirectory: false)
    }

    private static func validKey(_ value: String) -> Bool {
        !value.isEmpty && value.allSatisfy { $0.isLetter || $0.isNumber || $0 == "_" || $0 == "-" }
    }
}

enum McpAppResourceError: Error {
    case invalidKey
    case unavailable
}

enum McpAppSandboxDocument {
    static func make(
        html: String,
        metadata: [String: Any],
        toolInputJson: String = "{}",
        toolResultJson: String = "{}"
    ) -> String {
        let csp = (metadata["ui"] as? [String: Any])?["csp"] as? [String: Any] ?? [:]
        let resources = origins(csp["resourceDomains"])
        let connections = origins(csp["connectDomains"])
        let policy = [
            "default-src 'none'",
            "script-src 'unsafe-inline' \(resources)",
            "style-src 'unsafe-inline' \(resources)",
            "connect-src \(connections.isEmpty ? "'none'" : connections)",
            "img-src data: \(resources)",
            "font-src \(resources)",
            "media-src data: \(resources)",
            "frame-ancestors 'none'",
            "base-uri 'none'",
        ].joined(separator: "; ")
        let encoded = Data(html.utf8).base64EncodedString()
        let input = encodedJson(toolInputJson)
        let result = encodedJson(toolResultJson)
        return """
        <!doctype html><html><head><meta charset="utf-8"><meta http-equiv="Content-Security-Policy" content="\(policy)"></head>
        <body><iframe id="app" sandbox="allow-scripts" style="border:0;width:100%;height:100%"></iframe>
        <script>
        const frame = document.getElementById('app');
        const bytes = Uint8Array.from(atob('\(encoded)'), c => c.charCodeAt(0));
        frame.srcdoc = new TextDecoder().decode(bytes);
        const decodeJson = value => JSON.parse(new TextDecoder().decode(Uint8Array.from(atob(value), c => c.charCodeAt(0))));
        frame.addEventListener('load', () => {
          frame.contentWindow.postMessage({jsonrpc: '2.0', method: 'ui/notifications/tool-input', params: {arguments: decodeJson('\(input)')}}, '*');
          frame.contentWindow.postMessage({jsonrpc: '2.0', method: 'ui/notifications/tool-result', params: decodeJson('\(result)')}, '*');
        });
        const methods = new Set(['ui/notifications/size-changed', 'ui/request-display-mode', 'ui/open-link']);
        window.addEventListener('message', event => {
          const data = event.data;
          if (event.source !== frame.contentWindow || !data || data.jsonrpc !== '2.0' || !methods.has(data.method)) return;
          window.webkit.messageHandlers.mcpApp.postMessage(data);
        });
        </script></body></html>
        """
    }

    private static func encodedJson(_ raw: String) -> String {
        guard let data = raw.data(using: .utf8),
              (try? JSONSerialization.jsonObject(with: data)) != nil else {
            return Data("{}".utf8).base64EncodedString()
        }
        return Data(raw.utf8).base64EncodedString()
    }

    private static func origins(_ value: Any?) -> String {
        (value as? [String] ?? []).filter { value in
            guard let url = URL(string: value), url.scheme == "https", url.host != nil,
                  url.user == nil, url.password == nil else { return false }
            return true
        }.joined(separator: " ")
    }
}

struct McpAppSandboxView: View {
    let part: MessagePartInteractiveApp
    var onMetadataChange: ([String: String]) -> Void = { _ in }
    @StateObject private var model: McpAppSandboxModel

    init(part: MessagePartInteractiveApp, onMetadataChange: @escaping ([String: String]) -> Void = { _ in }) {
        self.part = part
        self.onMetadataChange = onMetadataChange
        _model = StateObject(wrappedValue: McpAppSandboxModel(part: part))
    }

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.xs) {
            Text("MCP App · \(part.serverOrigin.isEmpty ? part.serverId : part.serverOrigin)")
                .font(.caption)
                .foregroundStyle(.secondary)
                .accessibilityIdentifier("chat_mcp_origin")
            if model.failed {
                Text(part.resultText.isEmpty ? part.summary ?? "" : part.resultText)
                    .font(.callout)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, minHeight: 120, alignment: .leading)
            } else {
                McpAppWebViewContainer(model: model)
                    .frame(height: model.height)
            }
        }
        .task {
            model.onMetadataChange = onMetadataChange
            await model.load()
        }
        .fullScreenCover(isPresented: $model.fullscreen) {
            NavigationStack {
                McpAppWebViewContainer(model: model)
                    .navigationTitle(part.summary ?? "MCP App")
                    .toolbar {
                        ToolbarItem(placement: .navigationBarTrailing) {
                            Button(String(localized: "Close")) { model.fullscreen = false }
                                .accessibilityIdentifier("chat_mcp_close_fullscreen")
                        }
                    }
            }
        }
        .accessibilityIdentifier("chat_mcp_app")
    }
}

private struct McpAppWebViewContainer: UIViewRepresentable {
    let model: McpAppSandboxModel

    func makeUIView(context: Context) -> WKWebView { model.webView }
    func updateUIView(_ uiView: WKWebView, context: Context) {}
}

@MainActor
private final class McpAppSandboxModel: NSObject, ObservableObject, WKNavigationDelegate {
    let webView: WKWebView
    @Published var failed = false
    @Published var fullscreen = false
    @Published var height: CGFloat = 420
    var onMetadataChange: ([String: String]) -> Void = { _ in }

    private let part: MessagePartInteractiveApp
    private let store: McpAppResourceStore
    private let handler: McpAppMessageHandler

    init(part: MessagePartInteractiveApp, store: McpAppResourceStore = McpAppResourceStore()) {
        self.part = part
        self.store = store
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = .nonPersistent()
        configuration.defaultWebpagePreferences.allowsContentJavaScript = true
        let handler = McpAppMessageHandler()
        configuration.userContentController.add(handler, name: "mcpApp")
        self.handler = handler
        self.webView = WKWebView(frame: .zero, configuration: configuration)
        super.init()
        handler.onMessage = { [weak self] message in self?.handle(message) }
        webView.navigationDelegate = self
        webView.scrollView.contentInsetAdjustmentBehavior = .never
        if let measured = part.measuredHeightPx {
            height = Self.clamp(CGFloat(measured.intValue))
        }
    }

    func load() async {
        do {
            try Task.checkCancellation()
            let resource = try store.readResource(serverId: part.serverId, hash: part.resourceHash)
            let result = (try? store.readResult(snapshotId: part.resultSnapshotId)) ?? "{}"
            let document = McpAppSandboxDocument.make(
                html: resource.html, metadata: resource.metadata,
                toolInputJson: part.argumentsJson, toolResultJson: result)
            webView.loadHTMLString(document, baseURL: URL(string: "https://mcp-app-host.invalid"))
        } catch {
            failed = true
        }
    }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        failed = true
    }

    private func handle(_ message: [String: Any]) {
        switch message["method"] as? String {
        case "ui/notifications/size-changed":
            let params = message["params"] as? [String: Any]
            if let value = params?["height"] as? NSNumber {
                height = Self.clamp(CGFloat(truncating: value))
                onMetadataChange(["measuredHeightPx": String(Int(height))])
            }
        case "ui/request-display-mode":
            let params = message["params"] as? [String: Any]
            fullscreen = (params?["mode"] as? String) == "fullscreen"
            onMetadataChange(["displayMode": fullscreen ? "FULLSCREEN" : "INLINE"])
        case "ui/open-link":
            let params = message["params"] as? [String: Any]
            if let raw = params?["url"] as? String, let url = URL(string: raw), url.scheme == "https" {
                UIApplication.shared.open(url)
            }
        default:
            break
        }
    }

    private static func clamp(_ value: CGFloat) -> CGFloat { min(1200, max(120, value)) }
}

private final class McpAppMessageHandler: NSObject, WKScriptMessageHandler {
    var onMessage: ([String: Any]) -> Void = { _ in }

    func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
        guard let body = message.body as? [String: Any] else { return }
        let onMessage = self.onMessage
        Task { @MainActor in onMessage(body) }
    }
}
