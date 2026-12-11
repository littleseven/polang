import SharedKit
import SwiftUI
import XCTest
@testable import PoLang

/// OpenUI v14 卡内皮肤跟随（设计语言 `OPENUI_CARD_DESIGN_LANGUAGE.md` v14 §2.1 / §3.1 / §5；
/// chat.yaml §3.2 ios_todo ①–⑧）+ 已删除媒体剔除重排（OpenUiMediaComponents）。
///
/// 两层钉法：
/// 1. 纯函数 / token：`OpenUiTokens` 的 v14 数值与规则（卡内字阶、选中失配、标签抽稀、边界内收、分区起头）；
/// 2. 布局接线：`UIHostingController.sizeThatFits` 测高——卡 16pt 内边距、卡内 CAPTION/Markdown 字阶切换、
///    StatRow 28pt 数字、Callout/TextCallout 共用表面、Progress 6pt、单系列柱图定高、分区起头升档、
///    Modal 脱离卡内上下文；媒体剔除用 UIWindow 托管等 `.task` 解析完成后复测。
/// 注：随 PoLangUnitTests 走真机（Intel 模拟器 link 不过 MNN.framework）。
@MainActor
final class OpenUiCardSkinTest: XCTestCase {

    // MARK: - 工具

    private func parseRoot(_ program: String) async throws -> IosOpenUiNodeMirror {
        let snapshot = try await IosOpenUiPreviewFactory.shared.preparePreview(program: program)
        let ready = try XCTUnwrap(snapshot as? IosOpenUiCardSnapshotReady, "程序应解析出 Ready 快照：\(program)")
        return ready.root
    }

    private func makeContext() -> OpenUiRenderContext {
        OpenUiRenderContext(state: OpenUiStateBag(entries: []), onAction: { _ in },
                            onPhotoTap: { _ in }, resolvePhoto: { _ in nil })
    }

    private func size<V: View>(_ view: V, width: CGFloat = 320) -> CGSize {
        UIHostingController(rootView: view).sizeThatFits(in: CGSize(width: width, height: 10_000))
    }

    private func renderSize(_ program: String, width: CGFloat = 320) async throws -> CGSize {
        size(OpenUiNodeRenderer(node: try await parseRoot(program), ctx: makeContext()), width: width)
    }

    private func textSize(_ text: String, size fontSize: CGFloat, weight: Font.Weight = .regular) -> CGSize {
        size(Text(text).font(.system(size: fontSize, weight: weight)))
    }

    /// 卡内边距实测：Card([Text]) 与裸 Text 的高度差（不预设 16，RED 阶段同样成立）。
    private func measuredCardPadding() async throws -> CGFloat {
        let bare = try await renderSize("root = Text(\"x\")")
        let card = try await renderSize("root = Card([Text(\"x\")])")
        return card.height - bare.height
    }

    /// 媒体件测高用：aspectRatio(.fill) 件在 10000 高 proposal 下会撑满，须取理想高度；
    /// EmptyView 被 UIHostingController 抬到 10pt 地板，剔除断言用 < 20 判定。
    private func fitted<V: View>(_ view: V) -> some View {
        view.fixedSize(horizontal: false, vertical: true)
    }

    // MARK: 像素级探针（ImageRenderer 1x 渲染 → 读 alpha）

    private func renderPixels<V: View>(_ view: V, width: CGFloat = 320) -> CGImage? {
        let renderer = ImageRenderer(content: view.frame(width: width))
        renderer.scale = 1
        renderer.isOpaque = false
        return renderer.cgImage
    }

    private func alphaFirst(_ image: CGImage) -> Bool {
        switch image.alphaInfo {
        case .premultipliedFirst, .first, .noneSkipFirst: return true
        default: return false
        }
    }

    private func alpha(at x: Int, _ y: Int, in image: CGImage) -> Double {
        guard let data = image.dataProvider?.data, let ptr = CFDataGetBytePtr(data),
              x >= 0, y >= 0, x < image.width, y < image.height else { return -1 }
        let bpp = image.bitsPerPixel / 8
        let idx = y * image.bytesPerRow + x * bpp
        return Double(alphaFirst(image) ? ptr[idx] : ptr[idx + bpp - 1]) / 255.0
    }

    /// 墨迹高度：任一 alpha > 0.5 像素的首末行之差（数字字形高随字号可区分 28 vs 32）。
    private func inkHeight(_ image: CGImage) -> CGFloat {
        guard let data = image.dataProvider?.data, let ptr = CFDataGetBytePtr(data) else { return -1 }
        let bpp = image.bitsPerPixel / 8
        let first = alphaFirst(image)
        var minY = Int.max
        var maxY = -1
        for y in 0..<image.height {
            var rowHasInk = false
            for x in 0..<image.width {
                let idx = y * image.bytesPerRow + x * bpp
                if (first ? ptr[idx] : ptr[idx + bpp - 1]) > 127 { rowHasInk = true; break }
            }
            if rowHasInk {
                minY = min(minY, y)
                maxY = max(maxY, y)
            }
        }
        return maxY >= 0 ? CGFloat(maxY - minY + 1) : 0
    }

    // MARK: - 1. token 数值（v16「克制的深色」：§1.2 表面阶梯 / §2 七级字阶 / §3.1 / §5）

