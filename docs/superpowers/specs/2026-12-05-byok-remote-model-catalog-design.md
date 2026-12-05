# BYOK 远程模型目录下发与 GLM / Gemini 接入设计

- **日期**：2026-12-05
- **状态**：已定稿，待书面评审
- **范围**：picme-server、shared KMP、Android、iOS

## 1. 背景与目标

BYOK 的供应商与模型清单当前集中在 shared `RemoteModelConfig.PROVIDERS`，新增或调整推荐模型必须发布客户端。此次改造将**公共 BYOK 目录**改为服务端下发，端侧按目录渲染，并保留缓存与随包快照兜底。

首版同时接入智谱 GLM 与 Google Gemini，并加入国内主流厂商 Token/Coding Plan 独立入口。它们均使用现有 OpenAI Chat Completions 协议，不新增 `RemoteProtocol`。

成功标准：

1. 修改服务端 BYOK 目录后，Android / iOS 无需发版即可看到新的供应商或模型。
2. GLM、Gemini 在双端可从「添加远程模型」进入，输入用户自己的 API Key 后保存并用于现有 Agent 链路。
3. 离线、接口失败或新配置不兼容时，已有 BYOK 配置与 PoLang 访客默认链路不受影响。
4. PoLang 服务端内部渠道、模型映射和默认模型不出现在接口、日志或客户端目录中。
5. 默认模型由本地 Agent 编排与云端 Agent 编排共用；两者可分别覆盖。未分别设置时使用同一模型，有可用 BYOK 时优先于内置默认链路。

## 2. 范围边界

### 2.1 本期包含

- 独立、公开的 `GET /v1/byok/catalog` 只读接口。
- 服务端独立 JSON 资产作为 BYOK 目录 SSOT；首版不做数据库表和管理后台。
- shared 目录 DTO、编解码、校验、缓存仓库与内置快照。
- 本地 Agent 编排 / 云端 Agent 编排的默认模型共用、独立覆盖与 BYOK 优先解析策略。
- Android / iOS 设置页从目录仓库读取供应商与模型。
- GLM、Gemini 初始目录与双端品牌展示。
- 国内主流 Token/Coding Plan 独立目录项、套餐类型提示与本地/云端使用边界。
- OpenAI 兼容端点的统一规范化，支持带路径的 Base URL。
- 单元测试与双端编译验证。

### 2.2 本期不包含

- 不下发 PoLang `ChannelConfig`、`ChannelRegistry`、`modelMap`、`defaultModel`。
- 不改变 PoLang 访客默认模型、服务端代理、云端 Agent 或模型路由。
- 不把用户 API Key 上传服务端，也不通过目录接口下发任何密钥。
- 不动用户已保存的 `RemoteModelConfigs`，不自动替换其 Base URL、协议或模型。
- 不新增 Gemini 原生协议、GLM Anthropic 协议或 OpenAI Responses 协议。
- 不做按用户账号动态拉取供应商 `/models`；自定义模型 ID 入口继续保留。

本文的「本地推理」特指 **Agent 编排在端侧、LLM 仍为远程调用**，与端侧 VLM 打标无关；「云端推理」特指云端 Agent 编排。PoLang 内部网关模型在这两个位置都只显示为“PoLang 默认”，不暴露模型名。

## 3. 服务端设计

### 3.1 数据资产

新增 `server/byok-catalog.json`，随 `installDist` 分发。服务端每次请求读取小文件并基于内容生成 ETag；解析或校验失败返回 `503 byok_catalog_unavailable`，绝不回退到内部 LLM 渠道配置。

目录与 LLM 渠道完全分离：

- BYOK 目录只描述第三方公开产品信息。
- `server/llm/**` 不引用 BYOK 目录。
- BYOK 路由不读取 `ChannelRegistry`、`ChannelRepository` 或数据库。

### 3.2 API 契约

`GET /v1/byok/catalog` 为公共配置路由，无需登录；响应 `Cache-Control: public, max-age=300` 与 `ETag`。客户端带 `If-None-Match` 且内容未变时返回 304。

