import Foundation
import Combine
import SharedKit
import UIKit

/// Chat ViewModel（MV 模式，对齐 Android ChatViewModel 多会话语义，spec chat.yaml §9.1 session_model）。
///
/// 交互模型（spec chat.yaml §9.1）：
/// - 发送流程：user 消息即追加 → thinking 占位（3 点）→ streaming（文本 + 光标）
///   → toolCalling（「正在调用工具…」）→ complete
/// - 发送按钮仅在有内容 && !isProcessing 时显示（Android 无 stop 按钮）
/// - 媒体结果作为独立消息项（不嵌入文本气泡）
/// - 空状态示例 chips 点击直接发送
///
/// 多会话（spec §2.5/§9.1）：
/// - 会话索引 + 每会话消息文件（ChatHistoryStore）；LLM 记忆按 sessionId 分键隔离
/// - 首条用户消息自动生成标题（仅默认标题时覆盖，重命名后不覆盖）
/// - 当前会话 ID 持久化，冷启校验存在否则回退 default；删除当前会话回退 default
@MainActor
final class ChatViewModel: ObservableObject {
    @Published private(set) var messages: [ChatMessage] = []
    @Published private(set) var isProcessing = false
    @Published private(set) var threads: [ChatThread] = []
    @Published private(set) var currentSessionId: String = ChatHistoryStore.defaultSessionId
    @Published var searchQuery = ""

    // MARK: 上下文附件（B1-feasible）
    /// 选中的图片意图（对齐 Android ChatViewModel.ImageIntent）：理解 / 找相似 / 编辑
    enum ImageIntent: String, CaseIterable {
        case understand, findSimilar, edit
        var label: String {
            switch self {
            case .understand: return String(localized: "Understand")
            case .findSimilar: return String(localized: "Find similar")
            case .edit: return String(localized: "Edit")
            }
        }
    }
    struct StagedImage: Equatable {
        let localIdentifier: String
        var thumbnail: UIImage?
    }
    @Published var stagedImage: StagedImage?
    @Published var stagedIntent: ImageIntent = .understand
    /// 端侧能力不可用的提示（UNDERSTAND/FIND_SIMILAR 引擎本版未实现）
    @Published var unavailableNotice: String? = nil
    /// EDIT 意图回调（ChatView 注入 → PhotoEditorScreen）
    var onEditImage: ((String) -> Void)?

    // MARK: AI 优化抽卡状态（chat.yaml §17）
    /// 抽卡控制器（pending 卡组进程级内存态 + 引擎调用 + 反馈落库）
    private let gachaController = ChatOptimizeGachaController.shared
    /// messageId → 选中卡序号（初值=recommendedIndex；pending 过期后仅驱动只读渲染；
    /// key = commonMain ChatMessage.id（String））
    @Published private(set) var gachaSelections: [String: Int] = [:]
    /// 重抽中消息集合（防抖 + 卡条按钮行 spinner）
    @Published private(set) var gachaRerolling: Set<String> = []
    /// ai_optimize 抽卡在途（ReAct 同轮重复动作去重）
    private var gachaDrawInFlight = false

    // MARK: 访客渐进注册引导（chat.yaml §4.1 guest_nudge，2026-08-22）
    //
    /// 访客计数存储 key（平台差异台账 contracts.md §3：Android DataStore ↔ iOS UserDefaults）
    static let guestChatMessageCountKey = "guest_chat_message_count"
    /// 主动弹层阈值：恰好第 20 条当次插提示气泡 + 弹注册 sheet（>20 不再主动弹）
    static let guestRegisterNudgeThreshold = 20

    /// 访客判定数据源：UserDefaults `server_auth_token`（SettingsScreen/AccountSettingsView
    /// 注册成功写入的 server 会话 token；空 = 未注册 = 访客——「远程模型且无 server token」的 iOS 等价判定）
    var isGuestMode: Bool {
        (UserDefaults.standard.string(forKey: "server_auth_token") ?? "").isEmpty
    }

    /// 访客消息累计发送数（跨会话累计；注册成功清零）
    @Published private(set) var guestMessageCount: Int =
        UserDefaults.standard.integer(forKey: ChatViewModel.guestChatMessageCountKey)
    /// 注册引导 sheet（guest_link / banner 按钮 / 阈值与 403 兜底触发）
    @Published var showRegistrationSheet = false
    /// banner 会话内关闭标记（仅内存态，重启复现——spec banner.show_when dismissedThisSession）
    @Published private(set) var guestBannerDismissed = false

    /// banner 可见性（chat.yaml §4.1 banner.show_when）
    var showsGuestBanner: Bool {
        isGuestMode && guestMessageCount >= Self.guestRegisterNudgeThreshold && !guestBannerDismissed
    }

    /// 打开注册 sheet（空状态 guest_link / banner 按钮）
    func openRegistrationSheet() { showRegistrationSheet = true }

    /// banner 关闭（仅本会话有效）
    func dismissGuestBanner() { guestBannerDismissed = true }

    /// 注册成功（chat sheet verify OK）：计数清零（counter.reset_on=register_success）+ 关 sheet
    func registrationSuccess() {
        Self.resetGuestMessageCount()
        guestMessageCount = 0
        showRegistrationSheet = false
    }

    /// 计数清零（静态：Settings EmailAuth verify 成功同调——注册入口不止 chat）
    nonisolated static func resetGuestMessageCount() {
        UserDefaults.standard.set(0, forKey: "guest_chat_message_count")
    }

    /// 访客发送计数：==20 恰好跨阈值当次插 agent 提示气泡 + 弹注册 sheet（>20 不再弹）
    private func recordGuestSend() {
        // 重读存储：Settings 侧注册成功清零后，本 VM 立即感知（不依赖自身快照）
        guestMessageCount = UserDefaults.standard.integer(forKey: Self.guestChatMessageCountKey)
        guard isGuestMode else { return }
        guestMessageCount += 1
        UserDefaults.standard.set(guestMessageCount, forKey: Self.guestChatMessageCountKey)
        guard guestMessageCount == Self.guestRegisterNudgeThreshold else { return }
        let notice = String(
            format: L("You've chatted %lld rounds with me 🎉 Register to claim free quota, or configure your own LLM Token — either works to keep chatting!"),
            guestMessageCount
        )
        messages.append(ChatMessage.make(
            type: .text, content: notice, role: .assistant,
            parts: [MessagePartText(partId: "p0", markdown: notice, state: .done)]))
        touchThread(preview: notice)
        persist()
        showRegistrationSheet = true
    }

    /// 配额耗尽提示气泡（server 403 兜底）+ 弹 sheet
    private func showGuestQuotaExhaustedNudge() {
        let notice = L("Trial quota used up. Register to get 1000 free calls.")
        messages.append(ChatMessage.make(
            type: .text, content: notice, role: .assistant,
            parts: [MessagePartText(partId: "p0", markdown: notice, state: .done)]))
        touchThread(preview: notice)
        persist()
        showRegistrationSheet = true
    }

    func stageImage(_ localIdentifier: String) {
        stagedImage = StagedImage(localIdentifier: localIdentifier)
        let lid = localIdentifier
        Task { @MainActor [weak self] in
            let img = await ThumbnailLoader.shared.thumbnail(for: lid, size: CGSize(width: 240, height: 240))
            guard var s = self?.stagedImage, s.localIdentifier == lid else { return }
            s.thumbnail = img
            self?.stagedImage = s
        }
    }
    func unstageImage() { stagedImage = nil }

    private var bridge: ChatAgentBridge?
    #if DEBUG
    private var didRunAutoPrompt = false
    #endif
    /// 流式吐字节奏器（commonMain StreamingPacingController，经 SharedKit 工厂创建）
    private var pacing: StreamingPacingController?
    private var actionWatcher: FlowWatcher?
    /// M5 B2 turn 装配（对齐 Android ChatViewModel）：adapter 翻译引擎事件为块级
    /// TurnStreamEvent，reducer 拼装 turn parts 快照写回流式消息（content 轨仍走 pacing）。
    private let turnAdapter = ChatStreamTurnAdapter()
    private let turnReducer = TurnPartsReducer()
    /// 流式 turn 内进行中的非卡片工具名（flattener 合成 TYPE_TOOL_STATUS item 的输入；
    /// ToolInputStart 置值，ToolOutput/收尾清除）
    @Published private(set) var pendingToolName: String? = nil

    /// 侧栏列表：标题或预览模糊过滤（对齐 Android filteredThreads）
    var filteredThreads: [ChatThread] {
        let query = searchQuery.trimmingCharacters(in: .whitespaces)
        guard !query.isEmpty else { return threads }
        return threads.filter {
            $0.title.range(of: query, options: .caseInsensitive) != nil ||
            $0.lastMessagePreview.range(of: query, options: .caseInsensitive) != nil
        }
    }