    func testV16TokenValues() {
        XCTAssertEqual(OpenUiTokens.secondaryTextAlpha, 0.62)
        XCTAssertEqual(OpenUiTokens.tagSoftAlpha, 0.12)
        XCTAssertEqual(OpenUiTokens.dividerThickness, 1)
        XCTAssertEqual(OpenUiTokens.progressHeight, 4)
        XCTAssertEqual(OpenUiTokens.progressCornerRadius, 2)
        XCTAssertEqual(OpenUiTokens.tabsContainerPadding, 3)
        XCTAssertEqual(OpenUiTokens.tabsItemGap, 2)
        XCTAssertEqual(OpenUiTokens.tabsCornerRadius, 10)
        XCTAssertEqual(OpenUiTokens.controlCornerRadius, 8)
        XCTAssertEqual(OpenUiTokens.listRowCornerRadius, 12)
        XCTAssertEqual(OpenUiTokens.listRowPadding, 12)
        XCTAssertEqual(OpenUiTokens.tagPaddingH, 10)
        XCTAssertEqual(OpenUiTokens.tagPaddingV, 6)
        XCTAssertEqual(OpenUiTokens.calloutContentPaddingH, 14)
        XCTAssertEqual(OpenUiTokens.calloutContentPaddingV, 12)
        XCTAssertEqual(OpenUiTokens.cardPadding, 16)
        XCTAssertEqual(OpenUiTokens.sectionMinGap, 16)
        XCTAssertEqual(OpenUiTokens.statValueScale(), OpenUiTypeScale(size: 28, lineHeight: 36), "统计数字 = DISPLAY 28/36")
        XCTAssertEqual(OpenUiTokens.microScale, OpenUiTypeScale(size: 11, lineHeight: 16))
        XCTAssertEqual(OpenUiTokens.bannerTitleScale, OpenUiTypeScale(size: 20, lineHeight: 28))
        XCTAssertEqual(OpenUiCardTokens.headlineFontSize, 17)
        XCTAssertEqual(OpenUiCardTokens.subheadFontSize, 14)
        XCTAssertEqual(OpenUiCardTokens.bodyLineHeight, 22)
        XCTAssertEqual(OpenUiCardTokens.captionLineHeight, 18)
        XCTAssertEqual(OpenUiCardTokens.displayFontSize, 28)
        XCTAssertEqual(OpenUiTokens.statAutoSizeMin, 20)
        XCTAssertEqual(OpenUiTokens.statAutoSizeStep, 2)
        XCTAssertEqual(OpenUiTokens.statDividerHeight, 36)
        XCTAssertEqual(OpenUiTokens.statDividerThickness, 1)
        XCTAssertEqual(OpenUiTokens.statCellPaddingH, 8)
        XCTAssertEqual(OpenUiTokens.calloutRailWidth, 3)
        XCTAssertEqual(OpenUiTokens.calloutIconSize, 18)
        XCTAssertEqual(OpenUiTokens.barPlotHeight, 84)
        XCTAssertEqual(OpenUiTokens.barLabelHeight, 20)
        XCTAssertEqual(OpenUiTokens.barLabelWidth, 68)
        XCTAssertEqual(OpenUiTokens.barUnselectedAlpha, 0.30)
        // 色板主色优先：绿 / 琥珀 / 灰 = 正典帧环图三色
        XCTAssertEqual(OpenUiTokens.chartPalette.prefix(3),
                       [OpenUiCardTokens.chartPrimary, OpenUiCardTokens.chartAmber, OpenUiCardTokens.chartGray])
        XCTAssertEqual(OpenUiTokens.chartSingleSeries, OpenUiCardTokens.chartPrimary)
        // S3 表面档随主题（colorScheme.surfaceHigh）
        XCTAssertEqual(appScheme(.dark).surfaceHigh, srgb(0x38, 0x38, 0x3C), "surfaceHigh dark = #38383C")
        XCTAssertEqual(appScheme(.light).surfaceHigh, srgb(0xE6, 0xE6, 0xEA), "surfaceHigh light = #E6E6EA")
    }

    // MARK: - 2. 卡内字阶（§2 / §2.1，v16：卡内只换次级色、字阶不升档）

    func testCaptionScaleIsTwelveEighteenInOutsideAndSecondaryRuleOnlyInCard() {
        XCTAssertEqual(OpenUiTokens.captionScale(inCard: false), OpenUiTypeScale(size: 12, lineHeight: 18))
        XCTAssertEqual(OpenUiTokens.captionScale(inCard: true), OpenUiTypeScale(size: 12, lineHeight: 18), "v16 七级归一：卡内 CAPTION 不再 13/17")
        XCTAssertTrue(OpenUiTokens.isSecondaryCaption(role: "CAPTION", colorRole: nil))
        XCTAssertTrue(OpenUiTokens.isSecondaryCaption(role: "CAPTION", colorRole: "ON_SURFACE"),
                      "ON_SURFACE 是 colorRole 缺省值 = 未声明")
        XCTAssertFalse(OpenUiTokens.isSecondaryCaption(role: "CAPTION", colorRole: "SURFACE"),
                       "显式 colorRole 一律胜出（含 SURFACE 弱色角色）")
        XCTAssertFalse(OpenUiTokens.isSecondaryCaption(role: "CAPTION", colorRole: "PRIMARY"))
        XCTAssertFalse(OpenUiTokens.isSecondaryCaption(role: "BODY", colorRole: nil))
        XCTAssertFalse(OpenUiTokens.isSecondaryCaption(role: "SUBHEAD", colorRole: nil))
    }

