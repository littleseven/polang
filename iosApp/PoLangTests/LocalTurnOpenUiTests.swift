import XCTest
import SharedKit
@testable import PoLang

final class LocalTurnOpenUiTests: XCTestCase {
    func testFinalPartsProjectsProgramToPersistedCardAfterExistingParts() {
        let program = "// summary: 相册盘点\nroot = Markdown(\"共 42 张照片\")"

        let parts = LocalTurnOpenUiProjection.finalParts(
            summary: program, enabled: true, existingParts: [])

        let card = parts?.first as? MessagePartOpenUiCard
        XCTAssertEqual(card?.program, program)
        XCTAssertEqual(card?.fallbackSummary, "相册盘点")
        XCTAssertEqual(card?.langVersion?.int32Value, OpenUiContract.shared.LANG_VERSION)

        // 开关关闭 / 纯文本回答 → 保持旧文本通路（不产卡）
        XCTAssertNil(LocalTurnOpenUiProjection.finalParts(
            summary: "root = Markdown(\"hello\")", enabled: false, existingParts: []))
        XCTAssertNil(LocalTurnOpenUiProjection.finalParts(
            summary: "只是普通回答", enabled: true, existingParts: []))

        // reasoning / source 部件在前，卡追加在末尾
        let reasoning = MessagePartReasoning(partId: "r1", text: "思考", state: .done)
        let source = MessagePartSourceUrl(
            partId: "s1", sourceId: "source-1", url: "https://example.com", title: "Example")
        let withExisting = LocalTurnOpenUiProjection.finalParts(
            summary: "root = Markdown(\"answer\")",
            enabled: true,
            existingParts: [reasoning, source])
        XCTAssertEqual(withExisting?.map(\.partId), ["r1", "s1", "p0"])
        XCTAssertTrue(withExisting?.last is MessagePartOpenUiCard)
    }

    func testProgramPrefixDrivesOnlyEnabledStreamingPreview() {
        XCTAssertTrue(LocalTurnOpenUiProjection.shouldPreview(
            text: "// summary: 统计\nroot = Card([", enabled: true))
        XCTAssertFalse(LocalTurnOpenUiProjection.shouldPreview(
            text: "// summary: 统计\nroot = Card([", enabled: false))
        XCTAssertFalse(LocalTurnOpenUiProjection.shouldPreview(
            text: "普通正文", enabled: true))
    }

    func testLocalMetricsMapToVisiblePerformanceRow() {
        let performance = LocalTurnOpenUiProjection.performance(
            metrics: StreamMetrics(latencyMs: 2000, promptTokens: 100, completionTokens: 50))

        XCTAssertEqual(performance?.promptLen, 100)
        XCTAssertEqual(performance?.decodeLen, 50)
        XCTAssertEqual(performance?.decodeTimeMs, 2000)
        XCTAssertEqual(performance?.decodeSpeed ?? 0, 25, accuracy: 0.001)

        // token 数缺失 → 不展示性能行
        XCTAssertNil(LocalTurnOpenUiProjection.performance(
            metrics: StreamMetrics(latencyMs: 2000, promptTokens: nil, completionTokens: nil)))
    }
}
