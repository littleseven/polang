# 图片编辑模块技术实现规范 (Image Editor)

> **边界声明（Boundary Statement）**
> - 本文档仅承载本模块的实现细节（架构、代码约束、检查清单）。
> - 产品目标与验收口径以 `PRODUCT.md` 为准；交互流程与体验规则以 `docs/01-PRODUCT/FEATURES.md` 为准。
> - 顶层治理规则（角色协作、全局红线、文档流程）以根目录 `AGENTS.md` 为准。
> - 禁止将模块级实现细节回填到顶层 `AGENTS.md`；跨模块或专项技术内容应下沉到对应模块文档或 `docs/*_TECH_SPEC.md`。

> **版本**: 2.3  
> **状态**: 生效中  
> **最后更新**: 2026-08-06  
> **维护者**: 项目开发者

**模块定位**: 从 Gallery 进入的独立非破坏性图片编辑器，基于配方（Recipe）模型实现裁剪、调节、美颜、滤镜、标记五大类编辑。

**导航路由**: `photo_editor/{sourceUri}?recipeUri={recipeUri}&autoOptimize={autoOptimize}`（`navigation/Screen.kt` 注册）；可选参数 `recipeUri` 用于重新编辑已保存的副本，`autoOptimize` 用于进入时自动触发 AI 一键优化。

**主要维护者**: 项目开发者

**阅读对象**: RD、QA、AI Agent

## 1. 核心产品逻辑 (Core Product Logic)

- **[LOCAL] 纯本地处理**: 所有编辑操作必须在设备本地完成，严禁上传云端
- **[PERF] 实时预览**: 参数调节后 200ms debounce 触发预览，处理在后台线程执行
- **[I18N] 多语言文案**: 所有用户可见标签、内容描述、错误提示必须提取到 strings.xml
- **[FEEDBACK] 操作反馈**: 撤销/重做、保存等关键操作提供明确的视觉反馈；长按预览区可对比原图
- **[MEMORY] 内存优化**: 预览图按最长边 2048px 降采样，源 Bitmap 在 ViewModel 销毁时回收
- **[NON-DESTRUCTIVE] 非破坏性编辑**: 原图不动，保存生成新副本，并将完整配方持久化到 Room

## 2. 技术实现规范 (Technical Implementation)

### 2.1 配方数据模型 (EditRecipe)

**核心文件**: `features/editor/EditRecipe.kt`

**结构**:
- `crop: CropRecipe` — 裁剪比例 `AspectRatio`、旋转角度、水平翻转
- `adjustments: AdjustmentRecipe` — 亮度、曝光、对比度、饱和度、色温、色调
- `beauty: BeautySettings` — 复用 `beauty-api` 美颜参数；编辑面板位于 `features/editor/components/`（自相机模块迁入）
- `colorFilter: FilterType` / `styleFilter: StyleFilter` — 色调/风格滤镜
- `markup: List<MarkupAction>` — 涂鸦/马赛克/文字（归一化坐标模型，见 2.3.1）
- `version: Int` — 配方版本，便于后续迁移

**代码示例**:
```kotlin
val recipe = EditRecipe(
    sourceUri = asset.uri,
    crop = CropRecipe(aspectRatio = AspectRatio.SQUARE, rotation = 90),
    adjustments = AdjustmentRecipe(brightness = 10f, contrast = 60f),
    beauty = BeautySettings(enabled = true, smooth = 30)
)
```

### 2.2 编辑历史与撤销 (EditHistory)

**核心文件**: `features/editor/EditHistory.kt`

**技术规范**:
- 使用 `MutableList<EditRecipe>` 作为状态栈，配合 `index` 指向当前配方
- `push()` 丢弃当前索引之后的重做历史，追加新配方
- `undo()` / `redo()` 仅移动索引，不修改历史列表
- 单元测试覆盖空历史、undo/redo 边界、push 后丢弃重做分支

### 2.3 配方应用器 (RecipeApplier)

**核心文件**: `features/editor/RecipeApplier.kt`

**处理顺序**:
1. `applyCrop(base, crop)` — 先旋转/翻转，再按 `AspectRatio` 自动居中裁剪
2. `applyGpuEffects(cropped, recipe, faceData)` — 调用 `PhotoProcessor.process()` 应用美颜与滤镜
3. `applyMarkup(processed, markup)` — 叠加涂鸦路径/马赛克 Shader/文字

**关键约束**:
- 裁剪矩形使用原图归一化坐标；`AspectRatio.FREE` 时不裁剪
- 标记（markup）在最后叠加，坐标系为裁剪+GPU 效果后的最终图片
- 旋转后通过 `Bitmap.createBitmap` 生成新 Bitmap
- 人脸检测缓存由 `PhotoEditorViewModel` 提供，避免重复检测
- `applyGpuEffects` 运行在独立单线程调度器上，避免 EGL 上下文在协程线程池间切换而失效
- GPU 路径抛出异常或输出全黑时，降级为 CPU 滤镜兜底，确保不显示黑屏

### 2.3.1 标记模型与绘制 (Markup)