    func testMarkdownScaleSwitchesInCard() {
        XCTAssertEqual(OpenUiTokens.markdownScale(inCard: false), OpenUiTypeScale(size: 16, lineHeight: 24))
        XCTAssertEqual(OpenUiTokens.markdownScale(inCard: true), OpenUiTypeScale(size: 14, lineHeight: 22), "卡内 Markdown = BODY 14/22")
    }

    func testInCardScopeProvidesEnvironment() {
        XCTAssertEqual(size(OpenUiInCardProbe()).width, 10, accuracy: 0.5, "缺省非卡内")
        XCTAssertEqual(size(OpenUiInCardScope { OpenUiInCardProbe() }).width, 100, accuracy: 0.5, "Scope 内读到卡内上下文")
        XCTAssertEqual(size(OpenUiInCardScope { OpenUiInCardScope(inCard: false) { OpenUiInCardProbe() } }).width,
                       10, accuracy: 0.5, "显式 false 可脱离（Modal 弹窗口径：Card(true) → 内容 scope(false) → 子级）")
    }

    func testCardUsesSixteenPointPaddingAndFillsWidth() async throws {
        let bare = try await renderSize("root = Text(\"x\")")
        let card = try await renderSize("root = Card([Text(\"x\")])")
        XCTAssertEqual(card.width, 320, accuracy: 0.5, "Card 须通栏")
        XCTAssertEqual(card.height - bare.height, 32, accuracy: 0.5, "Card 内边距须 16（上下合计 32）")
    }

    /// 卡内 CAPTION（无 colorRole）与卡外同字阶 12/18（v16 只换次级色）；声明 colorRole 卡内外同样等高。
    func testInCardCaptionKeepsScaleInOutsideAndExplicitColorRoleWins() async throws {
        let cardPad = try await measuredCardPadding()
        let inCard = try await renderSize("root = Card([Text(\"说明\", \"CAPTION\")])")
        let outCard = try await renderSize("root = Text(\"说明\", \"CAPTION\")")
        let inCardText = inCard.height - cardPad
        XCTAssertEqual(inCardText, outCard.height, accuracy: 0.5,
                       "卡内 CAPTION 须与卡外同为 12/18：\(inCardText) vs \(outCard.height)")
        let explicitIn = try await renderSize("root = Card([Text(\"说明\", \"CAPTION\", colorRole = \"PRIMARY\")])")
        let explicitOut = try await renderSize("root = Text(\"说明\", \"CAPTION\", colorRole = \"PRIMARY\")")
        XCTAssertEqual(explicitIn.height - cardPad, explicitOut.height, accuracy: 0.5, "显式 colorRole 的 CAPTION 卡内不升档")
        XCTAssertEqual(explicitOut.height, outCard.height, accuracy: 0.5)
    }

    func testInCardMarkdownIsSmallerThanOutside() async throws {
        let cardPad = try await measuredCardPadding()
        let inCard = try await renderSize("root = Card([Markdown(\"Hello **world**\")])")
        let outCard = try await renderSize("root = Markdown(\"Hello **world**\")")
        let inCardText = inCard.height - cardPad
        XCTAssertGreaterThanOrEqual(outCard.height - inCardText, 1.0,
                                    "卡内 Markdown 须 14/22（卡外 16/24）：\(inCardText) vs \(outCard.height)")
    }

    /// Modal 弹窗是独立窗口表面：卡内嵌 Modal，其 CAPTION 子级不得吃到卡内次级规则（与显式 colorRole 的同字阶等高）。
    func testModalContentLeavesInCardContext() async throws {
        let plain = try await renderSize("root = Card([Modal(\"m\", true, [Text(\"x\", \"CAPTION\")])])")
        let explicit = try await renderSize("root = Card([Modal(\"m\", true, [Text(\"x\", \"CAPTION\", colorRole = \"SURFACE\")])])")
        XCTAssertEqual(plain.height, explicit.height, accuracy: 0.5, "Modal 内容不继承卡内字阶")
    }

    // MARK: - 3. StatRow / StatItem（§4.1 / §5）