    /// 幂等：同一 bridge 重复 configure（tab 切换 onAppear）不重载磁盘，
    /// 避免覆盖流式中的内存消息（Android 侧 Room Flow 天然无此问题）。
    func configure(bridge: ChatAgentBridge) {
        if self.bridge === bridge { return }
        self.bridge = bridge
        currentSessionId = ChatHistoryStore.shared.currentSessionId
        bridge.setSessionId(id: currentSessionId)
        messages = ChatHistoryStore.shared.loadMessages(sessionId: currentSessionId)
        #if DEBUG
        // -chatMdDemo(Top)：注入全语法 torture 消息（markdown 渲染真机验证通路；
        // 哨兵 id + persist() DEBUG 过滤，不落盘不污染历史）
        if ProcessInfo.processInfo.arguments.contains("-chatMdDemo")
            || ProcessInfo.processInfo.arguments.contains("-chatMdDemoTop") {
            let md = Self.tortureMarkdown
            messages.append(ChatMessage.make(
                id: Self.tortureMessageId,
                type: .text, content: md, role: .assistant,
                parts: [MessagePartText(partId: "p0", markdown: md, state: .done)]))
        }
        #endif
        restoreGachaSelections()
        threads = ChatHistoryStore.shared.loadThreads()
        actionWatcher?.cancel()
        actionWatcher = bridge.watchUiActions { [weak self] dto in
            Task { @MainActor in self?.handleUiAction(dto) }
        }
        // 图表渲染回调：LLM draw_chart → IosChartCapability → ChartJsEngine 产 SVG，
        // 经 ChartRendererBridge.onChart 回到本 ViewModel 追加 CHART 消息。
        ChartRendererBridge.onChart = { [weak self] svg, summary in
            Task { @MainActor in self?.appendChartMessage(svg: svg, summary: summary) }
        }
        // 编辑结果回链：chat EDIT → PhotoEditorScreen 保存 → 落盘路径回此追加 EDIT_RESULT
        ChatEditResultBridge.onEditResult = { [weak self] path in
            Task { @MainActor in self?.appendEditResultMessage(imagePath: path) }
        }
        // HTML 卡回链（M5 B4）：LLM render_html → IosRenderHtmlCapability → HtmlCardSanitizer
        // 清洗（iosMain）→ RenderHtmlBridge.onRenderHtml 回此落 HTML_CARD 消息（chat.yaml §13）
        RenderHtmlBridge.onRenderHtml = { [weak self] outcome in
            Task { @MainActor in self?.handleRenderHtmlOutcome(outcome) }
        }
        #if DEBUG
        let args = ProcessInfo.processInfo.arguments
        if !didRunAutoPrompt,
           let index = args.firstIndex(of: "-chatAutoPrompt"),
           args.indices.contains(index + 1) {
            didRunAutoPrompt = true
            let prompt = args[index + 1]
            DispatchQueue.main.async { [weak self] in
                guard let self else { return }
                if args.contains("-chatClearBeforeAutoPrompt") { clearHistory() }
                send(prompt)
                if let switchIndex = args.firstIndex(of: "-chatAutoSwitchAfterMs"),
                   args.indices.contains(switchIndex + 1),
                   let delayMs = UInt64(args[switchIndex + 1]) {
                    Task { @MainActor in
                        try? await Task.sleep(nanoseconds: delayMs * 1_000_000)
                        guard !Task.isCancelled else { return }
                        self.newSession()
                    }
                }
            }
        }
        #endif
    }

    // MARK: - Send (对齐 Android sendMessage 流程)

    /// 发往远程 LLM 的输入：带暂存图时注入图片标识前缀（对齐 Android ChatViewModel.kt:1191
    /// `"[用户选择了图片：$imageUri，请基于这张图片处理] $text"`），LLM 据此在 ai_optimize 等
    /// 工具调用中回传该标识；注入的是标识字符串非像素（[PRIVACY] 图片文件不上传远程）。
    static func llmInput(text: String, stagedImageUri: String?) -> String {
        guard let uri = stagedImageUri, !uri.isEmpty else { return text }
        return "[用户选择了图片：\(uri)，请基于这张图片处理] \(text)"
    }

    /// App 界面语言 → ReplyLanguage 枚举 name（与 Android commonMain `toReplyLanguage` 同规则；
    /// 非 private：CloudAgentChatStore 调试页同源复用，2026-11-22 OpenUI 多语言批次）
    static func currentReplyLanguage() -> String {
        switch AppSettings.shared.appLanguage {
        case "english": return "ENGLISH"
        case "chinese_simplified": return "SIMPLIFIED_CHINESE"
        case "chinese_traditional": return "TRADITIONAL_CHINESE"
        case "spanish": return "SPANISH"
        case "french": return "FRENCH"
        default:
            // 加固：iOS Locale.preferredLanguages 可能产出下划线形式（如 "zh_Hant_TW"），
            // 先统一替换成连字符再做 contains("-hant") 等判断，保证两种形态都正确分流；
            // yue（粤语）按与 zh 相同规则解析：iOS 粤语系统语言下 UI 回退繁中，chat 须一致
            let tag = (Locale.preferredLanguages.first ?? "en")
                .lowercased()
                .replacingOccurrences(of: "_", with: "-")
            if tag == "es" || tag.hasPrefix("es-") { return "SPANISH" }
            if tag == "fr" || tag.hasPrefix("fr-") { return "FRENCH" }
            guard tag == "zh" || tag.hasPrefix("zh-") ||
                    tag == "yue" || tag.hasPrefix("yue-") else { return "ENGLISH" }
            return (tag.contains("-hant") || tag.contains("-tw") ||
                    tag.contains("-hk") || tag.contains("-mo"))
                ? "TRADITIONAL_CHINESE" : "SIMPLIFIED_CHINESE"
        }
    }

    func send(_ input: String) {
        let trimmed = input.trimmingCharacters(in: .whitespacesAndNewlines)

        // CHART 触发链 demo：经 CapabilityRegistry 派发 DrawChart（确定性验证 capability→bridge→渲染）
        if trimmed.lowercased() == "/charttool" {
            emitChartViaToolChain()
            return
        }
        // CHART 渲染 demo：直接调 ChartJsEngine（验证渲染层，不经触发链）
        if trimmed.lowercased().hasPrefix("/chart") {
            emitChartDemo()
            return
        }

        // run_gallery_script 触发链 demo：经 CapabilityRegistry 派发 ExecuteScript（确定性验证
        // IosRunScriptCapability → RunScriptBridge → JsRuntime+JsCoreEngine → gallery handler）
        if trimmed.lowercased() == "/runscript" {
            emitRunScriptDemo()
            return
        }

        // EDIT_RESULT 渲染 demo：生成图落盘 → 追加编辑结果消息（确定性验证，/chart 同款）
        if trimmed.lowercased() == "/editdemo" {
            emitEditResultDemo()
            return
        }

        // HTML 卡 INLINE demo：短卡 → 动态测高定案 INLINE（spec §14 冒烟，不经 bridge）
        if trimmed.lowercased() == "/html" {
            emitHtmlCardDemo()
            return
        }
        // HTML 卡 FULLPAGE demo：超一屏长文 → 首测 > 1.0 屏自动转 FULLPAGE 预览
        if trimmed.lowercased() == "/htmlpage" {
            emitHtmlFullpageDemo()
            return
        }

        // EDIT 意图：有暂存图 → 跳编辑器（对齐 Android EDIT，不发推理）
        if let staged = stagedImage, stagedIntent == .edit {
            onEditImage?(staged.localIdentifier)
            stagedImage = nil
            return
        }
        // 有暂存图 + 无文本 + 非 EDIT：UNDERSTAND/FIND_SIMILAR 端侧引擎本版不可用
        if trimmed.isEmpty, stagedImage != nil {
            unavailableNotice = String(localized: "On-device image understanding and search-by-image are not available in this version.")
            return
        }

        guard !trimmed.isEmpty, !isProcessing else { return }
        guard let bridge else { return }

        // 发新消息：本会话 pending 卡组过期（§17 expired_semantics；dismiss 反馈落库）
        gachaController.discardPending(sessionId: currentSessionId)

        // 带图发消息：图片标识（PHAsset localIdentifier）注入推理文本，LLM 据此回传
        // ai_optimize(imageUri:) 等工具调用（对齐 Android ChatViewModel.kt:1191 格式；
        // 注入的是标识字符串非像素——[PRIVACY] 图片文件不上传远程）
        let stagedLocalId = stagedImage?.localIdentifier

        // 1. user 消息即追加（带暂存图 → imageText 上图下文；图引用 localIdentifier，
        //    远程只发文本——图片像素不上传，隐私红线）
        // parts 双写（持久轨 p0/p1）：imageText = image 先 + text 后（对齐 codec
        // rebuildParts "image" user 分支）；MessagePartImage.ref 非空 → ?? "" 兜底
        messages.append(ChatMessage.make(
            type: stagedImage != nil ? .imageText : .text,
            content: trimmed, role: .user, imageUri: stagedLocalId,
            parts: stagedImage != nil
                ? [MessagePartImage(partId: "p0", ref: stagedLocalId ?? "", saved: false),
                   MessagePartText(partId: "p1", markdown: trimmed, state: .done)]
                : [MessagePartText(partId: "p0", markdown: trimmed, state: .done)]
        ))
        autoTitleIfNeeded(firstUserText: trimmed)
        touchThread(preview: trimmed)
        persist()
        // 访客发送计数 + 阈值弹层（chat.yaml §4.1；==20 当次插提示气泡 + 开注册 sheet）
        recordGuestSend()
        // 带图发文本：远程只收文本（图片像素不上传，隐私红线）；暂存图消费掉
        stagedImage = nil

        // 2. assistant 占位：thinking 态（首 token 前显示 3 点动画）。parts 留空 →
        //    flattener whole-item 渲染；流式期 parts 由 turnReducer 快照逐事件写回
        let placeholderId = UUID().uuidString
        messages.append(ChatMessage.make(
            id: placeholderId, type: .text, content: "",
            role: .assistant, isStreaming: true, isThinking: true
        ))
        isProcessing = true
        resetLocalOpenUiPreview()

        // 云端 Agent 实验分支（设置页开关，对齐 Android sendMessage 拦截策略）：复用用户消息
        // 落库与占位消息，跳过本地编排（pacing/记忆/ReAct/能力分发）；带图消息降级为纯文本
        // （暂存图已随用户消息上屏，云端只收文本——开关副文案声明）。
        if UserDefaults.standard.bool(forKey: "cloud_agent_enabled"),
           IosAgentComposition.shared.cloudAgentToolBridge != nil {
            let identity = cloudRoundGuard.begin(sessionId: currentSessionId)
            cloudTurnTask = Task { @MainActor [weak self] in
                await self?.runCloudTurn(text: trimmed, placeholderId: placeholderId, identity: identity)
            }
            return
        }

        // turn 边界（一次 sendMessage = 一个 turn）：装配器与 reducer 双复位（对齐 Android）
        turnAdapter.reset()
        turnReducer.reset()
        pendingToolName = nil

        // 节奏器（豆包风逐字吐）：onPaced 在 main 回调，按 50ms/字推进文本 + 光标可见性
        pacing = createStreamingPacingController(onPaced: { [weak self] text, cursor in
            guard let self else { return }
            guard let idx = self.messages.firstIndex(where: { $0.id == placeholderId }) else { return }
            // SKIE class 引用语义：with 复制 + 数组元素重赋值触发 @Published
            self.messages[idx] = self.messages[idx].with(
                content: text, showCursor: cursor.boolValue, isThinking: false)
        })
        pacing?.start()

        // 3. 启动推理（bridge 已指向当前 sessionId，LLM 记忆按会话隔离）
        bridge.sendMessage(
            input: Self.llmInput(text: trimmed, stagedImageUri: stagedLocalId),
            persona: UserDefaults.standard.string(forKey: "assistant_persona") ?? "DEFAULT",
            replyLanguage: Self.currentReplyLanguage(),
            onStreamEvent: { [weak self] event in
                Task { @MainActor in
                    // 引擎事件全量经 adapter → reducer 双轨装配（parts 轨）+ pacing（content 轨）
                    self?.handleStreamEvent(event, placeholderId: placeholderId)
                }
            },
            onComplete: { [weak self] summary, errorMessage, metrics in
                Task { @MainActor in
                    self?.pacing?.finish()
                    self?.completeMessage(
                        id: placeholderId, summary: summary,
                        errorMessage: errorMessage, metrics: metrics)
                    self?.isProcessing = false
                }
            }
        )
    }

