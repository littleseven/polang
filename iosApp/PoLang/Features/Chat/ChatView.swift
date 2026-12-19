import SwiftUI
import Photos
import PhotosUI
import SharedKit
import MarkdownUI

/// Chat 主视图（1:1 对标 Android ChatScreen.kt）。
/// spec: specs/screens/chat.yaml
struct ChatView: View {
    /// 返回动作（pager 场景 = 回相册页）；nil 时返回键占位
    var onBack: (() -> Void)? = nil
    /// EDIT 意图：跳 PhotoEditorScreen(localIdentifier:)（MainTabView 接线）
    var onEditImage: ((String) -> Void)? = nil
    /// 任务中心入口（task-center.yaml §6：顶栏 trailing 首枚 → MainNavigationRouter.showTaskCenter）
    var onOpenTaskCenter: (() -> Void)? = nil

    @StateObject private var viewModel = ChatViewModel()
    @State private var showCleanupPlan = false
    @StateObject private var cleanupRoutine = CleanupRoutineCoordinator.shared
    @State private var mediaPreview: ChatMediaPreviewTarget?
    @State private var showMediaPreviewUnavailable = false
    @EnvironmentObject private var container: AppContainer
    @State private var inputText = ""
    @FocusState private var inputFocused: Bool
    @State private var showClearConfirm = false
    @State private var isSidebarOpen = false
    @State private var showPhotoPicker = false
    /// 「自己的 Token」入口：全屏打开设置·远程模型页（chat.yaml §4.1 secondary_cta）
    @State private var showTokenConfig = false
    /// HTML 卡 FULLPAGE 全屏查看器（chat.yaml §13：卡内「查看完整内容」进入）
    @State private var htmlFullpage: HtmlFullpagePayload? = nil
    /// HTML 卡外链浮层（非 http(s) 之外的导航/新窗口链接，页内 WebView 预览）
    @State private var htmlLinkURL: URL? = nil
    /// 任务中心角标计数（task-center.yaml §6：工程师活跃 + 后台活跃合并；iOS 无工程师
    /// 数据链工程师活跃恒 0，实际 = registry.activeCount——台账登记差异）
    @State private var activeTaskCount = 0

    var body: some View {
        ZStack(alignment: .leading) {
            VStack(spacing: 0) {
                chatTopBar

                if viewModel.messages.isEmpty {
                    // 包 ScrollView：系统键盘避让对 ScrollView 生效（greedy VStack 不生效→输入栏被遮）。
                    // GeometryReader 给 ChatEmptyState 明确全高，保内部居中布局不被 ScrollView 破坏；
                    // v3 内容超高可滚（chat.yaml §4 scrollable: true）。
                    GeometryReader { geo in
                        ScrollView {
                            ChatEmptyState(
                                isGuestMode: viewModel.isGuestMode,
                                onExampleTap: { prompt in
                                    viewModel.send(prompt)  // 直接发送，不填充输入框
                                },
                                onGuestLinkTap: { viewModel.openRegistrationSheet() }
                            )
                            .frame(width: geo.size.width)
                            .frame(minHeight: geo.size.height)
                        }
                        .scrollDismissesKeyboard(.interactively)
                    }
                    .contentShape(Rectangle())
                    .onTapGesture { inputFocused = false }  // 点空白收键盘
                } else {
                    messageList  // 内含 .scrollDismissesKeyboard：下滑收键盘
                }

                inputBar
            }

            // 会话历史侧栏（spec §2.5）：常驻渲染 + offset 抽屉（条件插入在真机上偶发不展开）
            Color.black.opacity(isSidebarOpen ? 0.3 : 0)
                .ignoresSafeArea()
                .allowsHitTesting(isSidebarOpen)
                .onTapGesture { withAnimation { isSidebarOpen = false } }

            ChatThreadSidebarView(
                threads: viewModel.filteredThreads,
                currentSessionId: viewModel.currentSessionId,
                searchQuery: $viewModel.searchQuery,
                onThreadSelected: { sessionId in
                    viewModel.switchSession(sessionId)
                    withAnimation { isSidebarOpen = false }
                },
                onNewChat: {
                    viewModel.newSession()
                    withAnimation { isSidebarOpen = false }
                },
                onRename: { sessionId, newTitle in
                    viewModel.renameSession(sessionId, newTitle: newTitle)
                },
                onDelete: { sessionId in
                    viewModel.deleteSession(sessionId)
                },
                onDismiss: { withAnimation { isSidebarOpen = false } }
            )
            .offset(x: isSidebarOpen ? 0 : -300)
            .allowsHitTesting(isSidebarOpen)
            .accessibilityHidden(!isSidebarOpen)

            // HTML 卡浮层层级（M5 B4，chat.yaml §13）：FULLPAGE 查看器压消息列表，
            // 外链浮层再压查看器（Android 逐层 overlay 的 iOS zIndex 叠层对等实现）
            if let payload = htmlFullpage {
                HtmlFullpageViewer(
                    payload: payload,
                    onClose: { htmlFullpage = nil },
                    onOpenLink: { url in htmlLinkURL = url },
                    onOpenMedia: openHtmlMedia
                )
                .zIndex(10)
            }
            if let url = htmlLinkURL {
                HtmlLinkPreviewOverlay(url: url, onClose: { htmlLinkURL = nil })
                    .zIndex(11)
            }
        }
        .background(Color(.systemBackground).ignoresSafeArea())
        .onAppear {
            if let bridge = container.chatBridge {
                viewModel.configure(bridge: bridge)
            }
            viewModel.onEditImage = { lid in self.onEditImage?(lid) }
            cleanupRoutine.setChatActive(true)
        }
        .onDisappear { cleanupRoutine.setChatActive(false) }
        .onReceive(NotificationCenter.default.publisher(for: .cleanupReminderDidChange)) { note in
            if (note.object as? String) == viewModel.currentSessionId {
                viewModel.reloadCurrentSession()
            }
        }
        .fullScreenCover(isPresented: $showCleanupPlan) {
            CleanupPlanApprovalView()
        }
        // 任务中心角标（SKIE StateFlow 直订阅；KotlinInt 边界 .int32Value 落地）
        .task {
            for await count in container.userTaskRegistry.activeCount {
                activeTaskCount = Int(count.int32Value)
            }
        }
        // 任务中心工程师列表项整卡点击 → 切到该任务所在会话（US-15 锚定降级）
        .onReceive(NotificationCenter.default.publisher(for: .taskCenterOpenChatSession)) { note in
            if let sessionId = note.object as? String {
                viewModel.switchSession(sessionId)
            }
        }
        .confirmationDialog(
            String(localized: "Clear conversation?"),
            isPresented: $showClearConfirm,
            titleVisibility: .visible
        ) {
            Button(String(localized: "Clear"), role: .destructive) {
                viewModel.clearHistory()
            }
            Button(String(localized: "Cancel"), role: .cancel) {}
        }
        .alert(
            String(localized: "Unavailable"),
            isPresented: Binding(
                get: { viewModel.unavailableNotice != nil },
                set: { if !$0 { viewModel.unavailableNotice = nil } }
            )
        ) {
            Button(String(localized: "OK"), role: .cancel) {}
        } message: {
            Text(viewModel.unavailableNotice ?? "")
        }
        .sheet(isPresented: $showPhotoPicker) {
            // 相册单选 picker（PHPicker，取 assetIdentifier = PHAsset localIdentifier）
            ChatPhotoPicker { localIdentifier in
                viewModel.stageImage(localIdentifier)
                showPhotoPicker = false
            }
            .ignoresSafeArea()
        }
        // 访客注册引导 sheet（chat.yaml §4.1 sheet：guest_link / banner 按钮 / 阈值与 403 触发）
        .sheet(isPresented: $viewModel.showRegistrationSheet) {
            ChatRegistrationSheet(
                usedCount: viewModel.guestMessageCount,
                onRegisterSuccess: { viewModel.registrationSuccess() },
                onUseOwnToken: {
                    viewModel.showRegistrationSheet = false
                    showTokenConfig = true
                }
            )
            .presentationDetents([.medium, .large])
        }
        // 「自己的 Token」：全屏打开设置·远程模型页（等价 Android 跳 Settings provider 配置页；
        // 复用 ModelCenterView（只引用不改动），关闭按钮由本包装层提供）
        .fullScreenCover(isPresented: $showTokenConfig) {
            NavigationStack {
                ModelCenterView()
                    .environmentObject(ModelConfigStore.shared)
                    .toolbar {
                        ToolbarItem(placement: .navigationBarLeading) {
                            Button { showTokenConfig = false } label: {
                                MatIcon(name: "mat_o_close", size: 20)
                                    .foregroundColor(Color(.label))
                            }
                            .accessibilityIdentifier("chat_token_config_close")
                        }
                    }
            }
        }
    }