```json
{
  "schemaVersion": 1,
  "revision": "2026-12-05-01",
  "providers": [
    {
      "providerId": "zhipu-glm",
      "displayName": "智谱 GLM",
      "baseUrl": "https://open.bigmodel.cn/api/paas/v4/",
      "protocol": "OPENAI",
      "planKind": "STANDARD",
      "cloudAgentAllowed": true,
      "models": ["glm-5.4", "glm-5.3", "glm-5.3-flash"],
      "isVisible": true,
      "apiKeyUrl": "https://open.bigmodel.cn/"
    },
    {
      "providerId": "google-gemini",
      "displayName": "Google Gemini",
      "baseUrl": "https://generativelanguage.googleapis.com/v1beta/openai/",
      "protocol": "OPENAI",
      "planKind": "STANDARD",
      "cloudAgentAllowed": true,
      "models": ["gemini-2.5-flash", "gemini-2.5-pro"],
      "isVisible": true,
      "apiKeyUrl": "https://aistudio.google.com/app/apikey"
    }
  ]
}
```

完整资产还包含现有 TokenHub、Kimi、DeepSeek、OpenAI、Anthropic 五个供应商；示例仅列新增项。模型显示名首版直接使用 `modelId`，不增加另一套展示名字段。

字段规则：

- `schemaVersion` 首版恒为 1；不支持的版本整份拒绝。
- `revision` 为非空不透明字符串，仅用于观测与缓存诊断。
- `providerId` 在目录内唯一；模型 ID 在供应商内唯一且非空。
- 服务端预置供应商的 `baseUrl` 与 `apiKeyUrl` 仅允许 HTTPS。
- `protocol` 使用 shared 现有枚举名；客户端忽略含未知协议的供应商。
- `planKind` 为 `STANDARD` / `TOKEN_PLAN` / `CODING_PLAN`，缺省按 `STANDARD` 兼容旧目录；客户端据此显示五语套餐提示，不直接渲染服务端下发的长文案。
- `cloudAgentAllowed` 缺省为 true；受套餐条款限制的首版预置套餐均为 false，保存为用户配置的持久属性，云端选择 fail-closed。
- `isVisible=false` 的条目保留在缓存但不进入添加页。

### 3.3 初始供应商接入

**智谱 GLM**

- OpenAI Chat Completions Base URL：`https://open.bigmodel.cn/api/paas/v4/`。
- 初始模型：`glm-5.4`、`glm-5.3`、`glm-5.3-flash`。
- 官方接口依据：`https://docs.bigmodel.cn/cn/guide/develop/http/introduction`。
- 不注入 DeepSeek 系 `thinking.type=disabled`，使用通用推理参数。

**Google Gemini**

- OpenAI Chat Completions Base URL：`https://generativelanguage.googleapis.com/v1beta/openai/`。
- 初始模型：`gemini-2.5-flash`、`gemini-2.5-pro`。
- 不注入 DeepSeek 系定制参数，使用通用推理参数。
- 后续新增模型只改目录；如遇协议差异，再通过客户端版本增加显式适配，不在目录中开放任意请求参数注入。

### 3.4 国内 Token / Coding Plan 首批目录

套餐与标准 API 使用独立 providerId，即使模型 ID 相同也不混用。以下均为 OpenAI Chat Completions，`cloudAgentAllowed=false`，首版仅用于本地 Agent 直连：

| 目录项 | providerId | Base URL | 首批模型 |
|---|---|---|---|
| 智谱 GLM Coding Plan | `zhipu-glm-coding` | `https://open.bigmodel.cn/api/coding/paas/v4/` | `glm-5.4`、`glm-5.3`、`glm-5.3-flash` |
| Kimi Code | `kimi-code-plan` | `https://api.kimi.com/coding/v1/` | `k3.1-pro`、`k3.1-pro-highspeed`、`k3`、`k3-256k`、`kimi-for-coding`、`kimi-for-coding-highspeed` |
| 阿里云百炼 Token Plan | `aliyun-token-plan` | `https://token-plan.cn-beijing.maas.aliyuncs.com/compatible-mode/v1/` | `auto`、`qwen4-max`、`qwen3.8-max` |
| 阿里云百炼 Coding Plan | `aliyun-coding-plan` | `https://coding.dashscope.aliyuncs.com/v1/` | `qwen3.7-plus`、`qwen3.6-plus`、`qwen3.5-plus`、`kimi-k2.5`、`glm-5`、`MiniMax-M2.5` |
| 火山方舟 Coding Plan | `volcengine-ark-coding` | `https://ark.cn-beijing.volces.com/api/coding/v3/` | `ark-code-latest`、`doubao-seed-evolving`、`glm-5.4`、`deepseek-v4.1-flash`、`kimi-k3.1-pro` |
| 百度千帆 Token Plan 个人版 | `baidu-qianfan-token-plan` | `https://qianfan.baidubce.com/v2/tokenplan/personal/` | `qianfan-code-latest`、`ernie-5.5-flash-preview`、`deepseek-v4.1-flash-1017`、`glm-5.3`、`glm-5.3-flash` |
| 腾讯云 TokenHub Coding Plan | `tencent-tokenhub-coding` | `https://api.lkeap.cloud.tencent.com/coding/v3/` | `tc-code-latest`、`minimax-m2.5`、`kimi-k2.5`、`glm-5` |
| MiniMax Token Plan | `minimax-token-plan` | `https://api.minimax.cn/v1/` | `MiniMax-M4`、`MiniMax-M3.1-Flash`、`MiniMax-M3` |