    // MARK: - 云端 Agent 主聊天回合（ADR-018 M2.5 对等端，2026-11-12）

    /// OpenUI 流式预览合成消息 id（Android OPENUI_STREAM_PREVIEW_ID 同字面量；
    /// ChatView 按此分流到 OpenUiStreamingCardView 只读预览）。
    static let openUiStreamPreviewId = "openui_stream_preview_msg"

    /// openui_delta 流式预览 program 前缀（瞬态内存轨，不落库；正式卡落库后让位）。
    @Published private(set) var openUiStreamProgram: String? = nil
    private var localOpenUiPreviewLatched = false
    private var localOpenUiPreviewTask: Task<Void, Never>?
    private var localOpenUiPreviewLastAt = Date.distantPast
    private var localOpenUiPreviewLastCount = 0

    /// UI 实际展示消息源：已持久化消息 + 流式预览合成消息（Android displayMessages 同构）。
    var displayMessages: [ChatMessage] {
        guard let preview = openUiStreamProgram, !preview.isEmpty else { return messages }
        return messages + [ChatMessage.make(
            id: Self.openUiStreamPreviewId,
            type: .text,
            role: .assistant,
            parts: [MessagePartOpenUiCard(partId: "openui_stream_preview", program: preview,
                                          fallbackSummary: "", viewState: nil, langVersion: nil)]
        )]
    }

    /// 云端会话映射（内存态：重启/失效即重建，Android cloudSessions 同构）。
    private struct CloudSessionMapping {
        let sessionId: String
        let channel: String
        let model: String
        let baseUrl: String
        let byokApiKey: String
    }

    private var cloudSessionsByLocal: [String: CloudSessionMapping] = [:]
    private var cloudTurnTask: Task<Void, Never>?
    private let cloudRoundGuard = CloudRoundGuard()

    /// 云端回合（对齐 Android runCloudTurn 语义）：占位消息整条粒度更新，SSE 收尾统一落库；
    /// 取消经 Task 取消穿透断流（半截文本由收尾语义保留/丢弃随错误分支）。
    private func runCloudTurn(
        text: String, placeholderId: String, identity: CloudRoundIdentity
    ) async {
        defer {
            if cloudRoundGuard.isCurrent(identity) {
                isProcessing = false
                openUiStreamProgram = nil
                cloudRoundGuard.invalidate()
            }
        }
        guard cloudRoundGuard.isCurrent(identity) else { return }
        openUiStreamProgram = nil // 防上回合异常残留（openui P2）
        do {
            var outcome = try await runCloudTurnOnce(text: text, placeholderId: placeholderId, identity: identity)
            // 会话失效（404/session_not_found）→ 丢弃映射、重建一次重试
            if let failure = outcome.failure, isCloudSessionInvalid(failure) {
                cloudSessionsByLocal.removeValue(forKey: identity.sessionId)
                outcome = try await runCloudTurnOnce(text: text, placeholderId: placeholderId, identity: identity)
            }
            // per-user 跑轮占用（M2.8，对齐 Android）：发新消息即作废旧轮——显式取消
            // （服务端等租约释放后返回）并同会话重发一次；仍 409 才由 finishCloudTurn 提示稍候
            if let failure = outcome.failure, isCloudRoundInFlight(failure) {
                let token = UserDefaults.standard.string(forKey: "server_auth_token") ?? ""
                if !token.isEmpty {
                    try? await CloudAgentClient.shared.cancelRound(token: token)
                }
                outcome = try await runCloudTurnOnce(text: text, placeholderId: placeholderId, identity: identity)
            }
            finishCloudTurn(outcome: outcome, placeholderId: placeholderId, identity: identity)
        } catch is CancellationError {
            let token = UserDefaults.standard.string(forKey: "server_auth_token") ?? ""
            Task.detached {
                await CloudRoundCancellation.notify(token: token) { value in
                    try await CloudAgentClient.shared.cancelRound(token: value)
                }
            }
            if currentSessionId == identity.sessionId {
                removeStreamingPlaceholder(placeholderId, keepIfHasContent: true)
            }
        } catch {
            guard cloudRoundGuard.isCurrent(identity) else { return }
            let text = (error as? CloudAgentClientError)?.errorDescription
                ?? error.localizedDescription
            appendAgentError(cloudErrorText(text))
            removeStreamingPlaceholder(placeholderId, keepIfHasContent: false)
        }
    }

    /// 单趟云端回合产物（SSE 期累积、收尾统一消费）。
    private final class CloudTurnOutcome {
        let reducer = CloudTurnReducerFactory.make()
        var failure: Error? = nil
    }

    private func runCloudTurnOnce(
        text: String, placeholderId: String, identity: CloudRoundIdentity
    ) async throws -> CloudTurnOutcome {
        try Task.checkCancellation()
        guard cloudRoundGuard.isCurrent(identity) else { throw CancellationError() }
        let token = UserDefaults.standard.string(forKey: "server_auth_token") ?? ""
        guard !token.isEmpty else {
            throw CloudTurnGate.loginRequired
        }
        // 通道解析（与调试页 CloudAgentChatStore 同规则）：配置+授权 → BYOK；未授权 → 引导；否则网关
        let consent = UserDefaults.standard.bool(forKey: "cloud_agent_byok_consent")
        let store = ModelConfigStore.shared
        store.load()
        let config = store.cloudConfig()
        let channel: String
        let model: String
        let baseUrl: String
        let apiKey: String
        if let config, !config.apiKey.isEmpty, config.cloudAgentAllowed, consent {
            channel = "byok"; model = config.modelId; baseUrl = config.baseUrl; apiKey = config.apiKey
        } else if let config, !config.apiKey.isEmpty, config.cloudAgentAllowed {
            throw CloudTurnGate.consentRequired
        } else {
            channel = "gateway"; model = ""; baseUrl = ""; apiKey = ""
        }
        // 会话懒建（每本地会话一条；失效由外层重建）
        var mapping = cloudSessionsByLocal[identity.sessionId]
        if let current = mapping,
           current.channel != channel || current.model != model ||
           current.baseUrl != baseUrl || current.byokApiKey != apiKey {
            cloudSessionsByLocal.removeValue(forKey: identity.sessionId)
            mapping = nil
        }
        if mapping == nil {
            let resp = try await CloudAgentClient.shared.createSession(
                token: token, channel: channel, model: model, byokBaseUrl: baseUrl)
            try Task.checkCancellation()
            guard cloudRoundGuard.isCurrent(identity) else { throw CancellationError() }
            guard let sessionId = resp["session_id"] as? String, !sessionId.isEmpty else {
                throw CloudAgentClientError.badResponse("bad_session_response")
            }
            mapping = CloudSessionMapping(
                sessionId: sessionId,
                channel: channel,
                model: model,
                baseUrl: baseUrl,
                byokApiKey: apiKey,
            )
            cloudSessionsByLocal[identity.sessionId] = mapping
        }
        let session = mapping!

        var outcome = CloudTurnOutcome()
        let sessionId = session.sessionId
        let byokKey = session.byokApiKey.isEmpty ? nil : session.byokApiKey
        // 帧序管道：SSE reader 串行产帧 → MainActor 消费任务串行回灌（保序；流结束排空后收尾）
        let pipe = CloudFramePipe()
        // AG-UI v2 回合级翻译器（文本块聚合 / 工具参数累计，2026-11-28 M3）
        let translator = AgUiCloudTurnTranslator()
        let consumer = Task { @MainActor [weak self] in
            while let frame = await pipe.next() {
                self?.handleCloudFrame(frame, translator: translator, sessionId: sessionId, token: token,
                                       outcome: outcome, placeholderId: placeholderId, identity: identity)
            }
        }
        do {
            try await CloudAgentClient.shared.postMessage(
                token: token, sessionId: sessionId, content: text, byokApiKey: byokKey,
                // 界面语言（OpenUI 多语言）：与 ChatAgentBridge replyLanguage 同一解析规则
                replyLanguage: Self.currentReplyLanguage()
            ) { frame in
                pipe.send(frame)
            }
            pipe.finish()
        } catch {
            pipe.finish()
            consumer.cancel()
            throw error
        }
        _ = await consumer.value
        try Task.checkCancellation()
        return outcome
    }

    /// 单帧处理：AG-UI 翻译器事件分发 + 占位气泡更新 + 工具端执行 + 卡快照入队。
    private func handleCloudFrame(
        _ frame: AgUiFrame,
        translator: AgUiCloudTurnTranslator,
        sessionId: String,
        token: String,
        outcome: CloudTurnOutcome,
        placeholderId: String,
        identity: CloudRoundIdentity
    ) {
        guard cloudRoundGuard.isCurrent(identity) else { return }
        translator.onFrame(
            frame: frame,
            onEvent: { [weak self] (event: CloudTurnEvent) in
                guard let self, self.cloudRoundGuard.isCurrent(identity) else { return }
                outcome.reducer.onEvent(event: event)
                if event is CloudTurnEventAssistantText {
                    updateStreamingPlaceholder(placeholderId, content: outcome.reducer.state.answer)
                } else if event is CloudTurnEventStepStarted || event is CloudTurnEventStepFinished {
                    updateCloudSteps(placeholderId, steps: outcome.reducer.state.steps)
                } else if event is CloudTurnEventOpenUiCardDelta {
                    openUiStreamProgram = outcome.reducer.openUiPreviewOrNull // 瞬态内存轨；正式卡落库后让位
                } else if let e = event as? CloudTurnEventHtmlCard {
                    emitCloudHtmlCard(html: e.html, summary: e.summary)
                }
            },
            onToolRequest: { [weak self] (request: CloudDeviceToolRequest) in
                guard let self, self.cloudRoundGuard.isCurrent(identity) else { return }
                self.executeCloudTool(
                    requestId: request.requestId,
                    tool: request.tool,
                    args: CloudDeviceToolArgs.decode(request.argsJson),
                    sessionId: sessionId,
                    token: token,
                    identity: identity)
            }
        )
    }