    // MARK: - Top Bar (48dp, 无标题，spec §2)

    private var chatTopBar: some View {
        HStack(spacing: TopBarTokens.spacing) {
            // 返回（pager 场景回相册页）
            Button { onBack?() } label: {
                MatIcon(name: "mat_o_arrow_back", size: TopBarTokens.iconSize)
                    .foregroundColor(Color(.label))
            }
            .frame(width: TopBarTokens.buttonSize, height: TopBarTokens.buttonSize)
            .accessibilityIdentifier("chat_back")

            // 菜单（打开会话历史侧栏，spec §2.5）
            Button { withAnimation { isSidebarOpen = true } } label: {
                MatIcon(name: "mat_o_menu", size: TopBarTokens.iconSize)
                    .foregroundColor(Color(.label))
            }
            .frame(width: TopBarTokens.buttonSize, height: TopBarTokens.buttonSize)
            .accessibilityIdentifier("chat_menu")

            Spacer()

            // 任务中心入口（topbar.yaml variant_iconrow trailing 首枚 + task-center.yaml §6：
            // 角标 = 合并活跃计数，>0 显示、>99 显示 99+；2026-09-26 ic/bug_report 迁设置页
            // 后任务图标接替——chat 顶栏不再保留上报钮，上报走 Settings ReportIssueEntryView）。
            // 字形：无 mat_o_assignment 资产，SF Symbols list.clipboard 代位（topbar.yaml
            // icons.platforms：SF 仅为语义参考名——笔画视觉重量对齐免检项）。
            Button { onOpenTaskCenter?() } label: {
                ZStack(alignment: .topTrailing) {
                    Image(systemName: "list.clipboard")
                        .font(.system(size: TopBarTokens.iconSize, weight: .regular))
                        .foregroundColor(Color(.label))
                        .frame(width: TopBarTokens.buttonSize, height: TopBarTokens.buttonSize)
                    if activeTaskCount > 0 {
                        TaskCountBadge(count: activeTaskCount)
                            .offset(x: 6, y: -2)
                    }
                }
                .contentShape(Rectangle())
            }
            .accessibilityIdentifier("chat_task_center_entry")
            .accessibilityLabel(activeTaskCount > 0
                ? String(format: L("cd_task_center_active"), Int64(activeTaskCount))
                : L("cd_task_center"))

            // 新对话（= 新建会话并切换，对齐 Android onNewChat；非清空当前会话）
            Button { viewModel.newSession() } label: {
                MatIcon(name: "mat_o_add_comment", size: TopBarTokens.iconSize)
                    .foregroundColor(Color(.label))
            }
            .frame(width: TopBarTokens.buttonSize, height: TopBarTokens.buttonSize)
            .accessibilityIdentifier("chat_new")

            // 清空对话（仅有消息时显示）
            if !viewModel.messages.isEmpty {
                Button { showClearConfirm = true } label: {
                    MatIcon(name: "mat_o_delete_sweep", size: TopBarTokens.iconSize)
                        .foregroundColor(Color(.label))
                }
                .frame(width: TopBarTokens.buttonSize, height: TopBarTokens.buttonSize)
                .accessibilityIdentifier("chat_clear")
            }
        }
        .padding(.horizontal, TopBarTokens.horizontalPadding)
        .frame(height: TopBarTokens.height)
        .background(Color(.systemBackground))
    }

    // MARK: - Message List

    /// M5：消息列表拍平（commonMain ChatListFlattener）。每渲染重算——消息量级
    /// <100 可接受，后续优化点为随 turn 缓存。pendingToolName 接 B2 turn 装配轨
    /// （ToolInputStart 置值 / ToolOutput·收尾清除），非卡片工具进行中合成
    /// TYPE_TOOL_STATUS item。
    private var flattenedItems: [ChatListItem] {
        ChatListFlattenerKt.flattenChatItems(
            // 主聊天云端回合 OpenUI 流式预览：displayMessages = messages + 预览合成消息
            //（Android displayMessages 同构；空态判定仍用 messages）
            messages: viewModel.displayMessages,
            pendingToolName: viewModel.pendingToolName,
            // browser-vnc 直播卡 Task 13 新增参数（ObjC 导出不支持 Kotlin 默认值）；
            // iOS 直播卡未落地（M1 Android-only），传空集合，正式组装随 iOS 跟随任务
            persistedBrowserSessionIds: [],
            insertDateChips: true
        )
    }

    /// M5 turn 间距阶梯（对齐 Android ChatList 间距语义）：
    /// 首项 0（容器 `.padding(.top, 12)` 统一留白）/ turn 起点 `Spacing.lg`（16）/
    /// 连续 agent 文本合并 `Spacing.xs`（4）/ 其余 `Spacing.sm`（8）。
    /// LazyVStack spacing 置 0，间距全由本阶梯承载（firstKey 由调用方传入，
    /// 避免 helper 内重算拍平）。
    private func topSpacing(for item: ChatListItem, firstKey: String?) -> CGFloat {
        if item.key == firstKey { return 0 }
        if item.isTurnStart { return Spacing.lg }
        if item.mergeWithPrevious { return Spacing.xs }
        return Spacing.sm
    }

