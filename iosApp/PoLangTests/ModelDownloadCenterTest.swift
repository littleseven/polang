import XCTest
@testable import PoLang

/// 端侧模型下载中心：目录加载与分类（catalog JSON 回归）。
/// 下载落盘/进度/完整性由 ModelDownloadIntegrationTest 与 ModelDownloadIntegrityTest 覆盖。
@MainActor
final class ModelDownloadCenterTest: XCTestCase {

    func testCatalogLoadsTiersCategoriesAndRepoPaths() {
        let catalog = ModelCatalog.shared
        XCTAssertGreaterThanOrEqual(catalog.models.count, 16, "Should load all 16 models from JSON")
        for id in ["qwen3_vl_2b", "face-det-retina500m-mnn", "florence2_base"] {
            XCTAssertNotNil(catalog.model(byId: id), "缺模型 \(id)")
        }

        // Tier：Must-have / Recommended / Optional
        for id in ["face-det-retina500m-mnn", "florence2_base", "mobileclip-onnx"] {
            XCTAssertTrue(catalog.model(byId: id)!.isRequired, "\(id) 应为 must-have")
        }
        XCTAssertTrue(catalog.model(byId: "sherpa-onnx-zipformer-zh-en")!.isRecommended)
        XCTAssertTrue(catalog.model(byId: "modnet-onnx")!.isRecommended)
        let qwen = catalog.model(byId: "qwen3_vl_2b")!
        XCTAssertFalse(qwen.isRequired)
        XCTAssertFalse(qwen.isRecommended)

        // 分类 Tab 分组：Must-have tab 含 required 模型
        let groups = catalog.groupedByCategory()
        XCTAssertFalse(groups.isEmpty, "Should have at least one category")
        let mustHave = groups.first { $0.0 == ModelCategory.mustHave }
        XCTAssertNotNil(mustHave)
        XCTAssertGreaterThanOrEqual(mustHave!.1.count, 1)

        // ModelScope 仓库路径
        XCTAssertEqual(qwen.modelScopeRepo, "MNN/Qwen3-VL-2B-Instruct-MNN")
        XCTAssertEqual(catalog.model(byId: "face-det-retina500m-mnn")!.modelScopeRepo,
                       "budaoshou/InsightFace-Det500M-MNN")
    }
}