    func testStatRowUsesTwentyEightPointValuesWithCaptionLabels() async throws {
        let row = try await renderSize(
            "root = StatRow([{value: \"7,888\", label: \"照片\"}, {value: \"260\", label: \"视频\"}, {value: \"564\", label: \"人物\"}])")
        XCTAssertEqual(row.width, 320, accuracy: 0.5, "统计行须通栏等分")
        // 数字墨迹高 = 28pt Bold（高度差只有 ~1pt 不足以区分 32，墨迹高差 ~3pt）
        let tileInk = inkHeight(try XCTUnwrap(renderPixels(OpenUiStatTile(value: "7,888", label: nil))))
        let ink28 = inkHeight(try XCTUnwrap(renderPixels(Text("7,888").font(.system(size: 28, weight: .bold).monospacedDigit()))))
        let ink32 = inkHeight(try XCTUnwrap(renderPixels(Text("7,888").font(.system(size: 32, weight: .bold).monospacedDigit()))))
        XCTAssertGreaterThan(abs(ink32 - ink28), 1.5, "参照：28pt 与 32pt 数字墨迹高须可区分（\(ink28) vs \(ink32)）")
        XCTAssertEqual(tileInk, ink28, accuracy: 1.0,
                       "StatRow 数字须 28pt Bold（不再走 DISPLAY 32）：tile \(tileInk) vs 28pt \(ink28) / 32pt \(ink32)")
        // 格间 1 × 36 outlineVariant 细分隔线：两格交界中点有墨，分隔线下方（行底 2pt 内边距）无墨
        let twoItems = try await parseRoot(
            "root = StatRow([{value: \"7,888\", label: \"照片\"}, {value: \"260\", label: \"视频\"}])")
        let image = try XCTUnwrap(renderPixels(OpenUiNodeRenderer(node: twoItems, ctx: makeContext())))
        XCTAssertGreaterThan(alpha(at: 160, image.height / 2, in: image), 0.5, "格间须有细分隔线")
        XCTAssertLessThan(alpha(at: 160, image.height - 3, in: image), 0.1, "分隔线高 36，不到行底")
    }

    func testStatItemSharesStatRowCellSkin() async throws {
        let item = try await renderSize("root = StatItem(\"7,888\", \"照片\")")
        let row = try await renderSize("root = StatRow([{value: \"7,888\", label: \"照片\"}])")
        XCTAssertEqual(item.width, 320, accuracy: 0.5)
        XCTAssertEqual(item.height, row.height, accuracy: 0.5, "StatItem = 同一单元皮肤（不画分隔线）")
    }

    // MARK: - 4. Callout / TextCallout（§5 左导轨表面）

    func testCalloutAndTextCalloutShareLeftRailSurface() async throws {
        let callout = try await renderSize(
            "root = Callout(\"约 33%。跑一次内容标签扫描后，搜索和分类会更准。\", \"还有 2,717 张没打标签\", \"WARNING\")")
        let textCallout = try await renderSize(
            "root = TextCallout(\"还有 2,717 张没打标签\", \"约 33%。跑一次内容标签扫描后，搜索和分类会更准。\", \"warning\")")
        XCTAssertEqual(callout.width, 320, accuracy: 0.5)
        XCTAssertEqual(textCallout.width, 320, accuracy: 0.5)
        XCTAssertEqual(callout.height, textCallout.height, accuracy: 0.5, "Callout / TextCallout 须共用同一左导轨表面")
    }

    func testCalloutTitleRowIsIconHeightAndNoTitlePutsIconBesideBodyAndEmptyIsNotRendered() async throws {
        // 标题行由 18pt 图标撑高（SUBHEAD 14 SemiBold 标题 ≈ 16.7 < 18），其下 6pt 接单行正文，上下各 12 内边距（v16）
        let withTitle = try await renderSize("root = Callout(\"正文内容\", \"标题\", \"INFO\")")
        let body12 = textSize("正文内容", size: 12).height
        XCTAssertEqual(withTitle.height, OpenUiTokens.calloutIconSize + OpenUiTokens.calloutBodyGap + body12 + 24,
                       accuracy: 0.6, "标题行 = 18pt 语义色图标 + 标题，其下 6pt 接 Caption 12 正文：\(withTitle.height)")
        let noTitle = try await renderSize("root = Callout(\"正文内容\", tone = \"INFO\")")
        XCTAssertEqual(noTitle.height, OpenUiTokens.calloutIconSize + 24, accuracy: 0.6,
                       "无标题 = 图标与正文同行顶对齐，行高由 18pt 图标撑起：\(noTitle.height)")
        let empty = try await renderSize("root = Callout(\"\", tone = \"NEUTRAL\")")
        XCTAssertEqual(empty.height, 0, accuracy: 0.01, "无标题且正文空白 → 整件不渲染")
        XCTAssertEqual(empty.width, 0, accuracy: 0.01)
    }

    // MARK: - 5. Progress（§5：6pt 轨道）

    func testProgressTrackIsSixPointsAndClampsValue() async throws {
        let normal = try await renderSize("root = Progress(66)")
        XCTAssertEqual(normal.height, 6, accuracy: 0.5, "Progress 轨道须 6pt（原 4pt）")
        XCTAssertEqual(normal.width, 320, accuracy: 0.5)
        let over = try await renderSize("root = Progress(150)")
        let under = try await renderSize("root = Progress(-5)")
        XCTAssertEqual(over.height, 6, accuracy: 0.5, "value 渲染期截断 0..100")
        XCTAssertEqual(under.height, 6, accuracy: 0.5)
    }

    // MARK: - 6. 单系列 BarChart（§3.1）

    private static func buckets(_ n: Int, label: (Int) -> String = { "\($0 + 1)月" }) -> String {
        (0..<n).map { "{label: \"\(label($0))\", count: \(20 + ($0 * 7) % 90)}" }.joined(separator: ", ")
    }