**核心文件**:
- `features/editor/MarkupAction.kt` — 标记动作模型（`Doodle` / `Mosaic` / `Text` + `MosaicMode`）
- `features/editor/components/MarkupOverlay.kt` — 绘制覆盖层（手势→归一化坐标、进行中笔画渲染、文字输入对话框）
- `features/editor/components/MarkupPanel.kt` — 工具/颜色/粗细面板（含 `MarkupToolState`）

**技术规范**:
- 坐标（`NormPoint`）、笔画宽度、文字大小全部为**归一化值**（相对处理后图片宽高的 0..1 比例），
  保证预览（降采样）与保存（全分辨率）渲染一致，且可直接 JSON 序列化（`PhotoEditRecipeRepository` markup 字段）
- 标记在 `applyCrop` / `applyGpuEffects` / `applyCutout` 之后叠加，坐标系即最终输出图片；
  **已知限制**：先标记再改裁剪/旋转时标记不跟随（与多数相册编辑器「裁剪即压平」取舍一致）
- 马赛克以处理后图片的降采样 `BitmapShader` 沿路径涂抹：PIXEL 关闭采样过滤呈像素块，BLUR 降采样更狠且开启过滤
- 交互：进入 MARKUP tab 时预览缩放重置为 1x 并禁用捏合/长按手势，单指拖拽成笔（涂鸦/马赛克），点按弹文字输入框；
  进行中的笔画由覆盖层实时渲染，抬笔才 `addMarkupAction()` 入撤销历史并触发预览烘焙（避免滑动中整图重算）
- 防闪烁：提交的动作先记入覆盖层 `pendingActions` 继续绘制（涂鸦/文字按最终效果、马赛克用半透明指示色），
  新预览 Bitmap 到达（烘焙完成）才清除，避免 debounce+重渲染空窗期「画完闪一下」
- `addMarkupAction()` 在 ViewModel 内读取最新 state 追加动作，避免绘图层闭包捕获旧 recipe 快照导致连续笔画互相覆盖

### 2.4 ViewModel 与状态 (PhotoEditorViewModel)

**核心文件**: `features/editor/PhotoEditorViewModel.kt`

**状态定义**:
```kotlin
sealed class State {
    object Loading : State()
    data class Ready(
        val originalBitmap: Bitmap,
        val previewBitmap: Bitmap,
        val recipe: EditRecipe,
        val selectedTab: EditorTab = EditorTab.CROP,
        val isProcessing: Boolean = false,
        val isSaving: Boolean = false,
        val error: String? = null
    ) : State()
    data class Error(val message: String) : State()
}
```

**技术规范**:
- `load(context, sourceUri, recipeUri)` 在 `Dispatchers.IO` 解码预览图，并尝试从 `recipeUri` 恢复配方
- **AI 一键优化走抽卡闭环**：`aiOptimize()` 调 `AiOptimizeUseCase.optimizeWithGacha()`（采样 4 候选 → NIMA 评分 → 退化守卫），随后进入「先预览后应用」对比模式：最优卡在主预览区全尺寸预览（走 `_recipeChanges`，**不入撤销历史**），`GachaCandidateBar` 独占底部区（面板/底栏隐藏；undo/redo、去背景、再次 AI 优化在对比模式下均禁用）；点卡仅切预览（`previewGachaCandidate`），「应用」（`applyGachaCandidate`）才 `history.push` + 落库 `user`，「关闭」（`dismissGacha`）回退 baseRecipe + 落库 `dismiss`；NIMA 未下载时退回固定预设直接应用。反馈落库 `optimize_feedback`（source: auto/user/dismiss；每组生成时落 `auto`，供 Phase 2 比对 NIMA 建议与人选差异）
- 预览通过 `_recipeChanges.debounce(200)` 自动触发，避免滑动过程中频繁重算
- 保存时使用完整分辨率原图，按同一配方处理，输出 JPEG（质量 95）到 `Pictures/PoLang`
- 保存成功后调用 `PhotoEditRecipeRepository.save(outputUri, sourceUri, recipe)` 持久化配方

### 2.5 UI 结构

**核心文件**:
- `features/editor/PhotoEditorScreen.kt` — 编辑器主屏幕
- `features/editor/components/EditorTopBar.kt` — 顶部导航、撤销/重做、完成
- `features/editor/components/EditorBottomBar.kt` — 底部 tab（Crop / Adjust / Beauty / Filter / Markup）
- `features/editor/components/CropPanel.kt` — 裁剪比例 chips；另含 `CropTransformOverlay`（旋转/翻转悬浮按钮）
- `features/editor/components/AdjustPanel.kt` — 光色参数滑块
- `features/editor/components/FilterPanel.kt` — 色调滤镜与风格特效选择
- `features/editor/components/MarkupPanel.kt` — 标记面板（工具 chips / 颜色圆点 / 粗细滑块 / 清除）
- `features/editor/components/MarkupOverlay.kt` — 标记绘制覆盖层与文字输入对话框
- `features/editor/components/GachaCandidateBar.kt` — AI 优化抽卡候选条（提示行 + 4 卡缩略图（推荐徽标/预览高亮）+ 应用/换一组/关闭）

