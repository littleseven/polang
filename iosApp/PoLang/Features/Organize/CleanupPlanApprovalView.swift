import SwiftUI

@MainActor
final class CleanupPlanViewModel: ObservableObject {
    enum Phase { case loading, ready, empty, completed }

    @Published private(set) var phase: Phase = .loading
    @Published private(set) var draft: CleanupDraftPlan?
    @Published private(set) var selection: Set<String> = []
    @Published var isSubmitting = false

    private static var cachedDraft: CleanupDraftPlan?
    private static var cachedSelection: Set<String>?
    private let repository: OrganizeRepository
    private let trash: IosTrashService
    private let routine: CleanupRoutineCoordinator

    init(repository: OrganizeRepository = .shared,
         trash: IosTrashService = IosTrashService(),
         routine: CleanupRoutineCoordinator = .shared) {
        self.repository = repository
        self.trash = trash
        self.routine = routine
    }

    var selectedBytes: Int64 {
        draft?.allItems.filter { selection.contains($0.uri) }.reduce(0) { $0 + $1.sizeBytes } ?? 0
    }

    func load(force: Bool = false) async {
        guard phase == .loading else { return }
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        if !force, let cached = Self.cachedDraft, cached.isReusable(now: now) {
            apply(cached)
            return
        }
        let items = await repository.loadItems()
        Self.cachedSelection = nil
        let next = await Task.detached(priority: .utility) {
            CleanupDraftPlan.build(from: items, now: now)
        }.value
        Self.cachedDraft = next
        apply(next)
    }

    func toggle(_ uri: String) {
        guard phase == .ready, !isSubmitting else { return }
        if selection.contains(uri) { selection.remove(uri) } else { selection.insert(uri) }
        Self.cachedSelection = selection
    }

    func approve() {
        guard phase == .ready, !selection.isEmpty, !isSubmitting else { return }
        isSubmitting = true
        routine.setCleanupExecuting(true)
        let routine = self.routine
        trash.moveToTrash(Array(selection).sorted()) { [weak self] result in
            Task { @MainActor in
                if result.isFullyDeleted {
                    routine.markCleanupCompleted()
                } else {
                    routine.setCleanupExecuting(false)
                }
                guard let self else { return }
                self.isSubmitting = false
                if result.isFullyDeleted {
                    Self.cachedDraft = nil
                    Self.cachedSelection = nil
                    self.phase = .completed
                }
            }
        }
    }

    private func apply(_ next: CleanupDraftPlan) {
        draft = next
        selection = Self.cachedSelection ?? next.preselectedUris
        phase = next.sections.isEmpty ? .empty : .ready
    }
}

struct CleanupPlanApprovalView: View {
    @StateObject private var vm = CleanupPlanViewModel()
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var cs

