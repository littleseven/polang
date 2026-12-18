import Foundation

enum CleanupSourcePolicy {
    static let appMediaGraceMillis: Int64 = 90 * 24 * 3_600_000

    static func shouldPreselect(_ item: OrganizeItem, now: Int64, hasNonSentSurvivor: Bool = false) -> Bool {
        if item.lastViewedAt != nil { return false }
        let resolved = OrganizeAppSource.of(item: item)
        switch resolved.origin {
        case .received, .sticker:
            return now - item.captureDate >= appMediaGraceMillis
        case .sentCopy:
            return hasNonSentSurvivor
        case .camera, .saved, .created, .download, .screenshot, .unknown:
            return false
        }
    }
}
