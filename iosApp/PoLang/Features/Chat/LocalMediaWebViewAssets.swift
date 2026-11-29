import Foundation
import Photos
import SharedKit
import WebKit

struct LocalMediaPayload {
    let data: Data
    let mimeType: String
}

enum LocalMediaWebViewAssets {
    static let urlScheme = "media"
    static let previewScheme = "polang-media-view"

    static let mediaScript = """
    (function() {
      document.querySelectorAll('video[src^="media://"]').forEach(function(video) {
        var poster = document.createElement('img');
        poster.src = video.getAttribute('src');
        poster.className = video.className;
        poster.style.cssText = video.style.cssText;
        poster.alt = video.getAttribute('alt') || '';
        video.replaceWith(poster);
      });
      document.querySelectorAll('img[src^="media://"]').forEach(function(image) {
        image.style.cursor = 'pointer';
        image.addEventListener('click', function(event) {
          event.preventDefault();
          location.href = 'polang-media-view://' + encodeURIComponent(image.getAttribute('src').substring(8));
        });
      });
    })();
    """

    static func mediaId(from url: URL) -> Int64? {
        guard let scheme = url.scheme?.lowercased(), scheme == urlScheme || scheme == previewScheme else {
            return nil
        }
        let raw = url.host ?? url.path.split(separator: "/").last.map(String.init) ?? ""
        return Int64(raw)
    }
}

final class LocalMediaSchemeHandler: NSObject, WKURLSchemeHandler {
    static let shared = LocalMediaSchemeHandler()

    private let resolve: (Int64) async -> String?
    private let load: (String) async -> LocalMediaPayload?

    init(
        resolve: @escaping (Int64) async -> String? = {
            try? await IosAgentComposition.shared.openUiMediaSeam?.resolveUri(id: $0)
        },
        load: @escaping (String) async -> LocalMediaPayload? = LocalMediaSchemeHandler.loadThumbnail
    ) {
        self.resolve = resolve
        self.load = load
    }

    func webView(_ webView: WKWebView, start urlSchemeTask: WKURLSchemeTask) {
        Task {
            do {
                guard let id = LocalMediaWebViewAssets.mediaId(from: urlSchemeTask.request.url!),
                      let localIdentifier = await resolve(id),
                      let payload = await load(localIdentifier),
                      !Task.isCancelled else {
                    throw URLError(.fileDoesNotExist)
                }
                let response = URLResponse(
                    url: urlSchemeTask.request.url!,
                    mimeType: payload.mimeType,
                    expectedContentLength: payload.data.count,
                    textEncodingName: nil)
                urlSchemeTask.didReceive(response)
                urlSchemeTask.didReceive(payload.data)
                urlSchemeTask.didFinish()
            } catch {
                urlSchemeTask.didFailWithError(error)
            }
        }
    }

    func webView(_ webView: WKWebView, stop urlSchemeTask: WKURLSchemeTask) {}

    private static func loadThumbnail(_ localIdentifier: String) async -> LocalMediaPayload? {
        let assets = PHAsset.fetchAssets(withLocalIdentifiers: [localIdentifier], options: nil)
        guard let asset = assets.firstObject else { return nil }
        let image: UIImage? = await withCheckedContinuation { continuation in
            let options = PHImageRequestOptions()
            options.deliveryMode = .highQualityFormat
            options.resizeMode = .exact
            options.isNetworkAccessAllowed = false
            var resumed = false
            PHImageManager.default().requestImage(
                for: asset,
                targetSize: CGSize(width: 960, height: 960),
                contentMode: .aspectFill,
                options: options
            ) { image, _ in
                guard !resumed else { return }
                resumed = true
                continuation.resume(returning: image)
            }
        }
        guard let data = image?.jpegData(compressionQuality: 0.85) else { return nil }
        return LocalMediaPayload(data: data, mimeType: "image/jpeg")
    }
}
