import Foundation

/// 清理建议行类型（organize.yaml §2.suggestions：声明序 = 把握度降序 = 行序）。
enum CleanupSuggestionKind: String, CaseIterable {
    case exactDup = "EXACT_DUP"
    case visualDup = "VISUAL_DUP"
    case staleScreenshot = "STALE_SCREENSHOT"
    case appNoise = "APP_NOISE"
    case largePhoto = "LARGE_PHOTO"

    var titleKey: String {
        switch self {
        case .exactDup: return "org_suggest_exact_dup"
        case .visualDup: return "org_suggest_visual_dup"
        case .staleScreenshot: return "org_suggest_stale"
        case .appNoise: return "org_suggest_app_noise"
        case .largePhoto: return "org_suggest_large_photo"
        }
    }

    /// 副文复数键（org_suggest_sub_*）。
    var subtitleKey: String {
        switch self {
        case .exactDup, .visualDup: return "org_suggest_sub_groups"
        case .staleScreenshot: return "org_suggest_sub_years"
        case .appNoise: return "org_suggest_sub_source"
        case .largePhoto: return "org_suggest_sub_large"
        }
    }

    /// 行点击去向（spec §2 suggestions.tap_action）。
    var target: CleanupSuggestionTarget {
        switch self {
        case .exactDup, .visualDup: return .dedupSheet
        case .staleScreenshot: return .category(.screenContent)
        case .appNoise: return .sourceList
        case .largePhoto: return .category(.largeFiles)
        }
    }
}

/// 清理建议行点击去向。
enum CleanupSuggestionTarget: Equatable {
    /// 去重配置底部弹层（同「重复与相似」瓷贴）
    case dedupSheet
    /// 类目详情页
    case category(OrganizeCategory)
    /// 展开空间卡完整来源列表并滚动到该卡
    case sourceList
}

/// 单行清理建议（设计 spec 2026-11-28 §6.1）。
struct CleanupSuggestion: Equatable {
    let kind: CleanupSuggestionKind
    /// 组数（重复两类）或张数
    let count: Int
    /// 计入 Hero 的字节：预选行 = 可释放量；未预选行 = 0
    let bytes: Int64
    /// 潜在量（含仅列出的簇 / 张）
    let potentialBytes: Int64
    /// 是否计入 Hero（LARGE_PHOTO 恒 false）
    let preselected: Bool
    /// 行缩略图（成员按 uri 字典序取首张，稳定序防缩略图闪换）
    let coverUri: String?
    /// APP_NOISE 行涉及的来源（其余行为空）
    let sources: [OrganizeAppSource]

    var target: CleanupSuggestionTarget { kind.target }

    /// 行显示数值：预选行 = bytes；仅列出（未预选）行 = potentialBytes（逐行与 Hero 对账）。
    var displayBytes: Int64 { preselected ? bytes : potentialBytes }
}

/// 清理建议集合：Hero 主数字 = Σ 预选行 bytes（organize.yaml §1.hero_formula_v3）。
struct CleanupSuggestions: Equatable {
    /// 按把握度排序，零命中行剔除
    let rows: [CleanupSuggestion]

    static let empty = CleanupSuggestions(rows: [])

    /// = Σ 预选行 bytes（即预选行 displayBytes 之和）—— Hero 主数字。
    /// 派生而非存储：结构上保证 Hero 与列表逐行对账。
    var totalBytes: Int64 {
        rows.filter(\.preselected).reduce(Int64(0)) { $0 + $1.bytes }
    }

    /// 便利入口：内部自跑一次分类（与 board 共用同一 items 快照时结果一致）。
    static func of(_ items: [OrganizeItem], now: Int64) -> CleanupSuggestions {
        of(classified: OrganizeCategorizer.classifyAll(items, now: now), items: items, now: now)
    }

