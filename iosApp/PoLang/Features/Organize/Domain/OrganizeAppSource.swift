import Foundation

enum OrganizeAppRegion: Codable {
    case system, china, global, japan, korea, vietnam, easternEurope
}

enum OrganizeAppOrigin: String, Codable {
    case camera, received, sentCopy, saved, created, sticker, download, screenshot, unknown

    var labelKey: String { self == .sentCopy ? "org_origin_sent" : "org_origin_\(rawValue)" }
}

struct ResolvedOrganizeSource: Hashable {
    let source: OrganizeAppSource
    let origin: OrganizeAppOrigin
    let region: OrganizeAppRegion
    let matchedRuleId: String
}

enum OrganizeAppSource: String, CaseIterable, Hashable, Codable {
    case camera
    case wechat
    case qq
    case douyin
    case xiaohongshu
    case kuaishou
    case weibo
    case whatsapp
    case telegram
    case instagram
    case messenger
    case facebook
    case tiktok
    case snapchat
    case x
    case pinterest
    case signal
    case line
    case kakaoTalk
    case zalo
    case viber
    case download
    case screenshots
    case other

    var labelKey: String {
        switch self {
        case .kakaoTalk: return "org_source_kakao_talk"
        default: return "org_source_\(rawValue)"
        }
    }

    var isChatApp: Bool { Self.catalog.contains { $0.source == self } }

    var region: OrganizeAppRegion {
        Self.catalog.first { $0.source == self }?.region ?? .system
    }

    private struct Rule {
        let id: String
        let source: OrganizeAppSource
        let region: OrganizeAppRegion
        let packageNames: Set<String>
        let aliases: Set<String>
        var received = Set<String>()
        var saved = Set<String>()
        var created = Set<String>()
        var sticker = Set<String>()
    }

    private static let catalog: [Rule] = [
        Rule(id: "wechat.media", source: .wechat, region: .china,
             packageNames: ["com.tencent.mm"], aliases: ["wechat", "micromsg", "weixin", "微信"],
             received: ["weixin", "wechat", "微信"]),
        Rule(id: "qq.media", source: .qq, region: .china,
             packageNames: ["com.tencent.mobileqq"], aliases: ["qq images", "qqfile_recv", "qq"],
             received: ["qq images", "qqfile_recv"]),
        Rule(id: "douyin.media", source: .douyin, region: .china,
             packageNames: ["com.ss.android.ugc.aweme"], aliases: ["aweme", "douyin", "抖音"],
             saved: ["aweme", "douyin", "抖音"]),
        Rule(id: "xiaohongshu.media", source: .xiaohongshu, region: .china,
             packageNames: ["com.xingin.xhs"], aliases: ["xhs", "xiaohongshu", "小红书"],
             saved: ["xhs", "xiaohongshu", "小红书"]),
        Rule(id: "kuaishou.media", source: .kuaishou, region: .china,
             packageNames: ["com.smile.gifmaker"], aliases: ["kuaishou", "快手"],
             saved: ["kuaishou", "快手"]),
        Rule(id: "weibo.media", source: .weibo, region: .china,
             packageNames: ["com.sina.weibo"], aliases: ["weibo", "微博"],
             saved: ["weibo", "微博"]),
        Rule(id: "whatsapp.media", source: .whatsapp, region: .global,
             packageNames: ["com.whatsapp"], aliases: ["whatsapp", "whatsapp images"],
             received: ["whatsapp images"]),
        Rule(id: "telegram.media", source: .telegram, region: .global,
             packageNames: ["org.telegram.messenger", "org.telegram"], aliases: ["telegram", "telegram images"],
             received: ["telegram", "telegram images"]),
        Rule(id: "instagram.media", source: .instagram, region: .global,
             packageNames: ["com.instagram.android"], aliases: ["instagram"],
             saved: ["instagram"]),
        Rule(id: "messenger.media", source: .messenger, region: .global,
             packageNames: ["com.facebook.orca"], aliases: ["messenger"],
             saved: ["messenger"]),
        Rule(id: "facebook.media", source: .facebook, region: .global,
             packageNames: ["com.facebook.katana"], aliases: ["facebook"],
             saved: ["facebook"]),
        Rule(id: "tiktok.media", source: .tiktok, region: .global,
             packageNames: ["com.zhiliaoapp.musically"], aliases: ["tiktok"],
             saved: ["tiktok"]),
        Rule(id: "snapchat.media", source: .snapchat, region: .global,
             packageNames: ["com.snapchat.android"], aliases: ["snapchat"],
             saved: ["snapchat"]),
        Rule(id: "x.media", source: .x, region: .global,
             packageNames: ["com.twitter.android"], aliases: ["twitter", "x"],
             saved: ["twitter", "x"]),
        Rule(id: "pinterest.media", source: .pinterest, region: .global,
             packageNames: ["com.pinterest"], aliases: ["pinterest"],
             saved: ["pinterest"]),
        Rule(id: "signal.media", source: .signal, region: .global,
             packageNames: ["org.thoughtcrime.securesms"], aliases: ["signal"],
             saved: ["signal"]),
        Rule(id: "line.media", source: .line, region: .japan,
             packageNames: ["jp.naver.line.android"], aliases: ["line"],
             saved: ["line"]),
        Rule(id: "kakao.media", source: .kakaoTalk, region: .korea,
             packageNames: ["com.kakao.talk"], aliases: ["kakaotalk"],
             saved: ["kakaotalk"]),
        Rule(id: "zalo.media", source: .zalo, region: .vietnam,
             packageNames: ["com.zing.zalo"], aliases: ["zalo"],
             saved: ["zalo"]),
        Rule(id: "viber.media", source: .viber, region: .easternEurope,
             packageNames: ["com.viber.voip"], aliases: ["viber"],
             saved: ["viber"]),
    ]

