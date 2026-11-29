import Foundation
import SharedKit

@objc final class ModelDownloadBridge: NSObject, IosModelDownloadBridge {
    static let shared = ModelDownloadBridge()

    private override init() {}

    func downloadModel(modelId: String) -> Bool {
        onMain {
            guard let entry = ModelCatalog.shared.model(byId: modelId), entry.modelScopeRepo != nil else {
                return false
            }
            ModelDownloadManager.shared.download(modelId)
            return true
        }
    }

    func downloadAllRequired() -> Int32 {
        onMain {
            let missingCount = ModelDownloadManager.shared.missingRequiredModels.count
            ModelDownloadManager.shared.downloadAllRequired()
            return Int32(missingCount)
        }
    }

    private func onMain<T>(_ work: @MainActor () -> T) -> T {
        if Thread.isMainThread {
            return MainActor.assumeIsolated { work() }
        }
        return DispatchQueue.main.sync {
            MainActor.assumeIsolated { work() }
        }
    }
}
