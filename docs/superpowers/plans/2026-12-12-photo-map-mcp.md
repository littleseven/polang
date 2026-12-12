# 整个相册照片地图 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在 Android Chat 用端侧第一方 MCP App 展示整个相册的区域照片地图，点击区域标记进入现有相册过滤态。

**Architecture:** shared 负责稳定聚类、结果编解码与区域链接；Android 以轻量 DAO 投影和 `PhotoMapKoogTool` 复用既有 MCP 发布器及沙箱 Host。地图只加载 OSM 瓦片，照片/GPS/id 仅在端侧私有缓存，区域点击通过本地白名单链接映射到 `GalleryViewFilter.REGION`。

**Tech Stack:** Kotlin Multiplatform、kotlinx.serialization、Koog 1.3.0 Tool、Room、Compose、Android WebView、Leaflet 1.9.4（vendored）、OpenStreetMap。

**Spec:** `docs/superpowers/specs/2026-12-12-photo-map-mcp-design.md`

## Global Constraints

- 不上传照片/视频字节、GPS、媒体 id 或聚类结果；模型只接收数量文本。
- 不新增 Room 表/迁移；复用 `tool_interactive_app` 和 `McpAppArtifactRepository.onResult`。
- 第三方 MCP 相册禁令不变；仅 `polang` part 可处理 `https://gallery.polang.invalid/regions/{regionId}`。
- 无定位照片不猜测位置；零有效区域不创建卡片。
- 五语同步、commonMain 无 Android/java import、detekt 不新增豁免。

## Review Focus

- 非法/重复坐标不得产生错区域或重复成员（Task 1 测试）。
- 跨区域/跨消息读取必须返回 null（Task 2 测试）。
- 恶意区域 URL、第三方 part 不得打开相册或外部浏览器（Tasks 1/5 测试）。
- 大图库只读轻量列且 ids 查询分块不超过 999（Tasks 2/4 测试）。
- 无定位全库、进程恢复和断网必须保留文本，不自动重跑工具（Tasks 2/6 验证）。

---

### Task 1: shared 聚类、结果编解码与区域链接