标准智谱 GLM `zhipu-glm` 保留，与 `zhipu-glm-coding` 并列；现有 Kimi、TokenHub 标准项同样保留。后续厂商只需提供公开兼容端点即可通过目录增加，没有公开套餐接口的厂商不伪造预设，用户仍可使用自定义供应商。

官方依据：

- 智谱 Key 分类与套餐端点：`https://docs.bigmodel.cn/cn/coding-plan/notice/api-key-management`。
- Kimi Code 端点、模型与真实客户端身份要求：`https://www.kimi.com/code/docs/en/`。
- 阿里云 Base URL / Coding Plan：`https://www.alibabacloud.com/help/zh/model-studio/base-url`、`https://help.aliyun.com/zh/model-studio/coding-plan`。
- 火山方舟：`https://docs.volcengine.com/docs/ark/coding-plan-personal-ai-other-tools`。
- 百度千帆：`https://cloud.baidu.com/doc/qianfan/s/Dmrabu8b6`。
- 腾讯云：`https://cloud.tencent.com/document/product/1823/130094`。
- MiniMax：`https://platform.minimaxi.com/docs/token-plan/cursor`、`https://platform.minimaxi.com/docs/api-reference/text-openai-api`。

**套餐使用边界**：预置仅表示端点与协议兼容，不表示厂商已认证 PoLang。界面显示通用提示：“套餐 Key 与标准 API Key 可能不通用，请确认套餐允许在当前工具与场景中使用。”不篡改 User-Agent、不冒充 Claude Code/Codex、不绕过工具白名单或套餐限制。厂商不允许当前交互场景时，把上游错误原样映射为现有错误提示，不做规避性重试。

MiniMax 系列 temperature 固定为 1；`RemoteModelFactory.clampTemperature` 对 `minimax` 模型 ID 统一钳到 1.0。不得对其强制关闭 thinking；新增套餐 provider 不加入 DeepSeek thinking-disabled 白名单。

## 4. shared 目录与运行时设计

### 4.1 保留内置快照

`RemoteModelConfig.PROVIDERS` 迁移为首版**内置 BYOK 快照**，加入 GLM、Gemini 与国内套餐。现有 `PICME_SERVER_DEFAULT` 保持原值且不属于 BYOK 目录。

保留 `getProvider`、`defaultConfig` 等兼容入口供存量代码使用，但设置页不再直接读取静态 `PROVIDERS`；它们统一观察目录仓库。

### 4.2 公共组件

新增 `agent/core/remote/catalog/`：

- `ByokCatalog`：目录、revision、schemaVersion 数据模型。
- `ByokCatalogCodec`：kotlinx.serialization 编解码；缓存与网络共用严格结构校验。
- `ByokCatalogTransport`：接收可选 ETag，返回 `Success(body, etag)` / `NotModified` / `Failure` 三态结果；平台实现只负责 GET。
- `ByokCatalogCacheStore`：缓存快照读写接口，快照包含原始目录 JSON、ETag 与成功同步时刻；平台实现不知道业务字段。
- `ByokCatalogRepository`：显式注入 transport、cache、内置快照和时钟；以 `StateFlow<List<RemoteModelProvider>>` 暴露当前目录，提供 `suspend fun refresh(force: Boolean = false)`。

仓库行为：