    func testSingleSeriesBarChartHeightIsFixedRegardlessOfBucketCountAndLabelLength() async throws {
        let three = try await renderSize("root = BarChart(\"按月新增\", buckets = [\(Self.buckets(3))])")
        let twelve = try await renderSize("root = BarChart(\"按月新增\", buckets = [\(Self.buckets(12))])")
        let longLabels = try await renderSize(
            "root = BarChart(\"按月新增\", buckets = [\(Self.buckets(14) { "2026年\($0 + 1)月份" })])")
        XCTAssertEqual(three.width, 320, accuracy: 0.5)
        XCTAssertEqual(twelve.height, three.height, accuracy: 0.5,
                       "单系列柱图行高须恒定 = 标题 + 20 标签带 + 72 绘图区，不随桶数变化：\(three.height) vs \(twelve.height)")
        XCTAssertEqual(longLabels.height, three.height, accuracy: 0.5, "轴标签一律单行不折行")
        XCTAssertGreaterThanOrEqual(three.height, OpenUiTokens.barPlotHeight + OpenUiTokens.barLabelHeight)
        XCTAssertLessThan(three.height, OpenUiTokens.barPlotHeight + OpenUiTokens.barLabelHeight + 30)
    }

    func testHasBarChartSelectionTreatsMismatchAsNoSelection() {
        let labels = ["1月", "2月", "3月"]
        XCTAssertFalse(OpenUiTokens.hasBarChartSelection(selected: nil, labels: labels))
        XCTAssertFalse(OpenUiTokens.hasBarChartSelection(selected: "", labels: labels))
        XCTAssertFalse(OpenUiTokens.hasBarChartSelection(selected: "12月", labels: labels),
                       "selected 非空却命中不了任何桶 → 视同无选中（全部实色）")
        XCTAssertTrue(OpenUiTokens.hasBarChartSelection(selected: "2月", labels: labels))
    }

    func testBarChartLabelThinningFollowsDocumentedInterval() {
        XCTAssertEqual(OpenUiTokens.barChartLabelInterval(count: 0), 1)
        XCTAssertEqual(OpenUiTokens.barChartLabelInterval(count: 1), 1)
        XCTAssertEqual(OpenUiTokens.barChartLabelInterval(count: 8), 1)
        XCTAssertEqual(OpenUiTokens.barChartLabelInterval(count: 12), 1)
        XCTAssertEqual(OpenUiTokens.barChartLabelInterval(count: 13), 2)
        XCTAssertEqual(OpenUiTokens.barChartLabelInterval(count: 14), 2)
        XCTAssertEqual(OpenUiTokens.barChartLabelInterval(count: 16), 2)
        XCTAssertEqual(OpenUiTokens.barChartLabelInterval(count: 17), 3)
        XCTAssertEqual(OpenUiTokens.barChartLabelInterval(count: 20), 3)
        XCTAssertEqual(OpenUiTokens.barChartLabelInterval(count: 100), 13)
    }

    func testBarChartVisibleLabelIndicesKeepFirstLastAndSelected() {
        XCTAssertEqual(OpenUiTokens.barChartVisibleLabelIndices(count: 3, interval: 1, selectedIndex: nil), [0, 1, 2])
        XCTAssertEqual(OpenUiTokens.barChartVisibleLabelIndices(count: 14, interval: 2, selectedIndex: nil),
                       [0, 2, 4, 6, 8, 10, 12, 13], "14 桶按 ceil(14/8)=2 抽稀，末桶恒显示")
        XCTAssertEqual(OpenUiTokens.barChartVisibleLabelIndices(count: 14, interval: 2, selectedIndex: 5),
                       [0, 2, 4, 5, 6, 8, 10, 12, 13], "选中桶恒显示")
        XCTAssertEqual(OpenUiTokens.barChartVisibleLabelIndices(count: 0, interval: 1, selectedIndex: nil), [])
    }

    func testBarChartEffectiveIntervalWidensWhenSlotIsNarrowerThanLabel() {
        XCTAssertEqual(OpenUiTokens.barChartEffectiveLabelInterval(count: 12, slotWidth: 68), 1, "槽位容得下标签 → 文档规则")
        XCTAssertEqual(OpenUiTokens.barChartEffectiveLabelInterval(count: 12, slotWidth: 27), 3,
                       "12 桶挤在窄卡里：ceil(68/27)=3，标签不重叠")
        XCTAssertEqual(OpenUiTokens.barChartEffectiveLabelInterval(count: 14, slotWidth: 68), 2)
        XCTAssertEqual(OpenUiTokens.barChartEffectiveLabelInterval(count: 14, slotWidth: 30), 3, "取文档规则与槽位规则的较大者")
        XCTAssertEqual(OpenUiTokens.barChartEffectiveLabelInterval(count: 3, slotWidth: 100), 1)
        XCTAssertEqual(OpenUiTokens.barChartEffectiveLabelInterval(count: 14, slotWidth: 0), 2, "槽位未知时只按文档规则")
    }

    func testBarChartLabelEdgeInsetKeepsLabelsInsideChart() {
        // 首桶中心 13.5、标签宽 68 → 左越界 34 − 13.5 = 20.5 → 右移 20.5
        XCTAssertEqual(OpenUiTokens.barChartLabelEdgeInset(centerX: 13.5, labelWidth: 68, chartWidth: 325), 20.5, accuracy: 0.001)
        // 末桶中心 311.5 → 右越界 20.5 → 左移 20.5
        XCTAssertEqual(OpenUiTokens.barChartLabelEdgeInset(centerX: 311.5, labelWidth: 68, chartWidth: 325), -20.5, accuracy: 0.001)
        // 中间桶居中不偏移
        XCTAssertEqual(OpenUiTokens.barChartLabelEdgeInset(centerX: 162.5, labelWidth: 68, chartWidth: 325), 0, accuracy: 0.001)
        XCTAssertEqual(OpenUiTokens.barChartLabelEdgeInset(centerX: 34, labelWidth: 68, chartWidth: 325), 0, accuracy: 0.001)
        XCTAssertEqual(OpenUiTokens.barChartLabelEdgeInset(centerX: 0, labelWidth: 68, chartWidth: 325), 34, accuracy: 0.001)
    }

