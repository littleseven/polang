import SwiftUI

struct OrganizeSourceScreen: View {
    let source: OrganizeAppSource
    let onBack: () -> Void
    let onOpenSwipe: () -> Void
    @State private var items: [OrganizeItem]?
    @Environment(\.colorScheme) private var cs

    var body: some View {
        let s = appScheme(cs)
        VStack(spacing: 0) {
            HStack {
                AppTopBarAction(systemName: "mat_o_arrow_back", accessibilityID: "organize_source_back", action: onBack)
                Text(String(format: L("org_source_detail_title"), L(source.labelKey)))
                    .font(AppTypography.titleMedium.font)
                    .foregroundColor(s.onSurface)
                    .frame(maxWidth: .infinity)
                Color.clear.frame(width: TopBarTokens.height, height: TopBarTokens.height)
            }
            if let items {
                if items.isEmpty {
                    Text(L("org_empty_category"))
                        .foregroundColor(s.onSurfaceVariant)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    ScrollView {
                        VStack(alignment: .leading, spacing: Spacing.lg) {
                            Text(String(format: L("org_cat_meta"), items.count, OrganizeByteFormat.string(items.reduce(0) { $0 + $1.sizeBytes })))
                                .font(AppTypography.bodySmall.font)
                                .foregroundColor(s.onSurfaceVariant)
                            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: Spacing.xs), count: 3), spacing: Spacing.xs) {
                                ForEach(items, id: \.uri) { item in
                                    OrganizeSourceThumbnail(item: item)
                                }
                            }
                        }
                        .padding(Spacing.lg)
                    }
                    .safeAreaInset(edge: .bottom) {
                        Button(action: onOpenSwipe) {
                            Text(L("org_source_swipe_cleanup"))
                                .font(AppTypography.labelLarge.font)
                                .foregroundColor(s.onPrimary)
                                .frame(maxWidth: .infinity)
                                .frame(height: OrganizeHubTokens.actionButtonHeight)
                                .background(s.primary)
                                .clipShape(Capsule())
                        }
                        .buttonStyle(.plain)
                        .padding(Spacing.lg)
                        .background(s.background)
                        .accessibilityIdentifier("organize_source_swipe")
                    }
                }
            } else {
                ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .background(s.background.ignoresSafeArea())
        .task {
            let all = await OrganizeRepository.shared.loadItems()
            items = all.filter { OrganizeAppSource.of(item: $0).source == source }
        }
    }
}

private struct OrganizeSourceThumbnail: View {
    let item: OrganizeItem
    @State private var image: UIImage?
    @Environment(\.colorScheme) private var cs

    var body: some View {
        ZStack {
            appScheme(cs).surfaceVariant
            if let image {
                Image(uiImage: image).resizable().scaledToFill()
            }
        }
        .aspectRatio(1, contentMode: .fit)
        .clipped()
        .clipShape(RoundedRectangle(cornerRadius: AppRadius.small, style: .continuous))
        .task(id: item.uri) {
            image = await ThumbnailLoader.shared.thumbnail(for: item.uri, size: CGSize(width: 360, height: 360))
        }
        .accessibilityLabel(Text(item.originalFilename ?? item.uri))
        .accessibilityIdentifier("organize_source_item_\(item.uri)")
    }
}