1. 初始同步暴露内置快照，首屏不等待网络。
2. 首次 refresh 读取有效缓存并立即更新 StateFlow。
3. 缓存新鲜时跳过网络；过期后携带缓存 ETag 请求远端，成功则校验、写缓存并更新 StateFlow，304 则只更新成功同步时刻。
4. 网络、解析或缓存写入失败不清空现有目录。
5. 失败尝试做 60 秒节流，正常 TTL 为 30 分钟；强制刷新跳过 TTL，但仍保证单飞，避免双端页面重组造成重复请求。
6. 单个供应商含未知协议或非法字段时丢弃该供应商；整份结构不兼容或有效供应商为空时保留旧目录。

### 4.3 用户配置隔离

目录只影响「新添加配置」和展示名称。保存仍走现有 `RemoteModelConfigs.addConfig` 与本地持久化：

- `uniqueKey = providerId:modelId` 保持稳定。
- `RemoteModelProvider.planKind` 用于目录展示；`cloudAgentAllowed` 在新建配置时复制到 `RemoteModelConfig` 并随本地 JSON 持久化。旧配置缺省 true，套餐新配置为 false，后续目录刷新不改写它。
- 用户 API Key、Base URL、协议和自定义模型 ID 不被目录刷新覆盖。
- 已保存模型从新目录消失时继续显示和运行，不自动删除。
- 自定义供应商不进入服务端目录，入口始终保留。

### 4.4 默认模型、本地/云端覆盖与 BYOK 优先级

保留现有选中项作为**默认模型**，新增两个可空覆盖键：

- `selectedModelKey`：现有默认模型选择，继续使用 `providerId:modelId`；空或指向未配置项表示无 BYOK。
- `localModelOverrideKey`：本地 Agent 编排专用模型；空 = 跟随默认模型。
- `cloudModelOverrideKey`：云端 Agent 编排专用模型；空 = 跟随默认模型。

新增 shared 纯函数 `RemoteModelSelectionResolver`，输入三个键与本地 `RemoteModelConfigs`，按运行位置输出用户 BYOK 配置或 `null`（内置默认链路）。Android DataStore、iOS UserDefaults 只负责存取，聊天、相机、悬浮窗、IM、云端会话与 HYBRID 不得各自实现优先级。

解析顺序：

1. 解析云端位置时，候选配置必须 `cloudAgentAllowed=true`；本地位置不受此字段限制。
2. 当前运行位置的 override 非空、允许当前位置且仍指向 `isConfigured` 的 BYOK：使用 override。
3. override 为空、已删除、已失效或不允许当前位置：解析默认模型；默认项有效且允许当前位置则使用。
4. 两者都没有可用 BYOK：本地使用 `PICME_SERVER_DEFAULT`，云端使用 gateway，模型名不向用户展示。

| 默认模型 | 本地 override | 云端 override | 本地实际 | 云端实际 |
|---|---|---|---|---|
| 无 | 空 | 空 | PoLang 默认 | PoLang gateway |
| A | 空 | 空 | A | A（需云端 BYOK 授权） |
| A | B | 空 | B | A（需授权） |
| A | B | C | B | C（需授权） |
| A | 已删除的 B | 空 | A | A（需授权） |
| 无 | 空 | C | PoLang 默认 | C（需授权） |
| 本地专用套餐 D | 空 | 空 | D | PoLang gateway |

**新增 BYOK 的行为**：双端所有添加路径保存成功后，都把新配置设为默认模型，使未设置 override 且允许该配置的运行位置优先使用 BYOK。已有显式 override 不被新添加强行覆盖，因为用户明确指定的模型优先于自动默认；新添加项会出现在其允许运行位置的 override 可选清单中。本地专用套餐成为默认模型后，云端仍使用有效云端 override 或 gateway，并在界面明确显示原因。

**其他操作**：

- 用户在模型卡上重新选择默认模型，只改默认项，不改两个 override。
- 删除默认模型时，默认项自动改选下一个可用 BYOK；没有则回到内置默认链路。
- 删除 override 对应模型时，该 override 视为失效并跟随默认模型；存储层可惰性清理旧键。
- 旧版本仅保存 `modelId` 的 iOS 选择值先按 uniqueKey 精确匹配，再按 modelId 兼容匹配；保存时迁移为 uniqueKey。
- 云端 BYOK 授权仍是独立安全闸门：解析出 BYOK 但未授权时显示授权引导，绝不因“BYOK 优先”静默改用 gateway，也不把 Key 发给服务端。

