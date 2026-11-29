import XCTest
@testable import PoLang

@MainActor
final class ModelDownloadBridgeTests: XCTestCase {
    func testRequiredBridgeCreatesRealDownloadTasks() throws {
        let manager = ModelDownloadManager.shared
        let missing = manager.missingRequiredModels
        guard !missing.isEmpty else {
            throw XCTSkip("All required models are already downloaded")
        }
        let alreadyRunning = Set(manager.downloadStates.filter { $0.value.status == .downloading }.map(\.key))
        let expected = missing.filter { !alreadyRunning.contains($0.id) }
        defer {
            for entry in expected { manager.cancel(entry.id) }
        }

        let accepted = ModelDownloadBridge.shared.downloadAllRequired()

        XCTAssertEqual(Int(accepted), missing.count)
        for entry in expected {
            XCTAssertEqual(manager.downloadStates[entry.id]?.status, .downloading, entry.id)
        }
    }

    func testUnknownModelIsRejectedWithoutCreatingTask() {
        XCTAssertFalse(ModelDownloadBridge.shared.downloadModel(modelId: "not-a-real-model"))
        XCTAssertNil(ModelDownloadManager.shared.downloadStates["not-a-real-model"])
    }
}
