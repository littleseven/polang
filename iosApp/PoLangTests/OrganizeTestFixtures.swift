import XCTest
@testable import PoLang

/// 整理首页 v3 投影测试共享 fixture（CleanupSuggestions / StorageStory / HubProjections / SwipeMonths）。
enum OrganizeTestFixtures {
    /// 固定 now：2027-01-15T08:53:20Z（1_800_000_000_000 ms），与 OrganizeCategorizerTests 同基线。
    static let now: Int64 = 1_800_000_000_000

    /// 2026-11 当月起点（Asia/Shanghai），供按月回顾用例。
    static let shanghai = TimeZone(identifier: "Asia/Shanghai")!

    static var gregorianShanghai: Calendar {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = shanghai
        return cal
    }

    static func date(_ year: Int, _ month: Int, _ day: Int, _ hour: Int = 12,
                     calendar: Calendar = gregorianShanghai) -> Int64 {
        let comps = DateComponents(year: year, month: month, day: day, hour: hour)
        return Int64(calendar.date(from: comps)!.timeIntervalSince1970 * 1000)
    }

    static func item(
        _ uri: String,
        isVideo: Bool = false,
        captureDate: Int64? = nil,
        sizeBytes: Int64 = 1_000_000,
        relativePath: String? = nil,
        ocrText: String? = nil,
        pixelArea: Int64? = 12_000_000,
        labels: String? = nil,
        hasFace: Bool = false,
        aestheticScore: Double? = nil,
        faceQualityScore: Double? = nil,
        blurScore: Double? = nil,
        exposureScore: Double? = nil,
        lastViewedAt: Int64? = nil,
        isFavorite: Bool = false,
        personPhotoCount: Int? = nil,
        exactDupGroupSize: Int = 0,
        similarDupGroupSize: Int = 0,
        exactDupGroupKey: String? = nil,
        similarDupGroupKey: String? = nil,
        isScreenshot: Bool = false,
        isScreenRecording: Bool = false
    ) -> OrganizeItem {
        OrganizeItem(
            uri: uri, isVideo: isVideo, captureDate: captureDate ?? now, sizeBytes: sizeBytes,
            relativePath: relativePath, ocrText: ocrText, pixelArea: pixelArea, labels: labels,
            hasFace: hasFace, aestheticScore: aestheticScore, faceQualityScore: faceQualityScore,
            blurScore: blurScore, exposureScore: exposureScore, lastViewedAt: lastViewedAt,
            isFavorite: isFavorite, personPhotoCount: personPhotoCount,
            exactDupGroupSize: exactDupGroupSize, similarDupGroupSize: similarDupGroupSize,
            exactDupGroupKey: exactDupGroupKey, similarDupGroupKey: similarDupGroupKey,
            isScreenshot: isScreenshot, isScreenRecording: isScreenRecording
        )
    }
}