    // MARK: - 7. 分区起头升档（§5 spacing 行）

    func testSectionStartRecognition() {
        XCTAssertTrue(OpenUiTokens.isSectionStart(type: "Text", role: "SUBHEAD"))
        XCTAssertFalse(OpenUiTokens.isSectionStart(type: "Text", role: "BODY"))
        XCTAssertFalse(OpenUiTokens.isSectionStart(type: "Text", role: nil), "role 缺省 BODY 不是分区起头")
        XCTAssertFalse(OpenUiTokens.isSectionStart(type: "Text", role: "HEADLINE"))
        for chart in ["BarChart", "PieChart", "LineChart", "AreaChart", "HorizontalBarChart",
                      "RadarChart", "RadialChart", "SingleStackedBarChart", "ScatterChart", "ChartGrid"] {
            XCTAssertTrue(OpenUiTokens.isSectionStart(type: chart, role: nil), "\(chart) 是分区起头")
        }
        XCTAssertTrue(OpenUiTokens.isSectionStart(type: "Table", role: nil))
        XCTAssertFalse(OpenUiTokens.isSectionStart(type: "CardHeader", role: nil), "CardHeader 不在分区起头之列")
        XCTAssertFalse(OpenUiTokens.isSectionStart(type: "Progress", role: nil))
        XCTAssertFalse(OpenUiTokens.isSectionStart(type: "Callout", role: nil))
        XCTAssertFalse(OpenUiTokens.isSectionStart(type: "Row", role: nil))
    }

    func testSectionGapRaisesToAtLeastSixteenWithoutShrinkingLargerSpacing() {
        XCTAssertEqual(OpenUiTokens.sectionGap(base: 0), 16)
        XCTAssertEqual(OpenUiTokens.sectionGap(base: 4), 16)
        XCTAssertEqual(OpenUiTokens.sectionGap(base: 12), 16)
        XCTAssertEqual(OpenUiTokens.sectionGap(base: 16), 16)
        XCTAssertEqual(OpenUiTokens.sectionGap(base: 24), 24, "容器间距已 ≥16 时不再加码")
        XCTAssertEqual(OpenUiTokens.sectionTopPadding(base: 4), 12)
        XCTAssertEqual(OpenUiTokens.sectionTopPadding(base: 12), 4)
        XCTAssertEqual(OpenUiTokens.sectionTopPadding(base: 24), 0)
    }

    func testSectionStartRaisesGapInsideColumnAndCard() async throws {
        let chart = "BarChart(\"t\", buckets = [{label: \"a\", count: 1}])"
        let xsChart = try await renderSize("root = Column([Text(\"a\"), \(chart)], spacing = \"xs\")")
        let mChart = try await renderSize("root = Column([Text(\"a\"), \(chart)], spacing = \"m\")")
        XCTAssertEqual(xsChart.height, mChart.height, accuracy: 0.5, "图表分区起头须升 ≥16：xs(4) 与 m(12) 等高")

        let xsSub = try await renderSize("root = Column([Text(\"a\"), Text(\"b\", \"SUBHEAD\")], spacing = \"xs\")")
        let mSub = try await renderSize("root = Column([Text(\"a\"), Text(\"b\", \"SUBHEAD\")], spacing = \"m\")")
        XCTAssertEqual(xsSub.height, mSub.height, accuracy: 0.5, "SUBHEAD 分区起头须升 ≥16")

        let xlSub = try await renderSize("root = Column([Text(\"a\"), Text(\"b\", \"SUBHEAD\")], spacing = \"xl\")")
        XCTAssertEqual(xlSub.height - mSub.height, 8, accuracy: 0.5, "xl(24) 不加码：与升到 16 的 m 差 8")

        let xsPlain = try await renderSize("root = Column([Text(\"a\"), Text(\"b\")], spacing = \"xs\")")
        let mPlain = try await renderSize("root = Column([Text(\"a\"), Text(\"b\")], spacing = \"m\")")
        XCTAssertEqual(mPlain.height - xsPlain.height, 8, accuracy: 0.5, "对照：非分区起头仍按容器间距")

        let cardXs = try await renderSize("root = Card([Text(\"a\"), Text(\"b\", \"SUBHEAD\")], spacing = \"xs\")")
        let cardM = try await renderSize("root = Card([Text(\"a\"), Text(\"b\", \"SUBHEAD\")], spacing = \"m\")")
        XCTAssertEqual(cardXs.height, cardM.height, accuracy: 0.5, "Card 内同样升档")

        let tableXs = try await renderSize(
            "root = Column([Text(\"a\"), Table(columns = [{label: \"k\"}], rows = [[\"v\"]])], spacing = \"xs\")")
        let tableM = try await renderSize(
            "root = Column([Text(\"a\"), Table(columns = [{label: \"k\"}], rows = [[\"v\"]])], spacing = \"m\")")
        XCTAssertEqual(tableXs.height, tableM.height, accuracy: 0.5, "Table 分区起头须升 ≥16")
    }