    private var messageList: some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(spacing: 0) {
                    let items = flattenedItems
                    ForEach(items, id: \.key) { item in
                        ChatListItemView(
                            item: item,
                            onMediaPreview: { uri, editable in
                                mediaPreview = ChatMediaPreviewResolver.target(
                                    uris: [uri], clicked: uri,
                                    editableResultUris: editable ? [uri] : [])
                            },
                            gachaInteractive: viewModel.isGachaInteractive(item.message.id),
                            gachaSelectedIndex: viewModel.gachaSelections[item.message.id],
                            gachaRerolling: viewModel.gachaRerolling.contains(item.message.id),
                            onGachaSelection: { index in
                                viewModel.selectGachaCard(messageId: item.message.id, index: index)
                            },
                            onGachaReroll: {
                                viewModel.rerollGacha(messageId: item.message.id)
                            },
                            onGachaConfirm: {
                                viewModel.confirmGacha(messageId: item.message.id)
                            },
                            onGachaCardTap: { thumbPath in
                                openGachaPreview(thumbPath: thumbPath)
                            },
                            onOpenHtmlFullpage: { html, summary in
                                htmlFullpage = HtmlFullpagePayload(
                                    id: item.message.id, html: html, summary: summary)
                            },
                            onOpenHtmlLink: { url in htmlLinkURL = url },
                            onOpenHtmlMedia: openHtmlMedia,
                            onHtmlDisplayFinalized: { messageId, mode, measured in
                                viewModel.updateHtmlCardDisplay(
                                    messageId: messageId,
                                    displayMode: mode,
                                    measuredHeightPx: measured)
                                scrollToBottom(proxy)
                            },
                            onOpenUiViewStateChange: { messageId, viewState in
                                viewModel.persistOpenUiViewState(
                                    messageId: messageId, viewState: viewState)
                            },
                            onOpenUiPhotoTap: { clicked, uris in
                                mediaPreview = ChatMediaPreviewResolver.target(
                                    uris: uris, clicked: clicked)
                            },
                            onOpenUiCustomAction: { name, argument in
                                guard name == "scan_photos" else { return }
                                Task { @MainActor in
                                    if let target = await ChatMediaPreviewResolver.target(
                                        handleId: argument ?? "") {
                                        mediaPreview = target
                                    } else {
                                        showMediaPreviewUnavailable = true
                                    }
                                }
                            },
                            onOpenUiReady: { scrollToBottom(proxy) },
                            onOpenUiToAssistant: { text in
                                viewModel.send(text)
                            },
                            onMcpMetadataChange: { messageId, updates in
                                viewModel.updateArtifactMetadata(messageId: messageId, updates: updates)
                            },
                            onOpenCleanupReminder: { part in
                                cleanupRoutine.markOpened(cycleId: part.cycleId)
                                showCleanupPlan = true
                            }
                        )
                        .id(item.key)
                        .padding(.top, topSpacing(for: item, firstKey: items.first?.key))
                    }
                }
                .padding(.horizontal, 12)
                .padding(.top, 12)
                .padding(.bottom, 8)
            }
            .scrollDismissesKeyboard(.interactively)  // 下滑消息列表收起键盘
            .onTapGesture { inputFocused = false }  // 点消息/空白收键盘（tap 与 scroll 手势不冲突）
            .fullScreenCover(item: $mediaPreview) { target in
                MediaPagerView(
                    items: target.items,
                    initial: target.initial,
                    editableResultUris: target.editableResultUris)
            }
            .alert(L("chat_scan_photos_unavailable"), isPresented: $showMediaPreviewUnavailable) {
                Button(L("OK"), role: .cancel) {}
            }
            .onChange(of: viewModel.messages.count) { _ in scrollToBottom(proxy) }
            .onChange(of: viewModel.displayMessages.count) { _ in scrollToBottom(proxy) }
            .onChange(of: viewModel.displayMessages.last?.content) { _ in scrollToBottom(proxy) }
            .onChange(of: viewModel.openUiStreamProgram) { _ in scrollToBottom(proxy) }
            #if DEBUG
            // -chatMdDemo：配置在布局前完成导致 onChange 滚动落空，延迟补滚到底；
            // -chatMdDemoTop：锚定 torture 消息顶部（截标题/段落区验证图）
            .task {
                let args = ProcessInfo.processInfo.arguments
                let scrollProbe = args.contains("-chatScrollBottom")
                guard args.contains("-chatMdDemo") || args.contains("-chatMdDemoTop") || scrollProbe else { return }
                let anchor: UnitPoint = args.contains("-chatMdDemoTop") ? .top : .bottom
                let delays: [UInt64] = scrollProbe
                    ? [300_000_000, 1_000_000_000, 2_000_000_000, 4_000_000_000, 8_000_000_000, 16_000_000_000]
                    : [300_000_000, 1_000_000_000, 2_000_000_000]
                for ns in delays {
                    try? await Task.sleep(nanoseconds: ns)
                    guard !Task.isCancelled else { return }
                    if let lastKey = flattenedItems.last?.key {
                        withAnimation(.easeOut(duration: 0.2)) { proxy.scrollTo(lastKey, anchor: anchor) }
                    }
                }
            }
            #endif
        }
    }

    /// 抽卡候选卡全屏预览（chat.yaml §17）：与其他聊天图片统一走 MediaPager；
    /// rejected 卡不可点由卡条保证。
    private func openGachaPreview(thumbPath: String?) {
        guard let thumbPath else { return }
        mediaPreview = ChatMediaPreviewResolver.target(uris: [thumbPath], clicked: thumbPath)
    }

    private func openHtmlMedia(id: Int64) {
        Task { @MainActor in
            guard let uri = try? await IosAgentComposition.shared.openUiMediaSeam?.resolveUri(id: id) else {
                showMediaPreviewUnavailable = true
                return
            }
            mediaPreview = ChatMediaPreviewResolver.target(uris: [uri], clicked: uri)
        }
    }

    private func scrollToBottom(_ proxy: ScrollViewProxy) {
        if let lastKey = flattenedItems.last?.key {
            withAnimation(.easeOut(duration: 0.2)) {
                proxy.scrollTo(lastKey, anchor: .bottom)
            }
        }
    }

    // MARK: - Input Bar（spec §7：24dp 大圆角卡片，行1 文本 + 行2 按钮栏）

    private var inputBar: some View {
        VStack(spacing: 0) {
            // 访客注册引导 banner（chat.yaml §4.1 banner：isGuestMode && count>=20 && !dismissedThisSession）
            if viewModel.showsGuestBanner {
                guestNudgeBanner
            }
            VStack(spacing: TopBarTokens.spacing) {
                // 暂存图（选图后）：72dp 缩略图 + ✕ 移除 + 3 意图 chip（理解/找相似/编辑）
                if let staged = viewModel.stagedImage {
                    stagingRow(staged)
                }
                // 行 1：文本输入（通栏；处理中仍可编辑）
                TextField(String(localized: "Ask AI Agent..."), text: $inputText, axis: .vertical)
                    .font(.system(size: 16))
                    .lineSpacing(8)
                    .foregroundColor(Color(.label))
                    .focused($inputFocused)
                    .lineLimit(1...5)
                    // 多行输入：Return=换行（发送走发送按钮）；不配 submitLabel(.send)/onSubmit（多行下不触发，反直觉）
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .accessibilityIdentifier("chat_input")
                    .toolbar {
                        // 键盘上方「完成」按钮收起键盘（多行 TextField 的 Return=换行，无法收起）
                        ToolbarItemGroup(placement: .keyboard) {
                            Spacer()
                            Button(String(localized: "Done")) { inputFocused = false }
                        }
                    }

                // 行 2：按钮栏（SpaceBetween）
                HStack(spacing: TopBarTokens.spacing) {
                    // 相册胶囊（spec gallery_capsule）：打开图片选择器（B1）
                    Button {
                        showPhotoPicker = true
                    } label: {
                        HStack(spacing: 6) {
                            MatIcon(name: "mat_photo_library", size: 16)
                            Text(String(localized: "Gallery"))
                                .font(.system(size: 12))
                        }
                        .foregroundColor(Color(.label).opacity(0.7))
                        .padding(.horizontal, 10)
                        .padding(.vertical, 6)
                        .background(Color(.secondarySystemBackground).opacity(ChatBubbleTokens.capsuleInactiveAlpha))
                        .clipShape(RoundedRectangle(cornerRadius: ChatBubbleTokens.capsuleCornerRadius))
                    }
                    .disabled(viewModel.isProcessing)
                    .accessibilityIdentifier("chat_gallery_capsule")

                    // 模型胶囊已移除（2026-08-22 Android 同步决策，chat.yaml §9.1
                    // model_capsule: removed_2026_08_22）——BYOK 切模型走设置远程模型页。

                    Spacer()

                    // 2026-08-19：语音降级为默认关闭的实验能力，iOS 无语音开关，
                    // 占位语音按钮（chat_voice）按 spec settings.yaml/chat.yaml 平台差异登记移除。

                    // 发送按钮（品牌渐变实底圆钮+白 icon，对齐 Android brandGradient 形态；
                    // 仅有内容 && 非处理中时显示）
                    if canSend {
                        Button(action: send) {
                            MatIcon(name: "mat_send", size: ChatBubbleTokens.circularButtonIconSize)
                                .foregroundColor(ChatBubbleTokens.userBubbleOn)
                        }
                        .frame(width: ChatBubbleTokens.circularButtonSize, height: ChatBubbleTokens.circularButtonSize)
                        .background(
                            Circle().fill(
                                LinearGradient(
                                    colors: [ChatBubbleTokens.brandGradientStart, ChatBubbleTokens.brandGradientEnd],
                                    startPoint: .topLeading,
                                    endPoint: .bottomTrailing
                                )
                            )
                        )
                        .accessibilityIdentifier("chat_send")
                    }
                }
            }
            .padding(.horizontal, ChatBubbleTokens.paddingH)
            .padding(.vertical, ChatBubbleTokens.paddingV)
            .background(Color(.systemBackground))
            .clipShape(RoundedRectangle(cornerRadius: ChatBubbleTokens.inputCornerRadius))
            .shadow(color: .black.opacity(0.08), radius: ChatBubbleTokens.inputShadowElevation, y: 2)
        }
        .padding(.horizontal, 12)
        .padding(.bottom, 8)
    }

    // MARK: - 访客注册引导 banner（spec §4.1 banner：r16 surfaceContainerHigh 卡 + 双文本按钮 + 关闭）

    private var guestNudgeBanner: some View {
        HStack(spacing: 8) {
            Text(String(format: L("Guest trial: %lld+ rounds used"), viewModel.guestMessageCount))
                .font(.system(size: 13))
                .foregroundColor(Color(.label).opacity(0.8))
                .lineLimit(1)
            Spacer(minLength: 4)
            Button { viewModel.openRegistrationSheet() } label: {
                Text(L("Get free quota"))
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundColor(ChatBubbleTokens.brandGradientStart)
            }
            .accessibilityIdentifier("chat_guest_banner_register")
            Button { showTokenConfig = true } label: {
                Text(L("My own Token"))
                    .font(.system(size: 13))
                    .foregroundColor(Color(.secondaryLabel))
            }
            .accessibilityIdentifier("chat_guest_banner_token")
            // 关闭（28dp 热区；仅本会话有效，重启复现）
            Button { viewModel.dismissGuestBanner() } label: {
                Image(systemName: "xmark")
                    .font(.system(size: 13))
                    .foregroundColor(Color(.secondaryLabel))
                    .frame(width: 28, height: 28)
                    .contentShape(Rectangle())
            }
            .accessibilityIdentifier("chat_guest_banner_dismiss")
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 8)
        .background(Color(.secondarySystemBackground))
        .clipShape(RoundedRectangle(cornerRadius: 16))
        .padding(.horizontal, 12)
        .padding(.bottom, 8)
        .accessibilityIdentifier("chat_guest_banner")
    }

    /// 对齐 Android：发送按钮仅在 text 非空 && !isProcessing 时出现；
    /// EDIT 意图 + 有暂存图时也可发（点=跳编辑器）。
    private var canSend: Bool {
        if viewModel.stagedImage != nil, viewModel.stagedIntent == .edit { return !viewModel.isProcessing }
        return !inputText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !viewModel.isProcessing
    }

    private func send() {
        guard canSend else { return }
        let text = inputText
        inputText = ""
        viewModel.send(text)
    }

    // MARK: - 上下文附件暂存区（B1）：72dp 缩略图 + ✕ + 3 意图 chip

    private func stagingRow(_ staged: ChatViewModel.StagedImage) -> some View {
        HStack(spacing: ChatContextTokens.intentChipSpacing) {
            ZStack(alignment: .topTrailing) {
                if let img = staged.thumbnail {
                    Image(uiImage: img).resizable().scaledToFill()
                } else {
                    Color(.tertiarySystemBackground).overlay(ProgressView())
                }
                Button { viewModel.unstageImage() } label: {
                    Image(systemName: "xmark.circle.fill")
                        .font(.system(size: 18))
                        .foregroundColor(.white)
                        .background(Circle().fill(Color.black.opacity(0.45)))
                }
                .padding(2)
            }
            .frame(width: ChatContextTokens.thumbSize, height: ChatContextTokens.thumbSize)
            .clipShape(RoundedRectangle(cornerRadius: ChatContextTokens.thumbCornerRadius))

            HStack(spacing: 6) {
                ForEach(ChatViewModel.ImageIntent.allCases, id: \.self) { intent in
                    intentChip(intent)
                }
            }
            Spacer(minLength: 0)
        }
    }

    private func intentChip(_ intent: ChatViewModel.ImageIntent) -> some View {
        let selected = viewModel.stagedIntent == intent
        return Button { viewModel.stagedIntent = intent } label: {
            Text(intent.label)
                .font(.system(size: 12))
                .foregroundColor(selected ? .white : Color(.label).opacity(0.7))
                .padding(.horizontal, 10)
                .padding(.vertical, 5)
                .background(selected ? Color.accentColor : Color(.secondarySystemBackground).opacity(ChatBubbleTokens.capsuleInactiveAlpha))
                .clipShape(RoundedRectangle(cornerRadius: ChatBubbleTokens.capsuleCornerRadius))
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("chat_intent_\(intent.rawValue)")
    }
}

