import BackgroundTasks
import Foundation
import SharedKit

@MainActor
final class CleanupRoutineCoordinator: ObservableObject {
    static let shared = CleanupRoutineCoordinator()
    static let backgroundTaskIdentifier = "com.mamba.picme.cleanup.routine"

    let store: CleanupRoutineStore
    private let repository: OrganizeRepository
    private let history: ChatHistoryStore
    private var running = false
    private var chatActive = false
    private(set) var cleanupExecutionActive = false

    init(store: CleanupRoutineStore,
         repository: OrganizeRepository = .shared,
         history: ChatHistoryStore = .shared) {
        self.store = store
        self.repository = repository
        self.history = history
    }

    convenience init(repository: OrganizeRepository = .shared,
                     history: ChatHistoryStore = .shared) {
        self.init(store: CleanupRoutineStore(), repository: repository, history: history)
    }

    static func registerBackgroundTasks() {
        BGTaskScheduler.shared.register(
            forTaskWithIdentifier: backgroundTaskIdentifier,
            using: nil
        ) { task in
            guard let processing = task as? BGProcessingTask else { return }
            Task { @MainActor in
                await shared.handleBackgroundTask(processing)
            }
        }
    }

    func onAppForeground() {
        reschedule()
        Task { await runIfDue() }
    }

    func setChatActive(_ active: Bool) {
        chatActive = active
        guard active else { return }
        Task {
            await runIfDue()
            publishPending()
        }
    }

    func updateSchedule(_ schedule: CleanupSchedule) {
        store.updateSchedule(schedule)
        if schedule.cadence == .off, let cycleId = store.pending?.summary.cycleId {
            store.setAction(.disabled, cycleId: cycleId)
        }
        reschedule()
        objectWillChange.send()
    }

