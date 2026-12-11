import SwiftUI
import Photos
import AVKit
import SharedKit

// MARK: - OpenUI 媒体族组件（photoId → localIdentifier 解析 + ThumbnailLoader 渐进加载）
//
// photoId 解析经各渲染件的 resolve 注入点（缺省 OpenUiMediaSources.resolveViaSeam：iosMain IosOpenUiMediaSeam
// 单卡一次全量 fetch 快照）；显示经 ThumbnailLoader（localIdentifier → PHAsset 缩略图）——每图独立异步加载，
// 单张完成即上屏（对齐 Android 2026-11-09 并行渐进行为）；uri 不进 program/payload（[PRIVACY]）。
// 已删除媒体：解析完成无源 → 整件剔除不留灰块、兄弟项重排（PhotoGrid 先解析再分块）；解析中仍同形占位。

// MARK: - 单图（Image：photo/src 二缺一；aspect 缺省 4:3，显式 clamp [0.3, 3.0]）

struct OpenUiImageComponent: View {
    let node: IosOpenUiNodeMirror
    let ctx: OpenUiRenderContext

    var body: some View {
        let props = OpenUiPropsBag(node: node)
        OpenUiAsyncPhoto(photoId: ouNumber(props.raw("photo")).map(Int64.init),
                         remoteSrc: ouText(props.raw("src")),
                         aspect: clampedAspect(ouNumber(props.raw("aspect")), fallback: 4.0 / 3.0),
                         useIntrinsicAspect: ouNumber(props.raw("aspect")) == nil,
                         cornerRadius: OpenUiTokens.imageCornerRadius,
                         onTap: tapUri(props))
            .frame(maxWidth: .infinity)
            .clipped()
    }

    private func tapUri(_ props: OpenUiPropsBag) -> (() -> Void)? {
        guard ouNumber(props.raw("photo")) != nil || ouText(props.raw("src")) != nil else { return nil }
        return { [ctx] in
            Task { @MainActor in
                var uri: String?
                if let photoId = ouNumber(props.raw("photo")).map(Int64.init) {
                    uri = try? await ctx.resolvePhoto(photoId)
                } else if let src = ouText(props.raw("src")), let url = ouSecureRemoteUrl(src) {
                    uri = url.absoluteString
                }
                if let uri { ctx.onPhotoTap(uri) }
            }
        }
    }
}

/// aspect prop 显式值 clamp（Android 同区间 [0.3, 3.0]；缺省回落真实比例/4:3）。
func clampedAspect(_ raw: Double?, fallback: Double) -> Double {
    guard let raw, raw > 0 else { return fallback }
    return min(3.0, max(0.3, raw))
}

/// 媒体解析 / 缩略图加载缺省实现（宿主媒体缝单卡一次全量 fetch 快照 + ThumbnailLoader）；渲染件经参数注入，测试可替换。
enum OpenUiMediaSources {
    static func resolveViaSeam(_ id: Int64) async -> String? {
        try? await IosAgentComposition.shared.openUiMediaSeam?.resolveUri(id: id)
    }

    static func loadViaThumbnailLoader(_ localIdentifier: String) async -> UIImage? {
        await ThumbnailLoader.shared.thumbnail(for: localIdentifier, size: CGSize(width: 480, height: 480))
    }
}

// MARK: - 异步照片视图（photoId / https src 双源）

/// 媒体帧阶段（纯值）：解析中 → 同形占位；就绪 → 缩略图；解析完成无源（已删除 / photo·src 皆无）→ 整件剔除。
enum OpenUiMediaPhase: Equatable {
    case loading
    case ready(String)
    case missing
}

