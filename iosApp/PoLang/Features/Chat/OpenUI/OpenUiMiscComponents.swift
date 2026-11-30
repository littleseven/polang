import SwiftUI
import WebKit
import SharedKit

// MARK: - OpenUI 杂项组件（Progress/Tag/ListBlock/ListItem/Carousel/卡块族/Html 沙箱叶）

/// 通用进度条（v14）：6pt 圆角轨道 onSurface × 0.12 + primary 填充；value 0..100 渲染期截断。
struct OpenUiProgressComponent: View {
    let node: IosOpenUiNodeMirror

    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let value = min(max(ouNumber(OpenUiPropsBag(node: node).raw("value")) ?? 0, 0), 100)
        let scheme = appScheme(colorScheme)
        GeometryReader { geo in
            ZStack(alignment: .leading) {
                // v16 §5：轨道 S3 surfaceHigh，4pt
                Capsule()
                    .fill(scheme.surfaceHigh)
                if value > 0 {
                    Capsule()
                        .fill(scheme.primary)
                        .frame(width: max(OpenUiTokens.progressHeight, geo.size.width * CGFloat(value / 100)))
                }
            }
        }
        .frame(height: OpenUiTokens.progressHeight)
        .frame(maxWidth: .infinity)
    }
}

// MARK: - Tag / TagBlock

struct OpenUiTagComponent: View {
    let node: IosOpenUiNodeMirror
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        // v16（§5 Tag / 样板「状态与标签」）：内边距 10/6、文字 MICRO 11（lg 14）；状态色一律 soft 底，不做实心
        let props = OpenUiPropsBag(node: node)
        let colors = tagColors(props)
        let size = ouText(props.raw("size")) ?? "md"
        let fontSize = OpenUiCardTokens.microFontSize
        let weight: Font.Weight = size == "lg" ? .semibold : .regular
        let lgFont: CGFloat = 14
        HStack(spacing: 4) {
            if let iconName = ouText(props.raw("icon")) {
                Image(systemName: OpenUiTokens.systemImage(named: iconName))
                    .font(OpenUiTokens.font(size: fontSize))
            }
            Text(ouText(props.raw("text")) ?? "")
                .font(OpenUiTokens.font(size: size == "lg" ? lgFont : fontSize, weight: weight))
                .lineLimit(1)
        }
        .foregroundColor(colors.fg)
        .padding(.horizontal, OpenUiTokens.tagPaddingH)
        .padding(.vertical, OpenUiTokens.tagPaddingV)
        .background(colors.bg)
        .clipShape(Capsule())
    }

    /// tone 档（状态 chip）v16 起 soft 底：primary / error → 状态色 × tagSoftAlpha + 同色文字，neutral → S3 surfaceHigh + onSurfaceVariant；
    /// 缺省走 variant 容器档（同 soft 口径）。
    private func tagColors(_ props: OpenUiPropsBag) -> (fg: Color, bg: Color) {
        let scheme = appScheme(colorScheme)
        if let tone = ouText(props.raw("tone")) {
            switch tone {
            case "primary": return (scheme.primary, scheme.primary.opacity(OpenUiTokens.tagSoftAlpha))
            case "error": return (scheme.error, scheme.error.opacity(OpenUiTokens.tagSoftAlpha))
            default: return (scheme.onSurfaceVariant, scheme.surfaceHigh)
            }
        }
        let toneColors = OpenUiTokens.tone(ouText(props.raw("variant")), scheme: scheme)
        return (toneColors.fg, toneColors.bg)
    }
}

struct OpenUiTagBlockComponent: View {
    let node: IosOpenUiNodeMirror

