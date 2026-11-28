import SharedKit
import SwiftUI
import XCTest
@testable import PoLang

/// FollowupBar 渲染注册 smoke（2026-11-28 追问选项重设计，spec §5「iOS：PoLangUnitTests 对等加渲染注册断言」）：
/// 1. shared 解析 FollowupBar 程序经 Swift 镜像可达：root = FollowupBar，items = 3 个 Button（label + @ToAssistant）；
/// 2. 渲染入口 OpenUiNodeRenderer 命中 `case "FollowupBar"`：3 行全宽列表的布局高度须远超未知组件占位
///    （case 缺失时落 default 占位块，仅约 1 行高）；
/// 3. 选项行模型对齐 Android OpenUiContentFollowupBar：action 缺省合成 @ToAssistant(label)、无 label 子项丢弃。
/// 注：Intel 开发机模拟器 link 不过（MNN.framework 仅 arm64-device），本用例随 PoLangUnitTests 走真机。
@MainActor
final class OpenUiFollowupBarRenderTest: XCTestCase {

    private static let goldenProgram =
        "root = FollowupBar([Button(\"挑最佳镜头\", @ToAssistant(\"从上周的照片里挑出最佳镜头\")), " +
        "Button(\"按场景分组\", @ToAssistant(\"把上周的照片按场景分组\")), " +
        "Button(\"找出废片\", @ToAssistant(\"找出上周照片里可以删掉的废片\"))])"

    private static let goldenLabels = ["挑最佳镜头", "按场景分组", "找出废片"]

    /// 流式预览工厂即 OpenUiSession.prepare() 会话口径（空 resolver 不取数），与 shared 侧
    /// OpenUiLibraryFollowupBarTest 同一解析入口；解析失败返 nil → 本处 unwrap 直接判失败。
    private func parseRoot(_ program: String) async throws -> IosOpenUiNodeMirror {
        let snapshot = try await IosOpenUiPreviewFactory.shared.preparePreview(program: program)
        let ready = try XCTUnwrap(snapshot as? IosOpenUiCardSnapshotReady, "FollowupBar 程序应解析出 Ready 快照")
        return ready.root
    }

    private func makeContext(onAction: @escaping ([OpenUiAction]) -> Void = { _ in }) -> OpenUiRenderContext {
        OpenUiRenderContext(
            state: OpenUiStateBag(entries: []),
            onAction: onAction,
            onPhotoTap: { _ in },
            resolvePhoto: { _ in nil })
    }

    // MARK: 1. 解析 → Swift 镜像

    func testGoldenProgramParsesIntoThreeButtonItems() async throws {
        let root = try await parseRoot(Self.goldenProgram)
        XCTAssertEqual(root.type, "FollowupBar")
        let buttons = ouItems(OpenUiPropsBag(node: root).raw("items")).compactMap { $0 as? IosOpenUiValNodeVal }
        XCTAssertEqual(buttons.map { $0.node.type }, ["Button", "Button", "Button"])
        let buttonProps = buttons.map { OpenUiPropsBag(node: $0.node) }
        XCTAssertEqual(buttonProps.map { ouText($0.raw("label")) }, Self.goldenLabels.map(Optional.init))
        for props in buttonProps {
            let actions = ouActions(props.raw("action"))
            XCTAssertEqual(actions.count, 1, "每个选项恰一个 @ToAssistant 动作")
            XCTAssertEqual(actions.first?.name, OpenUiContract.Actions.shared.TO_ASSISTANT)
        }
    }

    // MARK: 2. 渲染注册（case 分支命中）

    /// 经通用入口渲染：宽 = 约束宽（每条全宽 fill），高 ≫ 未知组件占位
    /// （3 行 ≈ 3×(12+17+12) + 2×8 ≈ 139；占位块 ~44，占位提示串本地化折行时 ~59）。
    /// 主断言取绝对下界 110（与 locale 无关）；占位 A/B 比值仅作辅助——占位提示串
    /// （openui.unknown_component_hint）在 FR/ES 等语言下折行会抬高占位高度，单靠比值会假红（review Minor #4）。
    func testRendererHitsFollowupBarBranchWithThreeFullWidthRows() async throws {
        let root = try await parseRoot(Self.goldenProgram)
        let proposal = CGSize(width: 320, height: 10_000)
        let size = UIHostingController(rootView: OpenUiNodeRenderer(node: root, ctx: makeContext()))
            .sizeThatFits(in: proposal)
        XCTAssertEqual(size.width, proposal.width, accuracy: 0.5, "每条选项须全宽 fill（spec §2）")
        XCTAssertGreaterThan(size.height, 110,
                             "FollowupBar 分支未命中或行高/padding 偏离 spec §2（14/12、gap 8）：3 行应 ≥ 3×~41，实际 \(size.height)")
        let placeholder = UIHostingController(rootView: OpenUiUnknownComponentPlaceholder(typeName: "FollowupBar"))
            .sizeThatFits(in: proposal)
        // 辅助断言：case 缺失时 size == 占位（比值 1.0）；真实 3 行条在任何语言下 ≥ 2.3（阈值取 2.0 留余量）
        XCTAssertGreaterThan(size.height, placeholder.height * 2.0,
                             "（辅助）FollowupBar 分支未命中：\(size) vs 占位 \(placeholder)")
        XCTAssertLessThan(size.height, 200, "3 行选项条高度应在 ~139 量级，实际 \(size.height)")
    }

    // MARK: 3. 选项行模型（label + action 提取 / 兜底）

    func testItemModelKeepsExplicitActionAndSynthesizesToAssistantWhenMissing() async throws {
        let root = try await parseRoot(
            "root = FollowupBar([Button(\"只有标签\"), Button(\"带动作\", @ToAssistant(\"选项全文\")), Divider()])")
        let items = OpenUiFollowupBarComponent.items(in: root)
        // Divider 无 label → 丢弃（Android `?: return@forEach` 同口径）
        XCTAssertEqual(items.map { $0.label }, ["只有标签", "带动作"])
        XCTAssertEqual(items.map { $0.actions.map { $0.name } },
                       [[OpenUiContract.Actions.shared.TO_ASSISTANT], [OpenUiContract.Actions.shared.TO_ASSISTANT]])
        // action 缺省 → 合成 @ToAssistant(label)；显式 action 原样保留（不被 label 覆盖）
        XCTAssertEqual((items[0].actions.first?.args.first as? OpenUiValueStr)?.v, "只有标签")
        XCTAssertEqual((items[1].actions.first?.args.first as? OpenUiValueStr)?.v, "选项全文")
    }

    func testItemModelCapsAtFiftyItems() async throws {
        let items = (1...60).map { "Button(\"选项\($0)\", @ToAssistant(\"全文\($0)\"))" }.joined(separator: ", ")
        let root = try await parseRoot("root = FollowupBar([\(items)])")
        XCTAssertEqual(OpenUiFollowupBarComponent.items(in: root).count, 50,
                       "端侧唯一上界须对齐 Android MAX_CONTENT_ITEMS（validator 拦 >3，$ref 语句引用路径静态不可判）")
    }
}