/// 有状态外壳：photoId → localIdentifier 异步解析（resolve 注入，缺省宿主媒体缝），阶段交无状态帧渲染。
struct OpenUiAsyncPhoto: View {
    let photoId: Int64?
    let remoteSrc: String?
    var aspect: Double = 4.0 / 3.0
    var useIntrinsicAspect: Bool = true
    var cornerRadius: CGFloat = OpenUiTokens.imageCornerRadius
    var onTap: (() -> Void)? = nil
    var resolve: (Int64) async -> String? = OpenUiMediaSources.resolveViaSeam
    var loadThumbnail: (String) async -> UIImage? = OpenUiMediaSources.loadViaThumbnailLoader

    @State private var localId: String? = nil
    @State private var resolved = false

    var body: some View {
        OpenUiMediaFrame(phase: Self.phase(localId: localId, resolved: resolved), remoteSrc: remoteSrc,
                         aspect: aspect, useIntrinsicAspect: useIntrinsicAspect,
                         cornerRadius: cornerRadius, onTap: onTap, loadThumbnail: loadThumbnail)
            .task(id: photoId) {
                if let photoId {
                    localId = await resolve(photoId)
                }
                resolved = true
            }
    }

    /// 阶段判定：解析出 localIdentifier → 就绪；解析完仍无 → 已删除（剔除）；未解析完 → 占位。
    static func phase(localId: String?, resolved: Bool) -> OpenUiMediaPhase {
        if let localId { return .ready(localId) }
        return resolved ? .missing : .loading
    }
}

/// 无状态媒体帧：就绪 → 缩略图；远端 src（photo 未解析/已删除时的兜底）→ AsyncImage；已删除 → EmptyView
/// 让兄弟项重排；解析中 → 同形占位。
struct OpenUiMediaFrame: View {
    let phase: OpenUiMediaPhase
    let remoteSrc: String?
    var aspect: Double = 4.0 / 3.0
    var useIntrinsicAspect: Bool = true
    var cornerRadius: CGFloat = OpenUiTokens.imageCornerRadius
    var onTap: (() -> Void)? = nil
    var loadThumbnail: (String) async -> UIImage? = OpenUiMediaSources.loadViaThumbnailLoader

    var body: some View {
        switch phase {
        case let .ready(localId):
            OpenUiLocalPhoto(localIdentifier: localId, aspect: aspect, useIntrinsicAspect: useIntrinsicAspect,
                             cornerRadius: cornerRadius, onTap: onTap, load: loadThumbnail)
        case .missing where remoteSrc != nil, .loading where remoteSrc != nil:
            remoteImage
        case .missing:
            EmptyView()
        case .loading:
            Color(.tertiarySystemBackground)
                .aspectRatio(aspect, contentMode: .fill)
                .clipShape(RoundedRectangle(cornerRadius: cornerRadius))
                .opacity(0.6)
        }
    }

    @ViewBuilder private var remoteImage: some View {
        if let remoteSrc, let url = ouSecureRemoteUrl(remoteSrc) {
            OpenUiRemotePhoto(url: url, aspect: aspect, useIntrinsicAspect: useIntrinsicAspect,
                              cornerRadius: cornerRadius, onTap: onTap)
        }
    }
}

/// HTTPS 远程图：下载成功后与本地图共用真实比例决策链。
private struct OpenUiRemotePhoto: View {
    let url: URL
    var aspect: Double
    var useIntrinsicAspect: Bool
    var cornerRadius: CGFloat
    var onTap: (() -> Void)?

    @State private var image: UIImage? = nil
    @State private var loadedAspect: Double? = nil

    var body: some View {
        ZStack {
            if let image {
                Image(uiImage: image).resizable().scaledToFill()
            } else {
                Color(.tertiarySystemBackground)
            }
        }
        .aspectRatio(useIntrinsicAspect ? (loadedAspect ?? aspect) : aspect, contentMode: .fill)
        .clipShape(RoundedRectangle(cornerRadius: cornerRadius))
        .contentShape(Rectangle())
        .onTapGesture { onTap?() }
        .task(id: url) {
            guard let (data, _) = try? await URLSession.shared.data(from: url) else { return }
            image = UIImage(data: data)
            if let image, image.size.height > 0 {
                loadedAspect = image.size.width / image.size.height
            }
        }
    }
}