    // MARK: - 8. 已删除媒体剔除重排（OpenUiMediaComponents：有状态外壳 → 无状态帧 / 网格）

    func testMediaPhaseMapping() {
        XCTAssertEqual(OpenUiAsyncPhoto.phase(localId: nil, resolved: false), .loading, "解析中占位")
        XCTAssertEqual(OpenUiAsyncPhoto.phase(localId: nil, resolved: true), .missing, "解析完成仍无源 → 已删除")
        XCTAssertEqual(OpenUiAsyncPhoto.phase(localId: "asset-1", resolved: true), .ready("asset-1"))
    }

    /// 媒体帧按阶段：解析中同形占位（4:3 → 240）；就绪保留图帧；已删除整件剔除（UIHostingController 对 EmptyView 有 10pt 地板）。
    func testDeletedMediaFrameIsRemovedWhileLoadingKeepsPlaceholder() {
        let loading = size(fitted(OpenUiMediaFrame(phase: .loading, remoteSrc: nil)))
        XCTAssertEqual(loading.height, 240, accuracy: 1, "解析中允许占位")
        let missing = size(fitted(OpenUiMediaFrame(phase: .missing, remoteSrc: nil)))
        XCTAssertLessThan(missing.height, 20, "已删除媒体须剔除、不留灰块：\(missing)")
        let ready = size(fitted(OpenUiMediaFrame(phase: .ready("asset-1"), remoteSrc: nil, loadThumbnail: { _ in nil })))
        XCTAssertEqual(ready.height, 240, accuracy: 1, "解析成功保留图帧")
    }

    func testLocalPhotoLoadResultDistinguishesFailureFromLoading() {
        guard case .failure = OpenUiPhotoLoadResult.afterLoad(nil) else {
            return XCTFail("加载完成仍无图片必须映射为失败，而不是继续加载中")
        }
        guard case .success = OpenUiPhotoLoadResult.afterLoad(UIImage()) else {
            return XCTFail("有效图片必须映射为成功")
        }
    }

    func testPhotoGridDropsDeletedCellsAndReflows() throws {
        let cells = OpenUiGridCellRef.cells(ids: [1, 2, 3, 4], resolved: [1: "a", 2: nil, 3: "c", 4: "d"])
        XCTAssertEqual(cells.map(\.photoId), [1, 3, 4], "已删除的 #2 剔除、存活格保持原序")
        let loadingCells = [1, 2, 3, 4].map { OpenUiGridCellRef(photoId: $0, localId: nil) }
        let before = size(fitted(OpenUiPhotoGridView(cells: loadingCells, columns: 3, ctx: makeContext(), loadThumbnail: { _ in nil })))
        let after = size(fitted(OpenUiPhotoGridView(cells: cells, columns: 3, ctx: makeContext(), loadThumbnail: { _ in nil })))
        XCTAssertEqual(before.width, 320, accuracy: 0.5)
        XCTAssertLessThanOrEqual(after.height, 320 / 3 + 1, "剔除后 3 格一行：\(after.height)")
        XCTAssertGreaterThan(before.height, after.height * 1.8, "解析前 4 格全占位两行（3 + 1）须明显高于一行：\(before.height) vs \(after.height)")
    }

    // MARK: - 9. 表单状态键与标量文本契约

    func testFormStateKeyUsesSharedBindingNamespace() {
        XCTAssertEqual(ouFormStateKey("q"), "$q")
        XCTAssertEqual(ouFormStateKey("$q"), "$q", "重复调用不得叠加 $ 前缀")
    }

    func testPrimitiveTextAcceptsNumberAndBoolean() {
        XCTAssertEqual(ouText(IosOpenUiValNumVal(v: 42)), "42")
        XCTAssertEqual(ouText(IosOpenUiValNumVal(v: 3.5)), "3.5")
        XCTAssertEqual(ouText(IosOpenUiValBoolVal(v: true)), "true")
        XCTAssertEqual(ouText(IosOpenUiValBoolVal(v: false)), "false")
    }

    // MARK: - 10. Html、远程媒体与趋势语义

    func testOpenUiHtmlUsesSharedSanitizer() {
        XCTAssertEqual(ouSanitizedOpenUiHtml("<p>ok</p>"), "<p>ok</p>")
        let externalScript = ouSanitizedOpenUiHtml("<script src='https://evil.invalid/x.js'></script><p>ok</p>")
        XCTAssertEqual(externalScript, "<p>ok</p>")
        XCTAssertNil(ouSanitizedOpenUiHtml("   "))
        XCTAssertNil(ouSanitizedOpenUiHtml(String(repeating: "x", count: 129 * 1024)))
    }

    func testRemoteMediaOnlyAcceptsHttps() {
        XCTAssertEqual(ouSecureRemoteUrl("https://cdn.invalid/a.jpg")?.absoluteString, "https://cdn.invalid/a.jpg")
        XCTAssertNil(ouSecureRemoteUrl("http://cdn.invalid/a.jpg"))
        XCTAssertNil(ouSecureRemoteUrl("file:///tmp/a.jpg"))
        XCTAssertNil(ouSecureRemoteUrl("content://media/1"))
        XCTAssertNil(ouSecureRemoteUrl("not a url"))
    }

