import XCTest
@testable import PoLang
import SharedKit

/// Model Center 持久化 + 配置生效验证
@MainActor
final class ModelConfigStoreTest: XCTestCase {

    override func setUp() {
        super.setUp()
        // 清理 UserDefaults + 清空 store 单例
        UserDefaults.standard.removeObject(forKey: "model_configs")
        UserDefaults.standard.removeObject(forKey: "selected_model_id")
        UserDefaults.standard.removeObject(forKey: "local_agent_model_override")
        UserDefaults.standard.removeObject(forKey: "cloud_agent_model_override")
        // 清空 shared store 中残留的配置（跨测试隔离）
        let store = ModelConfigStore.shared
        for _ in store.configs {
            UserDefaults.standard.set("[]", forKey: "model_configs")
        }
        store.load()
    }

    private func provider(_ id: String) -> RemoteModelProvider {
        (RemoteModelConfig.companion.PROVIDERS as? [RemoteModelProvider])!
            .first { $0.providerId == id }!
    }

    /// T0：默认状态 = PICME_SERVER_DEFAULT（访客模式）
    func testDefaultIsGuestMode() {
        let store = ModelConfigStore.shared
        store.load()  // 强制重新读
        let config = store.activeConfig()
        XCTAssertEqual(config.modelId, "deepseek-v4-flash")
        XCTAssertEqual(config.baseUrl, "https://api.polang.net/")
        XCTAssertFalse(config.isConfigured, "Guest mode should not be configured (no API key)")
    }

    /// T1/T2：添加自定义模型 → activeConfig 切换；删除所有自定义模型 → 回退访客模式
    func testAddModelSwitchesActiveConfigAndRemoveAllFallsBackToGuest() {
        let store = ModelConfigStore.shared
        // 清空已有配置
        for c in store.configs { store.remove(uniqueKey: c.uniqueKey) }

        store.add(provider: provider("deepseek-official"), modelId: "deepseek-v4-flash", apiKey: "sk-test-123")
        XCTAssertEqual(store.configs.count, 1)
        XCTAssertTrue(store.configs.first!.isConfigured)

        store.select(uniqueKey: store.configs.first!.uniqueKey)
        let active = store.activeConfig()
        XCTAssertEqual(active.modelId, "deepseek-v4-flash")
        XCTAssertEqual(active.apiKey, "sk-test-123")
        XCTAssertEqual(active.baseUrl, "https://api.deepseek.com/")
        XCTAssertTrue(active.isConfigured)

        // 清空后仅留一个自定义模型，再删除 → 回退访客
        for c in store.configs { store.remove(uniqueKey: c.uniqueKey) }
        store.add(provider: provider("kimi-official"), modelId: "kimi-k2.6", apiKey: "sk-test")
        XCTAssertEqual(store.configs.count, 1)
        store.remove(uniqueKey: store.configs.first!.uniqueKey)
        XCTAssertTrue(store.configs.isEmpty)
        XCTAssertEqual(store.activeConfig().baseUrl, "https://api.polang.net/")
    }

    /// T3：持久化 — 添加后重启（load）仍能恢复
    func testPersistenceAcrossLoad() {
        let store = ModelConfigStore.shared
        for c in store.configs { store.remove(uniqueKey: c.uniqueKey) }

        store.add(provider: provider("tencent-tokenhub"), modelId: "kimi-k2.6", apiKey: "sk-persist-test")

        // 重新 load（模拟重启）
        store.load()
        XCTAssertTrue(store.configs.contains { $0.apiKey == "sk-persist-test" })
    }

    /// T4：PROVIDERS 非空（K/N 导出验证）
    func testProvidersExported() {
        let providers = RemoteModelConfig.companion.PROVIDERS as? [RemoteModelProvider] ?? []
        XCTAssertGreaterThanOrEqual(providers.count, 3, "Should have at least 3 providers")
        for id in ["deepseek-official", "kimi-official", "tencent-tokenhub", "google-gemini", "minimax-token-plan"] {
            XCTAssertTrue(providers.contains { $0.providerId == id }, "缺 provider \(id)")
        }
    }

    func testNewByokBecomesDefaultAndRuntimeOverridesStayIndependent() {
        let store = ModelConfigStore.shared
        for c in store.configs { store.remove(uniqueKey: c.uniqueKey) }
        let standard = provider("deepseek-official")
        let plan = provider("minimax-token-plan")

        store.add(provider: standard, modelId: "deepseek-v4-flash", apiKey: "standard-key")
        XCTAssertEqual(store.selectedModelId, "deepseek-official:deepseek-v4-flash")
        store.setLocalOverride(uniqueKey: "deepseek-official:deepseek-v4-flash")
        store.setCloudOverride(uniqueKey: "deepseek-official:deepseek-v4-flash")

        store.add(provider: plan, modelId: "MiniMax-M4", apiKey: "plan-key")
        XCTAssertEqual(store.selectedModelId, "minimax-token-plan:MiniMax-M4")
        XCTAssertEqual(store.activeConfig().modelId, "deepseek-v4-flash")
        XCTAssertEqual(store.cloudConfig()?.modelId, "deepseek-v4-flash")

        store.setLocalOverride(uniqueKey: "")
        store.setCloudOverride(uniqueKey: "minimax-token-plan:MiniMax-M4")
        XCTAssertEqual(store.activeConfig().modelId, "MiniMax-M4")
        XCTAssertEqual(store.cloudConfig()?.modelId, "MiniMax-M4")
    }
}