    /// 端执行工具（shared IosCloudAgentToolBridge + run_gallery_script 无头沙盒）+ 上行；
    /// 图卡信封产物拦截上屏（HTML 不出端，对齐 Android CloudAgentTurnRunner；工具执行
    /// 不阻塞收帧循环，Android toolScope.launch 同构）。
    private func executeCloudTool(
        requestId: String, tool: String, args: [String: String],
        sessionId: String, token: String, identity: CloudRoundIdentity
    ) {
        Task { @MainActor in
            guard cloudRoundGuard.isCurrent(identity) else { return }
            let result: String
            if tool == "run_gallery_script" {
                result = await CloudAgentScriptRunner.shared.runScript(
                    code: args[CloudAgentScriptRunner.codeParam] ?? "",
                    languageTag: CloudAgentScriptRunner.bcp47LanguageTag())
            } else if let bridge = IosAgentComposition.shared.cloudAgentToolBridge {
                do {
                    result = try await bridge.execute(tool: tool, args: args)
                } catch {
                    result = "error: \(error.localizedDescription)"
                }
            } else {
                result = "error: tool_bridge_unavailable"
            }
            guard cloudRoundGuard.isCurrent(identity) else { return }
            var uplink = result
            if let artifact = CloudAgentScriptRunner.parseHtmlArtifact(result) {
                for card in artifact.cards {
                    emitCloudHtmlCard(html: card.html, summary: card.summary)
                }
                var payload: [String: Any] = [
                    "html_card": "emitted",
                    "summary": artifact.cards.map { $0.summary }.joined(separator: "；"),
                ]
                if let stats = artifact.stats, let data = stats.data(using: .utf8),
                   let value = try? JSONSerialization.jsonObject(with: data) {
                    payload["stats"] = value
                }
                if let json = try? JSONSerialization.data(withJSONObject: payload),
                   let text = String(data: json, encoding: .utf8) {
                    uplink = text
                }
            }
            guard cloudRoundGuard.isCurrent(identity) else { return }
            try? await CloudAgentClient.shared.postToolResult(
                token: token, sessionId: sessionId, requestId: requestId,
                ok: !result.hasPrefix("error:"), result: uplink)
        }
    }

    /// 云端 HTML 卡：HtmlCardSanitizer 清洗 → ok 落 HTML_CARD 消息 / rejected 降级 summary 纯文本。
    private func emitCloudHtmlCard(html: String, summary: String) {
        let sanitized = HtmlCardSanitizer.shared.sanitize(html: html)
        if let ok = sanitized as? HtmlCardSanitizerResultOk {
            appendHtmlCardMessage(html: ok.html, summary: summary.isEmpty ? nil : summary, display: nil)
        } else if !summary.isEmpty {
            // Rejected：summary 直接上屏纯文本（Android 并入答复文本的 iOS 简化——独立气泡）
            appendAssistantText(summary, modelUsed: nil, performance: nil)
        }
    }

    /// SSE 收尾：shared Reducer 产出有序最终消息，原生只负责数组更新与文件持久化。
    private func finishCloudTurn(
        outcome: CloudTurnOutcome, placeholderId: String, identity: CloudRoundIdentity
    ) {
        guard cloudRoundGuard.isCurrent(identity) else { return }
        removeStreamingPlaceholder(placeholderId, keepIfHasContent: false)
        let state = outcome.reducer.state
        let includeTrailingText = outcome.failure == nil && state.serverError == nil
        for final in state.persistedMessages(includeTrailingText: includeTrailingText) {
            messages.append(final.toChatMessage(
                id: UUID().uuidString,
                timestamp: Int64(Date().timeIntervalSince1970 * 1000)))
            touchThread(preview: final.preview)
        }
        openUiStreamProgram = nil
        if let failure = outcome.failure, isCloudRoundInFlight(failure) {
            appendAgentError(String(localized: "cloud.round_in_flight"))
        } else if let failure = outcome.failure {
            appendAgentError(cloudErrorText(
                (failure as? CloudAgentClientError)?.errorDescription ?? failure.localizedDescription))
        } else if let serverError = state.serverError {
            // 工具循环熔断 / 步数硬顶（服务端稳定原因码，shared cloudTurnErrorKind 判定）→ 与 Android 同一条五语文案
            if cloudTurnErrorKind(message: serverError) == CloudTurnErrorKind.loopStuck {
                appendAgentError(String(localized: "chat.agent_loop_stuck"))
            } else {
                appendAgentError(serverError)
            }
        }
        persist()
    }

    /// 占位气泡整条内容更新（云端无 token 流式，整条消息粒度更新——Android 同构）。
    private func updateStreamingPlaceholder(_ placeholderId: String, content: String) {
        guard let idx = messages.firstIndex(where: { $0.id == placeholderId }) else { return }
        messages[idx] = messages[idx].with(content: content, showCursor: true, isThinking: false)
    }

    private func updateCloudSteps(_ placeholderId: String, steps: [AgentStepUi]) {
        guard let idx = messages.firstIndex(where: { $0.id == placeholderId }) else { return }
        messages[idx] = messages[idx].with(
            isThinking: steps.isEmpty ? nil : false,
            agentSteps: steps)
    }

    /// 移除流式占位（保留语义：取消路径已有半截内容则保留正文转持久）。
    private func removeStreamingPlaceholder(_ placeholderId: String, keepIfHasContent: Bool) {
        guard let idx = messages.firstIndex(where: { $0.id == placeholderId }) else { return }
        let message = messages[idx]
        if keepIfHasContent, !message.content.isEmpty {
            messages[idx] = message.with(
                content: message.content, isStreaming: false, showCursor: false, isThinking: false,
                parts: [MessagePartText(partId: "p0", markdown: message.content, state: .done)],
                agentSteps: [])
        } else {
            messages.remove(at: idx)
        }
        persist()
    }

    private func appendAssistantText(_ text: String, modelUsed: String?, performance: LlmPerformance?) {
        messages.append(ChatMessage.make(
            type: .text, content: text, role: .assistant,
            modelUsed: modelUsed, performance: performance,
            parts: [MessagePartText(partId: "p0", markdown: text, state: .done)]))
        touchThread(preview: text)
    }

    private func appendAgentError(_ text: String) {
        messages.append(ChatMessage.make(
            type: .text, content: text, role: .assistant,
            parts: [MessagePartText(partId: "p0", markdown: text, state: .done)]))
        touchThread(preview: text)
        persist()
    }

    private func cloudErrorText(_ detail: String) -> String {
        let detail = detail.isEmpty ? String(localized: "cloud.unknown_error") : detail
        return String(format: String(localized: "cloud.inference_error"), detail)
    }

    /// OpenUI 卡交互态持久化：shared 纯函数同步更新 Parts 与 content 投影。
    func persistOpenUiViewState(messageId: String, viewState: String) {
        guard let idx = messages.firstIndex(where: { $0.id == messageId }),
              let part = messages[idx].parts.first(where: { $0 is MessagePartOpenUiCard })
                as? MessagePartOpenUiCard
        else { return }
        messages[idx] = messages[idx].withOpenUiViewState(partId: part.partId, viewState: viewState)
        persist()
    }

    /// 会话失效判定（HTTP 404 / session_not_found；403 配额类不重试）。
    private func isCloudSessionInvalid(_ error: Error) -> Bool {
        let message = (error as? CloudAgentClientError)?.errorDescription ?? ""
        return message.contains("HTTP 404") || message.localizedCaseInsensitiveContains("session_not_found")
    }

    /// 终结本地会话对应的云端会话（若有）并摘除映射（会话卫生，Android finishCloudSession 同口径）：
    /// 尽力而为通知服务端 close，失败仅记日志不阻断本地流程。
    private func finishCloudSession(localSessionId: String) {
        guard let mapping = cloudSessionsByLocal.removeValue(forKey: localSessionId) else { return }
        let token = UserDefaults.standard.string(forKey: "server_auth_token") ?? ""
        guard !token.isEmpty else { return }
        Task { @MainActor in
            do {
                try await CloudAgentClient.shared.finishSession(token: token, sessionId: mapping.sessionId)
            } catch {
                NSLog("PoLang:Chat finishCloudSession failed: \(error.localizedDescription)")
            }
        }
    }

    /// 409 round_in_flight 判定（per-user 跑轮互斥闸，双特征匹配防误判）。
    private func isCloudRoundInFlight(_ error: Error) -> Bool {
        let message = (error as? CloudAgentClientError)?.errorDescription ?? ""
        return message.contains("HTTP 409") && message.contains("round_in_flight")
    }

    /// 前置闸失败（登录/授权引导文案），非网络错误语义。
    private enum CloudTurnGate: LocalizedError {
        case loginRequired
        case consentRequired

        var errorDescription: String? {
            switch self {
            case .loginRequired: return String(localized: "cloud.agent_login_required")
            case .consentRequired: return String(localized: "cloud.agent_consent_required")
            }
        }
    }

    // MARK: - Turn 流式装配（M5 B2，对齐 Android feedToolOutput 消费形态）

