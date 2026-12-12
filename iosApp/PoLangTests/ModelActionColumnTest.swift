import XCTest
@testable import PoLang

/// 验证模型中心 actionColumn 渲染依赖的图标映射。
@MainActor
final class ModelActionColumnTest: XCTestCase {

    /// 验证 MaterialIconMap 包含所有模型中心用到的图标
    func testAllModelCenterIconsMapped() {
        let requiredIcons = ["check", "delete", "download", "pause", "play_arrow", "close"]
        for icon in requiredIcons {
            let mapped = MaterialIconMap.map[icon]
            XCTAssertNotNil(mapped, "Icon '\(icon)' must be in MaterialIconMap")
        }
    }
}