    func disable(cycleId: String? = nil) {
        if let cycleId { store.setAction(.disabled, cycleId: cycleId) }
        updateSchedule(CleanupSchedule())
        BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: Self.backgroundTaskIdentifier)
    }

    func setCleanupExecuting(_ executing: Bool) {
        cleanupExecutionActive = executing
    }

    func markCleanupCompleted(at: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) {
        cleanupExecutionActive = false
        store.markCompleted(at: at)
    }

    func reschedule(now: Date = Date()) {
        guard let next = store.nextRunAt else {
            BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: Self.backgroundTaskIdentifier)
            return
        }
        let request = BGProcessingTaskRequest(identifier: Self.backgroundTaskIdentifier)
        request.requiresNetworkConnectivity = false
        request.requiresExternalPower = false
        request.earliestBeginDate = next
        BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: Self.backgroundTaskIdentifier)
        try? BGTaskScheduler.shared.submit(request)
    }

    func runIfDue(force: Bool = false, now: Date = Date()) async {
        guard !running, store.schedule.cadence != .off else { return }
        if !force, let next = store.nextRunAt, next > now { return }
        running = true
        defer { running = false }
        let items = await repository.loadItems()
        let nowMs = Int64(now.timeIntervalSince1970 * 1000)
        let plan = await Task.detached(priority: .utility) {
            CleanupDraftPlan.build(from: items, now: nowMs)
        }.value
        let candidates = plan.allItems.filter { plan.preselectedUris.contains($0.uri) }
        let count = candidates.count
        let bytes = candidates.reduce(Int64(0)) { $0 + $1.sizeBytes }
        let sources = Dictionary(grouping: candidates, by: { OrganizeAppSource.of(item: $0).source })
            .map { (source: $0.key, bytes: $0.value.reduce(Int64(0)) { $0 + $1.sizeBytes }) }
            .sorted { lhs, rhs in
                if lhs.bytes != rhs.bytes { return lhs.bytes > rhs.bytes }
                return lhs.source.rawValue < rhs.source.rawValue
            }
            .map(\.source)
        let previous = store.lastReminderSummary
        let summary = CleanupRoutineSummary(
            cycleId: cycleId(now: now),
            candidateCount: count,
            reclaimBytes: bytes,
            newCandidateCount: max(0, count - (previous?.candidateCount ?? 0)),
            deltaBytes: max(0, bytes - (previous?.reclaimBytes ?? 0)),
            topSources: Array(sources.prefix(3)),
            analyzedAt: nowMs)
        if CleanupReminderPolicy.shouldCreate(
            current: summary,
            previous: previous,
            lastCompletedAt: store.lastCompletedAt,
            executing: cleanupExecutionActive,
            now: nowMs
        ) {
            store.savePending(CleanupReminderRecord(summary: summary))
            publishPending()
        }
        store.scheduleNext(now: now)
        reschedule(now: now)
        objectWillChange.send()
    }

    func publishPending() {
        guard chatActive, let record = store.pending,
              store.actionState(cycleId: record.summary.cycleId) == .pending else { return }
        let cycleId = record.summary.cycleId
        guard store.claimDelivery(cycleId: cycleId) else { return }
        let sessionId = history.currentSessionId
        let sessionExists = sessionId == ChatHistoryStore.defaultSessionId
            || history.loadThreads().contains { $0.sessionId == sessionId }
        guard sessionExists else {
            store.releaseDelivery(cycleId: cycleId)
            return
        }
        var messages = history.loadMessages(sessionId: sessionId)
        let messageId = "cleanup_reminder:\(cycleId)"
        guard !messages.contains(where: { $0.id == messageId }) else {
            store.markDelivered(cycleId: cycleId)
            return
        }
        let part = MessagePartCleanupReminder(
            partId: "p0",
            cycleId: cycleId,
            candidateCount: Int32(record.summary.candidateCount),
            reclaimBytes: record.summary.reclaimBytes,
            topSources: record.summary.topSources.map(\.rawValue),
            analyzedAt: record.summary.analyzedAt)
        messages.append(ChatMessage.make(
            id: messageId,
            type: .text,
            content: "",
            role: .assistant,
            timestamp: record.summary.analyzedAt,
            parts: [part]))
        guard history.saveMessages(sessionId: sessionId, messages: messages) else {
            store.releaseDelivery(cycleId: cycleId)
            return
        }
        history.upsertThread(ChatThread(
            sessionId: sessionId,
            title: history.loadThreads().first { $0.sessionId == sessionId }?.title ?? L("cleanup_reminder_title"),
            updatedAt: Date(timeIntervalSince1970: TimeInterval(record.summary.analyzedAt) / 1000),
            lastMessagePreview: String(format: L("cleanup_reminder_summary"), record.summary.candidateCount, OrganizeByteFormat.string(record.summary.reclaimBytes))))
        NotificationCenter.default.post(name: .cleanupReminderDidChange, object: sessionId)
    }

    func markOpened(cycleId: String) {
        store.setAction(.opened, cycleId: cycleId)
        objectWillChange.send()
        NotificationCenter.default.post(name: .cleanupReminderDidChange, object: history.currentSessionId)
    }

    func markIgnored(cycleId: String) {
        store.setAction(.ignored, cycleId: cycleId)
        objectWillChange.send()
        NotificationCenter.default.post(name: .cleanupReminderDidChange, object: history.currentSessionId)
    }

    private func handleBackgroundTask(_ task: BGProcessingTask) async {
        let work = Task { @MainActor in await self.runIfDue() }
        task.expirationHandler = { work.cancel() }
        await work.value
        guard !work.isCancelled else {
            task.setTaskCompleted(success: false)
            return
        }
        reschedule()
        task.setTaskCompleted(success: true)
    }

    private func cycleId(now: Date) -> String {
        switch store.schedule.cadence {
        case .off:
            return "off-\(Int(now.timeIntervalSince1970))"
        case .weekly:
            let components = Calendar(identifier: .iso8601).dateComponents([.yearForWeekOfYear, .weekOfYear], from: now)
            return String(format: "%04d-W%02d", components.yearForWeekOfYear ?? 0, components.weekOfYear ?? 0)
        case .monthly:
            let components = Calendar.current.dateComponents([.year, .month], from: now)
            return String(format: "%04d-%02d", components.year ?? 0, components.month ?? 0)
        }
    }
}

extension Notification.Name {
    static let cleanupReminderDidChange = Notification.Name("cleanupReminderDidChange")
}