    /// 引擎事件分发：① TextSnapshot 喂节奏器（content/textOverride 轨，不直接写 UI）；
    /// ② adapter 翻译为块级 TurnStreamEvent 逐个进 reducer，快照 parts 写回流式消息；
    /// ③ ToolInputStart → pendingToolName 透出（flattener 合成工具状态 item）+ 节奏器
    /// 清缓冲（工具调用后旧全文不得覆盖后续轮次文本）。
    private func handleStreamEvent(_ event: ChatStreamEvent, placeholderId: String) {
        if event is ChatStreamEventRoundStarted || event is ChatStreamEventToolCallStarted {
            resetLocalOpenUiPreview()
        }
        if let snapshot = event as? ChatStreamEventTextSnapshot {
            if localOpenUiPreviewLatched || LocalTurnOpenUiProjection.shouldPreview(
                text: snapshot.text, enabled: LocalTurnOpenUiProjection.enabled) {
                localOpenUiPreviewLatched = true
                pendingToolName = nil
                if let idx = messages.firstIndex(where: { $0.id == placeholderId }) {
                    messages[idx] = messages[idx].with(isThinking: false)
                }
                updateLocalOpenUiPreview(snapshot.text)
                return
            }
            pacing?.onTextSnapshot(fullText: snapshot.text)
            // 文本恢复 → 工具状态行收口（对齐 Android ChatViewModel.kt:1793-1796）
            pendingToolName = nil
        }
        let turnEvents = turnAdapter.onEvent(event: event)
        guard !turnEvents.isEmpty else { return }
        for turnEvent in turnEvents {
            _ = turnReducer.apply(event: turnEvent)
            if let started = turnEvent as? TurnStreamEventToolInputStart {
                // 双状态行契约：仅非卡片工具名透出状态行；卡片工具有类型化占位 part
                // 不走状态行（对齐 Android ChatViewModel.kt:1779 takeIf 排除两张卡工具）
                let isCardTool = started.toolName == TurnPartsReducer.companion.TOOL_DRAW_CHART
                    || started.toolName == TurnPartsReducer.companion.TOOL_RENDER_HTML
                pendingToolName =
                    (started.toolName.isEmpty || isCardTool) ? nil : started.toolName
                pacing?.reset()
            }
        }
        writeStreamingParts(placeholderId: placeholderId)
    }