// MARK: - Markdown 文本（M5 B3，spec chat.yaml §5 agent_markdown）
// MarkdownUI（cmark-gfm 全量方言：表格/删除线/任务列表/自动链接）AST → 原生组件，
// 排版阶梯与派生色见 PolangMarkdownTheme（§5 typography / color_derivation）。
// parse gating：≤1500 字同步解析；超阈异步 + 80ms 防抖（task(id:) 随文本变化
// 取消重排——流式增量每次基于当前 text 全新 parse，禁闭包捕获旧内容，§5 streaming 红线）。

struct MarkdownText: View {
    let text: String

    /// §5 parse gating 阈值（字符）
    private static let syncLimit = 1500
    /// 超阈异步解析防抖
    private static let debounceNs: UInt64 = 80_000_000

    @Environment(\.colorScheme) private var cs
    @State private var asyncContent: MarkdownContent?

    private var theme: Theme {
        let s = appScheme(cs)
        return .polangChat(text: s.onSurface, link: s.primary)
    }

    var body: some View {
        if text.count <= Self.syncLimit {
            Markdown(MarkdownContent(text))
                .markdownTheme(theme)
        } else {
            // task 必须挂在覆盖两种 async 状态的容器上——只挂占位分支会在首次解析完成、
            // 视图切到 Markdown 分支后随占位视图移出层级，流式后续 chunk 永不再触发重解析
            // （消息冻结在首次异步结果，违反 §5 streaming 红线）
            Group {
                if let asyncContent {
                    Markdown(asyncContent)
                        .markdownTheme(theme)
                } else {
                    // 异步解析窗口先落纯文本（防空窗），解析完成后无缝替换
                    Text(text)
                }
            }
            .task(id: text) {
                try? await Task.sleep(nanoseconds: Self.debounceNs)
                guard !Task.isCancelled else { return }
                asyncContent = MarkdownContent(text)
            }
        }
    }
}

// MARK: - Message Bubble

/// 整颗消息气泡（M5 B1 收窄为整颗桶）：只承接 flattener 判定「整颗渲染」的消息——
/// USER（无视 parts）与 legacy 桶（parts 空 / claudeAgent / agent_image /
/// agent_edit_result / 流式占位）。part 拍平项（文本/图卡/媒体/抽卡/工具态/HTML）
/// 由 `ChatListItemView` 分桶渲染。媒体卡与 chart/gacha 载荷不再挂在气泡上。
struct MessageBubble: View {
    let message: ChatMessage
    var onMediaPreview: (String, Bool) -> Void = { _, _ in }
    @Environment(\.colorScheme) private var cs
    private var s: SchemeColors { appScheme(cs) }

    var body: some View {
        HStack {
            if message.role == .user { Spacer(minLength: 40) }

            VStack(alignment: .leading, spacing: 0) {
                if !message.agentSteps.isEmpty {
                    CloudAgentStepsTimeline(steps: message.agentSteps)
                        .padding(.bottom, message.content.isEmpty ? 0 : 6)
                }
                if message.isThinking {
                    // 思考态：3 点动画（首个已知步骤到达前）
                    ThinkingIndicator()
                } else if !message.content.isEmpty || message.imageUri != nil {
                    // IMAGE_TEXT：上图下文（图在文本上方，对齐 Android）
                    if message.type == .imageText, let uri = message.imageUri {
                        UserImageAttachment(localIdentifier: uri, onTap: { _ in
                            onMediaPreview(uri, false)
                        })
                            .padding(.bottom, 6)
                    }

                    // IMAGE（agent 单发结果图，gacha 确认/降级；FillWidth 240 完整显示，
                    // chat.yaml §5 image_content.agent_image——role 守卫保 agent 口径）
                    if message.type == .image && message.role != .user, let path = message.imageUri {
                        AgentImageAttachment(imagePath: path, onTap: { _ in onMediaPreview(path, true) })
                            .padding(.bottom, 6)
                    }

                    // EDIT_RESULT：编辑结果图卡（文件路径 + 失效占位），说明文字走下方文本渲染
                    if message.type == .editResult, let path = message.imageUri {
                        ChatEditImageCard(imagePath: path, onTap: { _ in onMediaPreview(path, true) })
                            .padding(.bottom, 6)
                    }

                    // 正常文本（agent → Markdown 渲染；user → 纯文本；流式光标内联右侧，对齐 Android）
                    if !message.content.isEmpty {
                        HStack(alignment: .bottom, spacing: 2) {
                            Group {
                                if message.role == .user {
                                    Text(message.content)
                                } else {
                                    AgentTextView(content: message.content)
                                }
                            }
                            .font(.system(size: ChatBubbleTokens.textSize))
                            .lineSpacing(ChatBubbleTokens.textLineHeight - ChatBubbleTokens.textSize)
                            .foregroundColor(textColor)
                            .fixedSize(horizontal: false, vertical: true)
                            .accessibilityIdentifier(message.role == .user ? "chat_user_bubble" : "chat_ai_bubble")

                            // 流式光标（内联右侧，由节奏器 showCursor 驱动：吐字中可见 / 完成隐藏）
                            if message.showCursor {
                                BlinkCursor()
                                    .padding(.bottom, 3)
                            }
                        }
                    }
                }
            }
            // 宽度上限（对齐 Android Column.widthIn）：内容收缩包裹，超 cap 才换行。
            // 图+文气泡 240，其余 360（对齐 Android isImage/isImageText 分支）。
            // 图类气泡（用户图+文 / agent 单发图）：240 上限 + padding 6/6
            // （Android isImage||isImageText 分支）；文本/编辑结果 360 上限 + 16/12。
            // 常量未入 DesignTokens（生成物，门禁修复前禁手改——技术债：待 tokens JSON 统一）
            .widthCap((message.type == .imageText || (message.type == .image && message.role != .user))
                ? ChatBubbleTokens.imageMaxWidth
                : ChatBubbleTokens.bubbleMaxWidth)
            .padding(.horizontal,
                     (message.type == .imageText || (message.type == .image && message.role != .user)) ? 6 : ChatBubbleTokens.paddingH)
            .padding(.vertical,
                     (message.type == .imageText || (message.type == .image && message.role != .user)) ? 6 : ChatBubbleTokens.paddingV)
            .background(bubbleBackground)
            .clipShape(bubbleShape)
            .contentShape(Rectangle())
            .onLongPressGesture {
                // 长按复制（对齐 Android）
                UIPasteboard.general.string = message.content
            }

            if message.role == .assistant { Spacer(minLength: 40) }
        }
    }

