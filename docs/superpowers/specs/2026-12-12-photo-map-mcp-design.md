# 整个相册照片地图（端侧 MCP App）设计

> **状态**：M1 实施中
> **日期**：2026-12-12
> **分支**：`feat/photo-map-mcp`
> **上游约束**：ADR-008、ADR-016；`CHAT_PROTOCOL_TECH_SPEC.md` §2.12；`CHAT_CARD_CATALOG.md`
> **用户已确认**：覆盖整个相册；点击地图标记后打开相册区域筛选；直接实现并安装真机体验。

## 1. 目标

用户在 Chat 中说「在地图上看看我的照片」时，端侧动态工具 `show_photo_map` 将整个相册中有 GPS 的照片聚合为可交互地图。标记显示照片数量；点击标记后，复用现有相册过滤态，仅显示该区域的媒体。地图可拖动、缩放和全屏，进程重启后按私有资源与结果快照恢复。

首版成功标准：真实图库在 Android Chat 中出现地图卡，点击区域标记进入现有相册网格且成员准确，返回/再次进入会话行为稳定。

## 2. 隐私与边界

- 不接入公共 MCP Server。使用第一方 `serverId=polang`、`serverOrigin=local://polang`，复用现有 MCP Apps part、协议和 WebView Host。
- 照片/视频字节、GPS、媒体 id 和聚类结果不进入远程 LLM、公共 MCP 服务或外部网络请求。模型只收到媒体/区域/无定位数量文本。
- HTML、GPS、媒体 id 与结果 JSON 仅写入应用私有 `files/mcp_apps`；删除会话或服务时沿用既有清理。
- 只有地图瓦片请求访问 `https://tile.openstreetmap.de`，页面展示 OSM 署名。首版不加载照片缩略图、 marker 图片或第三方 JS/CSS。
- 第三方 MCP App 继续禁止相册媒体。区域跳转只在 `serverId=polang`、`serverOrigin=local://polang`、资源为 `ui://polang/photo-map/v1.html` 且 URL 为精确 `https://gallery.polang.invalid/regions/{regionId}` 时生效；伪造/保留域名链接直接拒绝，不向外部浏览器打开。外部服务不得分配到保留的 `polang` ID。

## 3. 数据与聚类

`MediaDao` 新增轻量投影，只读 `id/latitude/longitude/captureDate`，避免全列加载整个媒体库。无定位数量单独 COUNT。

shared `PhotoMapClusterer`：

- 过滤非法坐标（纬度超出 ±90、经度超出 ±180）和重复媒体 id。
- 按两位小数网格（约 1 km 量级）分桶；regionId = `cell:<latIndex>:<lonIndex>`，经纬索引由 floor 计算。
- 区域中心取成员坐标平均，成员保持拍摄时间倒序；区域按数量降序、regionId 字典序稳定排序。
- `PhotoMapRegion(id, centerLat, centerLng, mediaIds)` 的 count 由 ids 派生。
- 无定位媒体不猜测位置；零有效区域时只回文本，不创建空地图卡。

结果 JSON：`content` 仅计数文本，`structuredContent.regions` 保存区域及 ids，`structuredContent.unlocatedCount` 保存无定位数量。HTML 不内嵌媒体 id 或完整结果，地图数据由 Host 的 `tool-result` 提供。

## 4. 工具与发布

Android `PhotoMapRepository` 读取轻量投影、聚类并生成 `McpResource` 与结果 JSON。`PhotoMapKoogTool` 是无参只读动态工具，描述符 `mcp_polang__show_photo_map`，经 Android 组合根与外部 MCP 工具一起按原子快照注入 `RemoteChatEngine`；无外部服务时该本地工具仍可用。明确的「整个相册/我的照片 + 地图浏览」请求经 `PHOTO_MAP` 确定性捷径只暴露此工具；普通地图截图、人物/时间/地点过滤、统计和清理请求不走该捷径。其它模型路由回合可由 LLM 在完整工具面中选择此工具；平台未注入该工具时回退全量，不裁成空能力子集。

复用 `McpAppArtifactRepository.onResult` 写入 HTML/结果快照和 `tool_interactive_app` part，不新增 Room 表或迁移。

HTML 模板内联 vendored Leaflet 1.9.4 JS/CSS，使用 divIcon 数量徽标、区域 fitBounds、缩放/拖动、全屏请求和 OSM 署名。CSP 只允许 `https://tile.openstreetmap.de`，禁其它连接、frame/object、相册媒体和持久存储。

## 5. 区域筛选与导航

地图通过白名单 `ui/open-link` 发送 `https://gallery.polang.invalid/regions/{regionId}`。Host 仅对本地 `polang` part 直接处理，其它外链仍走原生确认和系统浏览器。

`McpAppArtifactRepository.readPhotoRegion(part, regionId)` 只从该 part 的结果快照读取匹配区域，防止跨消息/跨区域注入。

`GalleryViewFilter` 新增 `REGION`，`GalleryViewRequest` 新增 `mediaIds: List<Long>?`。`applyViewFilter` 按 ids 分块（999）读取并按拍摄时间倒序，标签显示本地化数量；复用 `MainPagerHost.onRequestGalleryView` 切回相册页。已删除媒体自然忽略，空结果显示现有空态。

## 6. 状态与降级

- 地图加载/渲染失败保留计数文本和 Reload；瓦片失败在地图内显示重试按钮，联网后仅重载瓦片。资源缓存淘汰后的 Reload 在本地重渲染静态 HTML，不查相册、不重跑工具，并保护当前结果快照。
- 全屏恒单 WebView（inline 槽位保留同高 Spacer），仅为临时 UI 态；区域选择先关闭全屏再进入相册，不持久化为全屏弹窗。
- 无定位媒体只在模型文本中计数；无有效区域不创建卡片。
- iOS 本期不实现，未知 part 按既有 Tombstone/文本策略降级。
- M2 可再评估按缩放级别动态聚类、照片缩略图和行程路径；首版不做路线、GPS 编辑或位置推断。

## 7. 测试与验收

- shared：聚类稳定性、非法/重复坐标、region 快照编解码与链接解析。
- Android：资源/结果私有缓存、跨区域读取拒绝、GalleryViewRequest REGION 数据、HTML 安全约束。
- 真机：整个相册地图、缩放/拖动/全屏、点击区域后相册成员准确、进程恢复、断网文本降级。
- 门禁：shared/Android 全量单测、commonMain 纯度、detekt 无新增告警、五语 key、文档同步、Debug 构建与安装。
