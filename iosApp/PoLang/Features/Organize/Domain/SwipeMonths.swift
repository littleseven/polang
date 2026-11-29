import Foundation

/// 按月回顾月份桶（organize.yaml §2 tools.tiles.month_review / month_picker）。
struct SwipeMonth: Equatable, Identifiable {
    let year: Int
    let month: Int            // 1...12
    /// 该月照片张数（非视频、已知拍摄时间；含截图——截图同样是滑动整理可回顾内容）
    let count: Int
    /// 该月最新一张非截图照片（整月只有截图 → nil，瓷贴层跳过取下一个有封面的月份）
    let coverUri: String?
    /// 建队区间 [startMs, endMs)（本地时区整月）
    let startMs: Int64
    let endMs: Int64

    static func key(year: Int, month: Int) -> String { String(format: "%04d-%02d", year, month) }

    var id: String { Self.key(year: year, month: month) }
    var key: String { id }
}

/// 本地月份分桶（spec §5 admission.month_filter：captureRange，本地时区；SwipeMonths.rangeContaining）。
enum SwipeMonths {

    /// 非视频照片按本地月份分桶，新 → 旧；coverUri = 该月最新一张非截图照片。
    static func bucketize(_ items: [OrganizeItem], now: Int64, calendar: Calendar = .current) -> [SwipeMonth] {
        var buckets: [String: (year: Int, month: Int, startMs: Int64, endMs: Int64, items: [OrganizeItem])] = [:]
        for item in items where !item.isVideo && item.captureDate > 0 {
            let date = Date(timeIntervalSince1970: TimeInterval(item.captureDate) / 1000)
            guard let interval = calendar.dateInterval(of: .month, for: date) else { continue }
            let comps = calendar.dateComponents([.year, .month], from: interval.start)
            guard let year = comps.year, let month = comps.month else { continue }
            let key = SwipeMonth.key(year: year, month: month)
            if buckets[key] == nil {
                buckets[key] = (year, month, interval.start.epochMs, interval.end.epochMs, [])
            }
            buckets[key]?.items.append(item)
        }
        return buckets.values
            .sorted { lhs, rhs in
                if lhs.year != rhs.year { return lhs.year > rhs.year }
                return lhs.month > rhs.month
            }
            .map { bucket in
                SwipeMonth(
                    year: bucket.year,
                    month: bucket.month,
                    count: bucket.items.count,
                    coverUri: OrganizeHubProjections.newestPhotoUri(bucket.items),
                    startMs: bucket.startMs,
                    endMs: bucket.endMs)
            }
    }

    /// 含 startMs 的整月区间（本地时区）：[月初, 下月初)。
    static func rangeContaining(startMs: Int64, calendar: Calendar = .current) -> (startMs: Int64, endMs: Int64) {
        let date = Date(timeIntervalSince1970: TimeInterval(startMs) / 1000)
        guard let interval = calendar.dateInterval(of: .month, for: date) else {
            return (startMs, startMs)
        }
        return (interval.start.epochMs, interval.end.epochMs)
    }

    /// 月份选择器行 / 按月回顾标题文案：「2026年11月」按应用语言环境月名。
    static func label(year: Int, month: Int, locale: Locale = .current) -> String {
        var comps = DateComponents()
        comps.year = year
        comps.month = month
        comps.day = 1
        comps.hour = 12
        let cal = Calendar(identifier: .gregorian)
        guard let date = cal.date(from: comps) else { return SwipeMonth.key(year: year, month: month) }
        let formatter = DateFormatter()
        formatter.locale = locale
        formatter.setLocalizedDateFormatFromTemplate("yMMMM")
        return formatter.string(from: date)
    }
}

private extension Date {
    var epochMs: Int64 { Int64(timeIntervalSince1970 * 1000) }
}