    var body: some View {
        let s = appScheme(cs)
        VStack(spacing: 0) {
            HStack {
                AppTopBarAction(systemName: "mat_o_arrow_back", accessibilityID: "cleanup_plan_back") { dismiss() }
                Text(L("cleanup_plan_title"))
                    .font(AppTypography.titleMedium.font)
                    .foregroundColor(s.onSurface)
                    .frame(maxWidth: .infinity)
                Color.clear.frame(width: TopBarTokens.height, height: TopBarTokens.height)
            }
            switch vm.phase {
            case .loading:
                ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
            case .empty:
                Text(L("org_cleanup_empty"))
                    .foregroundColor(s.onSurfaceVariant)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            case .completed:
                VStack(spacing: Spacing.lg) {
                    MatIcon(name: "mat_check_circle", size: 64).foregroundColor(StatusColor.success)
                    Text(L("cleanup_plan_completed"))
                        .font(AppTypography.titleMedium.font)
                        .foregroundColor(s.onSurface)
                    Text(L("cleanup_plan_completed_note"))
                        .font(AppTypography.bodySmall.font)
                        .foregroundColor(s.onSurfaceVariant)
                    Button(L("cleanup_plan_close")) { dismiss() }
                        .buttonStyle(.borderedProminent)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .padding(Spacing.xl)
            case .ready:
                if let draft = vm.draft { readyContent(draft) }
            }
        }
        .background(s.background.ignoresSafeArea())
        .task { await vm.load() }
    }

    @ViewBuilder
    private func readyContent(_ draft: CleanupDraftPlan) -> some View {
        let s = appScheme(cs)
        ScrollView {
            VStack(alignment: .leading, spacing: Spacing.lg) {
                VStack(alignment: .leading, spacing: Spacing.xs) {
                    Text(OrganizeByteFormat.string(vm.selectedBytes))
                        .font(OrganizeHubFont.heroNumber)
                        .foregroundColor(s.primary)
                    Text(String(format: L("cleanup_plan_selected"), vm.selection.count))
                        .font(AppTypography.bodySmall.font)
                        .foregroundColor(s.onSurfaceVariant)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(Spacing.lg)
                .background(s.surfaceContainer)
                .clipShape(AppShapes.lg)

                ForEach(draft.sections) { section in
                    VStack(alignment: .leading, spacing: Spacing.sm) {
                        Text("\(L(section.source.labelKey)) · \(L(section.origin.labelKey))")
                            .font(OrganizeHubFont.sectionTitle)
                            .foregroundColor(s.onSurface)
                        Text(String(format: L("org_cat_meta"), section.items.count, OrganizeByteFormat.string(section.bytes)))
                            .font(AppTypography.bodySmall.font)
                            .foregroundColor(s.onSurfaceVariant)
                        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: Spacing.sm), count: 3), spacing: Spacing.sm) {
                            ForEach(section.items, id: \.uri) { item in
                                CleanupPlanItemCell(
                                    item: item,
                                    selected: vm.selection.contains(item.uri)
                                ) { vm.toggle(item.uri) }
                            }
                        }
                    }
                }
            }
            .padding(Spacing.lg)
            .padding(.bottom, TopBarTokens.height + Spacing.xl)
        }
        .safeAreaInset(edge: .bottom) {
            Button(action: vm.approve) {
                if vm.isSubmitting {
                    ProgressView().tint(s.onPrimary)
                } else {
                    Text(String(format: L("org_move_to_trash"), vm.selection.count, OrganizeByteFormat.string(vm.selectedBytes)))
                        .lineLimit(1)
                        .truncationMode(.tail)
                }
            }
            .disabled(vm.selection.isEmpty || vm.isSubmitting)
            .font(AppTypography.labelLarge.font)
            .foregroundColor(s.onPrimary)
            .frame(maxWidth: .infinity)
            .frame(height: 48)
            .background(vm.selection.isEmpty ? s.onSurfaceVariant : s.primary)
            .clipShape(AppShapes.panel)
            .padding(Spacing.lg)
            .background(s.background)
            .accessibilityIdentifier("cleanup_plan_approve")
        }
    }
}

private struct CleanupPlanItemCell: View {
    let item: OrganizeItem
    let selected: Bool
    let onTap: () -> Void
    @State private var image: UIImage?
    @Environment(\.colorScheme) private var cs

    var body: some View {
        ZStack(alignment: .topTrailing) {
            ZStack {
                appScheme(cs).surfaceVariant
                if let image {
                    Image(uiImage: image).resizable().scaledToFill()
                }
            }
            .aspectRatio(1, contentMode: .fit)
            .clipped()
            Image(systemName: selected ? "checkmark.circle.fill" : "circle")
                .foregroundColor(selected ? appScheme(cs).primary : appScheme(cs).onSurfaceVariant)
                .padding(Spacing.xs)
        }
        .clipShape(AppShapes.panel)
        .contentShape(Rectangle())
        .onTapGesture(perform: onTap)
        .task(id: item.uri) {
            image = await ThumbnailLoader.shared.thumbnail(
                for: item.uri, size: CGSize(width: 360, height: 360))
        }
        .accessibilityLabel(Text(String(format: L("cleanup_plan_item"), item.originalFilename ?? item.uri)))
        .accessibilityAddTraits(selected ? .isSelected : [])
        .accessibilityIdentifier("cleanup_plan_item_\(item.uri)")
    }
}
