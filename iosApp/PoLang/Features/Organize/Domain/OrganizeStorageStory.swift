import Foundation

/// 来源账本行（空间卡来源 Top3 / 展开列表行）。
struct OrganizeSourceLedger: Equatable {
    let source: OrganizeAppSource
    let count: Int
    let bytes: Int64
}

/// 空间叙事（organize.yaml §2.storage + 设计 spec §5.6）：总账 / 三段互斥 / 来源账本。
/// 全部从 items 快照纯函数派生（iOS 无 Android 的预分析快照与 preAnalysisScheduler，进页即算）。
struct OrganizeStorageStory: Equatable {
    /// 总账（含截图与录屏，不随三段互斥口径变）
    let totalBytes: Int64
    let photoBytes: Int64
    let videoBytes: Int64
    /// 截图含录屏
    let screenshotBytes: Int64
    /// 截图中的照片部分（用于把照片总账拆出互斥段）
    let screenshotPhotoBytes: Int64
    /// 全部非零来源，bytes 降序（同值按来源名升序求稳定）
    let sourceLedgers: [OrganizeSourceLedger]

    /// 互斥段：照片（不含截图）
    var photoPartBytes: Int64 { max(0, photoBytes - screenshotPhotoBytes) }
    /// 互斥段：视频（不含录屏）
    var videoPartBytes: Int64 { max(0, videoBytes - (screenshotBytes - screenshotPhotoBytes)) }
    /// 互斥段：截图（含录屏）
    var screenshotPartBytes: Int64 { screenshotBytes }

    /// 三段中至少一段字节 > 0 才出堆叠条 + 图例（全 0 = 所有尺寸未知）
    var hasStackedBar: Bool {
        photoPartBytes > 0 || videoPartBytes > 0 || screenshotPartBytes > 0
    }

    /// 占比（0~1）；总账为 0 时恒 0。
    func sharesOf(_ bytes: Int64) -> Double {
        guard totalBytes > 0 else { return 0 }
        return min(max(Double(bytes) / Double(totalBytes), 0), 1)
    }

    /// 命名来源（不含 OTHER），bytes 降序。
    var namedSourceLedgers: [OrganizeSourceLedger] {
        sourceLedgers.filter { $0.source != .other }
    }

    /// 来源 Top3（不含 OTHER）。
    var topSourceLedgers: [OrganizeSourceLedger] {
        Array(namedSourceLedgers.prefix(OrganizeHubTokens.sourceTopN))
    }

    /// 「查看全部来源」开关判据：来源数（含 OTHER）> Top3 才需要开关。
    static func shouldShowSourceListEntry(_ ledgers: [OrganizeSourceLedger]) -> Bool {
        ledgers.count > OrganizeHubTokens.sourceTopN
    }

    static func of(_ items: [OrganizeItem]) -> OrganizeStorageStory {
        var photoBytes: Int64 = 0
        var videoBytes: Int64 = 0
        var screenshotBytes: Int64 = 0
        var screenshotPhotoBytes: Int64 = 0
        var bySource: [OrganizeAppSource: (count: Int, bytes: Int64)] = [:]
        var totalBytes: Int64 = 0
        for item in items {
            let size = max(0, item.sizeBytes)
            totalBytes += size
            if item.isVideo {
                videoBytes += size
            } else {
                photoBytes += size
            }
            if item.isScreenshot || (item.isVideo && item.isScreenRecording) {
                screenshotBytes += size
                if !item.isVideo { screenshotPhotoBytes += size }
            }
            let source = OrganizeAppSource.of(relativePath: item.relativePath)
            let current = bySource[source] ?? (0, 0)
            bySource[source] = (current.count + 1, current.bytes + size)
        }
        let ledgers = bySource
            .filter { $0.value.bytes > 0 }
            .map { OrganizeSourceLedger(source: $0.key, count: $0.value.count, bytes: $0.value.bytes) }
            .sorted { lhs, rhs in
                if lhs.bytes != rhs.bytes { return lhs.bytes > rhs.bytes }
                return lhs.source.rawValue < rhs.source.rawValue
            }
        return OrganizeStorageStory(
            totalBytes: totalBytes,
            photoBytes: photoBytes,
            videoBytes: videoBytes,
            screenshotBytes: screenshotBytes,
            screenshotPhotoBytes: screenshotPhotoBytes,
            sourceLedgers: ledgers)
    }
}
