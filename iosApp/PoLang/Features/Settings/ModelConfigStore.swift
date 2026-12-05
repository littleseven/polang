import Foundation
import SharedKit

@MainActor
final class ModelConfigStore: ObservableObject {
    static let shared = ModelConfigStore()

    private let configsKey = "model_configs"
    private let selectedKey = "selected_model_id"
    private let localOverrideKey = "local_agent_model_override"
    private let cloudOverrideKey = "cloud_agent_model_override"

    @Published private(set) var configs: [RemoteModelConfig] = []
    @Published private(set) var selectedModelId: String = "deepseek-v4-flash"
    @Published private(set) var localModelOverride: String = ""
    @Published private(set) var cloudModelOverride: String = ""
    @Published private(set) var providers: [RemoteModelProvider]

    private let catalogRepository: ByokCatalogRepository
    private var catalogWatch: Task<Void, Never>?

    private init() {
        let bundled = RemoteModelConfig.companion.PROVIDERS as? [RemoteModelProvider] ?? []
        providers = bundled
        catalogRepository = createByokCatalogRepository(
            transportBridge: ByokCatalogTransportBridge(),
            cacheBridge: ByokCatalogCacheBridge(),
        )
        load()
        catalogWatch = Task { @MainActor [weak self, catalogRepository] in
            for await value in catalogRepository.providers {
                self?.providers = value
            }
        }
    }

    func load() {
        let defaults = UserDefaults.standard
        selectedModelId = defaults.string(forKey: selectedKey) ?? "deepseek-v4-flash"
        localModelOverride = defaults.string(forKey: localOverrideKey) ?? ""
        cloudModelOverride = defaults.string(forKey: cloudOverrideKey) ?? ""
        if let json = defaults.string(forKey: configsKey), !json.isEmpty {
            let parsed = RemoteModelConfigs.companion.fromJson(json: json)
            configs = parsed.configs as? [RemoteModelConfig] ?? []
        } else {
            configs = []
        }
    }

    private func save() {
        let defaults = UserDefaults.standard
        let collection = RemoteModelConfigs(configs: configs)
        defaults.set(RemoteModelConfigs.companion.toJson(configs: collection), forKey: configsKey)
        defaults.set(selectedModelId, forKey: selectedKey)
        defaults.set(localModelOverride, forKey: localOverrideKey)
        defaults.set(cloudModelOverride, forKey: cloudOverrideKey)
    }

    func refreshCatalog() async {
        try? await catalogRepository.refresh(force: false)
    }

    func add(provider: RemoteModelProvider, modelId: String, apiKey: String) {
        let config = RemoteModelConfig(
            modelId: modelId,
            providerId: provider.providerId,
            protocol: provider.protocol,
            apiKey: apiKey,
            baseUrl: provider.baseUrl,
            gatewayToken: "", deviceId: "",
            chatCompletionsPath: "",
            cloudAgentAllowed: provider.cloudAgentAllowed,
        )
        configs.removeAll { $0.uniqueKey == config.uniqueKey }
        configs.append(config)
        selectedModelId = config.uniqueKey
        save()
        applyToOrchestrator()
    }

    func addCustom(modelId: String, apiKey: String, baseUrl: String) {
        let config = RemoteModelConfig(
            modelId: modelId,
            providerId: "custom",
            protocol: RemoteProtocol.openai,
            apiKey: apiKey,
            baseUrl: baseUrl,
            gatewayToken: "", deviceId: "",
            chatCompletionsPath: "",
            cloudAgentAllowed: true,
        )
        configs.removeAll { $0.uniqueKey == config.uniqueKey }
        configs.append(config)
        selectedModelId = config.uniqueKey
        save()
        applyToOrchestrator()
    }

    func remove(uniqueKey: String) {
        configs.removeAll { $0.uniqueKey == uniqueKey }
        if selectedModelId == uniqueKey {
            selectedModelId = configs.first(where: { $0.isConfigured })?.uniqueKey ?? "deepseek-v4-flash"
        }
        if localModelOverride == uniqueKey { localModelOverride = "" }
        if cloudModelOverride == uniqueKey { cloudModelOverride = "" }
        save()
        applyToOrchestrator()
    }

    func select(uniqueKey: String) {
        selectedModelId = uniqueKey
        save()
        applyToOrchestrator()
    }

    func setLocalOverride(uniqueKey: String) {
        localModelOverride = uniqueKey
        save()
        applyToOrchestrator()
    }

    func setCloudOverride(uniqueKey: String) {
        cloudModelOverride = uniqueKey
        save()
    }

    func updateApiKey(uniqueKey: String, apiKey: String) {
        guard let index = configs.firstIndex(where: { $0.uniqueKey == uniqueKey }) else { return }
        let old = configs[index]
        configs[index] = RemoteModelConfig(
            modelId: old.modelId,
            providerId: old.providerId,
            protocol: old.protocol,
            apiKey: apiKey,
            baseUrl: old.baseUrl,
            gatewayToken: old.gatewayToken,
            deviceId: old.deviceId,
            chatCompletionsPath: old.chatCompletionsPath,
            cloudAgentAllowed: old.cloudAgentAllowed,
        )
        save()
        applyToOrchestrator()
    }

    private func resolve(_ target: AgentRuntimeModelTarget) -> RemoteModelConfig? {
        RemoteModelSelectionResolver.shared.resolve(
            target: target,
            keys: RemoteModelSelectionKeys(
                defaultKey: selectedModelId,
                localOverrideKey: localModelOverride,
                cloudOverrideKey: cloudModelOverride,
            ),
            configs: RemoteModelConfigs(configs: configs),
        )
    }

    func activeConfig() -> RemoteModelConfig {
        resolve(.local) ?? RemoteModelConfig.companion.PICME_SERVER_DEFAULT
    }

    func cloudConfig() -> RemoteModelConfig? {
        resolve(.cloud)
    }

    func applyToOrchestrator() {
        AgentOrchestrator.companion.getInstance()
            .updateRemoteRuntimeConfig(remoteConfig: activeConfig(), privacyLevel: nil)
    }

    var selectedDisplayName: String {
        let config = activeConfig()
        let providerName = providers.first { $0.providerId == config.providerId }?.displayName
            ?? config.providerId
        return "\(providerName) · \(config.modelId)"
    }
}
