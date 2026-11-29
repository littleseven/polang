import Foundation

struct CloudRoundIdentity: Equatable {
    let sessionId: String
    let generation: UInt64
}

@MainActor
final class CloudRoundGuard {
    private var generation: UInt64 = 0
    private var current: CloudRoundIdentity?

    func begin(sessionId: String) -> CloudRoundIdentity {
        generation &+= 1
        let identity = CloudRoundIdentity(sessionId: sessionId, generation: generation)
        current = identity
        return identity
    }

    func invalidate() {
        generation &+= 1
        current = nil
    }

    func isCurrent(_ identity: CloudRoundIdentity) -> Bool {
        current == identity
    }
}

enum CloudRoundCancellation {
    static func normalized(_ error: Error) -> Error {
        if error is CancellationError { return error }
        if let urlError = error as? URLError, urlError.code == .cancelled {
            return CancellationError()
        }
        return error
    }

    static func notify(token: String, cancel: (String) async throws -> Void) async {
        guard !token.isEmpty else { return }
        try? await cancel(token)
    }
}