    // §5 text：用户正文 userBubbleOn（v2.2.3 对比度契约 946a36db4：亮绿底白字 ~1.9:1 → 深字 ~8:1）；
    // 图文说明（IMAGE_TEXT text_below）保持 onSurface——底虽随 Android 定稿转绿
    // （bubbleBackground），图上说明文字对比度契约不变
    private var textColor: Color {
        if message.role == .user {
            return message.type == .imageText ? s.onSurface : ChatBubbleTokens.userBubbleOn
        }
        return Color(.label)
    }

    private var bubbleShape: UnevenRoundedRectangle {
        let r = ChatBubbleTokens.cornerRadius, sharp = ChatBubbleTokens.tailCornerRadius
        if message.role == .user {
            return UnevenRoundedRectangle(
                topLeadingRadius: r, bottomLeadingRadius: r,
                bottomTrailingRadius: sharp, topTrailingRadius: r
            )
        } else {
            return UnevenRoundedRectangle(
                topLeadingRadius: r, bottomLeadingRadius: sharp,
                bottomTrailingRadius: r, topTrailingRadius: r
            )
        }
    }

    private var bubbleBackground: Color {
        // 纯图气泡（agent 单发图；user 纯图未接入，接入时同口径）→ surfaceVariant 0.4
        // （chat.yaml §5 background.image）；用户气泡（IMAGE_TEXT 含图+文）→
        // userBubbleBg 实色（Android ChatScreen.kt isUser 含 IMAGE_TEXT → 绿底，
        // text_below 仍走 onSurface）；用户纯文本 → userBubbleBg（§5 background.user_text，
        // v2.2.3：去 0.9 alpha，双模式一致）
        if message.type == .image && message.role != .user {
            return s.surfaceVariant.opacity(0.4)
        }
        if message.role == .user {
            return ChatBubbleTokens.userBubbleBg
        } else {
            return Color(.secondarySystemBackground).opacity(0.85)
        }
    }
}

// MARK: - M5 B1: flattener item 分发视图
//
// ChatListFlattener（commonMain）拍平产物逐 item 渲染：part==nil 的整颗消息
// （USER / legacy 桶）走 MessageBubble；带 part 的 item 按 contentType 分桶。
// B1 工具态极简（placeholder/status = spinner、error = 三角，复用既有文案 key）；
// B4 落地：HTML_CARD 双形态已实现（htmlCardItem——INLINE 沙箱 WebView / FULLPAGE
// 封面卡 + 查看器浮层）；TASK_CARD = EngineerTaskCardView（shared L1 模板 HTML 组装，
// 折叠/展开 + 原生兜底；iOS 无数据链只读——双显禁止，不渲染消息行 content 本体）。

private struct ChatListItemView: View {
    let item: ChatListItem
    var onMediaPreview: (String, Bool) -> Void = { _, _ in }
    var gachaInteractive: Bool = false
    var gachaSelectedIndex: Int? = nil
    var gachaRerolling: Bool = false
    var onGachaSelection: (Int) -> Void = { _ in }
    var onGachaReroll: () -> Void = {}
    var onGachaConfirm: () -> Void = {}
    var onGachaCardTap: (String?) -> Void = { _ in }
    /// HTML 卡（M5 B4，chat.yaml §13）：打开 FULLPAGE 查看器（html 本体 + summary 标题）
    var onOpenHtmlFullpage: (String, String?) -> Void = { _, _ in }
    /// HTML 卡内非页内导航链接 → 外链浮层
    var onOpenHtmlLink: (URL) -> Void = { _ in }
    var onOpenHtmlMedia: (Int64) -> Void = { _ in }
    /// INLINE/FULLPAGE 终判回写（测高完成或首测超一屏；persist 到消息 metadata）
    var onHtmlDisplayFinalized: (String, HtmlCardDisplayMode, Int32?) -> Void = { _, _, _ in }
    /// OpenUI 卡（2026-11-12 云端回合批次）：viewState 持久化（messageId + viewState）
    var onOpenUiViewStateChange: (String, String) -> Void = { _, _ in }
    /// OpenUI 卡照片点击看大图（被点击项 + 全量自然顺序集合）
    var onOpenUiPhotoTap: (String, [String]) -> Void = { _, _ in }
    var onOpenUiCustomAction: (String, String?) -> Void = { _, _ in }
    var onOpenUiReady: () -> Void = {}
    /// OpenUI 卡内回话入口（@ToAssistant 以用户消息发进会话）
    var onOpenUiToAssistant: (String) -> Void = { _ in }
    var onMcpMetadataChange: (String, [String: String]) -> Void = { _, _ in }
    var onOpenCleanupReminder: (MessagePartCleanupReminder) -> Void = { _ in }

    var body: some View {
        if item.part == nil {
            MessageBubble(message: item.message, onMediaPreview: onMediaPreview)
        } else {
            partBody
        }
    }

    @ViewBuilder private var partBody: some View {
        let t = ChatListItem.companion
        switch item.contentType {
        case t.TYPE_AGENT_TEXT: agentTextItem
        case t.TYPE_REASONING: reasoningItem
        case t.TYPE_SOURCE_CHIPS: sourceChipsItem
        case t.TYPE_CHART: chartItem
        case t.TYPE_OPTIMIZE_CANDIDATES: gachaItem
        case t.TYPE_HTML_CARD: htmlCardItem
        case t.TYPE_TASK_CARD: taskCardItem
        case t.TYPE_TOOL_PLACEHOLDER, t.TYPE_TOOL_ERROR, t.TYPE_TOOL_STATUS: toolStatusItem
        case t.TYPE_TOMBSTONE: tombstoneItem
        case t.TYPE_OPENUI_CARD: openUiCardItem
        case t.TYPE_ARTIFACT: artifactItem
        case t.TYPE_CLEANUP_REMINDER:
            if let part = item.part as? MessagePartCleanupReminder {
                CleanupReminderPartBlock(part: part) { onOpenCleanupReminder(part) }
            }
        // TYPE_BROWSER_LIVE：iOS 直播卡未落地（browser-vnc M1 Android-only，明确不在本批），
        // 维持空渲染 + PARITY 台账独立跟踪
        default: EmptyView()
        }
    }

    @ViewBuilder private var artifactItem: some View {
        if let ref = item.part as? MessagePartArtifactRef {
            VStack(alignment: .leading, spacing: 4) {
                ArtifactPresenter(
                    messageId: item.message.id,
                    ref: ref,
                    onMediaPreview: onMediaPreview,
                    onOpenHtmlFullpage: onOpenHtmlFullpage,
                    onOpenHtmlLink: onOpenHtmlLink,
                    onOpenHtmlMedia: onOpenHtmlMedia,
                    onHtmlDisplayFinalized: onHtmlDisplayFinalized,
                    onOpenUiViewStateChange: onOpenUiViewStateChange,
                    onOpenUiPhotoTap: onOpenUiPhotoTap,
                    onOpenUiCustomAction: onOpenUiCustomAction,
                    onOpenUiReady: onOpenUiReady,
                    onOpenUiToAssistant: onOpenUiToAssistant,
                    gachaInteractive: gachaInteractive,
                    gachaSelectedIndex: gachaSelectedIndex,
                    gachaRerolling: gachaRerolling,
                    onGachaSelection: onGachaSelection,
                    onGachaReroll: onGachaReroll,
                    onGachaConfirm: onGachaConfirm,
                    onGachaCardTap: onGachaCardTap,
                    onMcpMetadataChange: { messageId, _, updates in
                        onMcpMetadataChange(messageId, updates)
                    },
                    onOpenCleanupReminder: onOpenCleanupReminder)
                if item.isLastPartOfMessage, let perf = item.message.performance {
                    OpenUiPerformanceRow(performance: perf)
                }
            }
        }
    }