    private func updateLocalOpenUiPreview(_ text: String) {
        localOpenUiPreviewTask?.cancel()
        let now = Date()
        let elapsedMs = now.timeIntervalSince(localOpenUiPreviewLastAt) * 1000
        let added = text.count - localOpenUiPreviewLastCount
        if localOpenUiPreviewLastCount == 0 || (added >= 48 && elapsedMs >= 80) {
            openUiStreamProgram = text
            localOpenUiPreviewLastAt = now
            localOpenUiPreviewLastCount = text.count
            return
        }
        localOpenUiPreviewTask = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: 80_000_000)
            guard let self, !Task.isCancelled, self.localOpenUiPreviewLatched else { return }
            self.openUiStreamProgram = text
            self.localOpenUiPreviewLastAt = Date()
            self.localOpenUiPreviewLastCount = text.count
        }
    }

    private func resetLocalOpenUiPreview() {
        localOpenUiPreviewTask?.cancel()
        localOpenUiPreviewTask = nil
        localOpenUiPreviewLatched = false
        localOpenUiPreviewLastAt = .distantPast
        localOpenUiPreviewLastCount = 0
        openUiStreamProgram = nil
    }

    /// reducer 当前 parts 快照写回流式消息（SKIE class 引用语义：with 复制 + 重赋值触发 @Published）。
    private func writeStreamingParts(placeholderId: String) {
        guard let idx = messages.firstIndex(where: { $0.id == placeholderId }) else { return }
        messages[idx] = messages[idx].with(parts: turnReducer.parts)
    }

    /// 工具产物回填（对齐 Android feedToolOutput ChatViewModel.kt:1086）：流式消息内
    /// 占位 part 原位填充（有占位替换同位置，无占位按到达序 append）。payload 由调用方
    /// 组装成最终 part（reducer 不解析产物）；锚定 toolName 优先，无同名占位降级任意。
    private func feedToolOutput(toolName: String, output: (String) -> MessagePart) {
        let toolCallId = turnReducer.oldestPendingToolCallId(toolName: toolName)
            ?? turnReducer.oldestPendingToolCallId(toolName: nil)
        guard let toolCallId,
              let idx = messages.lastIndex(where: { $0.isStreaming }) else { return }
        _ = turnReducer.apply(event: TurnStreamEventToolOutputAvailable(
            toolCallId: toolCallId, output: output(toolCallId)))
        messages[idx] = messages[idx].with(parts: turnReducer.parts)
        pendingToolName = nil
    }

    // MARK: - 会话管理（对齐 Android switchSession/newSession/renameSession/deleteSession）

    func cancelCloudTurn() {
        cloudRoundGuard.invalidate()
        cloudTurnTask?.cancel()
        cloudTurnTask = nil
        bridge?.cancelCurrent()
        isProcessing = false
        openUiStreamProgram = nil
    }

    /// 切换会话：换 UI 消息 + 换 bridge memory ID，持久化当前会话
    func switchSession(_ sessionId: String) {
        guard sessionId != currentSessionId else { return }
        cancelCloudTurn()
        persist()
        // 切会话：旧会话 pending 卡组过期（dismiss 反馈落库）
        gachaController.discardPending(sessionId: currentSessionId)
        currentSessionId = sessionId
        ChatHistoryStore.shared.currentSessionId = sessionId
        bridge?.setSessionId(id: sessionId)
        messages = ChatHistoryStore.shared.loadMessages(sessionId: sessionId)
        restoreGachaSelections()
        gachaRerolling = []
    }

    /// 新建会话并切换过去（顶栏 + / 侧栏 +）
    func newSession() {
        let sessionId = UUID().uuidString
        ChatHistoryStore.shared.upsertThread(ChatThread(
            sessionId: sessionId,
            title: String(localized: "New Chat")
        ))
        threads = ChatHistoryStore.shared.loadThreads()
        switchSession(sessionId)
    }

    /// 重命名会话（空白忽略；重命名后不再被自动标题覆盖）
    func renameSession(_ sessionId: String, newTitle: String) {
        let trimmed = newTitle.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty,
              var thread = threads.first(where: { $0.sessionId == sessionId }) else { return }
        thread.title = trimmed
        ChatHistoryStore.shared.upsertThread(thread)
        threads = ChatHistoryStore.shared.loadThreads()
    }

    /// 删除会话：删消息 + 会话记录 + 该会话 LLM 记忆；删除当前会话回退 default
    func deleteSession(_ sessionId: String) {
        if sessionId == currentSessionId { cancelCloudTurn() }
        finishCloudSession(localSessionId: sessionId) // 会话卫生：尽力通知服务端 close（防 running 僵尸堆积）
        ChatHistoryStore.shared.deleteThread(sessionId: sessionId)
        bridge?.clearHistory(sessionId: sessionId) { }
        // 删会话：该会话 pending 卡组过期（dismiss 反馈落库）
        gachaController.discardPending(sessionId: sessionId)
        if currentSessionId == sessionId {
            let fallback = ChatHistoryStore.defaultSessionId
            currentSessionId = fallback
            ChatHistoryStore.shared.currentSessionId = fallback
            bridge?.setSessionId(id: fallback)
            messages = ChatHistoryStore.shared.loadMessages(sessionId: fallback)
            restoreGachaSelections()
        }
        threads = ChatHistoryStore.shared.loadThreads()
    }

    /// 清空当前会话（顶栏 delete_sweep）：清当前会话消息 + 当前会话 LLM 记忆
    func clearHistory() {
        guard let bridge else { return }
        let sessionId = currentSessionId
        cancelCloudTurn()
        // 清空 = 语境重置：云端会话一并终结（下回合懒建新会话，Android 同口径）
        finishCloudSession(localSessionId: sessionId)
        // 清空：本会话 pending 卡组过期（dismiss 反馈落库）
        gachaController.discardPending(sessionId: sessionId)
        // UI 消息与预览同步清（文件操作不依赖异步回调，避免清记忆途中切会话漏清）
        messages = []
        gachaSelections = [:]
        gachaRerolling = []
        ChatHistoryStore.shared.clearMessages(sessionId: sessionId)
        touchThread(preview: "")
        bridge.clearCurrentHistory { }
    }

    deinit {
        cloudTurnTask?.cancel()
        actionWatcher?.cancel()
    }

    // MARK: - Streaming State Updates

    // streamingUpdate 已由节奏器 onPaced 内联替代（见 send() 中 pacing 创建）；
    // 工具调用文案已由 B2 pendingToolName + flattener TYPE_TOOL_STATUS item 承载

    /// 推理完成：一次 with 定稿正文 + 瞬态 parts 转持久轨——
    /// item key 由 whole 重建为 part 级，流式光标随之消失
    private func completeMessage(
        id: String,
        summary: String,
        errorMessage: String?,
        metrics: StreamMetrics? = nil
    ) {
        guard let idx = messages.firstIndex(where: { $0.id == id }) else { return }
        #if DEBUG
        DebugBypass.log("ChatMetrics", "prompt=\(metrics?.promptTokens?.int64Value ?? -1) completion=\(metrics?.completionTokens?.int64Value ?? -1) latency=\(metrics?.latencyMs ?? -1)")
        #endif
        let finalText: String
        if let errorMessage, !errorMessage.isEmpty {
            // 错误正文直接承载 content（commonMain 无独立 error 字段）
            finalText = errorMessage
            // 访客配额耗尽硬兜底（chat.yaml §4.1 triggers.quota_exceeded）：server 403 body
            // 全程透传到 errorMessage（contracts.md §2 已验证），含 "quota_exceeded" 即插提示 + 弹 sheet
            if isGuestMode, errorMessage.localizedCaseInsensitiveContains("quota_exceeded") {
                showGuestQuotaExhaustedNudge()
            }
        } else {
            finalText = summary.isEmpty ? String(localized: "(No response)") : summary
        }
        let existing = messages[idx]
        let performance = LocalTurnOpenUiProjection.performance(metrics: metrics) ?? existing.performance
        let openUiParts = errorMessage == nil
            ? LocalTurnOpenUiProjection.finalParts(
                summary: finalText,
                enabled: LocalTurnOpenUiProjection.enabled,
                existingParts: turnReducer.parts)
            : nil
        if let openUiParts {
            let card = openUiParts.compactMap { $0 as? MessagePartOpenUiCard }.first
            messages[idx] = ChatMessage.make(
                id: existing.id,
                type: .openuiCard,
                content: finalText,
                role: existing.role,
                modelUsed: existing.modelUsed,
                timestamp: existing.timestamp,
                performance: performance,
                parts: openUiParts)
            touchThread(preview: card?.fallbackSummary ?? finalText)
        } else {
            messages[idx] = existing.with(
                content: finalText, isStreaming: false, showCursor: false, isThinking: false,
                parts: persistedParts(fallbackText: finalText), performance: performance)
            touchThread(preview: finalText)
        }
        // turn 收尾：非卡片工具进行中的合成状态 item 随之消失
        pendingToolName = nil
        resetLocalOpenUiPreview()
        persist()
    }

    /// 瞬态 parts → 持久轨（对齐 Android persistedParts 语义）：
    /// - Text part 保留自身累积 markdown（content 轨 pacing 全文与 reducer 差分累计等价），
    ///   partId 就地沿用（txt-N 稳定锚，不重排），state 收敛 done；
    /// - 卡 part（OUTPUT_AVAILABLE）剔除——产物已/将由独立消息行承载，落库后 flattener
    ///   等值跳过仅对流式期生效，持久轨保留必双显；
    /// - INPUT_*/OUTPUT_ERROR 等瞬态态剔除（产物行或失败 item 不落库）；
    /// - 空产物兜底单 Text p0（错误路径无 reducer 活动）。
    private func persistedParts(fallbackText: String) -> [MessagePart] {
        let texts = turnReducer.parts.compactMap { part -> MessagePart? in
            guard let text = part as? MessagePartText, !text.markdown.isEmpty else { return nil }
            return MessagePartText(partId: text.partId, markdown: text.markdown, state: .done)
        }
        if texts.isEmpty {
            return [MessagePartText(partId: "p0", markdown: fallbackText, state: .done)]
        }
        return texts
    }

    // MARK: - UI Actions

    private func handleUiAction(_ dto: ChatUiActionDto) {
        switch dto.kind {
        case "text_reply":
            // 工具文本已作为 observation 回传 LLM（ChatToolService.dispatchCommand），
            // 最终答复经 onComplete 写入同一气泡；不追加独立气泡
            //（对齐 Android uiActions 收集器 TextReply → else{} 忽略，修复回复被切成多条）
            break
        case "error":
            // 对齐 Android：错误以 ❌ 气泡可见（ChatViewModel.kt:1419），不由 LLM 总结掩盖
            let text = "❌ \(dto.message)"
            messages.append(ChatMessage.make(
                type: .text, content: text, role: .assistant,
                parts: [MessagePartText(partId: "p0", markdown: text, state: .done)]))
            touchThread(preview: text)
            persist()
        case "success":
            if dto.message == "download_model" { break }
            // 对齐 Android describeCommandResult（ChatViewModel.kt:1409）：✅ 已执行 {command}
            let text = String(format: String(localized: "chat.command_executed"), dto.message)
            messages.append(ChatMessage.make(
                type: .text, content: text, role: .assistant,
                parts: [MessagePartText(partId: "p0", markdown: text, state: .done)]))
            touchThread(preview: text)
            persist()
        case "ai_optimize":
            // AI 一键优化：capability 仅产 observation（AiOptimizeBridge 固定预设路径），
            // 抽卡由 UI 层触发（chat.yaml §17 trigger——gacha 不入 LLM 工具链）
            handleAiOptimizeAction(dto)
        default:
            break
        }
    }

    // MARK: - AI 优化抽卡（chat.yaml §17）

    /// ai_optimize 动作 → 抽卡（draw）→ 出卡条消息（伴随 agent 文本气泡=场景解释句）
    /// 或降级单发（fallback_chain：unavailable / 缩略图全灭 / 无可用源图）。
    private func handleAiOptimizeAction(_ dto: ChatUiActionDto) {
        // ReAct 同轮可能重复派发（流式动作重放）：在途即忽略
        guard !gachaDrawInFlight else { return }
        gachaDrawInFlight = true
        let sessionId = currentSessionId
        let messageId = UUID().uuidString
        let imageUri = dto.imageUri
        let fallbackUri = lastUserImageUri()
        Task { @MainActor in
            defer { gachaDrawInFlight = false }
            let outcome = await gachaController.draw(
                messageId: messageId,
                imageUri: imageUri,
                sessionId: sessionId,
                fallbackImageUri: fallbackUri)
            // 抽卡期间切了会话：按过期处理（dismiss 反馈落库），不向新会话插入消息
            guard currentSessionId == sessionId else {
                gachaController.discardPending(sessionId: sessionId)
                return
            }
            switch outcome {
            case .candidates(let payload, let explanation):
                messages.append(ChatMessage.make(
                    id: messageId, type: .optimizeCandidates, content: explanation,
                    role: .assistant, optimizeCandidates: payload,
                    parts: [MessagePartOptimizeCandidates(partId: "p0", group: payload)]))
                // 选中态初值 = 推荐卡（KeepOriginal=-1 不预选）
                gachaSelections[messageId] = Int(payload.recommendedIndex)
                touchThread(preview: explanation)
                persist()
            case .fallback(let imagePath, let explanation):
                // 降级单发：含图（固定预设全尺寸渲染落盘）或纯文本解释
                // 图消息走 IMAGE（agent）契约（FillWidth 240 完整显示，chat.yaml §5 image_content.agent_image）
                if let imagePath {
                    messages.append(ChatMessage.make(
                        type: .image, content: explanation, role: .assistant,
                        imageUri: imagePath,
                        parts: [MessagePartImage(partId: "p0", ref: imagePath, saved: false)]))
                } else {
                    messages.append(ChatMessage.make(
                        type: .text, content: explanation, role: .assistant,
                        parts: [MessagePartText(partId: "p0", markdown: explanation, state: .done)]))
                }
                touchThread(preview: explanation)
                persist()
            }
        }
    }

    /// 卡条 interactive 判定（pending 组存在；过期即只读——无按钮行、不改选中）
    func isGachaInteractive(_ messageId: String) -> Bool {
        gachaController.hasPending(messageId)
    }

    /// 点卡：改选中（全屏预览由 ChatView onCardTap 打开）
    func selectGachaCard(messageId: String, index: Int) {
        gachaSelections[messageId] = index
    }

    /// 换一组：以 usedFingerprints 为 exclude 重抽 → 覆写原消息候选（drawIndex+1）
    func rerollGacha(messageId: String) {
        guard !gachaRerolling.contains(messageId),
              messages.contains(where: { $0.id == messageId && $0.type == .optimizeCandidates }) else { return }
        gachaRerolling.insert(messageId)
        Task { @MainActor in
            defer { gachaRerolling.remove(messageId) }
            switch await gachaController.reroll(messageId: messageId) {
            case .replaced(let payload, let explanation):
                // 覆写原消息候选与伴随解释（await 后按 id 重找——列表可能已变动）
                guard let idx = messages.firstIndex(where: { $0.id == messageId }) else { return }
                messages[idx] = messages[idx].with(
                    content: explanation, optimizeCandidates: payload,
                    parts: [MessagePartOptimizeCandidates(partId: "p0", group: payload)])
                gachaSelections[messageId] = Int(payload.recommendedIndex)
                persist()
            case .unavailable:
                // 引擎不可用/重抽全灭：pending 保持不动，卡条仍可确认既有卡
                unavailableNotice = String(localized: "chat_gacha_reroll_unavailable")
            }
        }
    }

    /// 就用这张：全尺寸渲染 → 落 Documents/chat_edits → 原消息改写为 editResult
    /// （saved=false 语义——文件仅落 App 沙盒，气泡文案不标注「已存相册」；
    /// 失败 pending 已回填，卡条保持可重试 + toast）
    func confirmGacha(messageId: String) {
        guard let selection = gachaSelections[messageId], selection >= 0,
              let msg = messages.first(where: { $0.id == messageId && $0.type == .optimizeCandidates }) else { return }
        let sessionId = currentSessionId
        let explanation = msg.content
        Task { @MainActor in
            guard let path = await gachaController.confirm(messageId: messageId, candidateIndex: selection) else {
                unavailableNotice = String(localized: "chat_gacha_confirm_failed")
                return
            }
            // 渲染期间切了会话：反馈已落库、图已写盘，仅放弃 UI 改写（不污染新会话）
            guard currentSessionId == sessionId else { return }
            if let idx = messages.firstIndex(where: { $0.id == messageId }) {
                // 原地改写：make 重建（type 转 image + 清 optimizeCandidates——with 不支持置 nil），
                // 气泡正文保留场景解释句，图换为全尺寸渲染结果（保留 id/timestamp 稳定列表）
                // （IMAGE（agent）契约：对齐 Android confirm 改写 type="agent_image"）
                messages[idx] = ChatMessage.make(
                    id: messageId, type: .image, content: explanation,
                    role: .assistant, timestamp: msg.timestamp, imageUri: path,
                    parts: [MessagePartImage(partId: "p0", ref: path, saved: false)])
                gachaSelections.removeValue(forKey: messageId)
                touchThread(preview: explanation)
                persist()
            } else {
                messages.append(ChatMessage.make(
                    type: .image, content: explanation, role: .assistant,
                    imageUri: path,
                    parts: [MessagePartImage(partId: "p0", ref: path, saved: false)]))
                persist()
            }
        }
    }

    /// 兜底链：会话最近一张用户图标识（LLM 未传/解析失败时以其为优化目标）
    private func lastUserImageUri() -> String? {
        messages.last(where: { message in message.role == .user && message.imageUri != nil })?.imageUri
    }

    /// 历史载入后恢复卡条选中态（初值=recommendedIndex）。pending 组为进程级内存态，
    /// 冷启后一律只读过期（ChatView interactive=false）；selections 仅驱动渲染。
    private func restoreGachaSelections() {
        var restored: [String: Int] = [:]
        for msg in messages where msg.type == .optimizeCandidates {
            if let payload = msg.optimizeCandidates {
                restored[msg.id] = Int(payload.recommendedIndex)
            }
        }
        gachaSelections = restored
    }

    // MARK: - 会话标题与索引

    /// 首条用户消息自动生成标题：仅当标题仍为默认值时覆盖（对齐 Android updateSessionTitleIfDefault）
    private func autoTitleIfNeeded(firstUserText: String) {
        guard var thread = threads.first(where: { $0.sessionId == currentSessionId }) else {
            // default 会话首次发消息时补建会话记录（对齐 Android ensureSessionExists）
            let thread = ChatThread(
                sessionId: currentSessionId,
                title: Self.sanitizeTitle(firstUserText)
            )
            ChatHistoryStore.shared.upsertThread(thread)
            threads = ChatHistoryStore.shared.loadThreads()
            return
        }
        guard Self.isDefaultTitle(thread.title) else { return }
        thread.title = Self.sanitizeTitle(firstUserText)
        ChatHistoryStore.shared.upsertThread(thread)
        threads = ChatHistoryStore.shared.loadThreads()
    }

    /// 更新会话预览与更新时间（对齐 Android touchSession）
    private func touchThread(preview: String) {
        guard var thread = threads.first(where: { $0.sessionId == currentSessionId }) else { return }
        thread.updatedAt = Date()
        thread.lastMessagePreview = String(preview.prefix(50))
        ChatHistoryStore.shared.upsertThread(thread)
        threads = ChatHistoryStore.shared.loadThreads()
    }

    /// 默认标题判定（对齐 Android isDefaultTitle：空 / "New Chat" / "Chat" 及其本地化形式）
    private static func isDefaultTitle(_ title: String) -> Bool {
        if title.isEmpty { return true }
        // 英文常量 fallback（历史数据）+ 当前语言本地化形式，避免非英文下漏判
        let newChatEn = "New Chat"
        let chatEn = "Chat"
        if title == newChatEn || title == chatEn { return true }
        return title == String(localized: "New Chat") || title == String(localized: "Chat")
    }

    /// 标题清洗（对齐 Android ChatTitleGenerator.sanitizeTitle：
    /// 去首尾标点、换行/连续空白折叠、>20 字符截断加 …）
    static func sanitizeTitle(_ content: String) -> String {
        let fallback = String(localized: "New Chat")
        let trimmed = content.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return fallback }

        let trimChars = CharacterSet(charactersIn: ".,!?;:。，！？；：\"'「」『』()（）[]【】{}")
        let collapsed = trimmed
            .components(separatedBy: .newlines).joined(separator: " ")
            .components(separatedBy: .whitespaces).filter { !$0.isEmpty }.joined(separator: " ")
        var cleaned = collapsed.trimmingCharacters(in: trimChars)

        if cleaned.count > 20 {
            cleaned = String(cleaned.prefix(20)).trimmingCharacters(in: trimChars) + "…"
        }
        return cleaned.isEmpty ? fallback : cleaned
    }

    // MARK: - CHART（LLM draw_chart → ChartJsEngine 渲染 + 手动 demo）

    /// 追加一条 CHART 消息（图卡）。LLM draw_chart（经 IosChartCapability → ChartRendererBridge.onChart）
    /// 与 /chart 手动 demo 共用此落点。
    private func appendChartMessage(svg: String, summary: String) {
        // M5 B2 双路径（对齐 Android emitChartMessage）：
        // ① feedToolOutput 回填流式占位 part（draw_chart 走 LLM 链路时 reducer 有 pending
        //    toolCall，ToolInputStart 占位 → OUTPUT_AVAILABLE 原位填充；手动 demo 无 reducer
        //    活动则跳过）；
        // ② 追加独立 CHART 产物行——flattener 流式期按「产物行已在列表」等值跳过已填充
        //    占位 part（双显禁止），turn 收尾转持久轨时占位 part 剔除、产物行独存。
        feedToolOutput(toolName: TurnPartsReducer.companion.TOOL_DRAW_CHART) { toolCallId in
            MessagePartChart(partId: toolCallId, svg: svg, state: .outputAvailable)
        }
        // 双显禁止契约：content 承载 svg 本体（persisted payloads 集合来自消息行 content），
        // summary 仅作 touchThread 预览
        messages.append(ChatMessage.make(
            type: .chart, content: svg, role: .assistant, chartSvg: svg,
            parts: [MessagePartChart(partId: "p0", svg: svg, state: .outputAvailable)]))
        touchThread(preview: summary)
        persist()
    }

    /// 手动触发一张示例图，验证 ChartJsEngine(JSCore+chart_bootstrap.js) → ChartSvgCard 端到端。
    private func emitChartDemo() {
        guard let r = ChartJsEngine.render(
            type: "bar", title: "Chart Demo",
            labels: ["A", "B", "C", "D"], values: [3, 7, 2, 5], unit: nil
        ) else { return }
        appendChartMessage(svg: r.svg, summary: r.summary)
    }

    /// /charttool：经 CapabilityRegistry 派发 DrawChart，跑通完整触发链（不依赖 LLM）。
    /// 图卡经 ChartRendererBridge.onChart 追加；此处仅兜底 dispatch 失败。
    private func emitChartViaToolChain() {
        guard let bridge else { return }
        bridge.dispatchDrawChart(
            type: "bar", title: "Chart via draw_chart",
            labels: ["一月", "二月", "三月"], valuesCsv: "10,15,8", unit: "张"
        ) { [weak self] _, errorMessage in
            Task { @MainActor in
                guard let self, let errorMessage, !errorMessage.isEmpty else { return }
                let text = String(format: String(localized: "chat.chart_failed"), errorMessage)
                self.messages.append(ChatMessage.make(
                    type: .text, content: text, role: .assistant,
                    parts: [MessagePartText(partId: "p0", markdown: text, state: .done)]))
                self.persist()
            }
        }
    }

    // MARK: - HTML 卡双形态（M5 B4，chat.yaml §13：render_html → sanitize → 沙箱 WebView）

    /// render_html 产物落点（LLM 链路 / 手动 demo 共用入口，对齐 Android handleRenderHtml）：
    /// 清洗通过 → HTML_CARD 消息；清洗拒绝 → 流式占位 part 置 OUTPUT_ERROR（瞬态，不落产物行）。
    private func handleRenderHtmlOutcome(_ outcome: RenderHtmlBridge.Outcome) {
        switch outcome {
        case .ok(let html, let summary, let display):
            appendHtmlCardMessage(html: html, summary: summary, display: display)
        case .rejected(let reason):
            feedToolError(toolName: TurnPartsReducer.companion.TOOL_RENDER_HTML, reason: reason)
        }
    }

    /// 追加一条 HTML_CARD 消息（双路径对齐 appendChartMessage）：
    /// ① feedToolOutput 回填流式占位 part（render_html 走 LLM 链路时 reducer 有 pending
    ///    toolCall，ToolInputStart 占位 → OUTPUT_AVAILABLE 原位填充；手动 demo 无 reducer
    ///    活动则跳过）；② 追加独立产物行（双显禁止契约：content 承载 html 本体 + parts 双写）。
    private func appendHtmlCardMessage(html: String, summary: String?, display: String?) {
        let meta = HtmlCardMeta(
            display: display, displayMode: nil, measuredHeightPx: nil, summary: summary)
        feedToolOutput(toolName: TurnPartsReducer.companion.TOOL_RENDER_HTML) { toolCallId in
            MessagePartHtmlCard(
                partId: toolCallId, html: html, meta: meta, state: .outputAvailable)
        }
        messages.append(ChatMessage.make(
            type: .htmlCard, content: html, role: .assistant,
            htmlContent: html, htmlCardMeta: meta,
            parts: [MessagePartHtmlCard(
                partId: "p0", html: html, meta: meta, state: .outputAvailable)]))
        touchThread(preview: summary ?? String(localized: "chat.html_card_generated"))
        persist()
    }

    /// 工具失败回填（render_html sanitize 拒绝等）：镜像 feedToolOutput——流式占位 part
    /// 原位置 OUTPUT_ERROR；瞬态错误态不落独立产物行（flattener 路由 TYPE_TOOL_ERROR）。
    private func feedToolError(toolName: String, reason: String) {
        let toolCallId = turnReducer.oldestPendingToolCallId(toolName: toolName)
            ?? turnReducer.oldestPendingToolCallId(toolName: nil)
        guard let toolCallId,
              let idx = messages.lastIndex(where: { $0.isStreaming }) else { return }
        _ = turnReducer.apply(event: TurnStreamEventToolOutputError(
            toolCallId: toolCallId, errorText: reason))
        messages[idx] = messages[idx].with(parts: turnReducer.parts)
        pendingToolName = nil
    }

    /// HTML 卡形态终判持久化（HtmlCardView.onDisplayFinalized 回调，chat.yaml §13 routing）：
    /// displayMode 一经终判不再跳变。with() 无 htmlCardMeta 参 → make 重建（保留 id/timestamp）；
    /// parts 内 MessagePartHtmlCard 同步重建带终判 meta。
    func updateHtmlCardDisplay(
        messageId: String, displayMode: HtmlCardDisplayMode, measuredHeightPx: Int32?
    ) {
        guard let idx = messages.firstIndex(where: { $0.id == messageId }),
              let oldMeta = messages[idx].htmlCardMeta else { return }
        // SKIE：HtmlCardMeta 构造器 Int? 参以 KotlinInt? 形态暴露（属性读取已重映射 Int32?）
        let newMeta = HtmlCardMeta(
            display: oldMeta.display, displayMode: displayMode,
            measuredHeightPx: measuredHeightPx.map { KotlinInt(int: $0) },
            summary: oldMeta.summary)
        let newParts = messages[idx].parts.map { part -> MessagePart in
            guard let card = part as? MessagePartHtmlCard else { return part }
            return MessagePartHtmlCard(
                partId: card.partId, html: card.html, meta: newMeta, state: card.state)
        }
        let old = messages[idx]
        messages[idx] = ChatMessage.make(
            id: old.id, type: old.type, content: old.content, role: old.role,
            timestamp: old.timestamp, htmlContent: old.htmlContent,
            htmlCardMeta: newMeta, parts: newParts)
        persist()
    }

    /// /html：短 HTML 卡 demo（表格 + 链接，INLINE 动态测高定案；spec §14 冒烟，不经 bridge）
    private func emitHtmlCardDemo() {
        appendHtmlCardMessage(html: Self.demoInlineHtml, summary: "HTML Card Demo", display: nil)
    }

    /// /htmlpage：超一屏长文 demo（首测 > 1.0 屏 → 自动转 FULLPAGE 预览 + 全屏查看器）
    private func emitHtmlFullpageDemo() {
        appendHtmlCardMessage(html: Self.demoFullpageHtml, summary: "HTML Fullpage Demo", display: nil)
    }

    /// demo 短卡：一段表格（INLINE 目标形态，测高 < 1.0 屏）
    private static let demoInlineHtml = """
    <div style="font-family:-apple-system,sans-serif;padding:12px">
      <h3 style="margin:0 0 8px">Photo Stats</h3>
      <table style="width:100%;border-collapse:collapse">
        <tr><th style="text-align:left;padding:4px 6px;border-bottom:1px solid #ddd">Month</th><th style="text-align:right;padding:4px 6px;border-bottom:1px solid #ddd">Photos</th></tr>
        <tr><td style="padding:4px 6px">Jan</td><td style="text-align:right;padding:4px 6px">128</td></tr>
        <tr><td style="padding:4px 6px">Feb</td><td style="text-align:right;padding:4px 6px">96</td></tr>
        <tr><td style="padding:4px 6px">Mar</td><td style="text-align:right;padding:4px 6px">204</td></tr>
      </table>
      <p style="margin:8px 0 0;font-size:13px;color:#888">Tap links open in preview.</p>
    </div>
    """

    /// demo 长文：多段落 + 表格超一屏（触发 FULLPAGE 自动转换阈值）
    private static let demoFullpageHtml = """
    <div style="font-family:-apple-system,sans-serif;padding:16px;line-height:1.6">
      <h2>Gallery Weekly Report</h2>
      <p>This is a long-form HTML card designed to exceed one screen height, so the first measured height crosses the 1.0&times;screen threshold and the card converts to FULLPAGE preview.</p>
      <h3>Highlights</h3>
      <ul>
        <li>Total photos scanned: 3,482</li>
        <li>New tags generated: 412</li>
        <li>Duplicates found: 57</li>
        <li>People clusters updated: 18</li>
      </ul>
      <h3>Breakdown by Month</h3>
      <table style="width:100%;border-collapse:collapse">
        <tr><th style="text-align:left;padding:4px 6px;border-bottom:1px solid #ddd">Month</th><th style="text-align:right;padding:4px 6px;border-bottom:1px solid #ddd">Photos</th><th style="text-align:right;padding:4px 6px;border-bottom:1px solid #ddd">Tags</th></tr>
        <tr><td style="padding:4px 6px">January</td><td style="text-align:right;padding:4px 6px">412</td><td style="text-align:right;padding:4px 6px">58</td></tr>
        <tr><td style="padding:4px 6px">February</td><td style="text-align:right;padding:4px 6px">388</td><td style="text-align:right;padding:4px 6px">52</td></tr>
        <tr><td style="padding:4px 6px">March</td><td style="text-align:right;padding:4px 6px">521</td><td style="text-align:right;padding:4px 6px">77</td></tr>
        <tr><td style="padding:4px 6px">April</td><td style="text-align:right;padding:4px 6px">466</td><td style="text-align:right;padding:4px 6px">63</td></tr>
        <tr><td style="padding:4px 6px">May</td><td style="text-align:right;padding:4px 6px">609</td><td style="text-align:right;padding:4px 6px">88</td></tr>
        <tr><td style="padding:4px 6px">June</td><td style="text-align:right;padding:4px 6px">574</td><td style="text-align:right;padding:4px 6px">74</td></tr>
      </table>
      <h3>Notes</h3>
      <p>The scanner ran on-device with the Qwen3-VL model; no media left the device. Tag quality improved after the Florence-2 pass was re-tuned for landscape shots. Duplicate detection now compares perceptual hashes before pixel diffs, cutting false positives by roughly a third.</p>
      <p>Next week the model will be swapped to the quantized build to reduce warm-up time on first scan. Cache invalidation follows the album change token so incremental scans stay consistent.</p>
      <p style="margin-top:16px;font-size:13px;color:#888">Generated on-device &middot; demo content</p>
    </div>
    """

    // MARK: - run_gallery_script（LLM run_gallery_script → JsRuntime 端侧沙箱 + 确定性 demo）

    /// /runscript：经 CapabilityRegistry 派发 ExecuteScript，跑通 run_gallery_script 完整触发链（不依赖 LLM）。
    /// 脚本 `await bridge.callAsync('gallery.summary')` 取相册盘点并组合成可读文案，return 后作为 agent 文本消息追加。
    private func emitRunScriptDemo() {
        guard let bridge else { return }
        // JS：${...} 是 JS 模板插值（非 Swift \( )，原样透传给 JsCoreEngine。
        let script = """
        const s = await bridge.callAsync('gallery.summary', {});
        return `相册共 ${s.totalMedia} 个媒体（照片 ${s.totalPhotos}、视频 ${s.totalVideos}）；` +
          `已打标 ${s.labeledCount}，未打标 ${s.unlabeledCount}；人物聚类 ${s.personClusterCount}（已命名 ${s.namedPersonCount}）。`;
        """
        bridge.dispatchRunScript(code: script) { [weak self] result, errorMessage in
            Task { @MainActor in
                guard let self else { return }
                if let errorMessage, !errorMessage.isEmpty {
                    let text = String(format: String(localized: "chat.script_failed"), errorMessage)
                    self.messages.append(ChatMessage.make(
                        type: .text, content: text, role: .assistant,
                        parts: [MessagePartText(partId: "p0", markdown: text, state: .done)]))
                } else {
                    self.messages.append(ChatMessage.make(
                        type: .text, content: result, role: .assistant,
                        parts: [MessagePartText(partId: "p0", markdown: result, state: .done)]))
                }
                self.persist()
            }
        }
    }

    // MARK: - EDIT_RESULT（chat EDIT → 编辑器 → 结果图回链）

    /// 追加编辑结果消息（图=Documents/chat_edits 文件路径；文案标注已存相册——iOS 编辑器
    /// 保存时已入库，与 Android「chat 内保存按钮」为有意分歧，见 plan 范围裁决）。
    private func appendEditResultMessage(imagePath: String) {
        let caption = String(localized: "Edit complete. Result saved to Photos.")
        messages.append(ChatMessage.make(
            type: .editResult, content: caption, role: .assistant,
            imageUri: imagePath, imageSaved: true,
            parts: [MessagePartEditResult(
                partId: "p0", ref: imagePath, description: caption,
                suggestions: [], saved: true)]))
        touchThread(preview: caption)
        persist()
    }

    /// /editdemo：生成一张渐变图落盘并追加编辑结果消息（确定性验证渲染链，不经编辑器）。
    private func emitEditResultDemo() {
        let size = CGSize(width: 600, height: 400)
        let renderer = UIGraphicsImageRenderer(size: size)
        let image = renderer.image { ctx in
            let colors = [UIColor.systemBlue.cgColor, UIColor.systemTeal.cgColor]
            let gradient = CGGradient(colorsSpace: CGColorSpaceCreateDeviceRGB(),
                                      colors: colors as CFArray, locations: [0, 1])!
            ctx.cgContext.drawLinearGradient(
                gradient, start: .zero,
                end: CGPoint(x: size.width, y: size.height), options: []
            )
        }
        guard let data = image.jpegData(compressionQuality: 0.9),
              let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first else { return }
        let dir = docs.appendingPathComponent("chat_edits", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let url = dir.appendingPathComponent("demo-\(UUID().uuidString).jpg")
        do {
            try data.write(to: url)
            appendEditResultMessage(imagePath: url.path)
        } catch {
            let text = "demo 图片写入失败：\(error.localizedDescription)"
            messages.append(ChatMessage.make(
                type: .text, content: text, role: .assistant,
                parts: [MessagePartText(partId: "p0", markdown: text, state: .done)]))
            persist()
        }
    }

    // MARK: - Persistence

    private func persist() {
        // 只持久化非流式消息，落当前会话文件
        var persisted = messages.filter { !$0.isStreaming }
        #if DEBUG
        // -chatMdDemo torture 消息哨兵过滤（不落盘）
        persisted.removeAll { $0.id == Self.tortureMessageId }
        #endif
        ChatHistoryStore.shared.saveMessages(sessionId: currentSessionId, messages: persisted)
    }
}

