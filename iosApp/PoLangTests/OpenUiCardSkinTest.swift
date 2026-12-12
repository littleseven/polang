import SharedKit
import SwiftUI
import XCTest
@testable import PoLang

/// OpenUI v14/v16 卡内皮肤跟随 + 已删除媒体剔除重排 + 安全/布局/无障碍契约。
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

    private func measuredCardPadding() async throws -> CGFloat {
        let bare = try await renderSize("root = Text(\"x\")")
        let card = try await renderSize("root = Card([Text(\"x\")])")
        return card.height - bare.height
    }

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

    // MARK: - 1. 卡内字阶与上下文

    func testCardTypographyAndScopeRules() {
        XCTAssertEqual(OpenUiTokens.captionScale(inCard: false), OpenUiTypeScale(size: 12, lineHeight: 18))
        XCTAssertEqual(OpenUiTokens.captionScale(inCard: true), OpenUiTypeScale(size: 12, lineHeight: 18))
        XCTAssertTrue(OpenUiTokens.isSecondaryCaption(role: "CAPTION", colorRole: nil))
        XCTAssertTrue(OpenUiTokens.isSecondaryCaption(role: "CAPTION", colorRole: "ON_SURFACE"))
        XCTAssertFalse(OpenUiTokens.isSecondaryCaption(role: "CAPTION", colorRole: "SURFACE"))
        XCTAssertFalse(OpenUiTokens.isSecondaryCaption(role: "CAPTION", colorRole: "PRIMARY"))
        XCTAssertFalse(OpenUiTokens.isSecondaryCaption(role: "BODY", colorRole: nil))
        XCTAssertFalse(OpenUiTokens.isSecondaryCaption(role: "SUBHEAD", colorRole: nil))

        XCTAssertEqual(OpenUiTokens.markdownScale(inCard: false), OpenUiTypeScale(size: 16, lineHeight: 24))
        XCTAssertEqual(OpenUiTokens.markdownScale(inCard: true), OpenUiTypeScale(size: 14, lineHeight: 22))

        XCTAssertEqual(size(OpenUiInCardProbe()).width, 10, accuracy: 0.5)
        XCTAssertEqual(size(OpenUiInCardScope { OpenUiInCardProbe() }).width, 100, accuracy: 0.5)
        XCTAssertEqual(size(OpenUiInCardScope { OpenUiInCardScope(inCard: false) { OpenUiInCardProbe() } }).width,
                       10, accuracy: 0.5)
    }

    func testCardLayoutAndInCardRendering() async throws {
        let bare = try await renderSize("root = Text(\"x\")")
        let card = try await renderSize("root = Card([Text(\"x\")])")
        XCTAssertEqual(card.width, 320, accuracy: 0.5)
        XCTAssertEqual(card.height - bare.height, 32, accuracy: 0.5)

        let cardPad = try await measuredCardPadding()
        let inCard = try await renderSize("root = Card([Text(\"说明\", \"CAPTION\")])")
        let outCard = try await renderSize("root = Text(\"说明\", \"CAPTION\")")
        XCTAssertEqual(inCard.height - cardPad, outCard.height, accuracy: 0.5)

        let explicitIn = try await renderSize("root = Card([Text(\"说明\", \"CAPTION\", colorRole = \"PRIMARY\")])")
        let explicitOut = try await renderSize("root = Text(\"说明\", \"CAPTION\", colorRole = \"PRIMARY\")")
        XCTAssertEqual(explicitIn.height - cardPad, explicitOut.height, accuracy: 0.5)
        XCTAssertEqual(explicitOut.height, outCard.height, accuracy: 0.5)

        let mdIn = try await renderSize("root = Card([Markdown(\"Hello **world**\")])")
        let mdOut = try await renderSize("root = Markdown(\"Hello **world**\")")
        XCTAssertGreaterThanOrEqual(mdOut.height - (mdIn.height - cardPad), 1.0)

        let modalPlain = try await renderSize("root = Card([Modal(\"m\", true, [Text(\"x\", \"CAPTION\")])])")
        let modalExplicit = try await renderSize("root = Card([Modal(\"m\", true, [Text(\"x\", \"CAPTION\", colorRole = \"SURFACE\")])])")
        XCTAssertEqual(modalPlain.height, modalExplicit.height, accuracy: 0.5)
    }

    // MARK: - 2. StatRow / Callout / Progress 渲染

    func testStatCalloutAndProgressRendering() async throws {
        let row = try await renderSize(
            "root = StatRow([{value: \"7,888\", label: \"照片\"}, {value: \"260\", label: \"视频\"}, {value: \"564\", label: \"人物\"}])")
        XCTAssertEqual(row.width, 320, accuracy: 0.5)
        let tileInk = inkHeight(try XCTUnwrap(renderPixels(OpenUiStatTile(value: "7,888", label: nil))))
        let ink28 = inkHeight(try XCTUnwrap(renderPixels(Text("7,888").font(.system(size: 28, weight: .bold).monospacedDigit()))))
        let ink32 = inkHeight(try XCTUnwrap(renderPixels(Text("7,888").font(.system(size: 32, weight: .bold).monospacedDigit()))))
        XCTAssertGreaterThan(abs(ink32 - ink28), 1.5)
        XCTAssertEqual(tileInk, ink28, accuracy: 1.0)

        let twoItems = try await parseRoot(
            "root = StatRow([{value: \"7,888\", label: \"照片\"}, {value: \"260\", label: \"视频\"}])")
        let image = try XCTUnwrap(renderPixels(OpenUiNodeRenderer(node: twoItems, ctx: makeContext())))
        XCTAssertGreaterThan(alpha(at: 160, image.height / 2, in: image), 0.5)
        XCTAssertLessThan(alpha(at: 160, image.height - 3, in: image), 0.1)

        let item = try await renderSize("root = StatItem(\"7,888\", \"照片\")")
        let singleRow = try await renderSize("root = StatRow([{value: \"7,888\", label: \"照片\"}])")
        XCTAssertEqual(item.width, 320, accuracy: 0.5)
        XCTAssertEqual(item.height, singleRow.height, accuracy: 0.5)

        let callout = try await renderSize(
            "root = Callout(\"约 33%。跑一次内容标签扫描后，搜索和分类会更准。\", \"还有 2,717 张没打标签\", \"WARNING\")")
        let textCallout = try await renderSize(
            "root = TextCallout(\"还有 2,717 张没打标签\", \"约 33%。跑一次内容标签扫描后，搜索和分类会更准。\", \"warning\")")
        XCTAssertEqual(callout.width, 320, accuracy: 0.5)
        XCTAssertEqual(callout.height, textCallout.height, accuracy: 0.5)

        let withTitle = try await renderSize("root = Callout(\"正文内容\", \"标题\", \"INFO\")")
        let body12 = textSize("正文内容", size: 12).height
        XCTAssertEqual(withTitle.height, OpenUiTokens.calloutIconSize + OpenUiTokens.calloutBodyGap + body12 + 24, accuracy: 0.6)
        let noTitle = try await renderSize("root = Callout(\"正文内容\", tone = \"INFO\")")
        XCTAssertEqual(noTitle.height, OpenUiTokens.calloutIconSize + 24, accuracy: 0.6)
        let empty = try await renderSize("root = Callout(\"\", tone = \"NEUTRAL\")")
        XCTAssertEqual(empty.height, 0, accuracy: 0.01)
        XCTAssertEqual(empty.width, 0, accuracy: 0.01)

        let normal = try await renderSize("root = Progress(66)")
        XCTAssertEqual(normal.height, 6, accuracy: 0.5, "Progress 轨道须 6pt（原 4pt）")
        XCTAssertEqual(normal.width, 320, accuracy: 0.5)
        // value 渲染期截断 0..100：越界不改变轨道尺寸
        for value in ["150", "-5"] {
            let clamped = try await renderSize("root = Progress(\(value))")
            XCTAssertEqual(clamped.height, 6, accuracy: 0.5)
        }
    }

    // MARK: - 3. BarChart 布局与标签规则

    private static func buckets(_ n: Int, label: (Int) -> String = { "\($0 + 1)月" }) -> String {
        (0..<n).map { "{label: \"\(label($0))\", count: \(20 + ($0 * 7) % 90)}" }.joined(separator: ", ")
    }

    func testBarChartLayoutAndLabelRules() async throws {
        let three = try await renderSize("root = BarChart(\"按月新增\", buckets = [\(Self.buckets(3))])")
        let twelve = try await renderSize("root = BarChart(\"按月新增\", buckets = [\(Self.buckets(12))])")
        let longLabels = try await renderSize(
            "root = BarChart(\"按月新增\", buckets = [\(Self.buckets(14) { "2026年\($0 + 1)月份" })])")
        XCTAssertEqual(three.width, 320, accuracy: 0.5)
        XCTAssertEqual(twelve.height, three.height, accuracy: 0.5)
        XCTAssertEqual(longLabels.height, three.height, accuracy: 0.5)
        XCTAssertGreaterThanOrEqual(three.height, OpenUiTokens.barPlotHeight + OpenUiTokens.barLabelHeight)
        XCTAssertLessThan(three.height, OpenUiTokens.barPlotHeight + OpenUiTokens.barLabelHeight + 30)

        let labels = ["1月", "2月", "3月"]
        XCTAssertFalse(OpenUiTokens.hasBarChartSelection(selected: nil, labels: labels))
        XCTAssertFalse(OpenUiTokens.hasBarChartSelection(selected: "", labels: labels))
        XCTAssertFalse(OpenUiTokens.hasBarChartSelection(selected: "12月", labels: labels))
        XCTAssertTrue(OpenUiTokens.hasBarChartSelection(selected: "2月", labels: labels))

        for (count, expected) in [(0, 1), (1, 1), (8, 1), (12, 1), (13, 2), (14, 2), (16, 2), (17, 3), (20, 3), (100, 13)] {
            XCTAssertEqual(OpenUiTokens.barChartLabelInterval(count: count), expected)
        }

        XCTAssertEqual(OpenUiTokens.barChartVisibleLabelIndices(count: 3, interval: 1, selectedIndex: nil), [0, 1, 2])
        XCTAssertEqual(OpenUiTokens.barChartVisibleLabelIndices(count: 14, interval: 2, selectedIndex: nil), [0, 2, 4, 6, 8, 10, 12, 13])
        XCTAssertEqual(OpenUiTokens.barChartVisibleLabelIndices(count: 14, interval: 2, selectedIndex: 5), [0, 2, 4, 5, 6, 8, 10, 12, 13])
        XCTAssertEqual(OpenUiTokens.barChartVisibleLabelIndices(count: 0, interval: 1, selectedIndex: nil), [])

        XCTAssertEqual(OpenUiTokens.barChartEffectiveLabelInterval(count: 12, slotWidth: 68), 1)
        XCTAssertEqual(OpenUiTokens.barChartEffectiveLabelInterval(count: 12, slotWidth: 27), 3)
        XCTAssertEqual(OpenUiTokens.barChartEffectiveLabelInterval(count: 14, slotWidth: 68), 2)
        XCTAssertEqual(OpenUiTokens.barChartEffectiveLabelInterval(count: 14, slotWidth: 30), 3)
        XCTAssertEqual(OpenUiTokens.barChartEffectiveLabelInterval(count: 3, slotWidth: 100), 1)
        XCTAssertEqual(OpenUiTokens.barChartEffectiveLabelInterval(count: 14, slotWidth: 0), 2)

        XCTAssertEqual(OpenUiTokens.barChartLabelEdgeInset(centerX: 13.5, labelWidth: 68, chartWidth: 325), 20.5, accuracy: 0.001)
        XCTAssertEqual(OpenUiTokens.barChartLabelEdgeInset(centerX: 311.5, labelWidth: 68, chartWidth: 325), -20.5, accuracy: 0.001)
        XCTAssertEqual(OpenUiTokens.barChartLabelEdgeInset(centerX: 162.5, labelWidth: 68, chartWidth: 325), 0, accuracy: 0.001)
        XCTAssertEqual(OpenUiTokens.barChartLabelEdgeInset(centerX: 34, labelWidth: 68, chartWidth: 325), 0, accuracy: 0.001)
        XCTAssertEqual(OpenUiTokens.barChartLabelEdgeInset(centerX: 0, labelWidth: 68, chartWidth: 325), 34, accuracy: 0.001)
    }

    // MARK: - 4. 分区起头升档

    func testSectionStartAndGapRules() async throws {
        XCTAssertTrue(OpenUiTokens.isSectionStart(type: "Text", role: "SUBHEAD"))
        XCTAssertFalse(OpenUiTokens.isSectionStart(type: "Text", role: "BODY"))
        XCTAssertFalse(OpenUiTokens.isSectionStart(type: "Text", role: nil))
        XCTAssertFalse(OpenUiTokens.isSectionStart(type: "Text", role: "HEADLINE"))
        for chart in ["BarChart", "PieChart", "LineChart", "AreaChart", "HorizontalBarChart",
                      "RadarChart", "RadialChart", "SingleStackedBarChart", "ScatterChart", "ChartGrid", "Table"] {
            XCTAssertTrue(OpenUiTokens.isSectionStart(type: chart, role: nil))
        }
        for nonStart in ["CardHeader", "Progress", "Callout", "Row"] {
            XCTAssertFalse(OpenUiTokens.isSectionStart(type: nonStart, role: nil))
        }

        for (base, expectedGap) in [(0, 16), (4, 16), (12, 16), (16, 16), (24, 24)] {
            XCTAssertEqual(OpenUiTokens.sectionGap(base: CGFloat(base)), CGFloat(expectedGap))
        }
        XCTAssertEqual(OpenUiTokens.sectionTopPadding(base: 4), 12)
        XCTAssertEqual(OpenUiTokens.sectionTopPadding(base: 12), 4)
        XCTAssertEqual(OpenUiTokens.sectionTopPadding(base: 24), 0)

        let chart = "BarChart(\"t\", buckets = [{label: \"a\", count: 1}])"
        let xsChart = try await renderSize("root = Column([Text(\"a\"), \(chart)], spacing = \"xs\")")
        let mChart = try await renderSize("root = Column([Text(\"a\"), \(chart)], spacing = \"m\")")
        XCTAssertEqual(xsChart.height, mChart.height, accuracy: 0.5)

        let xsSub = try await renderSize("root = Column([Text(\"a\"), Text(\"b\", \"SUBHEAD\")], spacing = \"xs\")")
        let mSub = try await renderSize("root = Column([Text(\"a\"), Text(\"b\", \"SUBHEAD\")], spacing = \"m\")")
        let xlSub = try await renderSize("root = Column([Text(\"a\"), Text(\"b\", \"SUBHEAD\")], spacing = \"xl\")")
        XCTAssertEqual(xsSub.height, mSub.height, accuracy: 0.5)
        XCTAssertEqual(xlSub.height - mSub.height, 8, accuracy: 0.5)

        let xsPlain = try await renderSize("root = Column([Text(\"a\"), Text(\"b\")], spacing = \"xs\")")
        let mPlain = try await renderSize("root = Column([Text(\"a\"), Text(\"b\")], spacing = \"m\")")
        XCTAssertEqual(mPlain.height - xsPlain.height, 8, accuracy: 0.5)

        let cardXs = try await renderSize("root = Card([Text(\"a\"), Text(\"b\", \"SUBHEAD\")], spacing = \"xs\")")
        let cardM = try await renderSize("root = Card([Text(\"a\"), Text(\"b\", \"SUBHEAD\")], spacing = \"m\")")
        XCTAssertEqual(cardXs.height, cardM.height, accuracy: 0.5)

        let tableXs = try await renderSize("root = Column([Text(\"a\"), Table(columns = [{label: \"k\"}], rows = [[\"v\"]])], spacing = \"xs\")")
        let tableM = try await renderSize("root = Column([Text(\"a\"), Table(columns = [{label: \"k\"}], rows = [[\"v\"]])], spacing = \"m\")")
        XCTAssertEqual(tableXs.height, tableM.height, accuracy: 0.5)
    }

    // MARK: - 5. 已删除媒体剔除重排

    func testDeletedMediaAndPhotoGridReflow() {
        XCTAssertEqual(OpenUiAsyncPhoto.phase(localId: nil, resolved: false), .loading)
        XCTAssertEqual(OpenUiAsyncPhoto.phase(localId: nil, resolved: true), .missing)
        XCTAssertEqual(OpenUiAsyncPhoto.phase(localId: "asset-1", resolved: true), .ready("asset-1"))

        XCTAssertEqual(size(fitted(OpenUiMediaFrame(phase: .loading, remoteSrc: nil))).height, 240, accuracy: 1)
        XCTAssertLessThan(size(fitted(OpenUiMediaFrame(phase: .missing, remoteSrc: nil))).height, 20)
        XCTAssertEqual(size(fitted(OpenUiMediaFrame(phase: .ready("asset-1"), remoteSrc: nil, loadThumbnail: { _ in nil }))).height, 240, accuracy: 1)

        guard case .failure = OpenUiPhotoLoadResult.afterLoad(nil),
              case .success = OpenUiPhotoLoadResult.afterLoad(UIImage()) else {
            return XCTFail("OpenUiPhotoLoadResult 映射不符合预期")
        }

        let cells = OpenUiGridCellRef.cells(ids: [1, 2, 3, 4], resolved: [1: "a", 2: nil, 3: "c", 4: "d"])
        XCTAssertEqual(cells.map(\.photoId), [1, 3, 4])
        let loadingCells = [1, 2, 3, 4].map { OpenUiGridCellRef(photoId: $0, localId: nil) }
        let before = size(fitted(OpenUiPhotoGridView(cells: loadingCells, columns: 3, ctx: makeContext(), loadThumbnail: { _ in nil })))
        let after = size(fitted(OpenUiPhotoGridView(cells: cells, columns: 3, ctx: makeContext(), loadThumbnail: { _ in nil })))
        XCTAssertEqual(before.width, 320, accuracy: 0.5)
        XCTAssertLessThanOrEqual(after.height, 320 / 3 + 1)
        XCTAssertGreaterThan(before.height, after.height * 1.8)
    }

    // MARK: - 6. 安全边界：HTML 消毒与远程媒体 HTTPS

    func testHtmlSanitizerAndRemoteMediaHttpsOnly() {
        XCTAssertEqual(ouSanitizedOpenUiHtml("<p>ok</p>"), "<p>ok</p>")
        XCTAssertEqual(ouSanitizedOpenUiHtml("<script src='https://evil.invalid/x.js'></script><p>ok</p>"), "<p>ok</p>")
        XCTAssertNil(ouSanitizedOpenUiHtml("   "))
        XCTAssertNil(ouSanitizedOpenUiHtml(String(repeating: "x", count: 129 * 1024)))

        XCTAssertEqual(ouSecureRemoteUrl("https://cdn.invalid/a.jpg")?.absoluteString, "https://cdn.invalid/a.jpg")
        for rejected in ["http://cdn.invalid/a.jpg", "file:///tmp/a.jpg", "content://media/1", "not a url"] {
            XCTAssertNil(ouSecureRemoteUrl(rejected), "应拒绝非 https URL: \(rejected)")
        }
    }

    // MARK: - 7. 表单、动作、布局与无障碍契约

    func testFormActionsLayoutAndAccessibilityContracts() {
        XCTAssertEqual(ouFormStateKey("q"), "$q")
        XCTAssertEqual(ouFormStateKey("$q"), "$q")
        XCTAssertEqual(ouText(IosOpenUiValNumVal(v: 42)), "42")
        XCTAssertEqual(ouText(IosOpenUiValNumVal(v: 3.5)), "3.5")
        XCTAssertEqual(ouText(IosOpenUiValBoolVal(v: true)), "true")
        XCTAssertEqual(ouText(IosOpenUiValBoolVal(v: false)), "false")
        XCTAssertTrue(ouTrendIsSuccess("up"))
        XCTAssertFalse(ouTrendIsSuccess("down"))

        XCTAssertEqual(ouToggleMultiValue("", member: "b"), "b")
        XCTAssertEqual(ouToggleMultiValue("b", member: "a"), "b,a")
        XCTAssertEqual(ouToggleMultiValue("b,a", member: "b"), "a")
        XCTAssertEqual(ouToggleMultiValue("b,a", member: "a"), "b")

        let actions = ouLabeledActionsOrDefault([], label: "查看全部", title: "2026年7月")
        XCTAssertEqual(actions.count, 1)
        XCTAssertEqual(actions[0].name, OpenUiContract.Actions.shared.TO_ASSISTANT)
        XCTAssertEqual((actions[0].args.first as? OpenUiValueStr)?.v, "查看全部：2026年7月")

        XCTAssertEqual(ouDateRangeValue(start: "2026-01-01", end: "2026-01-31"), "2026-01-01..2026-01-31")
        let range = ouSafeSliderRange(min: 10, max: 10)
        XCTAssertEqual(range.lowerBound, 10)
        XCTAssertEqual(range.upperBound, 11)

        let between = ouAxisSpacing("between", remaining: 90, count: 3, base: 10)
        XCTAssertEqual([between.leading, between.between, between.trailing], [0, 55, 0])
        let around = ouAxisSpacing("around", remaining: 90, count: 3, base: 10)
        XCTAssertEqual([around.leading, around.between, around.trailing], [15, 40, 15])
        let evenly = ouAxisSpacing("evenly", remaining: 90, count: 3, base: 10)
        XCTAssertEqual([evenly.leading, evenly.between, evenly.trailing], [22.5, 32.5, 22.5])

        let segments = ouLineSegments([1, nil, 3, 4, nil, 6])
        XCTAssertEqual(segments.map(\.count), [1, 2, 1])
        XCTAssertEqual(segments[0][0].index, 0)
        XCTAssertEqual(segments[1].map(\.index), [2, 3])
        XCTAssertEqual(segments[2][0].index, 5)

        let baseline = OpenUiTokens.scaledUIFont(size: 20, category: .large).pointSize
        let accessibility = OpenUiTokens.scaledUIFont(size: 20, category: .accessibilityExtraExtraExtraLarge).pointSize
        XCTAssertEqual(baseline, 20, accuracy: 0.1)
        XCTAssertGreaterThan(accessibility, baseline)

        XCTAssertEqual(ouMirroredX(10, width: 30, boundsWidth: 200, rightToLeft: false), 10)
        XCTAssertEqual(ouMirroredX(10, width: 30, boundsWidth: 200, rightToLeft: true), 160)
        XCTAssertEqual(ouMirroredX(0, width: 0, boundsWidth: 200, rightToLeft: true), 200)

        XCTAssertEqual(ouChartSummary(title: "按月新增", labels: ["1月", "2月"], values: [12, 3.5]), "按月新增, 1月 12, 2月 3.5")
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
}