    /// OPENUI_CARD part（openui P2）：data_genui_program 卡——流式预览合成消息只读渲染
    /// （24k 预算渐进）；正式卡 OpenUiCardView 全量渲染（session 求值 + 交互态持久化 +
    /// 副作用出口）；消息尾附性能指标行（云端 done 帧回补，usage 全 0 不渲染）。
    @ViewBuilder private var openUiCardItem: some View {
        if let part = item.part as? MessagePartOpenUiCard {
            VStack(alignment: .leading, spacing: 4) {
                if item.message.id == ChatViewModel.openUiStreamPreviewId {
                    OpenUiStreamingCardView(program: part.program)
                } else {
                    OpenUiCardView(
                        part: part,
                        onViewStateChange: { viewState in
                            onOpenUiViewStateChange(item.message.id, viewState)
                        },
                        onPhotoTap: onOpenUiPhotoTap,
                        onToAssistant: onOpenUiToAssistant,
                        onCustomAction: onOpenUiCustomAction,
                        onReady: onOpenUiReady)
                }
                if item.isLastPartOfMessage, let perf = item.message.performance {
                    OpenUiPerformanceRow(performance: perf)
                }
            }
            .padding(.vertical, 2)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    /// AGENT_TEXT part：textOverride 优先（flattener：STREAMING Text part 以消息
    /// content 为准），Markdown 渲染 + 内联光标，agent 气泡 chrome。
    private var agentTextItem: some View {
        let part = item.part as? MessagePartText
        let markdown = item.textOverride ?? part?.markdown ?? ""
        return VStack(alignment: .leading, spacing: 4) {
            HStack {
                HStack(alignment: .bottom, spacing: 2) {
                    AgentTextView(content: markdown)
                        .font(.system(size: ChatBubbleTokens.textSize))
                        .lineSpacing(ChatBubbleTokens.textLineHeight - ChatBubbleTokens.textSize)
                        .foregroundColor(Color(.label))
                        .fixedSize(horizontal: false, vertical: true)
                        .accessibilityIdentifier("chat_ai_bubble")
                    if item.showCursor {
                        BlinkCursor()
                            .padding(.bottom, 3)
                    }
                }
                .agentBubbleChrome()
                .onLongPressGesture {
                    UIPasteboard.general.string = markdown
                }
                Spacer(minLength: 40)
            }
            if item.isLastPartOfMessage, let perf = item.message.performance {
                OpenUiPerformanceRow(performance: perf)
            }
        }
    }

    /// CHART part：svg 本体渲染（消息行 content 亦承载 svg 副本——双显禁止，绝不当文本渲染）。
    private var chartItem: some View {
        Group {
            if let part = item.part as? MessagePartChart, !part.svg.isEmpty {
                ChartSvgCard(svg: part.svg)
            }
        }
        .frame(maxWidth: ChatBubbleTokens.bubbleMaxWidth, alignment: .leading)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    /// OPTIMIZE_CANDIDATES part：场景解释句气泡 + 候选卡条（chat.yaml §17；单 item 消息）。
    private var gachaItem: some View {
        VStack(alignment: .leading, spacing: 6) {
            if !item.message.content.isEmpty {
                HStack {
                    AgentTextView(content: item.message.content)
                        .agentBubbleChrome()
                        .onLongPressGesture {
                            UIPasteboard.general.string = item.message.content
                        }
                    Spacer(minLength: 40)
                }
            }
            if let group = (item.part as? MessagePartOptimizeCandidates)?.group {
                GachaCandidateStrip(
                    payload: group,
                    selectedIndex: gachaSelectedIndex,
                    interactive: gachaInteractive,
                    rerolling: gachaRerolling,
                    onSelection: onGachaSelection,
                    onReroll: onGachaReroll,
                    onConfirm: onGachaConfirm,
                    onCardTap: onGachaCardTap
                )
            }
        }
    }

    /// HTML_CARD part（M5 B4）：INLINE 沙箱 WebView 动态测高 / FULLPAGE 封面卡双形态
    /// （chat.yaml §13；终判回调回写消息 metadata）。meta 以消息级 htmlCardMeta 优先
    /// （终判持久化在消息上，part.meta 为写入时快照）。双显禁止——不渲染消息行 content。
    private var htmlCardItem: some View {
        Group {
            if let part = item.part as? MessagePartHtmlCard {
                let meta = item.message.htmlCardMeta ?? part.meta
                HtmlCardView(
                    messageId: item.message.id,
                    part: part,
                    meta: meta,
                    onOpenFullpage: onOpenHtmlFullpage,
                    onOpenLink: onOpenHtmlLink,
                    onOpenMedia: onOpenHtmlMedia,
                    onDisplayFinalized: { mode, measured in
                        onHtmlDisplayFinalized(item.message.id, mode, measured)
                    }
                )
            }
        }
    }

    /// TASK_CARD（chat.yaml §13 task_card）：item 的 engineerTask 非空 →
    /// EngineerTaskHtml 组装 + HtmlCardView 双形态渲染（折叠/展开、只读无动作条）；
    /// 组装失败 → EngineerTaskCardView 内原生兜底卡。双显禁止——不渲染消息行 content。
    private var taskCardItem: some View {
        let task = (item.part as? MessagePartTaskCard)?.task ?? item.message.engineerTask
        return Group {
            if let task {
                EngineerTaskCardView(
                    task: task,
                    onOpenFullpage: onOpenHtmlFullpage,
                    onOpenLink: onOpenHtmlLink)
            }
        }
    }

    /// REASONING part（值域终态 2026-11-08，spec《chat-value-domain-ideal》§6.1）：
    /// 可折叠「思考过程」块——默认折叠，展开后浅灰次要文字（样式参照 Vercel/ChatGPT
    /// reasoning UI）。独立折叠块不进正文桶（flattener TYPE_REASONING 桶），防思考链
    /// 以正文形态双显；生产开关默认关，本渲染件随历史回放/后续接线生效。
    @State private var reasoningExpanded = false

    private var reasoningItem: some View {
        let text = (item.part as? MessagePartReasoning)?.text ?? ""
        return VStack(alignment: .leading, spacing: 6) {
            Button {
                withAnimation(.easeInOut(duration: 0.15)) { reasoningExpanded.toggle() }
            } label: {
                HStack(spacing: 6) {
                    Image(systemName: reasoningExpanded ? "chevron.down" : "chevron.right")
                        .font(.system(size: 11, weight: .semibold))
                    Text(String(localized: "chat.reasoning_title"))
                        .font(.system(size: 13))
                }
                .foregroundColor(Color(.secondaryLabel))
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("chat_reasoning_toggle")

            if reasoningExpanded, !text.isEmpty {
                Text(text)
                    .font(.system(size: 13))
                    .foregroundColor(Color(.secondaryLabel))
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: ChatBubbleTokens.bubbleMaxWidth, alignment: .leading)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    /// SOURCE_CHIPS item（值域终态 2026-11-08，spec §6.2）：flattener 把消息内连续
    /// SourceUrl/SourceDocument parts 聚合为单条引用 chips 行——序号 + 域名（文档引用
    /// 无 URL，显示文件名/标题且不可点）；点击经系统浏览器打开落地页。正文 markdown
    /// 图链行为不变（图=配图，chip=来源列表，职责不同）。
    @Environment(\.openURL) private var openURL

    private struct SourceChip: Identifiable {
        let id: String
        let ordinal: Int
        let label: String
        let url: URL?
    }

    /// 自 item.part（run 首个 source part 锚）起取**连续** source parts（flattener
    /// 聚合口径——多段 run 各自成 item，渲染只取本段，防御性 break 于首个非 source part）。
    private var sourceChips: [SourceChip] {
        guard let anchor = item.part else { return [] }
        let parts = item.message.parts
        guard let start = parts.firstIndex(where: { $0 === anchor }) else { return [] }
        var chips: [SourceChip] = []
        for part in parts[start...] {
            if let source = part as? MessagePartSourceUrl {
                chips.append(SourceChip(
                    id: source.partId,
                    ordinal: chips.count + 1,
                    label: URL(string: source.url)?.host ?? source.url,
                    url: URL(string: source.url)))
            } else if let doc = part as? MessagePartSourceDocument {
                chips.append(SourceChip(
                    id: doc.partId,
                    ordinal: chips.count + 1,
                    label: doc.filename ?? doc.title,
                    url: nil))
            } else {
                break
            }
        }
        return chips
    }

    private var sourceChipsItem: some View {
        FlowLayout(horizontal: 8, vertical: 6) {
            ForEach(sourceChips) { chip in
                sourceChipView(chip)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func sourceChipView(_ chip: SourceChip) -> some View {
        let content = HStack(spacing: 5) {
            Text("\(chip.ordinal)")
                .font(.system(size: 11, weight: .semibold))
                .foregroundColor(Color(.secondaryLabel))
            Text(chip.label)
                .font(.system(size: 12))
                .foregroundColor(Color(.label).opacity(0.8))
                .lineLimit(1)
                .truncationMode(.middle)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 5)
        .background(Color(.secondarySystemBackground))
        .clipShape(RoundedRectangle(cornerRadius: ChatBubbleTokens.capsuleCornerRadius))

        return Group {
            if let url = chip.url {
                Button { openURL(url) } label: { content }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("chat_source_chip")
            } else {
                content
            }
        }
    }

    /// TOMBSTONE part（前向兼容兜底，2026-11-08 值域终态自 unsupported 改名转正）：
    /// 未知/损坏/退役 part 原位占位卡——「内容暂不支持 + 升级提示」（payload 携带
    /// 可读摘要时优先展示）。块序与消息其余 part 不受影响，升级新版本后同一消息
    /// 自动恢复为正式卡片。
    private var tombstoneItem: some View {
        let summary = (item.part as? MessagePartTombstone)?.summary
        return HStack(alignment: .center, spacing: 10) {
            Image(systemName: "info.circle")
                .font(.system(size: 15))
                .foregroundColor(Color(.secondaryLabel))
            VStack(alignment: .leading, spacing: 2) {
                Text(String(localized: "chat.unsupported_part_title"))
                    .font(.system(size: 13))
                    .foregroundColor(Color(.secondaryLabel))
                Text(summary ?? String(localized: "chat.unsupported_part_upgrade"))
                    .font(.system(size: 13))
                    .foregroundColor(Color(.tertiaryLabel))
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color(.secondarySystemFill))
        .clipShape(RoundedRectangle(cornerRadius: 16))
    }

    /// 工具态（B1 极简）：placeholder/status = spinner；error = 三角警示。文案复用
    /// 既有 key（B2 接 ChatStreamTurnAdapter 后 pendingToolName 透出工具名）。
    private var toolStatusItem: some View {
        HStack(spacing: 6) {
            if item.contentType == ChatListItem.companion.TYPE_TOOL_ERROR {
                Image(systemName: "exclamationmark.triangle")
                    .font(.system(size: 13))
                    .foregroundColor(Color(.secondaryLabel))
            } else {
                ProgressView()
                    .frame(width: 14, height: 14)
            }
            if item.contentType == ChatListItem.companion.TYPE_TOOL_ERROR {
                // 工具失败态：固定失败文案（对齐 Android ChatScreen.kt:763 R.string.chat_card_generate_failed）
                Text(String(localized: "chat.card_generate_failed"))
                    .font(.system(size: 13))
                    .foregroundColor(Color(.secondaryLabel))
            } else {
                Text(item.pendingToolName ?? String(localized: "Calling tools…"))
                    .font(.system(size: 13))
                    .foregroundColor(Color(.secondaryLabel))
            }
        }
        .padding(.horizontal, 4)
    }
}

// MARK: - WidthCap Layout（对齐 Android Modifier.widthIn(max=)）

/// `widthIn(max:)` 等价布局：内容宽度自适应（短文本收缩包裹），超过 maxWidth 才收缩换行。
/// 不能用 `.frame(maxWidth:)` 替代——flexible frame 的尺寸是「父提案 clamp 到 max」，
/// 与内容无关，短文本也会撑满 max（即气泡恒定 360 固定宽的根因）。
private struct WidthCapLayout: Layout {
    var maxWidth: CGFloat

    private func capped(_ proposal: ProposedViewSize) -> ProposedViewSize {
        let cap = min(proposal.width ?? maxWidth, maxWidth)
        return ProposedViewSize(width: cap, height: proposal.height)
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        guard let subview = subviews.first else { return .zero }
        return subview.sizeThatFits(capped(proposal))
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        guard let subview = subviews.first else { return }
        subview.place(at: bounds.origin, proposal: capped(proposal))
    }
}

private extension View {
    /// `WidthCapLayout` 的 modifier 形式（Layout 协议只有 callAsFunction 用法，无 .layout()）。
    func widthCap(_ maxWidth: CGFloat) -> some View {
        WidthCapLayout(maxWidth: maxWidth) { self }
    }

    /// agent part item 气泡 chrome（M5 B1）：360 cap + 16/12 padding + 灰底 0.85 +
    /// assistant 尾形（右下 sharp）。与 MessageBubble agent 文本气泡同形态。
    func agentBubbleChrome() -> some View {
        let r = ChatBubbleTokens.cornerRadius, sharp = ChatBubbleTokens.tailCornerRadius
        return widthCap(ChatBubbleTokens.bubbleMaxWidth)
            .padding(.horizontal, ChatBubbleTokens.paddingH)
            .padding(.vertical, ChatBubbleTokens.paddingV)
            .background(Color(.secondarySystemBackground).opacity(0.85))
            .clipShape(UnevenRoundedRectangle(
                topLeadingRadius: r, bottomLeadingRadius: sharp,
                bottomTrailingRadius: r, topTrailingRadius: r
            ))
            .contentShape(Rectangle())
    }
}

// MARK: - Thinking Indicator (6dp dots, 5dp spacing, 160ms stagger)

private struct ThinkingIndicator: View {
    @State private var animate = false

    var body: some View {
        HStack(spacing: 5) {
            ForEach(0..<3) { i in
                Circle()
                    .fill(Color(.label).opacity(animate ? 1.0 : 0.3))
                    .frame(width: 6, height: 6)
                    .animation(
                        .easeInOut(duration: 0.4)
                        .repeatForever(autoreverses: true)
                        .delay(Double(i) * 0.16),
                        value: animate
                    )
            }
        }
        .padding(.vertical, 4)
        .onAppear { animate = true }
    }
}

// MARK: - Blink Cursor (> 字符闪烁)

private struct BlinkCursor: View {
    @State private var visible = true

    var body: some View {
        Text(">")
            .font(.system(size: 14, weight: .bold))
            .foregroundColor(Color(.label))
            .opacity(visible ? 1.0 : 0.3)
            .onAppear {
                withAnimation(.easeInOut(duration: 0.5).repeatForever(autoreverses: true)) {
                    visible = false
                }
            }
    }
}

// MARK: - Empty State v3（chat.yaml §4，2026-08-22 定稿；设计稿 refs/ardot/chat-empty-v2-guest）

/// 空状态 v3：48pt 品牌渐变 Logo 块 + 渐变标题 + 访客小链接 + 两组示例 chips（各 3 条，带彩色图标）。
/// EN 示例词为 key（L() 查表），显示与点击发送均用本地化串（对齐 Android stringArray 行为）。
struct ChatEmptyState: View {
    /// 访客模式（无 server token）才显示注册小链接（show_when isGuestMode）
    let isGuestMode: Bool
    let onExampleTap: (String) -> Void
    var onGuestLinkTap: (() -> Void)? = nil

    /// 示例 chip：EN 取词 key + 彩色图标（图标色为设计稿固定色，非主题色）
    private struct ExampleChip {
        let prompt: String
        let iconSystemName: String
        let iconColor: Color
    }
    private struct ExampleGroup {
        let label: String
        let chips: [ExampleChip]
    }

    /// 两组示例词（spec §4 example_groups；文案=chat_example_prompts_search/ask 三语数组，
    /// 与 Android strings.xml 逐字一致；chips 图标按组内语义固定）
    private let groups: [ExampleGroup] = [
        ExampleGroup(label: "Find photos", chips: [
            ExampleChip(prompt: "Find photos from last summer",
                        iconSystemName: "calendar", iconColor: Color(red: 0x6B / 255.0, green: 0xA6 / 255.0, blue: 0xFF / 255.0)),
            ExampleChip(prompt: "Find photos with people",
                        iconSystemName: "person.fill", iconColor: Color(red: 0xFF / 255.0, green: 0x7E / 255.0, blue: 0xB0 / 255.0)),
            ExampleChip(prompt: "Search for night scene photos",
                        iconSystemName: "moon.stars.fill", iconColor: Color(red: 0x9B / 255.0, green: 0x8C / 255.0, blue: 0xFF / 255.0)),
        ]),
        ExampleGroup(label: "Ask about your gallery", chips: [
            ExampleChip(prompt: "Give me a gallery health report",
                        iconSystemName: "chart.bar.fill", iconColor: Color(red: 0x4A / 255.0, green: 0xDE / 255.0, blue: 0x80 / 255.0)),
            ExampleChip(prompt: "Find duplicate photos",
                        iconSystemName: "photo.on.rectangle.angled", iconColor: Color(red: 0x22 / 255.0, green: 0xD3 / 255.0, blue: 0xEE / 255.0)),
            ExampleChip(prompt: "How many selfies did I take?",
                        iconSystemName: "person.2.fill", iconColor: Color(red: 0xFF / 255.0, green: 0x7E / 255.0, blue: 0xB0 / 255.0)),
        ]),
    ]

    /// 品牌渐变（chat.yaml §10：#0F766E→#5EA88F 135°；token 见 ChatBubbleTokens.brandGradient*）
    private var brandGradient: LinearGradient {
        LinearGradient(
            colors: [ChatBubbleTokens.brandGradientStart, ChatBubbleTokens.brandGradientEnd],
            startPoint: .topLeading, endPoint: .bottomTrailing
        )
    }

    var body: some View {
        VStack(spacing: 0) {
            Spacer().frame(height: 28)  // top_spacer（v3）

            // Logo：48pt 品牌渐变底块 r16；内嵌图 1.75 倍（84pt）放大居中裁切——
            // 透明边裁出框外、插画填满 LogoBox（spec inner_image_zoom；iOS 无
            // app_launcher_foreground 资源，暂以 chat_logo 位图等比代用，见交付报告）
            ZStack {
                RoundedRectangle(cornerRadius: 16)
                    .fill(brandGradient)
                Image("chat_logo")
                    .resizable()
                    .scaledToFill()
                    .frame(width: 48 * 1.75, height: 48 * 1.75)
            }
            .frame(width: 48, height: 48)
            .clipShape(RoundedRectangle(cornerRadius: 16))

            Spacer().frame(height: 12)  // title_spacer

            Text(L("Hi, I'm Xiaolang"))
                .font(.system(size: 22, weight: .semibold))
                .foregroundStyle(brandGradient)  // 渐变着色文字

            Spacer().frame(height: 6)  // subtitle_spacer

            Text(L("Search, edit, beautify — ask me anything!"))
                .font(.system(size: 14))
                .foregroundColor(Color(.secondaryLabel))

            // 访客轻量入口（show_when isGuestMode；纯文本点击态，padding 12/6）
            if isGuestMode {
                Button { onGuestLinkTap?() } label: {
                    Text(L("Not registered? Sign up or use your Token →"))
                        .font(.system(size: 13))
                        .foregroundColor(ChatBubbleTokens.brandGradientStart)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 6)
                }
                .accessibilityIdentifier("chat_guest_link")
            }

            Spacer().frame(height: 16)  // groups_spacer

            // 两组示例：居中小标题 13 onSurfaceVariant + flow chips（组间 12，组内标题→chips 8）
            ForEach(Array(groups.enumerated()), id: \.offset) { index, group in
                if index > 0 { Spacer().frame(height: 12) }  // group_gap
                groupView(group)
            }

            Spacer().frame(height: 10)  // 末组距输入栏
        }
        .padding(.horizontal, 20)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .accessibilityIdentifier("chat_empty_state")
    }

    private func groupView(_ group: ExampleGroup) -> some View {
        VStack(spacing: 8) {
            Text(L(group.label))
                .font(.system(size: 13))
                .foregroundColor(Color(.secondaryLabel))
            // chips flow（行距 8 / 列距 14，整体居中）
            FlowLayout(horizontal: 14, vertical: 8, centered: true) {
                ForEach(group.chips, id: \.prompt) { chip in
                    exampleChip(chip)
                }
            }
        }
    }

    /// 单条示例 chip：r22 surfaceContainerHigh 底 + 16pt 彩色图标 + 14sp 单行文本
    /// （padding start 12 / end 14 / vertical 8；文本强制单行溢出省略）
    private func exampleChip(_ chip: ExampleChip) -> some View {
        Button {
            onExampleTap(L(chip.prompt))
        } label: {
            HStack(spacing: 8) {
                Image(systemName: chip.iconSystemName)
                    .font(.system(size: 16))
                    .foregroundColor(chip.iconColor)
                Text(L(chip.prompt))
                    .font(.system(size: 14))
                    .foregroundColor(Color(.label))
                    .lineLimit(1)
                    .truncationMode(.tail)
            }
            .padding(.leading, 12)
            .padding(.trailing, 14)
            .padding(.vertical, 8)
            .background(Color(.secondarySystemBackground))
            .clipShape(RoundedRectangle(cornerRadius: 22))
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("chat_example_chip")
    }
}

// MARK: - FlowLayout

struct FlowLayout: Layout {
    let hSpacing: CGFloat
    let vSpacing: CGFloat
    /// 每行内容整体居中（chat 空状态 v3 two_groups_flow_wrap_centered；默认 false=左对齐，
    /// Settings/TagScan 既有调用不受影响）
    var centered: Bool = false
    /// 等距便捷初始化（旧行为兼容：Settings/TagScan 既有调用）
    init(spacing: CGFloat = 8) {
        self.hSpacing = spacing
        self.vSpacing = spacing
    }
    /// 横纵独立间距（chat 空状态 v3：列距 14 / 行距 8；默认左对齐）
    init(horizontal: CGFloat, vertical: CGFloat) {
        self.hSpacing = horizontal
        self.vSpacing = vertical
    }
    /// 横纵独立间距 + 行居中
    init(horizontal: CGFloat, vertical: CGFloat, centered: Bool) {
        self.hSpacing = horizontal
        self.vSpacing = vertical
        self.centered = centered
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let maxWidth = proposal.width ?? .infinity
        var totalHeight: CGFloat = 0, x: CGFloat = 0, rowHeight: CGFloat = 0
        for subview in subviews {
            let size = subview.sizeThatFits(.unspecified)
            if x + size.width > maxWidth && x > 0 {
                totalHeight += rowHeight + vSpacing; x = 0; rowHeight = 0
            }
            x += size.width + hSpacing; rowHeight = max(rowHeight, size.height)
        }
        totalHeight += rowHeight
        return CGSize(width: maxWidth, height: totalHeight)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        // 先按宽度分行，再逐行摆放（centered=true 时行内容整体居中）
        var rows: [[(size: CGSize, subview: LayoutSubview)]] = []
        var row: [(size: CGSize, subview: LayoutSubview)] = []
        var x: CGFloat = 0
        for subview in subviews {
            let size = subview.sizeThatFits(.unspecified)
            if x + size.width > bounds.width && !row.isEmpty {
                rows.append(row); row = []; x = 0
            }
            row.append((size, subview))
            x += size.width + hSpacing
        }
        if !row.isEmpty { rows.append(row) }

        var y = bounds.minY
        for row in rows {
            let rowHeight = row.map(\.size.height).max() ?? 0
            let rowWidth = row.map(\.size.width).reduce(0, +) + hSpacing * CGFloat(row.count - 1)
            var px = centered
                ? bounds.minX + max(0, (bounds.width - rowWidth) / 2)
                : (subviews.layoutDirection == .rightToLeft ? bounds.maxX - rowWidth : bounds.minX)
            for item in row {
                let itemX = ouMirroredX(px - bounds.minX, width: item.size.width, boundsWidth: bounds.width,
                                        rightToLeft: subviews.layoutDirection == .rightToLeft)
                item.subview.place(at: CGPoint(x: itemX, y: y), proposal: .init(item.size))
                px += item.size.width + hSpacing
            }
            y += rowHeight + vSpacing
        }
    }
}

// MARK: - Photo Picker（PHPicker 单选；config 带 photoLibrary → assetIdentifier = PHAsset.localIdentifier）

struct ChatPhotoPicker: UIViewControllerRepresentable {
    let onPicked: (String) -> Void

    func makeUIViewController(context: Context) -> PHPickerViewController {
        var config = PHPickerConfiguration(photoLibrary: PHPhotoLibrary.shared())
        config.filter = .images
        config.selectionLimit = 1
        let picker = PHPickerViewController(configuration: config)
        picker.delegate = context.coordinator
        return picker
    }
    func updateUIViewController(_ vc: PHPickerViewController, context: Context) {}
    func makeCoordinator() -> Coordinator { Coordinator(onPicked: onPicked) }

    final class Coordinator: NSObject, PHPickerViewControllerDelegate {
        let onPicked: (String) -> Void
        init(onPicked: @escaping (String) -> Void) { self.onPicked = onPicked }
        func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
            picker.dismiss(animated: true)
            if let lid = results.first?.assetIdentifier { onPicked(lid) }
        }
    }
}

#Preview {
    ChatView()
        .environmentObject(AppContainer.shared)
}
