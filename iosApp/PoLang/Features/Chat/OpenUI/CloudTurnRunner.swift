import Foundation
import SharedKit

// MARK: - 帧序管道（SSE reader 串行产帧 → MainActor 消费串行回灌，保序 + 排空语义）

/// 单消费者帧管道：postMessage onFrame（任意线程）→ [send]；MainActor 消费循环 [next]
/// 逐帧取出；流结束/断流 [finish] 后缓冲排空、next 返 nil（消费任务收尾）。
/// 帧型 = shared `AgUiFrame`（AG-UI v2，2026-11-28 M3；v1 CloudAgentFrame 已退役）。
final class CloudFramePipe: @unchecked Sendable {

    private let lock = NSLock()
    private var buffer: [AgUiFrame] = []
    private var finished = false
    private var waiter: CheckedContinuation<AgUiFrame?, Never>? = nil

    func send(_ frame: AgUiFrame) {
        lock.lock()
        let waiting = waiter
        if waiting != nil { waiter = nil }
        if waiting == nil { buffer.append(frame) }
        lock.unlock()
        waiting?.resume(returning: frame)
    }

    func finish() {
        lock.lock()
        finished = true
        let waiting = waiter
        waiter = nil
        lock.unlock()
        waiting?.resume(returning: nil)
    }

    func next() async -> AgUiFrame? {
        lock.lock()
        if !buffer.isEmpty {
            let frame = buffer.removeFirst()
            lock.unlock()
            return frame
        }
        if finished {
            lock.unlock()
            return nil
        }
        lock.unlock()
        return await withCheckedContinuation { continuation in
            lock.lock()
            if !buffer.isEmpty {
                let frame = buffer.removeFirst()
                lock.unlock()
                continuation.resume(returning: frame)
            } else if finished {
                lock.unlock()
                continuation.resume(returning: nil)
            } else {
                waiter = continuation
                lock.unlock()
            }
        }
    }
}

enum CloudTurnReducerFactory {
    static func make() -> CloudTurnReducer {
        CloudTurnReducer(
            stepLabel: { tool in CloudAgentStepLabels.key(for: tool).map(L) },
            clock: { KotlinLong(longLong: Int64(Date().timeIntervalSince1970 * 1000)) })
    }
}

enum CloudDeviceToolArgs {
    static func decode(_ json: String) -> [String: String] {
        guard let data = json.data(using: .utf8),
              let object = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
        else { return [:] }
        return object.reduce(into: [String: String]()) { result, pair in
            switch pair.value {
            case let value as String:
                result[pair.key] = value
            case let value as NSNumber:
                result[pair.key] = CFGetTypeID(value) == CFBooleanGetTypeID()
                    ? String(value.boolValue) : value.stringValue
            case is NSNull:
                result[pair.key] = "null"
            default:
                if JSONSerialization.isValidJSONObject(pair.value),
                   let data = try? JSONSerialization.data(withJSONObject: pair.value),
                   let text = String(data: data, encoding: .utf8) {
                    result[pair.key] = text
                } else {
                    result[pair.key] = String(describing: pair.value)
                }
            }
        }
    }
}
