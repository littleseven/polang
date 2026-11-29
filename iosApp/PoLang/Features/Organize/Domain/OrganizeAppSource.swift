import Foundation

/// 媒体来源（organize.yaml §3b 路由段 / §2 storage 来源账本 / org_source_* 键）。
///
/// iOS 平台事实：PHAsset 无路径概念，`OrganizeItem.relativePath` 恒 nil → 当前恒解析为 `.other`
/// （清理建议 APP_NOISE 行 / 空间卡来源 Top3 / 来源列表因此在 iOS 暂无数据；逻辑按 spec 到位，
/// 待来源信号落地即生效，不伪造）。`of(relativePath:)` 的目录名口径对齐 spec 的
/// `appSourceOf(relativePath)` 语义，供数据源层具备路径信号时直接复用。
enum OrganizeAppSource: String, CaseIterable, Hashable {
    case camera
    case wechat
    case qq
    case whatsapp
    case telegram
    case instagram
    case messenger
    case download
    case screenshots
    case other

    var labelKey: String { "org_source_\(rawValue)" }

    /// IM / 社交转存来源（清理建议 APP_NOISE 口径：spec §2 row_semantics「IM 来源照片」）。
    var isChatApp: Bool { Self.chatApps.contains(self) }

    private static let chatApps: Set<OrganizeAppSource> = [
        .wechat, .qq, .whatsapp, .telegram, .instagram, .messenger,
    ]

    /// 路径 → 来源：按路径分段匹配来源目录名（大小写不敏感）；nil / 未命中 → `.other`。
    static func of(relativePath: String?) -> OrganizeAppSource {
        guard let relativePath else { return .other }
        let segments = relativePath.lowercased()
            .split(separator: "/")
            .map(String.init)
        guard !segments.isEmpty else { return .other }
        func has(_ token: String) -> Bool {
            segments.contains { $0 == token || $0.hasPrefix(token + "_") || $0.hasSuffix("_" + token) }
        }
        // 截图目录优先（微信等 app 也可能把截图落在自己的目录下，但目录名含 screenshots 即截图）
        if segments.contains(where: { $0.contains("screenshot") }) { return .screenshots }
        if has("wechat") || segments.contains(where: { $0.contains("weixin") }) { return .wechat }
        if has("whatsapp") { return .whatsapp }
        if has("telegram") { return .telegram }
        if has("instagram") { return .instagram }
        if has("messenger") { return .messenger }
        if has("qq") { return .qq }
        // DCIM/Camera（目录段倒数两位；最后一段是文件名）
        let dirs = segments.dropLast()
        if dirs.count >= 2, dirs.suffix(2).elementsEqual(["dcim", "camera"]) {
            return .camera
        }
        if has("download") || has("downloads") { return .download }
        return .other
    }
}