**Files:**
- Create: `shared/src/commonMain/kotlin/com/mamba/picme/domain/chat/mcp/PhotoMapModels.kt`
- Create: `shared/src/commonMain/kotlin/com/mamba/picme/domain/chat/mcp/PhotoMapClusterer.kt`
- Create: `shared/src/commonMain/kotlin/com/mamba/picme/domain/chat/mcp/PhotoMapLinks.kt`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/domain/chat/mcp/PhotoMapClustererTest.kt`
- Test: `shared/src/commonTest/kotlin/com/mamba/picme/domain/chat/mcp/PhotoMapLinksTest.kt`

**Interfaces:**
- Produces: `PhotoGeoPoint(id, latitude, longitude, captureDate)`；`PhotoMapRegion(id, centerLat, centerLng, mediaIds)`；`PhotoMapClusterer.cluster(points): List<PhotoMapRegion>`；`PhotoMapResultCodec.regionsFromResult(result): List<PhotoMapRegion>`；`PhotoMapLinks.regionId(url): String?`。

- [x] **Step 1: 写聚类、编解码和链接失败测试**

覆盖两位小数同格、跨格、中心平均、数量/regionId 稳定排序、非法坐标与重复 id；`regionsFromResult` round-trip；仅接受精确区域 URL，拒绝其它 host、路径、query、fragment、空 id 和非 HTTPS。

- [x] **Step 2: 运行测试确认失败**

Run: `./gradlew :shared:jvmTest --tests '*PhotoMapClustererTest*' --tests '*PhotoMapLinksTest*'`
Expected: FAIL，类型与函数不存在。

- [x] **Step 3: 实现 shared 模型、聚类和链接**

`mediaIds` 拍摄时间倒序且去重；regionId = `cell:<floor(lat*100)>:<floor(lon*100)>`；区域 count 由 ids 派生。`regionId` 只返回精确匹配路径段的解码 id，不做网络请求。

- [x] **Step 4: 运行测试确认通过**

Run: 同 Step 2。
Expected: PASS。

- [x] **Step 5: Commit**

```bash
git add shared/src/commonMain/kotlin/com/mamba/picme/domain/chat/mcp shared/src/commonTest/kotlin/com/mamba/picme/domain/chat/mcp
git commit -m "feat(mcp): add photo region clustering contract"
```

### Task 2: 轻量位置读取、HTML 产物与私有快照

**Files:**
- Modify: `androidApp/src/main/java/com/mamba/picme/data/local/MediaDao.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/data/repository/PhotoMapRepository.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/features/chat/mcp/PhotoMapHtml.kt`
- Create: `androidApp/src/main/assets/photo_map/leaflet.js`
- Create: `androidApp/src/main/assets/photo_map/leaflet.css`
- Modify: `androidApp/src/main/java/com/mamba/picme/data/repository/McpAppArtifactRepository.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/features/chat/mcp/PhotoMapHtmlTest.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/data/repository/McpAppArtifactRepositoryTest.kt`

**Interfaces:**
- Consumes: Task 1 全部模型与 `regionsFromResult`。
- Produces: `PhotoMapRepository.build(): PhotoMapBuild(resource, result)`；`McpAppArtifactRepository.readPhotoRegion(part, regionId): PhotoMapRegion?`；`PhotoMapHtml.render(): String`。

- [x] **Step 1: 写 HTML 与快照失败测试**

HTML 必须内联 Leaflet、含 OSM 署名和唯一 tile origin，不含远程 script/img、相册 media resolver 或完整 ids。发布本地 part 后，`readPhotoRegion` 只返回匹配区域，未知 regionId 返回 null；零有效点只产计数文本。

- [x] **Step 2: 运行测试确认失败**

Run: `./gradlew :androidApp:testDebugUnitTest --tests '*PhotoMapHtmlTest*' --tests '*McpAppArtifactRepositoryTest*'`
Expected: FAIL，目标类型/方法不存在。

- [x] **Step 3: 实现轻量 DAO、仓库、HTML 与快照读取**

DAO 返回 `MediaGeoPoint(id, latitude, longitude, captureDate)` 和未定位 COUNT，不全列读取。仓库内联 Leaflet 资产并构造 `structuredContent.regions/unlocatedCount`；`readPhotoRegion` 复用 `readResult`，不读其它消息。下载 Leaflet 1.9.4 官方发行资产并记录来源。

- [x] **Step 4: 运行测试确认通过**

Run: 同 Step 2。
Expected: PASS。

- [x] **Step 5: Commit**

```bash
git add androidApp/src/main/java/com/mamba/picme/data androidApp/src/main/java/com/mamba/picme/features/chat/mcp androidApp/src/main/assets/photo_map androidApp/src/test
git commit -m "feat(mcp): build private photo map artifacts"
```

### Task 3: `show_photo_map` 动态工具与组合根注入

**Files:**
- Create: `androidApp/src/main/java/com/mamba/picme/features/chat/mcp/PhotoMapKoogTool.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/di/PhotoMapComposition.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/agent/AndroidAgentComposition.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/di/AppContainer.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/features/chat/mcp/PhotoMapKoogToolTest.kt`

**Interfaces:**
- Consumes: Task 2 仓库和既有 `McpAppArtifactHandler`。
- Produces: `PhotoMapKoogTool`（`Tool<JsonObject,String>`，descriptor=`mcp_polang__show_photo_map`）；`PhotoMapComposition.tool(container): ToolBase<*,*>`。

- [x] **Step 1: 写工具失败测试**

有效构建调用 `onResult` 且 `serverId=polang`、`serverOrigin=local://polang`；零区域只回计数文本且不发布卡片；入参非空对象时拒绝，模型文本不含 GPS/id。

- [x] **Step 2: 运行测试确认失败**

Run: `./gradlew :androidApp:testDebugUnitTest --tests '*PhotoMapKoogToolTest*'`
Expected: FAIL，工具不存在。

- [x] **Step 3: 实现工具与组合根**

工具无参数、只读；`PhotoMapComposition` 显式持有仓库与发布器。组合根把本地工具与 registry 工具合并为同一个原子快照，registry 版本变化仍触发重建，本地工具无服务时也始终存在。

- [x] **Step 4: 运行测试确认通过**

Run: 同 Step 2。
Expected: PASS。

- [x] **Step 5: Commit**

```bash
git add androidApp/src/main/java/com/mamba/picme/features/chat/mcp androidApp/src/main/java/com/mamba/picme/di androidApp/src/main/java/com/mamba/picme/agent androidApp/src/test
git commit -m "feat(chat): register local photo map tool"
```

### Task 4: `GalleryViewFilter.REGION` 与相册过滤

**Files:**
- Modify: `androidApp/src/main/java/com/mamba/picme/features/gallery/GalleryScreen.kt:121-130,276-355`
- Modify: `androidApp/src/main/res/values*/strings.xml`
- Test: `androidApp/src/test/java/com/mamba/picme/features/gallery/GalleryViewRequestTest.kt`

**Interfaces:**
- Consumes: Task 1 `PhotoMapRegion.mediaIds`。
- Produces: `GalleryViewFilter.REGION`；`GalleryViewRequest.mediaIds: List<Long>?`；本地化 `gallery_view_photo_region`。

- [x] **Step 1: 写 REGION 请求失败测试**

验证 `filter=REGION`、媒体 ids 与 label 保留；空 ids 合法表示空结果，不回退全量。五语 key 对齐脚本必须包含新 key。

- [x] **Step 2: 运行测试确认失败**

Run: `./gradlew :androidApp:testDebugUnitTest --tests '*GalleryViewRequestTest*'`
Expected: FAIL，REGION/mediaIds 不存在。

- [x] **Step 3: 实现相册过滤**