enum OpenUiPhotoLoadResult {
    case success(UIImage)
    case failure

    static func afterLoad(_ image: UIImage?) -> OpenUiPhotoLoadResult {
        image.map(OpenUiPhotoLoadResult.success) ?? .failure
    }
}

/// localIdentifier → PHAsset 缩略图（渐进：单张完成即上屏）。
struct OpenUiLocalPhoto: View {
    let localIdentifier: String
    var aspect: Double = 4.0 / 3.0
    var useIntrinsicAspect: Bool = true
    var cornerRadius: CGFloat = OpenUiTokens.imageCornerRadius
    var onTap: (() -> Void)? = nil
    var square: Bool = false
    var showsFailurePlaceholder: Bool = false
    var load: (String) async -> UIImage? = OpenUiMediaSources.loadViaThumbnailLoader

    @State private var result: OpenUiPhotoLoadResult? = nil
    @State private var loadedAspect: Double? = nil

    var body: some View {
        ZStack {
            switch result {
            case .success(let image):
                Image(uiImage: image)
                    .resizable()
                    .scaledToFill()
            case .failure where showsFailurePlaceholder:
                Color(.tertiarySystemBackground)
                    .overlay {
                        Image(systemName: "photo.slash")
                            .font(.system(size: IconSize.lg))
                            .foregroundStyle(.secondary)
                            .accessibilityLabel(Text("Failed to load image"))
                    }
            case .failure:
                Color(.tertiarySystemBackground)
            case nil:
                if showsFailurePlaceholder {
                    Color(.tertiarySystemBackground)
                        .overlay { ProgressView().controlSize(.small) }
                } else {
                    Color(.tertiarySystemBackground)
                }
            }
        }
        .aspectRatio(square ? 1 : (useIntrinsicAspect ? (loadedAspect ?? aspect) : aspect), contentMode: .fill)
        .clipShape(RoundedRectangle(cornerRadius: cornerRadius))
        .contentShape(Rectangle())
        .onTapGesture { onTap?() }
        .task(id: localIdentifier) {
            result = .afterLoad(await load(localIdentifier))
            if case .success(let image) = result, image.size.height > 0 {
                loadedAspect = image.size.width / image.size.height
            }
        }
    }
}

// MARK: - Video（海报帧 + 点击播放；离组释放）

struct OpenUiVideoComponent: View {
    let node: IosOpenUiNodeMirror
    let ctx: OpenUiRenderContext

    @State private var playerItem: AVPlayerItem? = nil

    var body: some View {
        let props = OpenUiPropsBag(node: node)
        let aspect = clampedAspect(ouNumber(props.raw("aspect")), fallback: 16.0 / 9.0)
        return Group {
            if let playerItem {
                VideoPlayer(player: AVPlayer(playerItem: playerItem))
                    .aspectRatio(aspect, contentMode: .fit)
                    .clipShape(RoundedRectangle(cornerRadius: OpenUiTokens.imageCornerRadius))
            } else {
                videoPoster(props: props, aspect: aspect)
            }
        }
        .frame(maxWidth: .infinity)
    }

    @ViewBuilder private func videoPoster(props: OpenUiPropsBag, aspect: Double) -> some View {
        ZStack {
            if let src = ouText(props.raw("src")), let url = ouSecureRemoteUrl(src) {
                AsyncImage(url: url) { phase in
                    if case .success(let image) = phase {
                        image.resizable().scaledToFill()
                    } else {
                        Color(.tertiarySystemBackground)
                    }
                }
            } else if let photoId = ouNumber(props.raw("photo")).map(Int64.init) {
                OpenUiAsyncPhoto(photoId: photoId, remoteSrc: nil, aspect: aspect,
                                 useIntrinsicAspect: ouNumber(props.raw("aspect")) == nil,
                                 cornerRadius: 0, onTap: nil)
            } else {
                Color(.tertiarySystemBackground)
            }
            Circle()
                .fill(Color.black.opacity(0.45))
                .frame(width: 44, height: 44)
            Image(systemName: "play.fill")
                .font(OpenUiTokens.font(size: 18))
                .foregroundColor(.white)
        }
        .aspectRatio(aspect, contentMode: .fill)
        .clipShape(RoundedRectangle(cornerRadius: OpenUiTokens.imageCornerRadius))
        .contentShape(Rectangle())
        .onTapGesture { loadPlayer(props: props) }
    }