    func testMetricTrendUsesSuccessForUpAndErrorForDown() {
        XCTAssertTrue(ouTrendIsSuccess("up"))
        XCTAssertFalse(ouTrendIsSuccess("down"))
    }

    // MARK: - 11. 动作、日期与多选值契约

    func testMultiValueTogglePreservesInsertionOrder() {
        XCTAssertEqual(ouToggleMultiValue("", member: "b"), "b")
        XCTAssertEqual(ouToggleMultiValue("b", member: "a"), "b,a")
        XCTAssertEqual(ouToggleMultiValue("b,a", member: "b"), "a")
        XCTAssertEqual(ouToggleMultiValue("b,a", member: "a"), "b")
    }

    func testLabeledActionFallsBackToAssistantWithTitleContext() {
        let actions = ouLabeledActionsOrDefault([], label: "查看全部", title: "2026年7月")
        XCTAssertEqual(actions.count, 1)
        XCTAssertEqual(actions[0].name, OpenUiContract.Actions.shared.TO_ASSISTANT)
        XCTAssertEqual((actions[0].args.first as? OpenUiValueStr)?.v, "查看全部：2026年7月")
    }

    func testDateRangeAndSliderFallbackSemantics() {
        XCTAssertEqual(ouDateRangeValue(start: "2026-01-01", end: "2026-01-31"), "2026-01-01..2026-01-31")
        let range = ouSafeSliderRange(min: 10, max: 10)
        XCTAssertEqual(range.lowerBound, 10)
        XCTAssertEqual(range.upperBound, 11)
    }

    func testJustifySpacingMatchesCssDistribution() {
        let between = ouAxisSpacing("between", remaining: 90, count: 3, base: 10)
        XCTAssertEqual(between.leading, 0)
        XCTAssertEqual(between.between, 55)
        XCTAssertEqual(between.trailing, 0)
        let around = ouAxisSpacing("around", remaining: 90, count: 3, base: 10)
        XCTAssertEqual(around.leading, 15)
        XCTAssertEqual(around.between, 40)
        XCTAssertEqual(around.trailing, 15)
        let evenly = ouAxisSpacing("evenly", remaining: 90, count: 3, base: 10)
        XCTAssertEqual(evenly.leading, 22.5)
        XCTAssertEqual(evenly.between, 32.5)
        XCTAssertEqual(evenly.trailing, 22.5)
    }

    func testLineChartSplitsSegmentsAtNullWithoutFillingZero() {
        let values: [Double?] = [1, nil, 3, 4, nil, 6]
        let segments = ouLineSegments(values)
        XCTAssertEqual(segments.map(\.count), [1, 2, 1])
        XCTAssertEqual(segments[0][0].index, 0)
        XCTAssertEqual(segments[1].map(\.index), [2, 3])
        XCTAssertEqual(segments[2][0].index, 5)
    }

    func testDynamicTypeKeepsDefaultAndScalesAccessibilitySizes() {
        let baseline = OpenUiTokens.scaledUIFont(size: 20, category: .large).pointSize
        let accessibility = OpenUiTokens.scaledUIFont(
            size: 20, category: .accessibilityExtraExtraExtraLarge).pointSize
        XCTAssertEqual(baseline, 20, accuracy: 0.1)
        XCTAssertGreaterThan(accessibility, baseline)
    }

    func testRightToLeftMirrorsOnlyHorizontalPlacement() {
        XCTAssertEqual(ouMirroredX(10, width: 30, boundsWidth: 200, rightToLeft: false), 10)
        XCTAssertEqual(ouMirroredX(10, width: 30, boundsWidth: 200, rightToLeft: true), 160)
        XCTAssertEqual(ouMirroredX(0, width: 0, boundsWidth: 200, rightToLeft: true), 200)
    }

    func testChartSummaryAndSelectionAccessibility() {
        let values: [Double?] = [12, 3.5]
        XCTAssertEqual(ouChartSummary(title: "按月新增", labels: ["1月", "2月"], values: values), "按月新增, 1月 12, 2月 3.5")
        XCTAssertEqual(ouChartSummary(title: nil, labels: [], values: []), "")
        XCTAssertEqual(ouSelectionTraits(true), .isSelected)
        XCTAssertEqual(ouSelectionTraits(false), [])
        XCTAssertTrue(ouNumberText(3.5, locale: Locale(identifier: "fr_FR")).contains(","))
    }
}

/// 卡内上下文探针：读到 openUiInCard 时宽 100，否则 10。
private struct OpenUiInCardProbe: View {
    @Environment(\.openUiInCard) private var inCard

    var body: some View {
        Color.red.frame(width: inCard ? 100 : 10, height: 10)
    }

    /// 与 DesignTokens.swift `Color(hex:)` 同构的 sRGB 构造（该扩展为 private，测试内自持一份）。
    private func srgb(_ r: UInt32, _ g: UInt32, _ b: UInt32) -> Color {
        Color(.sRGB, red: Double(r) / 255, green: Double(g) / 255, blue: Double(b) / 255, opacity: 1)
    }
}