`applyViewFilter` 对 ids `chunked(999)` 查询，按 `captureDate` 降序；空 ids 直接 emptyList；标签使用本地化数量，不引入搜索引擎泛化召回。

- [x] **Step 4: 运行测试和五语检查确认通过**

Run: 同 Step 2，并运行既有五语 key 对齐脚本。
Expected: PASS。

- [x] **Step 5: Commit**

```bash
git add androidApp/src/main/java/com/mamba/picme/features/gallery androidApp/src/main/res androidApp/src/test
git commit -m "feat(gallery): filter media by photo map region"
```

### Task 5: 地图 Host、区域点击与 Chat 导航

**Files:**
- Modify: `androidApp/src/main/java/com/mamba/picme/features/chat/mcp/PhotoMapHtml.kt`
- Create: `androidApp/src/main/java/com/mamba/picme/features/chat/mcp/PhotoMapActions.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/chat/mcp/McpAppCard.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/chat/ChatScreen.kt`
- Modify: `androidApp/src/main/java/com/mamba/picme/features/main/MainPagerHost.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/features/chat/mcp/PhotoMapActionsTest.kt`
- Test: `androidApp/src/test/java/com/mamba/picme/features/chat/mcp/McpAppSandboxGuardTest.kt`

**Interfaces:**
- Consumes: Tasks 1–4 的 regionId、快照读取、动态工具和 REGION 请求。
- Produces: `PhotoMapActions.isLocalRegionLink(part, url): Boolean`；`MainPagerHost.onRequestGalleryView` 的 REGION 路径。

- [x] **Step 1: 写本地链接与沙箱失败测试**

仅 `serverId=polang` + 精确区域 URL 返回 true；第三方 part、伪造 host/query 返回 false。HTML 必须发送 `ui/open-link`，不新增原生 JS interface 或媒体注入。

- [x] **Step 2: 运行测试确认失败**

Run: `./gradlew :androidApp:testDebugUnitTest --tests '*PhotoMapActionsTest*' --tests '*McpAppSandboxGuardTest*'`
Expected: FAIL，本地链接通路不存在。

- [x] **Step 3: 实现地图交互与导航**

地图完成 initialize→initialized→tool-result 后渲染区域，fitBounds 并支持拖动/缩放/全屏。本地链接在 `McpAppCard` 内直接处理，ChatScreen 读取快照并构造 REGION 请求，MainPagerHost 复用 `onRequestGalleryView`；其它链接仍原生确认后开系统浏览器。

- [x] **Step 4: 运行测试确认通过**

Run: 同 Step 2。
Expected: PASS。

- [x] **Step 5: Commit**

```bash
git add androidApp/src/main/java/com/mamba/picme/features androidApp/src/test
git commit -m "feat(chat): open gallery region from photo map"
```

### Task 6: 文档、真机遛狗与交付门禁

**Files:**
- Modify: `docs/01-PRODUCT/FEATURES.md`
- Modify: `docs/03-TECHNICAL-SPECS/CHAT_PROTOCOL_TECH_SPEC.md`
- Modify: `docs/03-TECHNICAL-SPECS/CHAT_CARD_CATALOG.md`
- Modify: `docs/08-UI-SPECS/screens/chat.yaml`
- Modify: `docs/08-UI-SPECS/screens/gallery.yaml`
- Modify: `docs/superpowers/README.md`
- Modify: `androidApp/AGENTS.md`、`shared/AGENTS.md`、`features/gallery/AGENTS.md`

- [x] **Step 1: 全量测试与质量门禁**

Run: `./gradlew :shared:jvmTest :androidApp:testDebugUnitTest :shared:checkCommonMainPurity :androidApp:detekt :androidApp:assembleDebug`
Expected: 本任务测试/构建/纯度通过，detekt 无新增告警；既有存量告警只记录不修改。

Run: `python3 scripts/check_doc_sync.py && python3 scripts/check_detekt_baseline.py origin/main`
Expected: PASS，无新增豁免。

- [x] **Step 2: 安装并执行真机照片地图场景**

Run: `adb install -r -t androidApp/build/outputs/apk/debug/polang-debug.apk`

在 Chat 输入「在地图上看看我的照片」，确认真实 `show_photo_map` 调用、区域地图、缩放/拖动/全屏、点击区域后相册成员准确；进程重启恢复不重跑工具，断网保留文本。保存截图与结构化 UI dump。

- [x] **Step 3: 独立整分支审查并修复阻塞问题**

按 spec 的隐私、跨域链接、全库性能、快照恢复和相册成员准确性审查；Critical/Important 必须先 RED→GREEN 再交付。

- [x] **Step 4: 同步文档并最终提交**

更新 FEATURES、协议/卡片目录、chat/gallery UI spec、模块 AGENTS 和 superpowers 索引。M1 交付后保留 M2 动态聚类/缩略图设计状态。

```bash
git add androidApp shared docs
git commit -m "feat(chat): add on-device photo map MCP App"
git status --short
```