**交互规范**:
- 顶部标题使用 `R.string.edit`
- 长按预览区切换显示原图，松开后恢复编辑后效果
- 预览区支持双指捏合缩放（1x~4x）与拖动平移，便于查看细节；双击或切换底部 tab 时恢复原始大小，避免跨工具跳转后仍保持放大状态导致误判为裁剪
- 底部 tab 文案全部来自 `strings.xml`，支持英文/简体中文/繁体中文
- MARKUP tab 下预览区手势让位给绘制（禁用缩放/平移/长按对比），切换 tab 时自动恢复
- 美颜面板在编辑页限制为屏幕高度的 45%，为预览区留出更多空间
- 旋转（逆时针 90°）/水平镜像采用小米相册风格：仅在 CROP tab 下以半透明圆形按钮悬浮于预览区底部左/右角（`CropTransformOverlay`），底部裁剪面板只保留比例 chips，不再单独占一行；连续点击旋转按钮实现 180°/270°

### 2.6 配方持久化 (PhotoEditRecipeRepository)

**核心文件**: `data/repository/PhotoEditRecipeRepository.kt`

**技术规范**:
- Room 表 `photo_edit_recipes` 以 `outputUri` 为主键，保存 `sourceUri`、`recipeJson`、`updatedAt`
- 使用 Moshi 将 `EditRecipe` 序列化为 JSON
- `load(outputUri)` 反序列化配方，用于「再次编辑」已保存的副本

## 3. Agent 执行规约 (Execution Rules)

- **图片加载**: 必须在 `Dispatchers.IO` 线程加载/解码大图，严禁在 UI 线程解码
- **Bitmap 回收**: `sourceBitmap` 在 ViewModel `onCleared()` 时回收；中间 Bitmap 不手动 recycle，依赖垃圾回收
- **线程管理**: 预览处理在独立单线程调度器（PhotoProcessor EGL 上下文绑定），裁剪/标记在 `Dispatchers.Default`，保存写入在 `Dispatchers.IO`
- **I18N**: 所有用户可见文案必须提取到 strings.xml，禁止硬编码
- **权限检查**: 保存前无需显式检查存储权限（Android 10+ Scoped Storage）
- **日志规范**: 关键操作（加载、保存、撤销、预览失败）需记录 `PoLang:Editor` 日志
- **配方一致性**: 预览与保存必须基于同一份 `EditRecipe`，禁止在保存路径中单独构造参数

## 4. 常见陷阱检查清单 (Checklist)

- [ ] 是否在 UI 线程中加载/解码了大图？(必须使用 Dispatchers.IO)
- [ ] `sourceBitmap` 是否在 ViewModel 销毁时 recycle？(避免 OOM)
- [ ] 预览 debounce 是否合理？(200ms，避免滑动时频繁渲染)
- [ ] 撤销/重做后是否触发了预览更新？(`_recipeChanges.value = recipe`)
- [ ] 保存操作是否在后台线程执行？(避免 ANR)
- [ ] 保存失败是否有明确的错误提示？(State.Error + 日志)
- [ ] 所有新 UI 文案是否已提取到 strings.xml？(I18N)
- [ ] `AspectRatio` 显示文案是否通过 `stringResource(labelRes)` 获取？
- [ ] 编辑后的图片是否正确通知了相册刷新？(`mediaRepository.refreshMediaLibrary()`)
- [ ] GPU 预览失败或输出黑屏时是否有 CPU 兜底？(RecipeApplier 全黑检测 + filter fallback)
- [ ] 是否处理了图片加载失败的异常？(try-catch + State.Error)

## 5. 与产品文档对照 (Product Alignment)

**必须满足的产品指标**:
- ✅ 纯本地编辑 → 无网络请求，所有处理与保存都在设备端完成
- ✅ 非破坏性编辑 → 原图不变，保存为新副本并持久化配方
- ✅ 撤销/重做 → `EditHistory` 支持完整状态回退与重做
- ✅ 五语本地化 → 编辑器标签/错误提示全部提取到 strings.xml
- ✅ 相册刷新 → 保存成功后刷新媒体库，新副本立即可见
- ✅ 滤镜/风格特效 → 编辑页 FILTER tab 已接入 `FilterPanel`，选择后实时预览

**技术决策记录**:
- 使用 `EditRecipe` 配方模型统一描述所有编辑操作：便于撤销/重做、持久化、再次编辑与后续 AI 自然语言编辑
- 独立 `PhotoEditorScreen` 替代 MediaPager 就地编辑：减少手势冲突，支持更复杂的底部面板
- 预览与保存共用 `RecipeApplier`：保证「所见即所得」，避免预览与最终输出不一致
- 配方持久化到 Room 而非 EXIF：JSON 更灵活，可跨版本迁移
- 标记坐标采用归一化模型而非屏幕/像素坐标：预览与保存渲染一致，JSON 持久化无需额外转换（2026-08-06 Phase 2 落地）
