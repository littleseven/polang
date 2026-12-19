import Photos
import UIKit

/// 将编辑结果保存到系统相册，由系统处理授权与 EXIF 方向。
enum PhotoSaver {
    static func saveToLibrary(_ image: UIImage) async throws {
        try await PHPhotoLibrary.shared().performChanges {
            PHAssetChangeRequest.creationRequestForAsset(from: image)
        }
    }

    static func saveToLibrary(_ image: CGImage) async throws {
        try await saveToLibrary(UIImage(cgImage: image))
    }
}