    private func loadPlayer(props: OpenUiPropsBag) {
        if playerItem != nil { return }
        Task { @MainActor in
            var localIdentifier: String?
            if let photoId = ouNumber(props.raw("photo")).map(Int64.init) {
                localIdentifier = try? await ctx.resolvePhoto(photoId)
            }
            guard let lid = localIdentifier,
                  let asset = PHAsset.fetchAssets(withLocalIdentifiers: [lid], options: nil).firstObject
            else { return }
            PHImageManager.default().requestPlayerItem(forVideo: asset, options: nil) { item, _ in
                Task { @MainActor in
                    if let item { playerItem = item }
                }
            }
        }
    }
}

// MARK: - PhotoGrid（方形 1:1 密缝网格，take(12) 护栏；已删除格剔除后重排）

/// 网格格位：photoId + 解析出的 localIdentifier（nil = 解析中占位）。
struct OpenUiGridCellRef: Hashable {
    let photoId: Int64
    let localId: String?

    /// 解析结果 → 格位列表：解析为 nil（已删除）直接剔除，存活格保持原序。
    /// 注意 `[K: V?]` 下标返回 `V??`：须模式匹配到 `.some(.some)` 才算命中，`.some(.none)` 是「已解析但已删除」。
    static func cells(ids: [Int64], resolved: [Int64: String?]) -> [OpenUiGridCellRef] {
        ids.compactMap { id in
            guard case .some(.some(let localId)) = resolved[id] else { return nil }
            return OpenUiGridCellRef(photoId: id, localId: localId)
        }
    }
}

/// 有状态外壳：先解析全部 photoId 再交无状态网格分块（已删除格剔除后重排）；解析中全量占位。
struct OpenUiPhotoGridComponent: View {
    let node: IosOpenUiNodeMirror
    let ctx: OpenUiRenderContext
    var resolve: (Int64) async -> String? = OpenUiMediaSources.resolveViaSeam
    var loadThumbnail: (String) async -> UIImage? = OpenUiMediaSources.loadViaThumbnailLoader

    /// 解析完成后的存活格；nil = 解析中（全量占位，与解析后同形不等数）。
    @State private var resolvedCells: [OpenUiGridCellRef]? = nil

    var body: some View {
        let props = OpenUiPropsBag(node: node)
        let columns = max(2, min(4, Int(ouNumber(props.raw("columns")) ?? 3)))
        let photoIds = Array(ouItems(props.raw("photos")).compactMap { ouNumber($0).map(Int64.init) }.prefix(12))
        let cells = resolvedCells ?? photoIds.map { OpenUiGridCellRef(photoId: $0, localId: nil) }
        return OpenUiPhotoGridView(cells: cells, columns: columns, ctx: ctx, loadThumbnail: loadThumbnail)
            .task(id: photoIds) {
                var resolved: [Int64: String?] = [:]
                for photoId in photoIds {
                    guard !Task.isCancelled else { return }
                    resolved[photoId] = await resolve(photoId)
                }
                guard !Task.isCancelled else { return }
                resolvedCells = OpenUiGridCellRef.cells(ids: photoIds, resolved: resolved)
            }
    }
}

/// 无状态方形密缝网格：末行补空位保持等宽。
struct OpenUiPhotoGridView: View {
    let cells: [OpenUiGridCellRef]
    let columns: Int
    let ctx: OpenUiRenderContext
    var loadThumbnail: (String) async -> UIImage? = OpenUiMediaSources.loadViaThumbnailLoader