**运行时生效边界**：

- 本地模型变化更新 `AgentOrchestrator` 的远程配置，下一回合重建执行器；正在运行的回合并发安全地沿用旧配置直到结束。
- 云端会话创建时固化 channel/model/baseUrl。后续回合检测到云端解析结果变化（channel/model/baseUrl，或内存中的 API Key 已更新），必须丢弃本地会话映射并重建云端会话；不能复用旧 BYOK 会话。Key 只参与内存相等性判断，不进入指纹日志、持久化或遥测。
- HYBRID 的本地段使用本地解析结果，云端段使用云端解析结果；同一会话内允许两段使用不同 BYOK。
- 云端调试页与主聊天页消费同一 resolver，iOS 同样收口，禁止保留另一份“选第一个配置”的逻辑。

## 5. OpenAI 端点规范化

Koog 使用 `baseUrl + chatCompletionsPath`。现有部分 BYOK Base URL 已包含 `/v1/`，若直接依赖默认路径可能出现 `/v1/v1/chat/completions`；GLM 与 Gemini 也有各自路径前缀。

在 shared 增加纯函数端点解析器，`RemoteModelFactory.createKoogExecutor` 在创建 OpenAI client 前统一调用：

- 显式 `chatCompletionsPath` 非空：保留现有行为，Base URL 作为源点。
- 未显式指定路径且 Base URL 含路径：拆成源点与 `<已有路径>/chat/completions`。
- Base URL 已以 `/chat/completions` 结尾：不重复追加。
- 纯源点：使用默认 `v1/chat/completions`。
- 查询参数、fragment 与非法 URL 拒绝进入执行器。

该逻辑兼容现有本地 JSON，无需数据迁移；server 已显式拆分的云端路径保持原样。GLM 最终路径为 `api/paas/v4/chat/completions`，Gemini 为 `v1beta/openai/chat/completions`。

## 6. Android 接入

- `ByokCatalogClient` 使用现有 OkHttp / picme-server 客户端惯例，处理 ETag，不携带用户第三方 API Key。
- 文件缓存位于应用私有目录，读写走 IO dispatcher；缓存只含公共目录。
- `AppContainer` 懒加载并暴露唯一 `ByokCatalogRepository`。
- `SettingsViewModel` 暴露目录 StateFlow，并在远程模型添加入口打开时触发 refresh；ViewModel 不直接发起网络。
- `AddRemoteProviderScreen`、`ProviderConfigScreen` 通过参数接收当前供应商列表，不再读取静态 `PROVIDERS`。
- 远程模型设置保留默认模型卡列表，新增“本地编排模型”“云端编排模型”两个选择项；两者默认值均为“跟随默认模型”。本地候选显示全部已配置 BYOK，云端候选只显示 `cloudAgentAllowed=true` 的 BYOK，均不显示 PoLang 内部模型名。
- 套餐目录项显示“Token Plan”或“Coding Plan”标识及五语通用提示；`cloudAgentAllowed=false` 项显示“仅本地编排”，云端选择器不提供该项。
- 新添加 BYOK 保存后同时写默认模型键与 `cloudAgentAllowed`；两个 override 仅在用户显式操作时修改。
- GLM、Gemini 与国内套餐从「更多供应商」静态预告移到「已接入」；尚未接入的 xAI、Mistral、OpenRouter 保持预告。
- 品牌徽章按稳定 `providerId` 映射；目录文本仍按数据渲染。
- 已配置模型列表的供应商名称与预置标记改读同一目录；找不到目录项时按用户本地配置兜底。

## 7. iOS 接入

遵循现有 Skill 双桥先例，不让 Swift 实现 Kotlin suspend 接口：

