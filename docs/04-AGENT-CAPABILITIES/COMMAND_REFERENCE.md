# PoLang Agent 命令参考手册 (Command Reference)

> **边界声明（Boundary Statement）**
> - 本文档定义所有 Agent 命令的语法、参数与使用示例。
> - 架构设计以 [`../02-ARCHITECTURE/AGENT_ARCHITECTURE.md`](02-ARCHITECTURE/AGENT_ARCHITECTURE.md) 为准。
> - 交互规范以 [`../01-PRODUCT/FEATURES.md`](01-PRODUCT/FEATURES.md) 为准。

**模块定位**: Agent 命令语法与使用示例  
**主要维护者**: 项目开发者  
**阅读对象**: 项目开发者、AI Agent  
**版本**: 1.4  
**最后更新**: 2026-11-29  

---

## 📋 目录

1. [命令格式](#1-命令格式)
2. [相机控制命令](#2-相机控制命令)
3. [相册管理命令](#3-相册管理命令)
4. [标签生成命令](#4-标签生成命令)
5. [AI 优化命令](#5-ai-优化命令)
6. [设置管理命令](#6-设置管理命令)
7. [导航命令](#7-导航命令)
8. [系统/外部 App 命令](#8-系统外部-app-命令)
9. [通用命令](#9-通用命令)
10. [相册分析命令（CHAT 场景）](#10-相册分析命令chat-场景)
11. [图片编辑命令（CHAT 场景）](#11-图片编辑命令chat-场景)
12. [AI 清理命令（CHAT 场景）](#12-ai-清理命令chat-场景)

---

## 1. 命令格式

### 1.1 自然语言解析

Agent 通过 LLM 将用户自然语言输入解析为结构化命令：

```
用户输入 → LLM 解析 → AgentCommand → Capability 执行 → 结果反馈
```

### 1.2 命令类型安全

所有命令使用 `sealed class` 定义，确保类型安全。具体命令类型见项目 `AgentCommand.kt`。

---

## 2. 相机控制命令

**Capability**: `camera`  
**活跃场景**: `CAMERA`

### 2.1 拍照相关

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "拍照" | `CapturePhoto` | 立即拍照 |
| "拍一张" | `CapturePhoto` | 立即拍照 |
| "来张照片" | `CapturePhoto` | 立即拍照 |
| "3秒后拍照" | `BatchExecute([Delay(3000), CapturePhoto])` | 延迟3秒后拍照 |
| "倒计时拍照" | `BatchExecute([Delay(3000), CapturePhoto])` | 延迟拍照 |
| "3秒后调暖色调再拍照" | `BatchExecute([Delay(3000), SwitchFilter(WARM), CapturePhoto])` | 延迟+调滤镜+拍照 |

**示例**:
```
用户：拍照
Agent: ✅ 已为你拍照
```

### 2.2 录像控制

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "开始录像" | `ToggleRecording` | 启动录像 |
| "停止录像" | `ToggleRecording` | 结束录像 |
| "录视频" | `ToggleRecording` | 切换录像状态 |

### 2.3 摄像头控制

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "翻转镜头" | `FlipCamera` | 前后摄像头切换 |
| "切后置" | `FlipCamera` | 切换到后置 |
| "切前置" | `FlipCamera` | 切换到前置 |

### 2.4 变焦调节

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "放大两倍" | `AdjustZoom(2.0f)` | 2 倍变焦 |
| "拉近一点" | `AdjustZoom(1.5f)` | 1.5 倍变焦 |
| "缩小" | `AdjustZoom(0.8f)` | 缩小到 0.8 倍 |

**参数范围**: 0.5x ~ 10.0x

### 2.5 曝光调节

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "调亮一点" | `AdjustExposure(+2)` | 增加曝光 |
| "调暗一些" | `AdjustExposure(-2)` | 降低曝光 |
| "恢复曝光" | `AdjustExposure(0)` | 重置曝光 |

**参数范围**: -2 ~ +2

### 2.6 拍摄模式

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "拍照模式" | `SwitchMode("PHOTO")` | 普通拍照模式 |
| "录像模式" | `SwitchMode("VIDEO")` | 录像模式 |
| "专业模式" | `SwitchMode("PRO")` | 专业模式 |
| "文档模式" | `SwitchMode("DOCUMENT")` | 文档拍摄模式 |

**参数取值**: `PHOTO` / `VIDEO` / `PRO` / `DOCUMENT`（大写枚举，见 `CameraCapability.kt` 与 `CameraToolService.kt`）

### 2.6.1 场景模式（switch_scene）

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "夜景模式" | `SwitchScene("night")` | 夜景场景 |
| "月亮模式" | `SwitchScene("moon")` | 月亮场景 |
| "关闭场景" | `SwitchScene("none")` | 关闭场景模式 |

**参数取值**: `night` / `moon` / `none`。注意：`night` 是 `switch_scene` 的值，**不是** `switch_mode` 的值。

### 2.7 美颜调节

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "磨皮 50" | `AdjustBeauty(SMOOTH, 50)` | 磨皮强度 50 |
| "美白高一点" | `AdjustBeauty(WHITEN, currentValue+10)` | 增加美白 |
| "瘦脸 -20" | `AdjustBeauty(SLIM_FACE, -20)` | 瘦脸 -20（推脸） |
| "大眼 30" | `AdjustBeauty(EYE_SIZE, 30)` | 大眼 30 |
| "恢复美颜默认" | `AdjustBeauty(DEFAULT, 0)` | 重置所有美颜参数 |

**美颜参数范围**:
- 磨皮：0-100（默认 35）
- 美白：0-100（默认 25）
- 瘦脸：-50~+50（默认 0）
- 大眼：0-100（默认 20）
- 唇色：0-100（默认 40）
- 腮红：0-100（默认 20）
- 眉毛：0-100（默认 15）

### 2.8 滤镜与风格

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "冷调滤镜" | `SwitchFilter("COOL")` | 冷色调滤镜 |
| "胶片金" | `SwitchFilter("FILM_GOLD")` | 胶片金滤镜 |
| "徕卡经典" | `SwitchFilter("LEICA_CLASSIC")` | 徕卡经典滤镜 |
| "卡通风格" | `SwitchStyle("TOON")` | 卡通风格特效 |
| "素描效果" | `SwitchStyle("SKETCH")` | 素描风格特效 |
| "原图" | `SwitchFilter("NONE")` | 关闭滤镜 |

**参数取值**: 滤镜为大写枚举 `NONE` / `LEICA_CLASSIC` / `LEICA_VIBRANT` / `LEICA_BW` / `FILM_GOLD` / `FILM_FUJI` / `VINTAGE` / `COOL` / `WARM`（中文名如「徕卡经典」「胶片金」「冷调」亦可）；风格为 `NONE` / `TOON` / `SKETCH` / `POSTERIZE` / `EMBOSS` / `CROSSHATCH`。

### 2.9 画幅比例

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "16:9" | `SwitchRatio("16:9")` | 宽屏画幅 |
| "4:3" | `SwitchRatio("4:3")` | 标准画幅 |
| "1:1" | `SwitchRatio("1:1")` | 方形画幅 |
| "全屏" | `SwitchRatio("full")` | 全屏画幅 |

---

## 3. 相册管理命令

**Capability**: `gallery`  
**活跃场景**: `GALLERY`

### 3.1 查看照片

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "看这张照片" | `ViewMedia(currentMediaId)` | 查看当前照片 |
| "打开这张" | `ViewMedia(selectedMediaId)` | 打开选中照片 |
| "看昨天的照片" | `SearchMedia("昨天")` → `ViewMedia(result)` | 搜索并查看 |

### 3.2 删除照片

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "删除这张" | `DeleteMedia([mediaId])` | 删除当前照片 |
| "删掉这张照片" | `DeleteMedia([selectedMediaId])` | 删除选中照片 |
| "清空相册" | `DeleteMedia(allMediaIds)` | 删除所有照片（需确认） |

### 3.3 分享照片

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "分享这张" | `ShareMedia([mediaId])` | 分享当前照片 |
| "分享这张给别人" | `ShareMedia([mediaId])` | 调起系统分享面板 |

### 3.4 收藏照片

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "收藏这张" | `FavoriteMedia(mediaId, favorite=true)` | 收藏当前照片 |
| "取消收藏" | `FavoriteMedia(mediaId, favorite=false)` | 取消收藏 |

### 3.5 搜索照片

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "找昨天的照片" | `SearchMedia("昨天")` | 按时间搜索（规则解析） |
| "找有文字的照片" | `SearchMedia("文字")` | 按 OCR 内容搜索 |
| "找自拍" | `SearchMedia("自拍")` | 按标签搜索 |
| "搜索7月的美女" | `SearchMedia("7月的美女")` | 复合语义搜索 |
| "近半年小孩的照片" | `SearchMedia("近半年小孩的照片", SearchIntent(timeRange=近半年, keywords=["小孩"], hasFaces=true))` | Chat 场景 LLM 直接输出结构化意图 |
| "去年夏天的合照" | `SearchMedia("去年夏天的合照", SearchIntent(timeRange=去年夏天, keywords=["合照"], hasFaces=true))` | Chat 场景 LLM 标准化时间 |
| "去年夏天有人脸的照片" | `SearchMedia("去年夏天有人脸的照片", SearchIntent(timeRange=去年夏天, hasFaces=true))` | 人脸约束走 hasFaces 字段：路由器 hasFace 槽位 / search_media hasFace 参数 / ChatViewModel 规则兜底（QueryParser.isPeopleSearch）三路补齐 |

### 3.6 Chat 相册搜索细化（CHAT 场景）

**Capability**: `chat_gallery_search`  
**活跃场景**: `CHAT`

用于在 Chat 页对上一轮相册搜索结果进行多轮追加、收窄。

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "只要近半年的" | `RefineMediaSearch("只要近半年的", SearchIntent(timeRange=近半年))` | 在上一轮结果内按时间过滤 |
| "其中的日落" | `RefineMediaSearch("日落", SearchIntent(keywords=["日落"]))` | 在上一轮结果内追加关键词 |

> 反馈三件套（`RecordMediaFeedback` / `MoreLikeThis` / `ExcludeConstraint`）已于 2026-11-08 随横滑图集卡退役删除。

### 3.7 批量选择

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "选这张" | `SelectMedia(mediaId, selected=true)` | 选择当前媒体 |
| "取消选择" | `SelectMedia(mediaId, selected=false)` | 取消选择 |

### 3.8 视图模式切换

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "网格视图" | `SwitchViewMode("grid")` | 网格布局 |
| "列表视图" | `SwitchViewMode("list")` | 列表布局 |
| "时间线视图" | `SwitchViewMode("timeline")` | 时间线布局 |

### 3.9 人物关系（CHAT 场景）

**Capability**: `person_relation`  
**活跃场景**: `CHAT`

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "记住小宝是我女儿" | `RememberPersonRelation(name="小宝", relation="女儿")` | 声明人物关系（幂等覆盖） |
| "忘掉小宝的关系" | `ForgetPersonRelation(name="小宝")` | 遗忘与某人物的全部关系 |
| "看一下我的人物关系" | `QueryPersonRelation(name=null)` | 查询全部指向「我」的关系（`ChatToolService` 工具名 `list_person_relations`） |
| "小宝和我什么关系" | `QueryPersonRelation(name="小宝")` | 只查指定人物与「我」的关系 |

---

## 4. 标签生成命令

**Capability**: `auto_tag`（`AutoTagCapability` 已于 2026-11-07 删除；实际生效路径为 CHAT 场景 `ChatStartTagScanCapability` 的 `start_tag_scan`）  
**活跃场景**: `GALLERY`

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "扫描所有照片标签" | `ScanAllTags` | 触发全量标签扫描 |
| "给照片打标签" | `ScanAllTags` | 触发全量标签扫描 |
| "查看这张照片的标签" | `GetPhotoTags(photoId)` | 查询指定照片的标签 |
| "标签扫描进度" | `GetTagProgress` | 获取当前扫描进度 |
| "取消标签扫描" | `CancelTagScan` | 取消当前扫描 |

---

## 5. AI 优化命令

**Capability**: `ai_optimize`  
**活跃场景**: `GALLERY`, `CHAT`

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "优化这张照片" | `AiOptimize(imageUri, mode="fast")` | 本地快速优化 |
| "智能优化这张" | `AiOptimize(imageUri, mode="smart")` | 云端视觉模型推荐（需授权） |

**参数说明**:
- `image_uri`: 待优化图片的本地文件 URI（必填）
- `mode`: `fast`（默认，本地分析）或 `smart`（云端推荐）

---

## 6. 设置管理命令

**Capability**: `settings`  
**活跃场景**: `SETTINGS`

### 6.1 主题切换

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "深色模式" | `ChangeTheme(DARK)` | 切换到深色主题 |
| "浅色模式" | `ChangeTheme(LIGHT)` | 切换到浅色主题 |
| "跟随系统" | `ChangeTheme(FOLLOW_SYSTEM)` | 跟随系统主题 |

### 6.2 语言设置

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "英文界面" | `ChangeLanguage(EN)` | 切换到英文 |
| "繁体中文" | `ChangeLanguage(ZH_TW)` | 切换到繁体中文 |
| "简体中文" | `ChangeLanguage(ZH_CN)` | 切换到简体中文 |

### 6.3 模型管理

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "下载美颜模型" | `DownloadModel("beauty_v1")` | 下载美颜模型 |
| "下载人脸模型" | `DownloadModel("landmark_mp468")` | 下载 MediaPipe 模型 |
| "检查模型更新" | `DownloadModel("check_updates")` | 检查可用更新 |

### 6.4 人脸引擎切换

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "用 MNN 检测" | `SwitchFaceEngine(MNN)` | 切换到 MNN 引擎（GPU/CPU） |
| "用 MediaPipe 检测" | `SwitchFaceEngine(MEDIAPIPE)` | 切换到 MediaPipe 引擎（TFLite） |
| "自定义引擎" | `SwitchFaceEngine(CUSTOM)` | 使用 StageConfig 独立配置 |

**参数取值**: `FaceDetectionEngineMode` 枚举（`UserPreferences.kt`）为 `MEDIAPIPE` / `MNN` / `CUSTOM`，无 `DEFAULT`。

> **注意**: NCNN 路径已于 2026-07-05 完全移除。

### 6.5 开关设置项

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "开启调试模式" | `ToggleSetting("debug_mode", true)` | 启用调试模式 |
| "关闭自动保存" | `ToggleSetting("auto_save", false)` | 禁用自动保存 |
| "开启快门音效" | `ToggleSetting("shutter_sound", true)` | 启用快门声音 |

---

## 7. 导航命令

**Capability**: `navigation`  
**活跃场景**: `ALL`

### 7.1 页面切换

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "去相册" | `NavigateTo("gallery")` | 切换到相册页 |
| "打开设置" | `NavigateTo("settings")` | 切换到设置页 |
| "回相机" | `NavigateTo("camera")` | 返回相机页 |
| "打开聊天" | `NavigateTo("chat")` | 切换到聊天页 |
| "进入调试" | `NavigateTo("debug")` | 进入调试页 |
| "打开模型中心" | `NavigateTo("model_center")` | 切换到模型中心 |

### 7.2 返回操作

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "返回" | `GoBack` | 返回上一页 |
| "回去" | `GoBack` | 返回上一页 |
| "退出" | `GoBack` | 退出当前页面 |

---

## 8. 系统/外部 App 命令

**Capability**: `system`  
**活跃场景**: `ALL`

### 8.1 启动应用

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "打开微信" | `LaunchApp(appName="微信")` | 按应用名启动 |
| "启动支付宝" | `LaunchApp(appName="支付宝")` | 按应用名启动 |
| "打开相机" | `LaunchApp(packageName="com.android.camera")` | 按包名启动（示例） |

### 8.2 打开系统设置

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "打开WiFi设置" | `OpenSystemSettings("wifi")` | 打开无线网络设置 |
| "打开蓝牙设置" | `OpenSystemSettings("bluetooth")` | 打开蓝牙设置 |
| "打开通知设置" | `OpenSystemSettings("app_notifications")` | 打开本应用通知设置 |
| "打开无障碍设置" | `OpenSystemSettings("accessibility")` | 打开系统无障碍设置 |

---

## 9. 通用命令

### 9.1 延迟命令

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "等待1秒" | `Delay(1000)` | 延迟1000毫秒 |
| "3秒后" | `Delay(3000)` | 延迟3000毫秒 |
| "暂停一下" | `Delay(500)` | 短暂延迟 |

**说明**: `Delay` 是通用延迟原语，单位为毫秒。通常与 `BatchExecute` 组合使用，实现"延迟+X"的复合操作。

**示例**:
```
用户：3秒后拍照
Agent: 已设置3秒后拍照
[延迟3秒...]
Agent: ✅ 已为你拍照
```

### 9.2 批量执行

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "调美颜然后拍照" | `BatchExecute([AdjustBeauty(...), CapturePhoto])` | 顺序执行多个命令 |
| "3秒后调暖色调拍照" | `BatchExecute([Delay(3000), SwitchFilter(WARM), CapturePhoto])` | 延迟+滤镜+拍照 |

**说明**: `BatchExecute` 将多个命令按顺序执行，支持任意组合（包括 `Delay` + 任意命令）。

### 9.3 文本回复

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "你会什么" | `TextReply("能力介绍")` | 询问能力 |
| "今天天气怎么样" | `TextReply("闲聊回复")` | 闲聊 |
| "谢谢" | `TextReply("礼貌回复")` | 礼貌回应 |

### 9.4 澄清请求

当 Agent 无法理解用户意图时，会返回澄清请求：

```
用户：调高一点
Agent: 你想调高哪个参数？磨皮、美白还是其他？
```

### 9.5 错误处理

| 场景 | 响应 |
|------|------|
| 不支持的命令 | "抱歉，我还不支持这个功能" |
| 参数超出范围 | "磨皮最高 100，你设了多少？" |
| 上下文缺失 | "请先选择一张照片" |

---

## 10. 相册分析命令（CHAT 场景）

> 这两个命令仅由**远程 chat ReAct agent**（`ChatToolService`）使用，本地小模型不暴露（见 `AGENT_ARCHITECTURE.md` §2.4）。`run_gallery_script` 在端侧 QuickJS 沙箱执行 JS，是相册盘点/统计/组合计算的入口；`draw_chart` 把统计数据渲染成真实图片。JS 沙箱的 handler 表面见 `CAPABILITY_REGISTRY.md` §1.2。

### 10.1 执行脚本 `run_gallery_script`

| 命令 | 参数 | 描述 |
|------|------|------|
| `run_gallery_script` | `code: String`（JS 源码） | 在端侧沙箱执行 JS 做相册盘点/统计；取数只读、数据不出端；写操作走 `capability.dispatch` 经用户确认 |

**JS 内取数**（只读，`await bridge.callAsync(name, args)`）：`gallery.summary` / `gallery.query` / `gallery.tags` / `gallery.timeline` / `gallery.intersect` / `gallery.stats_by_tag` / `media.meta` / `media.batch_meta` / `face.cluster` / `tag.audit`。多个可 `Promise.all` 并发，JS 内组合计算后 `return` 结果对象回传 LLM。

**JS 内写操作**（`await bridge.callAsync('capability.dispatch', {method, params})`，弹窗确认）：`delete_media` / `favorite_media` / `select_media` / `remember_fact` / `forget_fact` / `get_gallery_summary` / `recall_memory`。

示例（盘点截图 + 批量删除）：

```js
var q = await bridge.callAsync('gallery.query', {label:'截图', limit:200});
if (q.ids.length === 0) return {deleted:0};
try {
  var r = await bridge.callAsync('capability.dispatch', {method:'delete_media', params:{ids:q.ids}});
  return {deleted:q.total, result:r};
} catch (e) { return {deleted:0, cancelled:true, reason:String(e)}; }
```

### 10.2 画图表 `draw_chart`

| 命令 | 参数 | 描述 |
|------|------|------|
| `draw_chart` | `type: String`(bar/line/pie)、`title: String`、`labels: List<String>`、`values: List<Double>`、`unit: String?` | 端侧渲染柱/折/饼图成真实图片插入聊天；展示图表的唯一方式，禁止文字/表格画图 |

**触发条件（2026-07-29 调整）**：**默认不画图**——统计/盘点类问题只用文字总结；仅当用户明确要求画图（"画/图表/柱状图/折线图/饼图/把…画成图"）时才走下述流程。

**标准流程**（严格三步）：① `run_gallery_script` 取数（只调 1 次，不分段/不重复）→ ② `draw_chart` 画图 → ③ 一句话总结。类型选择：时间趋势 → line/bar；占比/分布 → pie；数量对比 → bar。详见 `RemoteChatEngine.chatSystemPrompt`。

---

## 11. 图片编辑命令（CHAT 场景）

**Capability**: `image_edit`（`edit_image` 经 CapabilityRegistry 分发，见 `CAPABILITY_REGISTRY.md` §14）  
**活跃场景**: `CHAT`

### 11.1 对话式图片编辑 `edit_image`

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "磨皮 30" | `EditImage(params={"smoothing":30})` | 美颜调整 |
| "换胶片风" | `EditImage(params={"filter_name":"FILM_GOLD","filter_intensity":70})` | 滤镜切换（大写滤镜枚举名） |
| "再亮一点" | `EditImage(params={"brightness_delta":10})` | 多轮 delta 相对调整（单步小幅度） |
| "把路人擦掉" | `EditImage(explanation="[unsupported:erase]")` | 未支持意图，返回友好说明 |

**参数说明**（`edits` JSON 字段，均可选、只传要改的）：
- 美颜：`smoothing` / `whitening` / `big_eyes` / `lip_color` / `blush` / `eyebrow`（0~100），`slim_face`（-50~50）
- 调色：`brightness` / `exposure`（-100~100，0=不变），`contrast` / `saturation`（0~200，100=原图），`temperature`（色温开尔文 2000~8000，5000=原图，越大越暖），`tint`（-100~100）
- 滤镜/风格：`filter_name`（大写滤镜枚举，如 `FILM_GOLD` / `COOL`）、`filter_intensity`（0~100）、`style_name`
- 相对调整：`*_delta` 字段（如 `{"brightness_delta":10}` 表示再亮一点）。**模糊/相对调整必须用 `*_delta` 且单步幅度要小**；只有用户明确给出数值（"磨皮 50"）才用绝对值字段
- 单次 delta 步进上限（`ChatEditRecipeBuilder` 截断保护，超出会被 clamp）：美颜 ±10、`slim_face` ±5、亮度/曝光 ±15、对比度/饱和度 ±15、色温 ±500K、`tint` ±15；绝对值不设步进上限（视为显式数值请求）。需要更强效果时分多轮小步叠加
- `image_uri`：目标图片 URI，留空串表示用最近发送的图片

**说明**: 编辑在后台渲染完成后把结果图发到聊天中，**绝不跳转编辑页**；编辑状态按会话隔离，支持同一会话多轮叠加。未支持的编辑（消除物体 / 局部美颜）不编造参数，经 `explanation` 返回 `[unsupported:erase]` / `[unsupported:local_beauty]`。

### 11.2 显式参数调整 `adjust_image`（inline 工具，不进注册表）

| 自然语言 | 解析命令 | 说明 |
|---------|---------|------|
| "调亮一点" | `AdjustImage(brightness=+20)` | 提高亮度 |
| "增加对比度" | `AdjustImage(contrast=80)` | 提高对比度 |
| "提高饱和度" | `AdjustImage(saturation=150)` | 提高饱和度 |
| "调暖一点" | `AdjustImage(temperature=6500)` | 色温调暖 |

**参数说明**: `brightness` -100(暗)~100(亮)，0=不变；`contrast` 0~200，50=默认；`saturation` 0~200，100=默认；`temperature` 2000(冷蓝)~8000(暖黄)，5000=默认；未指定的参数留空串表示不调整。

**说明**: `adjust_image` 是 `ChatToolService.adjustImage()` @Tool 暴露的 inline 工具，**不经 `CapabilityRegistry` 分发，无对应 AgentCommand/Capability**。LLM 侧约定：显式数值调整走 `adjust_image`，其余编辑意图（滤镜/美颜/多轮 delta）走 `edit_image`。

---

## 12. AI 清理命令（CHAT 场景）

**Capability**: `chat_cleanup`（`ChatCleanupCapability`，经 CapabilityRegistry 分发，见 `CAPABILITY_REGISTRY.md` §16）  
**活跃场景**: `CHAT`（意图 `CLEANUP_PHOTOS`，allowedTools = 以下三命令）  
**新增**: 2026-11-29（AI 清理闭环 M2 对话路径）

> **批准红线**：清理方案的批准与执行**只**发生在原生方案详情页的「批准清理」（`cleanup_plan/{planId}`）。这三个命令里没有一个会替用户批准——`prepare_cleanup_plan` 不删任何东西；`execute_cleanup_plan` 只续跑用户已批准的方案。卡片由端侧插入，LLM 只出文字引导。

| 自然语言 | 解析命令 | 风险级 | 说明 |
|---------|---------|--------|------|
| "帮我清理相册" / "相册太乱了" / "删掉重复照片" / "空间不够了" | `PrepareCleanupPlan()` | READ_ONLY | 按当前相册生成 AI 清理方案（重复照片、过期截图、社交 App 转存、大文件照片），端侧把**方案摘要卡**（`data_cleanup_plan`）插进聊天；回给 LLM 的是计数 / 字节 / 类目名 / planId 与引导语。超过 8 s 没生成完先回「正在后台生成」，完成后自动出卡 |
| "执行吧" / "继续清理" / "开始清理" | `ExecuteCleanupPlan(planId)` | **DESTRUCTIVE** | `planId` 传 `prepare_cleanup_plan` 返回的方案 id，空串 = 最近一份聊天可以继续的方案（未结束的，或被停止但批准过的——带 `approvedAt` 的 CANCELLED；作废的草稿与已完成的除外）。只对**已批准**（或被中断 / 停止但批准过）的方案续跑；没有剩余项的照常交给续跑，由执行器补记为已完成并发战报；未批准的草稿拒绝并回引导（不删任何东西），作废的草稿同样拒绝。空串解析到的是**被停止**的方案时不直接续跑（F4）——它不是这次对话刚生成的，回 `CleanupToolOutcomeTexts.stoppedNeedsConfirmation`（点名剩余项数与 planId）让模型先向用户确认，用户确认后带 `planId` 再调才续跑；带 `planId` 的被停止方案照旧直接续跑 |
| "空间被什么占了" / "存储不够了" / "相册占了多少" | `GetStorageStory()` | READ_ONLY | 查询存储空间叙事：照片 / 视频 / 截图各占多少、一年以上旧截图数、占用最多的来源、AI 清理口径预计可释放。只问空间情况时用它，不要顺手生成方案 |

**参数说明**：仅 `ExecuteCleanupPlan` 有参——`planId: String`（空串 = `plans.latestOpenPlan()` = 最近一份聊天可以继续的方案：未终态，或带批准凭据 `approvedAt` 的 CANCELLED——用户批准后中途停止的方案；作废的草稿与 COMPLETED 不算，没有则回「还没有清理方案」；解析到被停止的方案时先回确认文字、不续跑，带 `planId` 再调才续跑）。

**给 LLM 的结论**（`CleanupToolTexts`，中文，模型按用户语言转述；**不含任何 uri / 文件路径**，[PRIVACY]）：

| 场景 | 结论要点 |
|------|---------|
| `prepare` 快路径成功 | 「清理方案已生成，方案卡已由端侧插入聊天、排在你的回复上方（planId …）。默认勾选 N 项，预计释放 X。分类：…」+ 受保护计数 / 大文件只列出说明 + 按去重分析状态多说一句（分析中 / 还没分析过 / 有新结果）+ 「下一步：请用户点方案卡上的「查看方案」，在方案页核对后点「批准清理」」；明令「不要再画卡片重复展示这些数字；不要替用户批准，也不要说已经开始清理」（卡的位置要告诉模型——真机：不说时它答「方案卡就在下面」） |
| `prepare` 超预算 | 「清理方案正在生成，完成后方案卡会自动出现在聊天里。请告诉用户稍等片刻；不要重复调用本工具，也不要自己编造数字」；结局由后台补卡：失败 → 通知卡「清理方案生成失败」；没有可清理内容 → 放弃空草稿 + 通知卡「相册已经很干净了」。发起方在生成**起飞时**就登记（`outcomeSessions`，不等超预算）：预算内被取消（用户点停止、工具调用被取消）时拿不到这段回复，但结局照旧由后台补进它的会话，同一会话再来问也不重复出卡 |
| `execute` 空串解析到被停止的方案 | 「有一份之前被停止的清理方案还剩 N 项未处理（planId …）。它不是这次对话刚生成的方案：请先向用户确认是否继续；用户确认后带上这个 planId 再调用 execute_cleanup_plan。确认之前不要执行，也不要说已经开始清理」（`stoppedNeedsConfirmation`，F4）——不续跑、不碰回收站，批准凭据保留 |
| `prepare` 预算内失败 / 执行面抛异常 | 工具错误观察「生成清理方案失败（异常类名）。请让用户稍后重试；不要编造结果，也不要说已经完成」（`CleanupToolOutcomeTexts.failed`，F4）；执行面抛出的其它异常同样映射成「AI 清理失败（异常类名）…」。结论与错误观察**只带异常类名、不带原始 message**（[PRIVACY]：媒体库查询异常的文本里可能有 `content://` uri，而错误观察会进 LLM 上下文）；完整堆栈只进本地日志 |
| `prepare` 平台不支持 | 「当前设备不支持系统回收站（需要 Android 11 及以上）…建议在系统相册里手动整理」 |
| `execute` 草稿 | 「方案还没有被批准，所以没有执行任何清理。清理只会在用户亲自确认后进行…不要替用户批准，也不要说已经开始清理」（并把方案卡重新插到当前会话） |
| `execute` 作废草稿 | 「这份方案已经作废（用户放弃了它，且从未批准），不能执行…请重新调用 prepare_cleanup_plan」 |
| `execute` 可续跑 | 「已开始执行清理方案（用户此前已批准），进度可以在任务中心查看，完成后会自动发送战报」 |
| `execute` 执行中 / 无剩余 / 已完成 | 「已有清理任务正在进行…」/「这份方案没有剩余可清理的内容」（没有剩余项的照常交给 `coordinator.retry`：执行器把空清单补成 COMPLETED 并发战报，停在「中途停止、其实已全部回收」的方案由此收口）/「这份方案已经清理完成：移入回收站 N 项，释放 X。战报卡已发在聊天里」 |
| `storageStory` | 「存储概况（端侧统计）：相册共 …；照片 …、视频 …、截图 …。一年以上的旧截图 N 张。占用最多的来源：…。AI 清理口径预计可释放 …」 |

**超时层级**：三工具 `dispatchCommand` 外层等待 `ChatToolService.CLEANUP_DISPATCH_TIMEOUT_MS` = 24 s（< registry 内层 25 s，`CommandTimeoutLayeringTest` 钉住）；`prepare` 的快路径预算 `ChatCleanupTools.PREPARE_BUDGET_MS` = 8 s 在执行面内。

**云端 Agent 例外**：设置页实验开关「云端 Agent」开着时，清理类请求仍留在本地 agent loop（shared `ChatLocalOnlyRequests`：`isLocalOnly` 认「清理 / 整理相册 / 腾空间 / 释放空间」及路由器、工具描述里引用的说法——「相册太乱」「删掉重复 / 重复照片」「空间去哪」「被什么占」「存储被」与英 / 西 / 法对应说法，不分大小写）——云端会话没有这三个设备工具，送云端只会得到一段相册盘点建议、不出方案卡。清理对话里的**接续指令**（「执行吧」「开始」「繼續」「就按这个方案来」…「go ahead」「do it」「yes please, do it」，`isFollowUp`）只在本会话已有清理方案卡 / 战报卡时才留下（`staysLocal`；`ChatViewModel` 云端回合闸经 `ChatMessageDao.hasCleanupCards(sessionId)` 按投影列 `type IN ('data_cleanup_plan', 'data_cleanup_report')` 精确查——不扫 `partsJson`，LIKE 会连正文里恰好含那串字符的普通文本一起算上、`_` 还是通配符；只对像是接续指令的消息、且只在云端开关开着时才查）——云端没有 `execute_cleanup_plan`，送上去只会得到一段无关回答；没有清理卡时「继续」可能在说别的事，照常上云。`isFollowUp` 去首尾空白与标点后：含汉字的按**整句**匹配（去标点 ≤ 12 字，每个词都出自放行词表、至少一个判定词——「可以帮我P一下这张图吗」「可以吗」「执行了吗」不算），拉丁文字按**整词**匹配（≤ 5 个词、≤ 30 个字符，词序列含 `go ahead` / `do it` / `confirm` / `approve` / `yes` / `ok` / `looks good` / `adelante` / `limpia` / `d'accord` … 之一——「book a flight」「adjust exposure」「yesterday」「Valencia photos」不算）。

**iOS**：未接入（`ChatToolManifest` 不含三工具、无 `CLEANUP_PHOTOS` 意图）。

---

## 附录：命令解析流程

### 步骤 1: 构建 System Prompt

```
你是 PoLang 的 AI 助手，帮助用户控制相机和照片管理。

当前页面：CAMERA

可用功能:
- camera: 相机控制：拍照、录像、美颜、滤镜
  • capture
  • adjust_beauty
  • switch_filter
  • ...
- navigation: 页面导航：切换页面、返回上一页
  • navigate_to
  • go_back
```

### 步骤 2: LLM 解析

```
用户输入："磨皮 50，换个冷调"

LLM 输出：[
  {"action": "adjust_beauty", "param": {"type": "smooth", "value": 50}},
  {"action": "switch_filter", "param": {"type": "COOL"}}
]
```

### 步骤 3: 批量执行

```kotlin
val commands = parseJsonResponse(output)
commands.forEach { command ->
    capabilityRegistry.execute(command, context)
}
```

### 步骤 4: 结果反馈

```
Agent: 已为你调高磨皮至 50，并切换到冷调滤镜
```

---

> **参考文档**:
> - [CAPABILITY_REGISTRY.md](04-AGENT-CAPABILITIES/CAPABILITY_REGISTRY.md) — Capability 注册表
> - [AGENT_ARCHITECTURE.md](02-ARCHITECTURE/AGENT_ARCHITECTURE.md) — Agent 架构设计
> - [FEATURES.md](01-PRODUCT/FEATURES.md) — 功能交互规范