    var body: some View {
        let rows = stride(from: 0, to: cells.count, by: max(1, columns)).map { Array(cells[$0..<min($0 + max(1, columns), cells.count)]) }
        return VStack(spacing: OpenUiTokens.photoGridGap) {
            ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                HStack(spacing: OpenUiTokens.photoGridGap) {
                    ForEach(row, id: \.photoId) { cell in
                        OpenUiGridCell(cell: cell, ctx: ctx, load: loadThumbnail)
                    }
                    // 行尾补位（末行不满时保持等宽）
                    ForEach(0..<max(0, columns - row.count), id: \.self) { _ in
                        Color.clear
                    }
                }
            }
        }
        .clipShape(RoundedRectangle(cornerRadius: OpenUiTokens.photoGridCornerRadius))
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

private struct OpenUiGridCell: View {
    let cell: OpenUiGridCellRef
    let ctx: OpenUiRenderContext
    let load: (String) async -> UIImage?

    var body: some View {
        Group {
            if let localId = cell.localId {
                OpenUiLocalPhoto(localIdentifier: localId, aspect: 1, cornerRadius: 0,
                                 onTap: { [ctx] in ctx.onPhotoTap(localId) },
                                 showsFailurePlaceholder: true, load: load)
            } else {
                Color(.tertiarySystemBackground).opacity(0.6)
            }
        }
        .aspectRatio(1, contentMode: .fill)
    }
}

// MARK: - AvatarRow（人物头像横滑条）

struct OpenUiAvatarRowComponent: View {
    let node: IosOpenUiNodeMirror
    let ctx: OpenUiRenderContext
    var resolve: (Int64) async -> String? = OpenUiMediaSources.resolveViaSeam

    var body: some View {
        let items = ouItems(OpenUiPropsBag(node: node).raw("items"))
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 12) {
                ForEach(Array(items.enumerated()), id: \.offset) { _, item in
                    let obj = ouObject(item)
                    OpenUiAvatarCell(photoId: ouNumber(obj["photo"]).map(Int64.init),
                                     label: ouText(obj["label"]), ctx: ctx, resolve: resolve)
                }
            }
            .padding(.vertical, 2)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

private struct OpenUiAvatarCell: View {
    let photoId: Int64?
    let label: String?
    let ctx: OpenUiRenderContext
    let resolve: (Int64) async -> String?

    @State private var localId: String? = nil
    @State private var resolved = false
    @State private var image: UIImage? = nil

    var body: some View {
        if resolved && localId == nil {
            EmptyView() // 已删除：整格（头像 + 名字）剔除，横滑条重排
        } else {
            VStack(spacing: 4) {
                ZStack {
                    if let image {
                        Image(uiImage: image).resizable().scaledToFill()
                    } else {
                        Color(.tertiarySystemBackground)
                            .overlay(Image(systemName: "person.fill")
                                .font(OpenUiTokens.font(size: 20))
                                .foregroundColor(Color(.tertiaryLabel)))
                    }
                }
                .frame(width: OpenUiTokens.avatarRowSize, height: OpenUiTokens.avatarRowSize)
                .clipShape(Circle())
                .contentShape(Rectangle())
                .onTapGesture {
                    if let localId { ctx.onPhotoTap(localId) }
                }
                if let label {
                    OpenUiSecondaryCaptionText(text: label, maxLines: 1)
                }
            }
            .task(id: photoId) {
                guard let photoId else { return }
                localId = await resolve(photoId)
                resolved = true
                if let localId {
                    image = await OpenUiMediaSources.loadViaThumbnailLoader(localId)
                }
            }
        }
    }
}

// MARK: - CompareRow（前后对比双图同帧）

struct OpenUiCompareRowComponent: View {
    let node: IosOpenUiNodeMirror
    let ctx: OpenUiRenderContext

