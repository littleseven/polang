import Foundation
import SharedKit

@objc final class ByokCatalogTransportBridge: NSObject, IosByokCatalogTransportBridge {
    private let endpoint = URL(string: "https://api.polang.net/v1/byok/catalog")!
    private let session: URLSession = {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.timeoutIntervalForRequest = 20
        configuration.timeoutIntervalForResource = 30
        return URLSession(configuration: configuration)
    }()

    func fetch(etag: String?, callback: @escaping (String?, String?, String) -> Void) {
        var request = URLRequest(url: endpoint)
        request.httpMethod = "GET"
        if let etag, !etag.isEmpty {
            request.setValue(etag, forHTTPHeaderField: "If-None-Match")
        }
        request.setValue("ios", forHTTPHeaderField: "X-Platform")
        Task.detached(priority: .utility) { [session] in
            do {
                let (data, response) = try await session.data(for: request)
                let http = response as? HTTPURLResponse
                if http?.statusCode == 304 {
                    callback(nil, nil, "not_modified")
                    return
                }
                guard let status = http?.statusCode, (200..<300).contains(status),
                      let body = String(data: data, encoding: .utf8),
                      !body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
                    callback(nil, nil, "failure")
                    return
                }
                callback(body, http?.value(forHTTPHeaderField: "ETag") ?? "", "success")
            } catch {
                callback(nil, nil, "failure")
            }
        }
    }
}

@objc final class ByokCatalogCacheBridge: NSObject, IosByokCatalogCacheBridge {
    private let fileURL = FileManager.default
        .urls(for: .documentDirectory, in: .userDomainMask)[0]
        .appendingPathComponent("byok_catalog/snapshot.json")
    private let lock = NSLock()

    func read() -> String? {
        lock.lock()
        defer { lock.unlock() }
        guard let data = try? Data(contentsOf: fileURL) else { return nil }
        return String(data: data, encoding: .utf8)
    }

    func write(snapshotJson: String) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        guard let data = snapshotJson.data(using: .utf8) else { return false }
        do {
            try FileManager.default.createDirectory(
                at: fileURL.deletingLastPathComponent(),
                withIntermediateDirectories: true,
            )
            try data.write(to: fileURL, options: .atomic)
            return true
        } catch {
            return false
        }
    }
}