    /// 与 board 同一次 classifyAll 产物建建议（spec §6.3：不二次分类）。
    /// 输入 items + now：过期截图行从 items 重算，为的是跳过已被重复行取走的项、保证逐行可加。
    /// 一个媒体最多进一行，先到先得：EXACT → VISUAL → STALE → APP_NOISE → LARGE_PHOTO。
    static func of(classified: [ClassifiedItem], items: [OrganizeItem], now: Int64) -> CleanupSuggestions {
        // 「只收照片」在入口单点成立（含录屏在内一切视频不进建议），对全部行生效
        let photos = items.filter { !$0.isVideo }
        let classifiedByUri = Dictionary(
            classified.filter { !$0.item.isVideo }.map { ($0.item.uri, $0) },
            uniquingKeysWith: { _, new in new })
        var taken = Set<String>()

        // ── EXACT_DUP：同 MD5 精确组，每组扣一张 keeper（组内字节最大者）；count = 组数 ──
        var exactGroups: [String: [OrganizeItem]] = [:]
        for item in photos where item.exactDupGroupSize >= 2 {
            guard let key = item.exactDupGroupKey else { continue }
            exactGroups[key, default: []].append(item)
        }
        var exactBytes: Int64 = 0
        var exactCovers: [String] = []
        // 守卫 group.count == exactDupGroupSize：组全员都在建议集才扣（部分列表异常输入不扣，高估方向）
        for group in exactGroups.values.sorted(by: { $0[0].exactDupGroupKey ?? "" < $1[0].exactDupGroupKey ?? "" })
        where group.count == group[0].exactDupGroupSize {
            exactBytes += group.reduce(Int64(0)) { $0 + $1.sizeBytes } - (group.map(\.sizeBytes).max() ?? 0)
            exactCovers.append(group.map(\.uri).min() ?? "")
            taken.formUnion(group.map(\.uri))
        }

        // ── VISUAL_DUP：pHash 簇；与精确组完全重合者剔除；簇内已有精确成员时不再多扣 keeper ──
        //    截图 / 文档簇仅列出：其量只进 potentialBytes；行级 preselected = bytes > 0 ──
        var visualGroups: [String: [OrganizeItem]] = [:]
        for item in photos where item.similarDupGroupSize >= 2 {
            guard let key = item.similarDupGroupKey else { continue }
            visualGroups[key, default: []].append(item)
        }
        var visualBytes: Int64 = 0
        var visualPotential: Int64 = 0
        var visualCount = 0
        var visualCovers: [String] = []
        for cluster in visualGroups.values.sorted(by: { $0[0].similarDupGroupKey ?? "" < $1[0].similarDupGroupKey ?? "" })
        where cluster.count == cluster[0].similarDupGroupSize {
            let hadExactMember = cluster.contains { taken.contains($0.uri) }
            var members = cluster.filter { !taken.contains($0.uri) }
            guard !members.isEmpty else { continue }
            if !hadExactMember, let keeper = Self.keeperOf(members) {
                members.removeAll { $0.uri == keeper.uri }
            }
            guard !members.isEmpty else { continue }
            for member in members where !Self.isListedOnly(member) {
                visualBytes += member.sizeBytes
            }
            visualPotential += members.reduce(Int64(0)) { $0 + $1.sizeBytes }
            visualCount += 1
            visualCovers.append(members.map(\.uri).min() ?? "")
            taken.formUnion(cluster.map(\.uri))
        }

        // ── STALE_SCREENSHOT：≥365 天截图照片（captureDate=0 保守不判过期；剔除保护档；
        //    跳过已被重复行取走的项）；count = 张数 ──
        let stale = photos.filter { item in
            guard !taken.contains(item.uri), item.isScreenshot, item.captureDate > 0 else { return false }
            guard item.captureDate < now - OrganizeThresholds.yearMillis else { return false }
            return classifiedByUri[item.uri]?.category == .screenContent
                && !(classifiedByUri[item.uri]?.isProtected ?? false)
        }
        let staleBytes = stale.reduce(Int64(0)) { $0 + $1.sizeBytes }
        taken.formUnion(stale.map(\.uri))

        // ── APP_NOISE：按 AppOrigin 分角色；Received 过宽限期才预选，其余仅列出 ──
        let noise = photos.filter { item in
            guard !taken.contains(item.uri), !item.isFavorite, !item.isScreenshot else { return false }
            return OrganizeAppSource.of(item: item).source.isChatApp
        }
        let preselectedNoise = noise.filter { CleanupSourcePolicy.shouldPreselect($0, now: now) }
        var noiseSources: [OrganizeAppSource] = []
        for item in noise {
            let source = OrganizeAppSource.of(item: item).source
            if !noiseSources.contains(source) { noiseSources.append(source) }
        }
        let noiseBytes = preselectedNoise.reduce(Int64(0)) { $0 + $1.sizeBytes }
        let noisePotentialBytes = noise.reduce(Int64(0)) { $0 + $1.sizeBytes }
        taken.formUnion(noise.map(\.uri))

        // ── LARGE_PHOTO：LARGE_FILES 类目照片成员（classifiedByUri 已滤视频）；恒仅列出：bytes = 0 ──
        let large = classifiedByUri.values.filter { entry in
            entry.category == .largeFiles && !taken.contains(entry.item.uri)
        }

        var rows: [CleanupSuggestion] = []
        if !exactCovers.isEmpty {
            rows.append(CleanupSuggestion(
                kind: .exactDup, count: exactCovers.count, bytes: exactBytes, potentialBytes: exactBytes,
                preselected: true, coverUri: exactCovers.min(), sources: []))
        }
        if visualCount > 0 {
            rows.append(CleanupSuggestion(
                kind: .visualDup, count: visualCount, bytes: visualBytes, potentialBytes: visualPotential,
                preselected: visualBytes > 0, coverUri: visualCovers.min(), sources: []))
        }
        if !stale.isEmpty {
            rows.append(CleanupSuggestion(
                kind: .staleScreenshot, count: stale.count, bytes: staleBytes, potentialBytes: staleBytes,
                preselected: true, coverUri: stale.map(\.uri).min(), sources: []))
        }
        if !noise.isEmpty {
            rows.append(CleanupSuggestion(
                kind: .appNoise, count: noise.count, bytes: noiseBytes, potentialBytes: noisePotentialBytes,
                preselected: noiseBytes > 0, coverUri: noise.map(\.uri).min(), sources: noiseSources))
        }
        if !large.isEmpty {
            rows.append(CleanupSuggestion(
                kind: .largePhoto, count: large.count, bytes: 0,
                potentialBytes: large.reduce(Int64(0)) { $0 + $1.item.sizeBytes },
                preselected: false, coverUri: large.map(\.item.uri).min(), sources: []))
        }
        return CleanupSuggestions(rows: rows)
    }

    /// 簇内 keeper = 字节最大者（同值按 uri 字典序取大求稳定，与详情页 keeper 口径同向）。
    private static func keeperOf(_ members: [OrganizeItem]) -> OrganizeItem? {
        members.max { lhs, rhs in
            let lhsSent = OrganizeAppSource.of(item: lhs).origin == .sentCopy
            let rhsSent = OrganizeAppSource.of(item: rhs).origin == .sentCopy
            if lhsSent != rhsSent { return lhsSent }
            if lhs.sizeBytes != rhs.sizeBytes { return lhs.sizeBytes < rhs.sizeBytes }
            return lhs.uri < rhs.uri
        }
    }

    /// 截图 / 文档视觉簇仅列出（spec §2 row_semantics.VISUAL_DUP）。
    private static func isListedOnly(_ item: OrganizeItem) -> Bool {
        item.isScreenshot || CategoryArbiter.isDocument(item)
    }
}
