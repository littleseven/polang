import SwiftUI

// MARK: - 本地模型分类页（2026-10-02 S3c 自 SettingsScreen 抽取）

/// 本地模型分类页：照片打标模型与语音能力。
/// 相机专用检测引擎、关键点与采样策略已随 Polang Camera 拆出。
struct LocalModelsSettingsView: View {
    @Environment(\.colorScheme) private var cs
    private var s: SchemeColors { appScheme(cs) }

    // 照片打标模型（iOS 仅 Florence-2；auto 与 florence2_base 等价，persistence-only）
    @AppStorage("tagger_model_key") private var taggerModelKey: String = "auto"
    // 组2 检测策略——iOS 检测链路暂无消费端（persistence-only，行下注记）

    @State private var showTaggerDialog = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: SettingsTokens.listSectionSpacing) {
                detectionModelsGroup
                voiceGroup
            }
            .padding(.horizontal, Spacing.md)
            .padding(.vertical, Spacing.sm)
        }
        .background(s.background.ignoresSafeArea())
        .navigationTitle(L("Local Models"))
        .navigationBarTitleDisplayMode(.inline)
        // 打标模型单选（tagger_choice_dialog；Qwen3-VL iOS 不可用 → 选项裁剪，行下注记）
        .confirmationDialog(L("Photo Tagging"), isPresented: $showTaggerDialog, titleVisibility: .visible) {
            Button(L("Florence-2 preferred")) { taggerModelKey = "auto" }
            Button(L("Florence-2")) { taggerModelKey = "florence2_base" }
            Button(L("Cancel"), role: .cancel) {}
        }
    }

    // MARK: - 组1 检测模型（detection_models）

    private var detectionModelsGroup: some View {
        group(
            title: L("Detection Models"),
            desc: L("Choose face detection models and device; tune landmarks and cadence.")
        ) {
            // 打标模型（tagger）：auto=Florence-2 优先 / 固定 Florence-2 单选弹层（Qwen3-VL iOS 不可用已裁剪）
            SettingsListRow(
                title: L("Photo Tagging"),
                valueText: taggerModelKey == "auto" ? L("Florence-2 preferred") : L("Florence-2"),
                icon: .mat("mat_sell"),
                iconBlock: .vibrantOrange,
                action: { showTaggerDialog = true }
            )
        }
    }

    // MARK: - 组3 语音（voice，iOS 无引擎 → 整组灰显注「后续版本」）

    private var voiceGroup: some View {
        group(title: L("Voice")) {
            SettingsListRow(
                title: L("Speech Recognition"),
                valueText: L("Coming Soon"),
                icon: .sf("graphic_eq"),
                iconBlock: .vibrantGreen
            )
            .modifier(GrayedOut())
            SettingsListDivider()
            SettingsListRow(
                title: L("Wake Word"),
                valueText: L("Coming Soon"),
                icon: .sf("mic.fill"),
                iconBlock: .vibrantGreen
            )
            .modifier(GrayedOut())
            footnote(L("On-device voice recognition (ASR) and wake word (KWS) are not yet implemented on iOS."))
        }
    }

    // MARK: - 构件

    /// 组 = 组标题（+可选组描述）+ SettingsListSection 卡片（组内行间分隔线由调用方插入）。
    private func group<Content: View>(
        title: String,
        desc: String? = nil,
        @ViewBuilder content: () -> Content
    ) -> some View {
        VStack(alignment: .leading, spacing: Spacing.sm) {
            Text(title)
                .font(AppTypography.titleSmall.font)
                .foregroundColor(s.onSurface)
            if let desc {
                Text(desc)
                    .font(AppTypography.bodySmall.font)
                    .foregroundColor(s.onSurfaceVariant)
            }
            SettingsListSection { content() }
        }
    }

    /// 开关行（spec 行式：图标块 + 标题 + Switch，对齐 SettingsListRow 布局量规）。
    private func listToggleRow(
        title: String,
        icon: SettingsListIcon,
        iconBlock: SettingsListIconBlock,
        isOn: Binding<Bool>
    ) -> some View {
        HStack(spacing: SettingsTokens.rowElementGap) {
            icon.image(size: SettingsTokens.listIconInnerSize)
                .foregroundColor(iconBlock.colors(s).fg)
                .frame(width: SettingsTokens.listIconBlockSize, height: SettingsTokens.listIconBlockSize)
                .background(Circle().fill(iconBlock.colors(s).bg))
            Text(title)
                .font(.system(size: SettingsTokens.listTitleFontSize))
                .foregroundColor(s.onSurface)
            Spacer()
            Toggle("", isOn: isOn).labelsHidden()
        }
        .frame(minHeight: SettingsTokens.listRowHeight)
        .padding(.horizontal, SettingsTokens.listRowPaddingH)
        .contentShape(Rectangle())
    }

    private func footnote(_ text: String) -> some View {
        Text(text)
            .font(AppTypography.bodySmall.font)
            .foregroundColor(s.onSurfaceVariant.opacity(0.7))
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, SettingsTokens.listRowPaddingH)
            .padding(.vertical, Spacing.sm)
    }
}

/// 能力缺口灰显注记（spec §9 允许平台差异层）：禁用交互并压暗整行/整组。
private struct GrayedOut: ViewModifier {
    func body(content: Content) -> some View {
        content
            .environment(\.isEnabled, false)
            .opacity(0.55)
    }
}

#Preview {
    NavigationStack {
        LocalModelsSettingsView()
    }
}
