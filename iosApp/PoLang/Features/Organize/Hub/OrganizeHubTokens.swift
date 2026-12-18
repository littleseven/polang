import Foundation
import SwiftUI

/// 整理首页 v3 页面级 token（organize.yaml §2 / §7「整理首页 v3 页面级 token」；spec 定值，
/// DesignTokens 未覆盖的以本枚举收口，禁止散落魔法数）。
enum OrganizeHubTokens {
    // ── 布局 ──
    static let pagePadding: CGFloat = Spacing.lg          // 16
    /// 区块之间
    static let sectionGap: CGFloat = 20
    /// 区块头与区块内容之间
    static let headerGap: CGFloat = 12
    static let cardCorner: CGFloat = AppRadius.lg          // 16
    static let cardPadding: CGFloat = Spacing.lg           // 16

    // ── 字阶 ──
    /// bodySmall 改 13sp（区块头动作 / 状态带 / 图例 / 来源行数值）
    static let captionSize: CGFloat = 13
    /// titleMedium 改 15sp SemiBold（瓷贴标题 / 清理建议行标题）
    static let itemTitleSize: CGFloat = 15
    /// 区块头标题 titleMedium semibold 17sp
    static let sectionTitleSize: CGFloat = 17
    /// Hero 大数字
    static let heroNumberSize: CGFloat = 36
    static let heroNumberLineSpacing: CGFloat = 2

    // ── 颜色 alpha（基于 onSurface）──
    /// 卡内说明文字：onSurface × 0.62（onSurfaceVariant 在 surfaceContainer 上对比度不足，不用于卡内）
    static let secondaryTextAlpha: CGFloat = 0.62
    /// 进度轨道：onSurface × 0.12
    static let progressTrackAlpha: CGFloat = 0.12
    /// 行尾 chevron / CANCELLED 状态点：onSurface × 0.45
    static let chevronAlpha: CGFloat = 0.45

    // ── Hero 拼贴 ──
    static let collageImageSize: CGFloat = 64
    static let collageImageCorner: CGFloat = 12
    /// 2dp 卡底色描边 → 外框 68 / 圆角 13
    static let collageFrameInset: CGFloat = 2
    static let collageFrameCorner: CGFloat = 13
    /// 画布 108×78；后 (40,10) / 中 (20,5) / 前 (0,0)
    static let collageCanvas = CGSize(width: 108, height: 78)
    static let collageOffsets = [CGPoint(x: 0, y: 0), CGPoint(x: 20, y: 5), CGPoint(x: 40, y: 10)]
    static let collageLimit = 3

    // ── Hero 动作 ──
    static let actionButtonHeight: CGFloat = 44
    static let actionButtonCorner: CGFloat = 22

    // ── 清理建议行 ──
    static let suggestionThumbSize = CGSize(width: 56, height: 44)
    static let suggestionThumbCorner: CGFloat = AppRadius.small   // 8

    // ── 索引带 ──
    static let indexStripCorner: CGFloat = AppRadius.panel        // 12
    static let indexStripHPadding: CGFloat = 14
    static let indexStripVPadding: CGFloat = 12
    static let indexStripSpacing: CGFloat = 10
    static let indexStripLabelPercentGap: CGFloat = 4
    static let progressBarHeight: CGFloat = 4

    // ── 瓷贴 ──
    static let tileColumns = 2
    static let tileSpacing: CGFloat = Spacing.md                 // 12
    static let tileCoverHeight: CGFloat = 76
    static let tileTextPaddingH: CGFloat = Spacing.md
    static let tileTextPaddingTop: CGFloat = 10
    static let tileTextPaddingBottom: CGFloat = Spacing.md
    static let tileTextSpacing: CGFloat = 2
    static let tileGreyIconSize: CGFloat = 28

    // ── 空间卡 ──
    static let stackedBarHeight: CGFloat = 10
    static let stackedBarCorner: CGFloat = 5
    static let stackedSegmentGap: CGFloat = 2
    static let legendDotSize: CGFloat = 6
    static let legendItemGap: CGFloat = 14
    static let legendLineGap: CGFloat = 6
    static let legendDotTextGap: CGFloat = 6
    static let sourceRowSpacing: CGFloat = 10
    static let sourceRowVPadding: CGFloat = 4
    static let sourceValueWidth: CGFloat = 76
    static let sourceTopN = 3
    static let sourceListIconSize: CGFloat = 18

    // ── 最近 ──
    static let recentTaskLimit = 3
    static let recentDotSize: CGFloat = 8
    static let recentRowHPadding: CGFloat = Spacing.lg
    static let recentRowVPadding: CGFloat = 14
}

/// 整理首页 v3 数据色（空间堆叠条 / 图例 / 来源迷你条填充；organize.yaml §7 双端同值，
/// 镜像 Ardot chart/blue · color/lavender · chart/orange）。
enum OrganizeDataColors {
    static let photo = Self.rgb(0x64, 0xB5, 0xF6)      // #64B5F6 Ardot chart/blue
    static let video = AppColors.lavender              // #D0BCFF 既有 token（= color/lavender）
    static let screenshot = Self.rgb(0xFF, 0xB7, 0x4D) // #FFB74D Ardot chart/orange

    static func color(for kind: OrganizeStorageKind) -> Color {
        switch kind {
        case .photo: return photo
        case .video: return video
        case .screenshot: return screenshot
        }
    }

    /// spec 定值的三色未进 design-tokens.json（§7 note），生成物的 Color(hex:) 为 private，此处按 sRGB 分量构造。
    private static func rgb(_ r: UInt8, _ g: UInt8, _ b: UInt8) -> Color {
        Color(.sRGB, red: Double(r) / 255, green: Double(g) / 255, blue: Double(b) / 255, opacity: 1)
    }
}

/// 空间三段类别（堆叠条 / 图例同一清单）。
enum OrganizeStorageKind: CaseIterable {
    case photo
    case video
    case screenshot

    var labelKey: String {
        switch self {
        case .photo: return "org_kind_photo"
        case .video: return "org_kind_video"
        case .screenshot: return "org_source_screenshots"
        }
    }
}
