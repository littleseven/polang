import Foundation
import Photos
import SharedKit
import UniformTypeIdentifiers

struct ChatMediaPreviewTarget: Identifiable {
    let id = UUID()
    let items: [MediaAsset]
    let initial: String
    let editableResultUris: Set<String>

    init(items: [MediaAsset], initial: String, editableResultUris: Set<String> = []) {
        self.items = items
        self.initial = initial
        self.editableResultUris = editableResultUris
    }
}

enum ChatMediaPreviewResolver {
    static func target(handleId: String, initial: String? = nil) async -> ChatMediaPreviewTarget? {
        guard let id = ChatMediaHandle.id(from: handleId),
              let payload = IosAgentComposition.shared.openUiHandleStore.payloadOf(
                domain: OpenUiContract.shared.DOMAIN_SCAN, handleId: id),
              let seam = IosAgentComposition.shared.openUiMediaSeam
        else { return nil }

        var assets: [MediaAsset] = []
        for entry in ChatMediaHandle.entries(from: payload) {
            guard let uri = try? await seam.resolveUri(id: entry.id) else { continue }
            assets.append(mediaAsset(uri: uri, entry: entry))
        }
        guard !assets.isEmpty else { return nil }
        return ChatMediaPreviewTarget(
            items: assets,
            initial: initial.flatMap { uri in assets.first(where: { $0.uri == uri })?.uri }
                ?? assets[0].uri)
    }

    static func target(
        uris: [String],
        clicked: String,
        editableResultUris: Set<String> = []
    ) -> ChatMediaPreviewTarget? {
        let unique = uris.reduce(into: ([String](), Set<String>())) { result, uri in
            if result.1.insert(uri).inserted { result.0.append(uri) }
        }.0
        guard !unique.isEmpty else { return nil }
        return ChatMediaPreviewTarget(
            items: unique.map { mediaAsset(uri: $0, entry: nil) },
            initial: unique.contains(clicked) ? clicked : unique[0],
            editableResultUris: editableResultUris)
    }

    private static func mediaAsset(uri: String, entry: ChatMediaEntry?) -> MediaAsset {
        var mediaType = entry?.mediaType == "VIDEO" ? MediaType.video : MediaType.photo
        var captureDate = entry?.captureDate ?? 0
        if entry == nil {
            if let path = ChatMediaPath.path(from: uri) {
                let attributes = try? FileManager.default.attributesOfItem(atPath: path)
                if let modified = attributes?[.modificationDate] as? Date {
                    captureDate = Int64(modified.timeIntervalSince1970 * 1000)
                }
                if UTType(filenameExtension: URL(fileURLWithPath: path).pathExtension)?.conforms(to: .movie) == true {
                    mediaType = .video
                }
            } else if let asset = PHAsset.fetchAssets(withLocalIdentifiers: [uri], options: nil).firstObject {
                mediaType = asset.mediaType == .video ? .video : .photo
                if let created = asset.creationDate {
                    captureDate = Int64(created.timeIntervalSince1970 * 1000)
                }
            }
        }
        return MediaAsset(
            id: entry?.id ?? Int64(truncatingIfNeeded: uri.hashValue),
            uri: uri,
            type: mediaType,
            captureDate: captureDate,
            fileName: uri,
            duration: nil,
            hasFace: false,
            faceId: nil,
            source: nil,
            labels: nil,
            ocrText: nil,
            latitude: nil,
            longitude: nil,
            locationName: nil,
            city: nil,
            indexedAt: nil,
            faceFocusY: nil,
            aestheticScore: nil,
            faceQualityScore: nil)
    }
}