    var body: some View {
        let props = OpenUiPropsBag(node: node)
        let aspect = clampedAspect(ouNumber(props.raw("aspect")), fallback: 4.0 / 3.0)
        return HStack(spacing: 8) {
            compareSide(photoId: ouNumber(props.raw("beforePhoto")).map(Int64.init),
                        src: ouText(props.raw("beforeSrc")),
                        label: ouText(props.raw("beforeLabel")), aspect: aspect,
                        useIntrinsicAspect: ouNumber(props.raw("aspect")) == nil)
            compareSide(photoId: ouNumber(props.raw("afterPhoto")).map(Int64.init),
                        src: ouText(props.raw("afterSrc")),
                        label: ouText(props.raw("afterLabel")), aspect: aspect,
                        useIntrinsicAspect: ouNumber(props.raw("aspect")) == nil)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder private func compareSide(
        photoId: Int64?, src: String?, label: String?, aspect: Double, useIntrinsicAspect: Bool
    ) -> some View {
        VStack(spacing: 4) {
            OpenUiAsyncPhoto(photoId: photoId, remoteSrc: src, aspect: aspect,
                             useIntrinsicAspect: useIntrinsicAspect,
                             cornerRadius: OpenUiTokens.imageCornerRadius,
                             onTap: { [ctx] in
                                 Task { @MainActor in
                                     var uri: String?
                                     if let photoId { uri = try? await ctx.resolvePhoto(photoId) }
                                     else if let src, let url = ouSecureRemoteUrl(src) { uri = url.absoluteString }
                                     if let uri { ctx.onPhotoTap(uri) }
                                 }
                             })
            if let label {
                Text(label)
                    .font(OpenUiTokens.font(role: "CAPTION"))
                    .foregroundColor(Color(.secondaryLabel))
                    .lineLimit(1)
                    .frame(maxWidth: .infinity)
            }
        }
        .frame(maxWidth: .infinity)
    }
}

// MARK: - Timeline（轴线 + 节点 + 缩略图行）

struct OpenUiTimelineComponent: View {
    let node: IosOpenUiNodeMirror
    let ctx: OpenUiRenderContext

    var body: some View {
        let items = ouItems(OpenUiPropsBag(node: node).raw("items"))
        return VStack(alignment: .leading, spacing: 0) {
            ForEach(Array(items.enumerated()), id: \.offset) { index, item in
                let obj = ouObject(item)
                HStack(alignment: .top, spacing: 10) {
                    VStack(spacing: 0) {
                        Circle()
                            .fill(Color.accentColor)
                            .frame(width: 8, height: 8)
                            .padding(.top, 6)
                        if index < items.count - 1 {
                            Rectangle()
                                .fill(Color(.label).opacity(0.1))
                                .frame(width: 1.5)
                                .frame(maxHeight: .infinity)
                        }
                    }
                    VStack(alignment: .leading, spacing: 2) {
                        Text(ouText(obj["title"]) ?? "")
                            .font(OpenUiTokens.font(size: 14, weight: .medium))
                            .foregroundColor(Color(.label))
                        if let subtitle = ouText(obj["subtitle"]) {
                            Text(subtitle)
                                .font(OpenUiTokens.font(size: 12))
                                .foregroundColor(Color(.secondaryLabel))
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        if let time = ouText(obj["time"]) {
                            Text(time)
                                .font(OpenUiTokens.font(role: "CAPTION"))
                                .foregroundColor(Color(.tertiaryLabel))
                        }
                    }
                    Spacer(minLength: 8)
                    if let photoId = ouNumber(obj["photo"]).map(Int64.init) {
                        OpenUiTimelineThumb(photoId: photoId, ctx: ctx)
                    }
                }
                .padding(.bottom, index < items.count - 1 ? 12 : 0)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

private struct OpenUiTimelineThumb: View {
    let photoId: Int64
    let ctx: OpenUiRenderContext
    var resolve: (Int64) async -> String? = OpenUiMediaSources.resolveViaSeam

    @State private var localId: String? = nil
    @State private var resolved = false

    var body: some View {
        Group {
            if let localId {
                OpenUiLocalPhoto(localIdentifier: localId, aspect: 1, cornerRadius: 8,
                                 onTap: { [ctx] in ctx.onPhotoTap(localId) })
                    .frame(width: OpenUiTokens.timelineThumbSize, height: OpenUiTokens.timelineThumbSize)
            } else if resolved {
                EmptyView() // 已删除：缩略图位剔除，行内文字保留
            } else {
                Color(.tertiarySystemBackground)
                    .frame(width: OpenUiTokens.timelineThumbSize, height: OpenUiTokens.timelineThumbSize)
                    .clipShape(RoundedRectangle(cornerRadius: 8))
                    .opacity(0.6)
            }
        }
        .task(id: photoId) {
            localId = await resolve(photoId)
            resolved = true
        }
    }
}

// MARK: - ImageBlock / ImageGallery（https 公网图）

struct OpenUiImageBlockComponent: View {
    let node: IosOpenUiNodeMirror

    var body: some View {
        let props = OpenUiPropsBag(node: node)
        if let src = ouText(props.raw("src")), let url = ouSecureRemoteUrl(src) {
            AsyncImage(url: url) { phase in
                switch phase {
                case .success(let image):
                    image.resizable().scaledToFit()
                default:
                    Color(.tertiarySystemBackground).aspectRatio(16.0 / 9.0, contentMode: .fill)
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: OpenUiTokens.imageCornerRadius))
            .frame(maxWidth: .infinity)
            .accessibilityLabel(ouText(props.raw("alt")) ?? "")
        }
    }
}

struct OpenUiImageGalleryComponent: View {
    let node: IosOpenUiNodeMirror

    var body: some View {
        let images = ouItems(OpenUiPropsBag(node: node).raw("images"))
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(Array(images.enumerated()), id: \.offset) { _, item in
                    let obj = ouObject(item)
                    if let src = ouText(obj["src"]), let url = ouSecureRemoteUrl(src) {
                        AsyncImage(url: url) { phase in
                            if case .success(let image) = phase {
                                image.resizable().scaledToFill()
                            } else {
                                Color(.tertiarySystemBackground)
                            }
                        }
                        .frame(width: 200, height: 130)
                        .clipShape(RoundedRectangle(cornerRadius: OpenUiTokens.imageCornerRadius))
                    }
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

// MARK: - Banner（通栏题图横幅）

struct OpenUiBannerComponent: View {
    let node: IosOpenUiNodeMirror
    let ctx: OpenUiRenderContext

    var body: some View {
        let props = OpenUiPropsBag(node: node)
        let aspect = clampedAspect(ouNumber(props.raw("aspect")), fallback: 16.0 / 9.0)
        return ZStack(alignment: .bottomLeading) {
            if let photoId = ouNumber(props.raw("photo")).map(Int64.init) {
                OpenUiAsyncPhoto(photoId: photoId, remoteSrc: nil, aspect: aspect,
                                 useIntrinsicAspect: ouNumber(props.raw("aspect")) == nil,
                                 cornerRadius: OpenUiTokens.imageCornerRadius,
                                 onTap: { [ctx] in
                                     Task { @MainActor in
                                         if let uri = try? await ctx.resolvePhoto(photoId) { ctx.onPhotoTap(uri) }
                                     }
                                 })
            } else if let src = ouText(props.raw("src")) {
                OpenUiAsyncPhoto(photoId: nil, remoteSrc: src, aspect: aspect,
                                 useIntrinsicAspect: ouNumber(props.raw("aspect")) == nil,
                                 cornerRadius: OpenUiTokens.imageCornerRadius, onTap: nil)
            } else {
                Color(.secondarySystemBackground) // 双源皆缺：纯色底
            }
            LinearGradient(colors: [.black.opacity(0.55), .black.opacity(0)],
                           startPoint: .bottom, endPoint: .center)
            VStack(alignment: .leading, spacing: 2) {
                // v16 对帧：Banner 标题 = Title 20 SemiBold / 行高 28（模块标题档）
                Text(ouText(props.raw("title")) ?? "")
                    .font(OpenUiTokens.font(size: OpenUiTokens.bannerTitleScale.size, weight: .semibold))
                    .lineSpacing(OpenUiTokens.bannerTitleScale.lineHeight - OpenUiTokens.bannerTitleScale.size)
                    .foregroundColor(.white)
                    .lineLimit(2)
                if let subtitle = ouText(props.raw("subtitle")) {
                    Text(subtitle)
                        .font(OpenUiTokens.font(size: OpenUiCardTokens.captionFontSize))
                        .lineSpacing(OpenUiCardTokens.captionLineHeight - OpenUiCardTokens.captionFontSize)
                        .foregroundColor(.white.opacity(0.85))
                        .lineLimit(2)
                }
            }
            .padding(12)
        }
        .aspectRatio(aspect, contentMode: .fill)
        .clipShape(RoundedRectangle(cornerRadius: OpenUiTokens.imageCornerRadius))
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

// MARK: - ImageText / ImageTextLarge（图文组合固化件）

struct OpenUiImageTextComponent: View {
    let node: IosOpenUiNodeMirror
    let ctx: OpenUiRenderContext

    var body: some View {
        let props = OpenUiPropsBag(node: node)
        let imageSize = (ouNumber(props.raw("imageSize")).map { CGFloat($0) }) ?? 48
        return HStack(spacing: 10) {
            OpenUiAsyncPhoto(photoId: ouNumber(props.raw("photo")).map(Int64.init),
                             remoteSrc: ouText(props.raw("src")),
                             aspect: 1, useIntrinsicAspect: false, cornerRadius: 8,
                             onTap: { [ctx] in
                                 Task { @MainActor in
                                     if let id = ouNumber(props.raw("photo")).map(Int64.init),
                                        let uri = try? await ctx.resolvePhoto(id) {
                                         ctx.onPhotoTap(uri)
                                     }
                                 }
                             })
                .frame(width: imageSize, height: imageSize)
            VStack(alignment: .leading, spacing: 2) {
                Text(ouText(props.raw("title")) ?? "")
                    .font(OpenUiTokens.font(size: 14, weight: .medium))
                    .foregroundColor(Color(.label))
                    .lineLimit(1)
                if let subtitle = ouText(props.raw("subtitle")) {
                    Text(subtitle)
                        .font(OpenUiTokens.font(size: 12))
                        .foregroundColor(Color(.secondaryLabel))
                        .lineLimit(2)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            Spacer(minLength: 0)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct OpenUiImageTextLargeComponent: View {
    let node: IosOpenUiNodeMirror
    let ctx: OpenUiRenderContext

    var body: some View {
        let props = OpenUiPropsBag(node: node)
        return VStack(alignment: .leading, spacing: 8) {
            OpenUiAsyncPhoto(photoId: ouNumber(props.raw("photo")).map(Int64.init),
                             remoteSrc: ouText(props.raw("src")),
                             aspect: 16.0 / 9.0, cornerRadius: OpenUiTokens.imageCornerRadius,
                             onTap: { [ctx] in
                                 Task { @MainActor in
                                     if let id = ouNumber(props.raw("photo")).map(Int64.init),
                                        let uri = try? await ctx.resolvePhoto(id) {
                                         ctx.onPhotoTap(uri)
                                     }
                                 }
                             })
                .frame(maxWidth: .infinity)
            VStack(alignment: .leading, spacing: 2) {
                Text(ouText(props.raw("title")) ?? "")
                    .font(OpenUiTokens.font(role: "SUBHEAD"))
                    .foregroundColor(Color(.label))
                if let subtitle = ouText(props.raw("subtitle")) {
                    Text(subtitle)
                        .font(OpenUiTokens.font(size: 13))
                        .foregroundColor(Color(.secondaryLabel))
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}