- iosMain 提供 BYOK transport/cache 桥协议、适配器与 `createByokCatalogRepository` 工厂。
- Swift 使用 URLSession 请求公共目录并处理 ETag；缓存写入应用私有 JSON 文件。
- `ModelConfigStore` 持有目录仓库并发布当前 providers，页面出现时触发 refresh。
- `ModelConfigStore` 持久化默认模型、本地 override、云端 override 三键，通过 shared resolver 输出本地/云端实际配置；新增 BYOK 后更新默认模型，不覆盖显式 override。
- 远程模型设置提供与 Android 相同的“跟随默认模型”及双运行位置选择；主聊天和云端调试页都按运行位置取配置。
- `AddRemoteProviderView` 与 `ProviderConfigView` 改读 store 的目录状态，移除 GLM、Gemini 静态预告。
- `selectedDisplayName` 优先读当前目录，找不到时使用用户配置中的 providerId 兜底，不回退到 PoLang 内部模型信息。

## 8. 错误处理与隐私

- 目录接口失败：继续使用内存目录 → 本地缓存 → 内置快照，不阻塞设置页。
- 新供应商调用失败：沿用现有远程模型错误链路上屏，不把 API Key 写入日志。
- 目录请求无需账号 token，可携带既有平台/渠道头；不得携带 BYOK Key。
- 服务端响应不含 PoLang 上游地址、内部模型名、渠道 ID、成本、配额或模型映射。
- 不采集用户选择哪个 BYOK 供应商的新遥测。

## 9. 测试与验收

### 9.1 server

- 目录包含 GLM、Gemini、国内首批套餐及全部存量供应商，revision/schemaVersion 合法。
- 套餐 providerId 与标准 API 分离，planKind 正确，首版套餐均 `cloudAgentAllowed=false`。
- 响应不含内部渠道字段或敏感值；路由无需账号 token。
- ETag 命中返回 304；资产损坏返回 503，不读取 ChannelRegistry。

### 9.2 shared

- 网络/缓存/内置快照优先级与 TTL、失败节流、单飞。
- 非法 JSON、未知 schema、未知协议、重复 ID、空模型、非 HTTPS 地址降级。
- GLM/Gemini 内置快照字段与协议。
- OpenAI 端点拆分覆盖纯源点、`/v1/`、GLM、Gemini、完整 chat completions URL、显式 path 不变。
- GLM/Gemini 与国内套餐不注入 DeepSeek thinking 参数；MiniMax temperature 钳到 1.0。
- `cloudAgentAllowed` 网络/内置目录解析与本地配置 JSON 往返，旧配置缺省 true。
- 默认模型与本地/云端 override 的完整解析矩阵、失效回退、旧 modelId 兼容匹配。
- 新增 BYOK 只改默认模型、不覆盖显式 override；无可用 BYOK 时分别回退本地默认与云端 gateway。
- 本地专用套餐只用于本地；即使它是默认模型，云端也不能选中或透传其 Key。

### 9.3 Android / iOS

- 添加页由仓库数据驱动，GLM、Gemini 与国内套餐可点击且不再出现在「更多供应商」。
- 套餐提示五语齐全，独立 providerId 保存正确；云端列表不出现本地专用套餐。
- 保存后 `RemoteModelConfig` 的 providerId、modelId、Base URL、协议与 API Key 正确，重启后仍在。
- 目录刷新不修改已保存配置；缓存损坏和离线时仍显示内置目录。
- 未分别设置时，本地/云端使用同一可用 BYOK；分别设置后各用各的；新增 BYOK 自动成为默认模型且不清空 override。本地专用套餐是唯一例外，云端回退有效云端 override 或 gateway。
- 云端未授权仍进入授权引导；云端模型变化后后续回合重建会话，HYBRID 两段分别使用本地/云端解析结果。
- 双端品牌、供应商顺序与模型顺序一致。

### 9.4 验证命令

```bash
./gradlew -p server test
JITPACK=true ./gradlew :shared:jvmTest :shared:assemble
./gradlew :androidApp:testDebugUnitTest :androidApp:assembleDebug
xcodebuild test -workspace iosApp/PoLang.xcworkspace -scheme PoLang -destination 'platform=iOS Simulator,name=iPhone 16'
```

最后以本地 server 返回目录，分别在 Android / iOS 添加 GLM 与 Gemini 配置，验证真实保存、选中与请求 URL；无有效第三方 API Key 时不得把「未真实调用上游」写成验收通过。

## 10. 交付沉淀

交付前将长期约束落入 `shared/AGENTS.md`、`androidApp` Settings/Data 模块文档、`server/AGENTS.md` 路由与资产清单，以及 Settings UI spec；随后删除本过程 spec 与实施 plan，并从 `docs/superpowers/README.md` 白名单摘除。