#if DEBUG
extension ChatViewModel {

    /// torture 消息哨兵 id（persist() DEBUG 过滤依据）
    static let tortureMessageId = "chatmd-demo-torture"

    /// -chatMdDemo torture 样本：覆盖 §5 契约全语法面（标题阶梯/强调/删除线/行内代码/
    /// 链接/自动链接/有序无序/任务列表/引用/分割线/围栏+缩进代码块/CJK 表格）。
    static let tortureMarkdown: String = """
        # 一级标题 H1
        ## 二级标题 H2
        ### 三级标题 H3

        正文段落：**加粗**、*斜体*、~~删除线~~、`inline_code()` 行内代码、\
        [链接示例](https://example.com) 与自动链接 https://polang.app 混排。\
        第二行接同段落（软换行）。

        另一段落，验证段落间距与 16/24 行高。CJK 混排 the quick brown fox。

        - 无序列表项一
        - 无序列表项二（含 `code`）
          - 嵌套子项
        1. 有序列表项一
        2. 有序列表项二

        - [x] 已完成任务
        - [ ] 待办任务

        > 引用块：斜体风格。blockquote italic style check。
        > 第二行引用。

        ---

        | 项目 | 数量 | 备注 |
        | --- | --- | --- |
        | 媒体总数 | 507 | CJK 全角字计宽验证 |
        | 照片 Photos | 493 张 | mixed 混排 |
        | 视频 | 14 个 | ok |

        ```swift
        func render(markdown: String) -> some View {
            // 围栏代码块：等宽 0.80 缩放 + 横滚（长行不折行）
            let veryLongLine = "这是一行特别特别特别特别特别特别特别特别特别特别特别特别特别长的代码注释 long long long long line"
            return MarkdownView(content: markdown, theme: .polangChat)
        }
        ```

        缩进代码块（4 空格，MARKDOWN 段内同待遇）：

            indented code block
            second line 也是代码
        """
}
#endif