    var body: some View {
        let tags = ouItems(OpenUiPropsBag(node: node).raw("tags")).compactMap { ouText($0) }
        FlowLayout(horizontal: 6, vertical: 6) {
            ForEach(Array(tags.enumerated()), id: \.offset) { _, tag in
                Text(tag)
                    .font(OpenUiTokens.font(size: 12))
                    .foregroundColor(Color(.label).opacity(0.8))
                    .padding(.horizontal, 10)
                    .padding(.vertical, 4)
                    .background(Color(.secondarySystemBackground))
                    .clipShape(Capsule())
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

// MARK: - ListBlock / ListItem（经典列表行；前件三选一 photo/image/icon）

struct OpenUiListBlockComponent: View {
    let node: IosOpenUiNodeMirror
    let ctx: OpenUiRenderContext

    var body: some View {
        let props = OpenUiPropsBag(node: node)
        let items = ouItems(props.raw("items")).map { ouObject($0) }
        let numberVariant = ouText(props.raw("variant")) != "image"
        return VStack(alignment: .leading, spacing: 0) {
            ForEach(Array(items.enumerated()), id: \.offset) { index, obj in
                if index > 0 { Divider().opacity(0.3) }
                OpenUiRowEntry(
                    title: ouText(obj["title"]) ?? "",
                    subtitle: ouText(obj["subtitle"]),
                    photoId: nil,
                    remoteImage: numberVariant ? nil : ouText(obj["image"]),
                    iconName: nil,
                    trailing: ouText(obj["trailing"]),
                    actionLabel: ouText(obj["actionLabel"]),
                    trailingAction: ouLabeledActionsOrDefault(
                        ouActions(obj["action"]), label: ouText(obj["actionLabel"]) ?? "", title: ouText(obj["title"]) ?? ""),
                    ordinal: numberVariant ? index + 1 : nil,
                    ctx: ctx)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct OpenUiListItemComponent: View {
    let node: IosOpenUiNodeMirror
    let ctx: OpenUiRenderContext

    var body: some View {
        let props = OpenUiPropsBag(node: node)
        OpenUiRowEntry(
            title: ouText(props.raw("title")) ?? "",
            subtitle: ouText(props.raw("subtitle")),
            photoId: ouNumber(props.raw("photo")).map(Int64.init),
            remoteImage: ouText(props.raw("image")),
            iconName: ouText(props.raw("icon")),
            trailing: ouText(props.raw("trailing")),
            actionLabel: ouText(props.raw("actionLabel")),
            trailingAction: ouLabeledActionsOrDefault(
                ouActions(props.raw("action")), label: ouText(props.raw("actionLabel")) ?? "", title: ouText(props.raw("title")) ?? ""),
            ordinal: nil,
            drawsRowSurface: true,
            ctx: ctx)
    }
}

/// 列表行通用件：前件（photo > image > icon 徽章）+ 标题副题 + 尾部弱色小字/动作。
struct OpenUiRowEntry: View {
    let title: String
    let subtitle: String?
    var photoId: Int64?
    var remoteImage: String?
    var iconName: String?
    var trailing: String?
    var actionLabel: String? = nil
    var trailingAction: [OpenUiAction]
    var ordinal: Int?
    /// v16 §5 ListItem：S2 底 + hairline + 圆角 12 + 内边距 12（ListBlock 序号行不画容器，保持原样）。
    var drawsRowSurface: Bool = false
    let ctx: OpenUiRenderContext

    @State private var localId: String? = nil
    @State private var resolved = false
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        // v16 对帧（style-template-samples 列表行）：标题 BODY onSurface / 副题与尾部 Caption 次级色；
        // 有 action 且无 actionLabel 胶囊时尾部 16pt chevron
        let scheme = appScheme(colorScheme)
        let content = HStack(alignment: .center, spacing: 10) {
            leadingView
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(OpenUiTokens.font(size: 14))
                    .foregroundColor(Color(.label))
                    .lineLimit(2)
                if let subtitle {
                    OpenUiSecondaryCaptionText(text: subtitle, maxLines: 1)
                }
            }
            Spacer(minLength: 8)
            if let trailing, !trailing.isEmpty {
                OpenUiSecondaryCaptionText(text: trailing, maxLines: 1)
            }
            if let actionLabel, !actionLabel.isEmpty {
                Button {
                    ctx.onAction(trailingAction)
                } label: {
                    // soft 胶囊：primary × tagSoftAlpha 底 + primary 文字（Android OpenUiSoftPill 同径）
                    Text(actionLabel)
                        .font(OpenUiTokens.font(size: OpenUiCardTokens.captionFontSize))
                        .foregroundColor(scheme.primary)
                        .padding(.horizontal, OpenUiTokens.tagPaddingH)
                        .padding(.vertical, OpenUiTokens.tagPaddingV - 3)
                        .background(scheme.primary.opacity(OpenUiTokens.tagSoftAlpha))
                        .clipShape(Capsule())
                }
                .buttonStyle(.plain)
            } else if !trailingAction.isEmpty {
                Image(systemName: "chevron.forward")
                    .font(OpenUiTokens.font(size: 16))
                    .foregroundColor(scheme.onSurfaceVariant)
                    .accessibilityHidden(true)
            }
        }
        .task(id: photoId) {
            if let photoId {
                localId = await OpenUiMediaSources.resolveViaSeam(photoId)
            }
            resolved = true
        }
        if drawsRowSurface {
            let shape = RoundedRectangle(cornerRadius: OpenUiTokens.listRowCornerRadius, style: .continuous)
            let row = content
                .padding(OpenUiTokens.listRowPadding)
                .background(scheme.surfaceVariant)
                .overlay(shape.strokeBorder(scheme.outlineVariant, lineWidth: OpenUiTokens.dividerThickness))
                .clipShape(shape)
                .contentShape(Rectangle())
            // 整行可点（action 存在且尾部不是独立胶囊时；胶囊自身可点）
            if !trailingAction.isEmpty, (actionLabel ?? "").isEmpty {
                row.onTapGesture { ctx.onAction(trailingAction) }
            } else {
                row
            }
        } else {
            content.padding(.vertical, 8)
        }
    }

    @ViewBuilder private var leadingView: some View {
        if let localId {
            OpenUiLocalPhoto(localIdentifier: localId, aspect: 1, cornerRadius: 8,
                             onTap: { [ctx] in ctx.onPhotoTap(localId) })
                .frame(width: OpenUiTokens.listLeadingImageSize, height: OpenUiTokens.listLeadingImageSize)
        } else if photoId != nil, !resolved {
            // 解析中占位；解析完成无源（已删除）→ 不留灰块，落到后续前件（image / icon / 序号）
            Color(.tertiarySystemBackground)
                .frame(width: OpenUiTokens.listLeadingImageSize, height: OpenUiTokens.listLeadingImageSize)
                .clipShape(RoundedRectangle(cornerRadius: 8))
        } else if let remoteImage, let url = ouSecureRemoteUrl(remoteImage) {
            AsyncImage(url: url) { phase in
                if case .success(let image) = phase {
                    image.resizable().scaledToFill()
                } else {
                    Color(.tertiarySystemBackground)
                }
            }
            .frame(width: OpenUiTokens.listLeadingImageSize, height: OpenUiTokens.listLeadingImageSize)
            .clipShape(RoundedRectangle(cornerRadius: 8))
        } else if let iconName {
            Image(systemName: OpenUiTokens.systemImage(named: iconName))
                .font(OpenUiTokens.font(size: 16))
                .foregroundColor(Color(.secondaryLabel))
                .frame(width: OpenUiTokens.listLeadingImageSize, height: OpenUiTokens.listLeadingImageSize)
                .background(Color(.secondarySystemBackground))
                .clipShape(Circle())
        } else if let ordinal {
            Text("\(ordinal)")
                .font(OpenUiTokens.font(size: 13, weight: .semibold))
                .foregroundColor(Color(.secondaryLabel))
                .frame(width: 24, alignment: .leading)
        }
    }
}

// MARK: - Carousel（横滑卡片条；variant card/sunk）

struct OpenUiCarouselComponent: View {
    let node: IosOpenUiNodeMirror
    let ctx: OpenUiRenderContext

    var body: some View {
        let props = OpenUiPropsBag(node: node)
        let children = ouChildren(props)
        let sunk = ouText(props.raw("variant")) == "sunk"
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(alignment: .top, spacing: 10) {
                ForEach(Array(children.enumerated()), id: \.offset) { _, item in
                    OpenUiChildItem(item: item, ctx: ctx)
                        .frame(width: 200)
                        .padding(10)
                        .background(sunk ? Color(.tertiarySystemBackground) : Color(.secondarySystemBackground))
                        .clipShape(RoundedRectangle(cornerRadius: 14))
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

// MARK: - 卡块族（Snippet/Overview/Context/Composite/Visual + Block/Item 双形态 + grid/carousel 布局）

enum OpenUiCardBlockKind {
    case snippet, overview, context, composite, visual
}

struct OpenUiCardBlockComponent: View {
    let node: IosOpenUiNodeMirror
    let ctx: OpenUiRenderContext
    let kind: OpenUiCardBlockKind

    var body: some View {
        let props = OpenUiPropsBag(node: node)
        let items = ouItems(props.raw("items"))
        let isCarousel = ouText(props.raw("layout")) == "carousel"
        let blockAction = ouActions(props.raw("action"))
        let itemViews = items.map { OpenUiCardBlockItemView(item: $0, kind: kind, ctx: ctx) }
        return Group {
            if isCarousel {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(alignment: .top, spacing: 10) {
                        ForEach(Array(itemViews.enumerated()), id: \.offset) { _, view in
                            view.onTapGesture { if !blockAction.isEmpty { ctx.onAction(blockAction) } }
                        }
                    }
                }
            } else {
                let rows = stride(from: 0, to: itemViews.count, by: 2).map {
                    Array(itemViews[$0..<min($0 + 2, itemViews.count)])
                }
                VStack(alignment: .leading, spacing: 10) {
                    ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                        HStack(alignment: .top, spacing: 10) {
                            ForEach(0..<2, id: \.self) { column in
                                if column < row.count {
                                    row[column]
                                        .frame(maxWidth: .infinity)
                                        .onTapGesture { if !blockAction.isEmpty { ctx.onAction(blockAction) } }
                                } else {
                                    Color.clear.frame(maxWidth: .infinity)
                                }
                            }
                        }
                    }
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct OpenUiCardBlockItemComponent: View {
    let node: IosOpenUiNodeMirror
    let ctx: OpenUiRenderContext
    let kind: OpenUiCardBlockKind

    private static let itemKeys = ["lhs", "rhs", "top", "bottom", "title", "body",
                                   "header", "footer", "tag", "bgImageSrc", "bgPhoto"]

    var body: some View {
        // Item 形保底：本组件 props 重组为对象条目交共享渲染件
        let entries = node.props.filter { Self.itemKeys.contains($0.name) }
        OpenUiCardBlockItemView(item: IosOpenUiValObjVal(entries: entries), kind: kind, ctx: ctx)
    }
}

/// 单卡条渲染（按 kind 分流字段形态）。
struct OpenUiCardBlockItemView: View {
    let item: IosOpenUiVal
    let kind: OpenUiCardBlockKind
    let ctx: OpenUiRenderContext

    private var obj: [String: IosOpenUiVal] { ouObject(item) }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            switch kind {
            case .snippet:
                HStack(alignment: .firstTextBaseline, spacing: 8) {
                    childrenOf("lhs")
                    Spacer(minLength: 4)
                    childrenOf("rhs")
                }
            case .overview:
                VStack(alignment: .leading, spacing: 6) {
                    childrenOf("top")
                    childrenOf("bottom")
                }
            case .context:
                VStack(alignment: .leading, spacing: 4) {
                    Text(ouText(obj["title"]) ?? "")
                        .font(OpenUiTokens.font(size: 14, weight: .medium))
                        .foregroundColor(Color(.label))
                    if let body = ouText(obj["body"]) {
                        Text(body)
                            .font(OpenUiTokens.font(size: 13))
                            .foregroundColor(Color(.secondaryLabel))
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
            case .composite:
                VStack(alignment: .leading, spacing: 6) {
                    childrenOf("header")
                    childrenOf("body")
                    childrenOf("footer")
                }
            case .visual:
                OpenUiVisualCardItem(obj: obj, ctx: ctx)
            }
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color(.secondarySystemBackground))
        .clipShape(RoundedRectangle(cornerRadius: 14))
    }

    @ViewBuilder private func childrenOf(_ key: String) -> some View {
        let items = ouItems(obj[key]).filter { $0 is IosOpenUiValNodeVal || $0 is IosOpenUiValUnknownNodeVal || $0 is IosOpenUiValSkeletonNodeVal }
        if !items.isEmpty {
            VStack(alignment: .leading, spacing: 6) {
                OpenUiChildren(items, ctx: ctx)
            }
        }
    }
}

/// 题图卡条（VisualCardItem）：bgPhoto/bgImageSrc 题图 + tag 徽标 + body 白字。
private struct OpenUiVisualCardItem: View {
    let obj: [String: IosOpenUiVal]
    let ctx: OpenUiRenderContext

    @State private var localId: String? = nil

    var body: some View {
        let bgPhoto = ouNumber(obj["bgPhoto"]).map(Int64.init)
        ZStack(alignment: .bottomLeading) {
            if let bgPhoto {
                Group {
                    if let localId {
                        OpenUiLocalPhoto(localIdentifier: localId, aspect: 16.0 / 9.0,
                                         cornerRadius: 0, onTap: { [ctx] in ctx.onPhotoTap(localId) })
                    } else {
                        Color(.tertiarySystemBackground)
                    }
                }
                .task(id: bgPhoto) {
                    if let seam = IosAgentComposition.shared.openUiMediaSeam {
                        localId = try? await seam.resolveUri(id: bgPhoto)
                    }
                }
            } else if let src = ouText(obj["bgImageSrc"]), let url = ouSecureRemoteUrl(src) {
                AsyncImage(url: url) { phase in
                    if case .success(let image) = phase {
                        image.resizable().scaledToFill()
                    } else {
                        Color(.tertiarySystemBackground)
                    }
                }
            } else {
                Color(.tertiarySystemBackground)
            }
            LinearGradient(colors: [.black.opacity(0.6), .black.opacity(0)], startPoint: .bottom, endPoint: .center)
            VStack(alignment: .leading, spacing: 4) {
                if let tag = ouText(obj["tag"]) {
                    Text(tag)
                        .font(OpenUiTokens.font(size: 10, weight: .semibold))
                        .foregroundColor(.white)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(Color.black.opacity(0.35))
                        .clipShape(Capsule())
                }
                Text(ouText(obj["body"]) ?? "")
                    .font(OpenUiTokens.font(size: 14, weight: .medium))
                    .foregroundColor(.white)
                    .lineLimit(3)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(10)
        }
        .aspectRatio(16.0 / 9.0, contentMode: .fill)
        .clipShape(RoundedRectangle(cornerRadius: 10))
    }
}

// MARK: - Html（L2 沙箱叶：WKWebView 内联渲染，外链导航拦截）

struct OpenUiHtmlComponent: View {
    let node: IosOpenUiNodeMirror

    var body: some View {
        let rawHtml = ouText(OpenUiPropsBag(node: node).raw("html")) ?? ""
        if let html = ouSanitizedOpenUiHtml(rawHtml) {
            OpenUiHtmlLeaf(html: html)
                .frame(minHeight: 80)
                .frame(maxWidth: .infinity)
        } else {
            Text(String(localized: "openui.card_unavailable"))
                .font(OpenUiTokens.font(role: "CAPTION"))
                .foregroundColor(Color(.secondaryLabel))
                .frame(minHeight: 80, alignment: .center)
        }
    }
}

/// WKWebView 沙箱：自包含 HTML 内联渲染；除 about:blank 外一切导航拦截（网络资源放行，
/// 外链跳转收口——Android 全屏查看器回调 M1 未接同口径）。
struct OpenUiHtmlLeaf: UIViewRepresentable {
    let html: String

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.setURLSchemeHandler(
            LocalMediaSchemeHandler.shared, forURLScheme: LocalMediaWebViewAssets.urlScheme)
        let webView = WKWebView(frame: .zero, configuration: config)
        webView.scrollView.isScrollEnabled = false
        webView.isOpaque = false
        webView.backgroundColor = .clear
        webView.navigationDelegate = context.coordinator
        webView.loadHTMLString(html, baseURL: nil)
        return webView
    }

    func updateUIView(_ webView: WKWebView, context: Context) {
        // 仅当内容变化时重载（视图复用）
        if context.coordinator.loadedHtml != html {
            context.coordinator.loadedHtml = html
            webView.loadHTMLString(html, baseURL: nil)
        }
    }

    func makeCoordinator() -> Coordinator { Coordinator() }

    final class Coordinator: NSObject, WKNavigationDelegate {
        var loadedHtml: String? = nil

        func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction,
                     decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
            // 放行首次 loadHTMLString（about:blank 目标）；拦截其余导航（a 外链点击不跳出）
            if navigationAction.navigationType == .other {
                decisionHandler(.allow)
            } else {
                decisionHandler(.cancel)
            }
        }
    }
}