    static func of(item: OrganizeItem) -> ResolvedOrganizeSource {
        if let relativePath = item.relativePath {
            return of(relativePath: relativePath)
        }
        let sourceSignal = [item.sourceAlbum, item.originalFilename]
            .compactMap { $0 }
            .joined(separator: "/")
        return of(relativePath: sourceSignal)
    }

    static func of(relativePath: String?) -> ResolvedOrganizeSource {
        let segments = relativePath.orEmpty().replacingOccurrences(of: "\\", with: "/")
            .lowercased()
            .split(separator: "/")
            .map(String.init)
        let segmentSet = Set(segments)
        if segmentSet.contains("screenshots") || segmentSet.contains("截屏") {
            return ResolvedOrganizeSource(source: .screenshots, origin: .screenshot, region: .system, matchedRuleId: "system.screenshot")
        }
        if let rule = catalog.first(where: { candidate in
            !candidate.packageNames.isDisjoint(with: segmentSet) || !candidate.aliases.isDisjoint(with: segmentSet)
        }) {
            let origin: OrganizeAppOrigin
            if segmentSet.contains("sent") {
                origin = .sentCopy
            } else if !rule.created.isDisjoint(with: segmentSet) {
                origin = .created
            } else if !rule.sticker.isDisjoint(with: segmentSet) {
                origin = .sticker
            } else if !rule.saved.isDisjoint(with: segmentSet) {
                origin = .saved
            } else if !rule.received.isDisjoint(with: segmentSet) {
                origin = .received
            } else {
                origin = .unknown
            }
            return ResolvedOrganizeSource(source: rule.source, origin: origin, region: rule.region, matchedRuleId: rule.id)
        }
        if segmentSet.contains("dcim") {
            return ResolvedOrganizeSource(source: .camera, origin: .camera, region: .system, matchedRuleId: "system.camera")
        }
        if segmentSet.contains("download") || segmentSet.contains("downloads") {
            return ResolvedOrganizeSource(source: .download, origin: .download, region: .system, matchedRuleId: "system.download")
        }
        return ResolvedOrganizeSource(source: .other, origin: .unknown, region: .system, matchedRuleId: "system.other")
    }
}

private extension Optional where Wrapped == String {
    func orEmpty() -> String { self ?? "" }
}
