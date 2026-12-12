import XCTest
@testable import PoLang

/// 验证下载管理器对未知/缺失模型的查询语义（不依赖网络）。
@MainActor
final class ModelDownloadStateTest: XCTestCase {

    func testUnknownModelQueriesAreSafe() {
        let mgr = ModelDownloadManager.shared
        mgr.refreshStates()

        // 不存在的模型：未下载；cancel 不崩且不产生状态
        XCTAssertFalse(mgr.isModelDownloaded("nonexistent-model-id"))
        mgr.cancel("nonexistent-model-id")
        XCTAssertNil(mgr.downloadStates["nonexistent-model-id"])
        // 目录内每个模型都可查询下载态与已下载列表，不崩
        for entry in ModelCatalog.shared.models {
            _ = mgr.isModelDownloaded(entry.id)
        }
        _ = mgr.downloadedModelIds
    }
}
