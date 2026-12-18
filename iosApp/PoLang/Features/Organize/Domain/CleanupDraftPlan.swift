import Foundation

struct CleanupPlanSection: Identifiable {
    let source: OrganizeAppSource
    let origin: OrganizeAppOrigin
    let items: [OrganizeItem]
    let preselectedUris: Set<String>

    var id: String { "\(source.rawValue):\(origin.rawValue)" }
    var bytes: Int64 { items.reduce(0) { $0 + $1.sizeBytes } }
}

struct CleanupDraftPlan {
    static let reuseWindowMillis: Int64 = 30 * 60 * 1000

    let createdAt: Int64
    let sections: [CleanupPlanSection]

    var preselectedUris: Set<String> {
        sections.reduce(into: Set<String>()) { $0.formUnion($1.preselectedUris) }
    }

    var allItems: [OrganizeItem] { sections.flatMap(\.items) }

    func isReusable(now: Int64) -> Bool {
        now >= createdAt && now - createdAt < Self.reuseWindowMillis
    }

    static func build(from sourceItems: [OrganizeItem], now: Int64) -> CleanupDraftPlan {
        let photos = sourceItems.filter { !$0.isVideo }
        let classified = OrganizeCategorizer.classifyAll(photos, now: now)
        let classifiedByUri = Dictionary(classified.map { ($0.item.uri, $0) }, uniquingKeysWith: { _, new in new })
        var taken = Set<String>()
        var sectionOrder: [ResolvedOrganizeSource] = []
        var itemsBySection: [ResolvedOrganizeSource: [OrganizeItem]] = [:]
        var selectedBySection: [ResolvedOrganizeSource: Set<String>] = [:]

        func append(_ items: [OrganizeItem], preselected: Set<String>) {
            let grouped = Dictionary(grouping: items) { OrganizeAppSource.of(item: $0) }
            for (resolved, entries) in grouped.sorted(by: { $0.key.matchedRuleId < $1.key.matchedRuleId }) {
                if itemsBySection[resolved] == nil { sectionOrder.append(resolved) }
                itemsBySection[resolved, default: []].append(contentsOf: entries)
                selectedBySection[resolved, default: []].formUnion(preselected.intersection(entries.map(\.uri)))
            }
        }

        let exactGroups = Dictionary(grouping: photos.filter {
            $0.exactDupGroupSize >= 2 && $0.exactDupGroupKey != nil
        }, by: { $0.exactDupGroupKey! })
        for (_, group) in exactGroups.sorted(by: { $0.key < $1.key }) where group.count == group[0].exactDupGroupSize {
            guard let keeper = keeperOf(group) else { continue }
            let selected = Set(group.map(\.uri)).subtracting([keeper.uri])
            append(group, preselected: selected)
            taken.formUnion(group.map(\.uri))
        }

        let visualGroups = Dictionary(grouping: photos.filter {
            !taken.contains($0.uri) && $0.similarDupGroupSize >= 2 && $0.similarDupGroupKey != nil
        }, by: { $0.similarDupGroupKey! })
        for (_, group) in visualGroups.sorted(by: { $0.key < $1.key }) where group.count == group[0].similarDupGroupSize {
            guard let keeper = keeperOf(group) else { continue }
            let members = group.filter { $0.uri != keeper.uri }
            let selected = Set(members.filter { !$0.isScreenshot && !CategoryArbiter.isDocument($0) }.map(\.uri))
            append(group, preselected: selected)
            taken.formUnion(group.map(\.uri))
        }

        let stale = photos.filter { item in
            guard !taken.contains(item.uri), item.isScreenshot, item.captureDate > 0,
                  item.captureDate < now - OrganizeThresholds.yearMillis,
                  let entry = classifiedByUri[item.uri] else { return false }
            return entry.category == .screenContent && !entry.isProtected
        }
        append(stale, preselected: Set(stale.map(\.uri)))
        taken.formUnion(stale.map(\.uri))

        let appMedia = photos.filter { item in
            !taken.contains(item.uri) && !item.isFavorite && !item.isScreenshot
                && OrganizeAppSource.of(item: item).source.isChatApp
        }
        let selectedAppMedia = Set(appMedia.filter {
            CleanupSourcePolicy.shouldPreselect($0, now: now)
        }.map(\.uri))
        append(appMedia, preselected: selectedAppMedia)
        taken.formUnion(appMedia.map(\.uri))

        let large = photos.filter {
            !taken.contains($0.uri) && classifiedByUri[$0.uri]?.category == .largeFiles
        }
        append(large, preselected: [])
        let sections = sectionOrder.map { resolved in
            CleanupPlanSection(
                source: resolved.source,
                origin: resolved.origin,
                items: (itemsBySection[resolved] ?? []).sorted { $0.uri < $1.uri },
                preselectedUris: selectedBySection[resolved] ?? [])
        }
        return CleanupDraftPlan(createdAt: now, sections: sections)
    }

    private static func keeperOf(_ members: [OrganizeItem]) -> OrganizeItem? {
        members.max { lhs, rhs in
            let lhsSent = OrganizeAppSource.of(item: lhs).origin == .sentCopy
            let rhsSent = OrganizeAppSource.of(item: rhs).origin == .sentCopy
            if lhsSent != rhsSent { return lhsSent }
            if lhs.sizeBytes != rhs.sizeBytes { return lhs.sizeBytes < rhs.sizeBytes }
            return lhs.uri < rhs.uri
        }
    }
}
