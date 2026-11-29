import Foundation

struct ChatMediaEntry: Equatable {
    let id: Int64
    let captureDate: Int64
    let mediaType: String
}

enum ChatMediaHandle {
    static func id(from raw: String?) -> String? {
        guard var value = raw?.trimmingCharacters(in: .whitespacesAndNewlines), !value.isEmpty else {
            return nil
        }
        if value.hasPrefix("handle: ") {
            value.removeFirst("handle: ".count)
        }
        if let match = firstMatch(#"^local://scan/([0-9a-f]{12})#(?:photos|videos)$"#, in: value) {
            return match
        }
        if let match = firstMatch(#"^scan/([0-9a-f]{12})$"#, in: value) {
            return match
        }
        return firstMatch(#"^([0-9a-f]{12})$"#, in: value)
    }

    static func ids(in program: String) -> [String] {
        let regex = try? NSRegularExpression(
            pattern: #"local://scan/([0-9a-f]{12})#(?:photos|videos)"#)
        let range = NSRange(program.startIndex..<program.endIndex, in: program)
        var seen = Set<String>()
        return regex?.matches(in: program, range: range).compactMap { match in
            guard let range = Range(match.range(at: 1), in: program) else { return nil }
            let id = String(program[range])
            return seen.insert(id).inserted ? id : nil
        } ?? []
    }

    static func entries(from payload: String) -> [ChatMediaEntry] {
        guard let data = payload.data(using: .utf8),
              let array = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]]
        else { return [] }
        return array.compactMap { item in
            guard let id = item["id"] as? NSNumber,
                  let captureDate = item["captureDate"] as? NSNumber
            else { return nil }
            return ChatMediaEntry(
                id: id.int64Value,
                captureDate: captureDate.int64Value,
                mediaType: item["mediaType"] as? String ?? "PHOTO")
        }
    }

    private static func firstMatch(_ pattern: String, in value: String) -> String? {
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return nil }
        let range = NSRange(value.startIndex..<value.endIndex, in: value)
        guard let match = regex.firstMatch(in: value, range: range),
              let group = Range(match.range(at: 1), in: value)
        else { return nil }
        return String(value[group])
    }
}

enum ChatMediaPath {
    static func path(from uri: String) -> String? {
        if uri.hasPrefix("/") { return uri }
        guard uri.hasPrefix("file://"), let url = URL(string: uri) else { return nil }
        return url.path
    }
}
