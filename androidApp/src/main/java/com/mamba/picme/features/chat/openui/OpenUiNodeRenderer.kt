package com.mamba.picme.features.chat.openui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.mamba.picme.R
import com.mamba.picme.core.common.Logger
import com.mamba.picme.core.designsystem.A2uiCardTokens
import com.mamba.picme.core.designsystem.AppShapes
import com.mamba.picme.core.designsystem.AppSliderTokens
import com.mamba.picme.core.designsystem.Spacing
import com.mamba.picme.core.designsystem.StatusColor
import com.mamba.picme.core.designsystem.surfaceHigh
import com.mamba.picme.core.designsystem.components.AppSlider
import com.mamba.picme.core.image.faceAwareVerticalAlignment
import com.mamba.picme.domain.chat.HtmlCardDisplayMode
import com.mamba.picme.domain.chat.HtmlCardMeta
import com.mamba.picme.domain.chat.openui.OpenUiTextRole
import com.mamba.picme.domain.chat.openui.OpenUiAction
import com.mamba.picme.domain.chat.openui.OpenUiContract
import com.mamba.picme.domain.chat.openui.OpenUiValue
import com.mamba.picme.features.chat.HtmlCard
import com.mamba.picme.features.chat.HtmlCardSanitizer
import com.mamba.picme.features.chat.media.ChatVideoPlayer
import com.mamba.picme.features.common.chat.AgentMarkdown

/**
 * OpenUI 组件树 → Compose 递归渲染（openui P2 + M2/M3 二十一组件；与 OpenUiLibrary 一一对应）。
 *
 * 语义样式令牌（role/colorRole/spacing）：枚举解析与 colorRole 颜色映射只读复用
 * [OpenUiStyleMapper]；字阶/间距阶梯自 M4 起走 OpenUI 专属 [OpenUiCardTokens]（A2UI 是
 * 对比实验对照组，样式冻结）。BarChart 几何与 PolangBarChartComponent 逐项对齐（柱高公式
 * barChartBarHeight + 标签抽稀 barChartLabelInterval + 点选回写规则；v14 起单系列柱色 primary、
 * 绘图区 72dp，见文末）；Image 经 [photoResolver]
 * 渲染期端侧 id→uri 解析（[PRIVACY]：uri 不出端，spec《openui-image-component-design》D4）。
 *
 * M2（2026-10-24，spec《openui-component-library-m2-design》）：
 * - Text.text 升 BINDABLE_STRING：Binding 从 state 快照读，解析不出丢该 Text 不炸卡；
 * - Icon name → 图标映射用 openui 包内 [openUiIcon]（A2UI catalog v1 59 枚同口径；
 *   material3-a2ui 内建 A2uiIcon 是库内 internal 不可复用，故映射表自持并由测试钉住同源）；
 * - List VERTICAL 限高纵向滚动（[LIST_VERTICAL_MAX_HEIGHT]，规避聊天 LazyColumn 嵌套滚动）；
 * - Tabs 选中页签是渲染期 remember 本地态，不进 OpenUI state（纯 UI 导航无 LLM 语义）；
 * - CheckBox/ChoicePicker/Slider 交互经 @Set 写 state（渲染期构造 OpenUiAction，与 BarChart
 *   点选同机制）；Binding 缺失（LLM 传裸字面量）→ 只读展示不写入（BarChart 裸字面量口径）；
 * - Slider 渲染用 AppSlider（全 app 滑杆红线，禁裸 M3 Slider）。
 *
 * M3（2026-10-24，spec《openui-component-library-m3-design》）+7：
 * - Table：表头行 + 数据行（[MAX_TABLE_ROWS] 护栏），等宽列，列宽合计超容器宽时横滑；
 * - PieChart：Canvas 扇形 + 图例列（M4 起色板换 6 色相离散色，见 [OpenUiCardTokens.chartPalette]），
 *   [MAX_PIE_SLICES] 护栏；
 * - LineChart：Canvas 折线 + 数据点 + 横轴标签抽稀（barChartLabelInterval 先例），
 *   values 缺位 = null 断点断开折线，[MAX_LINE_SERIES] 护栏；
 * - Callout：tone（INFO/SUCCESS/WARNING/ERROR）→ StatusColor 色块 + Icon 映射 + 可选加粗 title；
 * - Markdown：复用 [AgentMarkdown]（mikepenz，全 app 唯一 Agent 正文 Markdown 入口）；
 * - Accordion：展开集是渲染期 remember 本地态（Tabs 同口径，键 = items 标题列表）；
 * - Switch：M3 Switch 配 token 色（AppSlider 红线只管滑杆，Switch 无既有封装），
 *   checked BINDABLE_BOOLEAN 与 CheckBox 同构（点按 → @Set 回写，裸字面量只读）。
 *
 * M4（2026-10-25，spec《openui-visual-m4-design》卡内视觉规范，A2UI 对照组零改动）：
 * - 字阶/间距/Divider/Image 圆角收口 OpenUI 专属 [OpenUiCardTokens]：字阶 20B/15SB/14/12，
 *   组件间距默认 md、Section（SUBHEAD/图表/表格）前 lg，Divider 0.5dp 弱色，Image 12dp 圆角；
 * - 图表色板弃「colorScheme 角色 + alpha 阶梯」同族色，换 [OpenUiCardTokens.chartPalette]
 *   6 色相离散色（蓝/橙/绿/紫/红/青）；BarChart 单系列用板首色（蓝），选中高亮沿用 primary
 *   （v14 起单系列改 primary，见下）；
 * - Tabs 弃 M3 TabRow/ScrollableTabRow，改自绘胶囊分段控件（surfaceVariant 圆角容器 +
 *   primary 选中胶囊），>4 页签横滑；选中态 remember 键 = 页签标题列表（M2 口径不变）；
 * - 空绑定兜底：Text/Markdown 含 Binding 且解析结果 trim 后以 `:`/`：` 结尾 → 丢组件不渲染。
 *
 * M4.2（2026-10-25 真机验收修复，非视觉项）：
 * - Image 无界宽上下文（HORIZONTAL List 横滑行内 fillMaxWidth 失效、aspectRatio 双维无界
 *   塌 0×0）落固定条目宽 [OpenUiCardTokens.horizontalImageWidth]；
 * - Row 同上下文 weight 分栏失效（无限宽约束下子项拿不到宽度）→ 无界宽时子项按内容
 *   自尺寸、不挂 weight（BoxWithConstraints 判界）；
 * - photoResolver 接线升级双通道（AppContainer）：Room 正 id 直查 + 未索引系统媒体负
 *   synthetic id 经 allMedia 反查（此前直查 DAO 致负 id 恒 null、Image 永久占位）。
 * - BarChart 点桶回写目标跟随 selected 的绑定变量（LLM 自定义变量名如 $month 时硬写
 *   $selected 会点了没反应）；未绑定才回落 [OpenUiContract.STATE_SELECTED]。
 *
 * M5（2026-10-25 全量补全，spec《2026-10-25-openui-full-library-design》§3.4）：
 * - BarChart/PieChart/LineChart 三图官方 prop 扩展（BarChart buckets 缺省时启用
 *   labels+series+variant=grouped/stacked 官方形态；PieChart variant=donut/pie 实心；
 *   LineChart variant=step 阶梯）；6 个新图表（AreaChart/HorizontalBarChart/RadarChart/
 *   RadialChart/SingleStackedBarChart/ScatterChart）在 OpenUiChartRenderers.kt。
 *
 * 半信任输入防御：null 字面量 → 空 Box 占位，不炸整卡；未知组件（新版本服务端
 * 部署、本端未识别，OpenUiValue.UnknownComponent）→ [OpenUiUnknownComponentPlaceholder]
 * 可见降级块（2026-11-11 协议版本协商起不再静默丢弃）；BarChart buckets
 * 元素形态不符剔除、count 钳制非负（同 A2UI 侧口径）；Image 解析不到/加载中 →
 * surfaceVariant 占位 Box（同形防跳动）。
 *
 * M6（2026-10-31 图片比例治理）：帧宽高比决策链全组件统一——显式 aspect prop >
 * 图片真实比例（相册元数据 / 网络图 intrinsic，加载成功采集、单帧过渡）> 组件缺省框；
 * 帧=真实比例时 Crop 退化为无损铺满。[frameAspectOf] 兜底比例参数化，
 * [intrinsicAspectOf] 为 coil intrinsic 采集入口（内容批组件接线见 OpenUiContentRenderers）。
 *
 * v14（2026-11-29，spec《openui-card-refinement-design》卡精致化，协议不变）：Card 容器色
 * surfaceContainer；卡内（[LocalOpenUiInCard]）CAPTION 次级色、Markdown 正文降一档——
 * 卡外与显式 colorRole 一律维持现状（判定见 [OpenUiCardTokens.isSecondaryCaption]）；Callout 改画
 * [OpenUiCalloutSurface] 左导轨表面（与 TextCallout 同源，NEUTRAL 语义色改 secondaryText）；
 * 单系列 BarChart：柱色 primary（spec §10 D1）、去柱道、标题 / 轴标签卡内次级色。
 *
 * v16（2026-11-30，「克制的深色」风格模板，协议不变）：字阶七级归一（HEADLINE 17 SemiBold、轴标签 /
 * 图例 MICRO 11，卡内 CAPTION 不再升档）；Button secondary = S2 + hairline、控件圆角 8；Tabs 选中块
 * S3 `surfaceHigh` 提亮不用 primary；Divider 1dp `outlineVariant` hairline；图表标题统一走
 * [OpenUiChartHeading]；单系列柱图未选中透明度 0.30、绘图区 84dp。
 */
@Composable
fun OpenUiNodeRenderer(
    node: OpenUiValue.ComponentVal,
    state: Map<String, OpenUiValue>,
    photoResolver: OpenUiPhotoResolver,
    onAction: (List<OpenUiAction>) -> Unit,
    modifier: Modifier = Modifier,
) {
    when (node.type) {
        // 2026-10-31 对帧校准（OpenUILayouts 七帧）：卡壳 16dp 圆角=画布 chat 卡惯例
        // （AppShapes.card=8 无此档，BrowserLiveCard 12 硬编码先例同款注记）
        // v14（2026-11-29）：容器色 surfaceContainer（对齐 Ardot 帧与全 app 聊天卡；M3 缺省
        // surfaceContainerHighest 深一档，卡内 surfaceVariant 块与卡同色、边界消失）；圆角 / 内边距 16 不变
        "Card" -> Card(
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        ) {
            // v14（2026-11-29）：卡内上下文标记——子级据此切卡内字阶 / 次级色（LocalOpenUiInCard）；
            // Card 自身在外，卡外恒 false。解包根 Card 直渲 children 的宿主（EngineerTaskOpenUiCard）
            // 须同样包 [OpenUiInCardScope]（v14 评审修复 A）
            OpenUiInCardScope {
                // 2026-10-30 align 治理（官方语义）：内容列恒 fillMaxWidth 使 align 相对卡宽
                // 生效；缺省 stretch（官方 CSS 缺省）= 子组件撑满整宽
                val alignRaw = node.alignRaw()
                Column(
                    modifier = Modifier.padding(Spacing.lg).fillMaxWidth(),
                    horizontalAlignment = openUiColumnAlign(alignRaw),
                ) {
                    // M5：可选 title（官方 fixtures 形态）→ 头部 SUBHEAD 标题行
                    (node.props["title"] as? OpenUiValue.Str)?.v?.let { cardTitle ->
                        Text(
                            text = cardTitle,
                            style = OpenUiCardTokens.textStyle(OpenUiTextRole.SUBHEAD),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(OpenUiCardTokens.sectionGap))
                    }
                    OpenUiGappedChildren(
                        node, state, photoResolver, onAction,
                        childModifier = if (alignRaw == "stretch") Modifier.fillMaxWidth() else Modifier,
                    )
                }
            }
        }
        "Row" -> run {
            val children = (node.props["children"] as? OpenUiValue.Arr)?.v.orEmpty()
            // 含 VERTICAL Divider 时行高取内容本征高：fillMaxHeight 竖线在无限高约束下会
            // 撑到父级最大高度（长竖线穿卡），ChatScreen.kt:1564 的 IntrinsicSize.Min 先例
            val hasVerticalDivider = children.any { child ->
                (child as? OpenUiValue.ComponentVal)?.let { component ->
                    component.type == "Divider" &&
                        (component.props["axis"] as? OpenUiValue.Str)?.v == "VERTICAL"
                } == true
            }
            // M4.2：无界宽上下文（HORIZONTAL List 横滑行内）weight 分栏失效（无限宽约束
            // 下子项拿不到宽度），子项改按内容自尺寸——Image 等由自身 BoxWithConstraints
            // 兜底固定条目宽；有界上下文保持等宽分栏（2026-10-24 复杂图文排版事故修复口径）
            BoxWithConstraints(
                modifier = if (hasVerticalDivider) modifier.height(IntrinsicSize.Min) else modifier,
            ) {
                val weightsUsable = maxWidth != Dp.Infinity
                val alignRaw = node.alignRaw()
                // 2026-10-30 通用布局原语批次：weights 按比例分栏（CSS flex-grow 语义）——
                // 槽位只数组件子项（Divider/Spacer 分隔件不占），个数不符回退全 1 等宽
                val declaredWeights = (node.props["weights"] as? OpenUiValue.Arr)?.v
                    ?.mapNotNull { value -> (value as? OpenUiValue.Num)?.v?.toFloat() }
                val weightableCount = children.count { child ->
                    child is OpenUiValue.ComponentVal && child.type != "Divider" && child.type != "Spacer"
                }
                val effectiveWeights = declaredWeights?.takeIf { declared -> declared.size == weightableCount }
                var weightSlot = 0
                Row(
                    horizontalArrangement = Arrangement.spacedBy(node.spacingDp()),
                    // 2026-10-30 align 治理（官方语义）：start/center/end 容器直映射；
                    // stretch/baseline 由子项修饰符承担（见下）
                    verticalAlignment = openUiRowAlign(alignRaw),
                ) {
                    // 子组件等宽分栏：无 weight 时首栏按内容占宽，后续栏被压成单字竖条；
                    // Divider/Spacer 是分隔件不参与分栏
                    for (child in children) {
                        if (child is OpenUiValue.ComponentVal) {
                            val isSeparator = child.type == "Divider" || child.type == "Spacer"
                            // 任务卡 OpenUI 化（2026-11-02）：weights 槽位值 0 = hug（CSS
                            // flex-grow:0 语义，子项按内容自尺寸）——解锁「固定图标 + 弹性
                            // 标题 + 贴边 chip」类排版；负值/NaN 仍走值域防御回退 1f 等宽
                            // （2026-11-01 review 🔴1：直通 Modifier.weight() 会抛
                            // IllegalArgumentException（require(weight > 0)）击穿渲染层）
                            val declaredWeight = if (isSeparator) {
                                null
                            } else {
                                val w = effectiveWeights?.getOrNull(weightSlot)
                                weightSlot++
                                w
                            }
                            val weightMod = when {
                                isSeparator || !weightsUsable -> Modifier
                                declaredWeight == 0f -> Modifier
                                else -> Modifier.weight(openUiSafeWeight(declaredWeight ?: 1f))
                            }
                            val childModifier = when {
                                // 分隔件自带竖向尺寸管理，不参与交叉轴语义
                                isSeparator -> weightMod
                                // 官方 stretch：子栏撑满行高（无界高约束下退化为原高，幂等安全）
                                alignRaw == "stretch" -> weightMod.fillMaxHeight()
                                // 官方 baseline：子栏首行基线对齐（RowScope 作用域修饰符）
                                alignRaw == "baseline" -> weightMod.alignByBaseline()
                                else -> weightMod
                            }
                            OpenUiNodeRenderer(child, state, photoResolver, onAction, childModifier)
                        } else if (child is OpenUiValue.UnknownComponent) {
                            // 未知组件占位（前向兼容）：与组件子项同占一等宽栏，可见降级
                            OpenUiUnknownComponentPlaceholder(
                                child.type,
                                modifier = if (weightsUsable) Modifier.weight(1f) else Modifier,
                            )
                        } else if (child is OpenUiValue.Skeleton) {
                            // 流式前向引用骨架：同占一等宽栏，定义流入后原位替换
                            OpenUiSkeletonPlaceholder(
                                child.refName,
                                modifier = if (weightsUsable) Modifier.weight(1f) else Modifier,
                            )
                        } else {
                            // null 字面量/被剔除元素：等宽空占位
                            Box(modifier = if (weightsUsable) Modifier.weight(1f) else Modifier)
                        }
                    }
                }
            }
        }
        "Column" -> run {
            // 2026-10-30 align 治理（官方语义）：stat tile 数字栏 align="center" 居中
            // 可表达；缺省 stretch（官方 CSS 缺省）= 子组件撑满整宽。列恒 fillMaxWidth
            // 使对齐相对父宽生效（Row weight 栏内本就填满栏宽，fillMaxWidth 幂等）
            val alignRaw = node.alignRaw()
            Column(
                modifier = modifier.fillMaxWidth(),
                horizontalAlignment = openUiColumnAlign(alignRaw),
            ) {
                OpenUiGappedChildren(
                    node, state, photoResolver, onAction,
                    childModifier = if (alignRaw == "stretch") Modifier.fillMaxWidth() else Modifier,
                )
            }
        }
        // ── 通用布局原语批次（2026-10-30，spec《2026-10-30-openui-layout-primitives-design》）──
        "Grid" -> run {
            // 通用 N 列网格（四宫格 = columns 2）：children 分块成多行 Row，cell 等宽
            // weight(1f)，末行缺 cell 补空位保持列对齐；align 交叉轴语义同 Row
            val children = (node.props["children"] as? OpenUiValue.Arr)?.v.orEmpty()
            val columns = ((node.props["columns"] as? OpenUiValue.Num)?.v ?: 2.0)
                .toInt().coerceIn(1, 4)
            val alignRaw = node.alignRaw()
            BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
                // 无界宽上下文（HORIZONTAL List 内）weight 失效，cell 改按内容自尺寸（Row 同径）
                val weightsUsable = maxWidth != Dp.Infinity
                Column(verticalArrangement = Arrangement.spacedBy(node.spacingDp())) {
                    children.chunked(columns).forEach { rowChildren ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(node.spacingDp()),
                            verticalAlignment = openUiRowAlign(alignRaw),
                        ) {
                            rowChildren.forEach { child ->
                                if (child is OpenUiValue.ComponentVal) {
                                    val weightMod = if (weightsUsable) Modifier.weight(1f) else Modifier
                                    val childModifier = when {
                                        alignRaw == "stretch" -> weightMod.fillMaxHeight()
                                        alignRaw == "baseline" -> weightMod.alignByBaseline()
                                        else -> weightMod
                                    }
                                    OpenUiNodeRenderer(child, state, photoResolver, onAction, childModifier)
                                } else if (child is OpenUiValue.UnknownComponent) {
                                    OpenUiUnknownComponentPlaceholder(
                                        child.type,
                                        modifier = if (weightsUsable) Modifier.weight(1f) else Modifier,
                                    )
                                } else if (child is OpenUiValue.Skeleton) {
                                    OpenUiSkeletonPlaceholder(
                                        child.refName,
                                        modifier = if (weightsUsable) Modifier.weight(1f) else Modifier,
                                    )
                                } else {
                                    Box(modifier = if (weightsUsable) Modifier.weight(1f) else Modifier)
                                }
                            }
                            repeat(columns - rowChildren.size) {
                                Box(modifier = if (weightsUsable) Modifier.weight(1f) else Modifier)
                            }
                        }
                    }
                }
            }
        }
        "Box" -> run {
            // 通用叠放容器：children 按数组序从底到顶叠放，align 九值 contentAlignment
            // （缺省 topStart = Compose Box 官方缺省）；Box 尺寸 = 最大子件
            val children = (node.props["children"] as? OpenUiValue.Arr)?.v.orEmpty()
            Box(
                modifier = modifier,
                contentAlignment = openUiBoxAlign(node.alignRaw()),
            ) {
                children.forEach { child ->
                    if (child is OpenUiValue.ComponentVal) {
                        OpenUiNodeRenderer(child, state, photoResolver, onAction, Modifier)
                    } else if (child is OpenUiValue.UnknownComponent) {
                        OpenUiUnknownComponentPlaceholder(child.type)
                    } else if (child is OpenUiValue.Skeleton) {
                        OpenUiSkeletonPlaceholder(child.refName)
                    }
                }
            }
        }
        "Spacer" -> {
            // 通用留白件：Row 内占宽、Column/Card 内占高（size 双维，Row stretch 下高被
            // 行高接管、Column stretch 下宽被整宽接管，视觉均为单维缝隙）；不参与分栏
            Spacer(modifier = modifier.size(openUiSpacerSize(node.props["size"])))
        }
        "Text" -> {
            // M2：text 升 BINDABLE_STRING——Binding 从 state 快照读；Str 直取，Num/Bool
            // 回退文本形态（Text($level) 绑 Slider 数字变量是 LLM 自然写法，review 🟡2）；
            // 解析不出丢该 Text 不炸卡；M4：空绑定兜底（冒号尾前缀）同口径丢组件
            val textProp = node.props["text"]
            val text = when (textProp) {
                is OpenUiValue.Str -> textProp.v
                is OpenUiValue.Binding -> state[textProp.name]?.let { bound -> openUiPrimitiveText(bound) }
                else -> null
            } ?: return
            if (isEmptyBindingFallback(text)) return
            val roleStr = (node.props["role"] as? OpenUiValue.Str)?.v
            val colorRole = OpenUiStyleMapper.parseColorRole((node.props["colorRole"] as? OpenUiValue.Str)?.v)
            // 任务卡 OpenUI 化（2026-11-02）：可选行数上限（Ellipsis）——通用长文本截断；
            // 缺省不限制（Int.MAX_VALUE = Compose 无限行口径）
            val maxLinesRaw = (node.props["maxLines"] as? OpenUiValue.Num)?.v?.toInt()
            // DISPLAY（设计规范 §2：stat tile 大数字）：OpenUI 专属 role，OpenUiTextRole 之外
            if (roleStr == "DISPLAY") {
                Text(
                    text = text,
                    style = OpenUiCardTokens.displayStyle,
                    color = OpenUiStyleMapper.color(colorRole),
                    maxLines = maxLinesRaw ?: Int.MAX_VALUE,
                    overflow = if (maxLinesRaw != null) TextOverflow.Ellipsis else TextOverflow.Clip,
                    modifier = modifier,
                )
                return
            }
            val role = OpenUiStyleMapper.parseTextRole(roleStr)
            if (role == OpenUiTextRole.CAPTION) {
                // v14（2026-11-29）：卡内 CAPTION 且未显式声明 colorRole → 13/17 次级色（卡内读不清，
                // onSurfaceVariant 在 surfaceContainer 卡底仅 3.49:1）；卡外与显式 colorRole 维持 M4 现状——
                // 整条规则只在 OpenUiSecondaryCaptionText 一处（v14 评审修复 C）
                OpenUiSecondaryCaptionText(
                    text = text,
                    modifier = modifier,
                    colorRole = colorRole,
                    maxLines = maxLinesRaw ?: Int.MAX_VALUE,
                    overflow = if (maxLinesRaw != null) TextOverflow.Ellipsis else TextOverflow.Clip,
                )
                return
            }
            Text(
                text = text,
                style = OpenUiCardTokens.textStyle(role),
                color = OpenUiStyleMapper.color(colorRole),
                maxLines = maxLinesRaw ?: Int.MAX_VALUE,
                overflow = if (maxLinesRaw != null) TextOverflow.Ellipsis else TextOverflow.Clip,
                modifier = modifier,
            )
        }
        "Button" -> {
            val label = (node.props["label"] as? OpenUiValue.Str)?.v ?: return
            val actions = openUiActionsOf(node.props["action"])
            // 无 action 的按钮禁用，不制造死按钮
            val enabled = actions.isNotEmpty()
            val controlShape = RoundedCornerShape(OpenUiCardTokens.controlCornerRadius)
            // v16（§5 Button）：primary = 填充主按钮（一屏只放一个，整行宽）；secondary = S2 底 + hairline
            // 描边 + onSurface 文字（原 FilledTonalButton 退役）；tertiary = 文字按钮
            when ((node.props["variant"] as? OpenUiValue.Str)?.v) {
                "secondary" -> Surface(
                    onClick = { onAction(actions) },
                    enabled = enabled,
                    shape = controlShape,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(OpenUiCardTokens.dividerThickness, MaterialTheme.colorScheme.outlineVariant),
                    modifier = modifier,
                ) {
                    Text(
                        text = label,
                        style = OpenUiCardTokens.textStyle(OpenUiTextRole.SUBHEAD),
                        color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm),
                    )
                }
                "tertiary" -> TextButton(
                    onClick = { onAction(actions) }, enabled = enabled, modifier = modifier,
                    shape = controlShape,
                ) {
                    Text(text = label)
                }
                // 2026-10-30 align 治理：主按钮 full-width（卡底主 CTA 独占一行，
                // Row weight 栏内填满所在栏）；secondary/tertiary 保持内容宽
                else -> Button(
                    onClick = { onAction(actions) }, enabled = enabled, modifier = modifier.fillMaxWidth(),
                    shape = controlShape,
                ) {
                    Text(text = label)
                }
            }
        }
        "BarChart" -> OpenUiBarChart(node, state, onAction, modifier)
        "Image" -> OpenUiPhotoImage(node, photoResolver, onAction, modifier)
        "Video" -> OpenUiVideoPlayer(node, photoResolver, modifier)
        "Icon" -> OpenUiIcon(node, modifier)
        "Divider" -> OpenUiDivider(node, modifier)
        // Html（turn-native M1，spec《2026-11-01-openui-turn-native-design》§3.6）：L2 沙箱卡
        // 入树——完整自包含 HTML 经既有 HtmlCardSanitizer 清洗（含 128KB 尺寸闸，见
        // HtmlCardSanitizer.MAX_HTML_BYTES）后复用 HtmlCard WebView 沙箱渲染（零 JS 桥接、
        // 禁文件访问不变式继承）；清洗拒绝 → 降级 CAPTION 文本不炸卡。
        // 组件内嵌钉死 INLINE（审查修复 C1）：meta 初始 displayMode=INLINE 命中后测高只走
        // INLINE 分支永不重分流——meta=null 是「待测高」而非 inline，长 HTML（>1.0×屏高）
        // 会被混合分流打成 FULLPAGE 0.5 屏预览，而 onOpenFullpage 未接 → 死 CTA 内容不可达。
        // 纯组合期内存值，不写 metadata，不触碰「不落 displayMode 持久化」约束。
        // Html 公开签名只保留 Inline；历史 display prop 由 unknown-prop 容错，不改变现有形态。
        "Html" -> run {
            val rawHtml = (node.props["html"] as? OpenUiValue.Str)?.v.orEmpty()
            if (rawHtml.isBlank()) {
                // 空 html 直接降级（2026-11-01 终审修复波）：不构建 HtmlCard 空白 WebView，
                // 形态与 sanitizer Rejected 降级一致（CAPTION 弱色文案，经共享入口 OpenUiSecondaryCaptionText）
                OpenUiSecondaryCaptionText(
                    text = stringResource(R.string.chat_openui_card_unavailable),
                    modifier = modifier,
                )
                return@run
            }
            // 复审修复：sanitize（4 趟正则，输入最大 128KB）按 rawHtml 记忆化避免重组重复执行；
            // Rejected 降级日志收进同一记忆化块——每个 rawHtml 只清洗一次、只打一次 WARN
            // （日志留在组合体的 when 分支里会每次重组重打，LazyColumn 回收重进视口即刷屏）
            val sanitized = remember(rawHtml) {
                HtmlCardSanitizer.sanitize(rawHtml).also { result ->
                    if (result is HtmlCardSanitizer.Result.Rejected) {
                        Logger.w("Chat", "OpenUI Html component rejected: ${result.reason}")
                    }
                }
            }
            when (sanitized) {
                is HtmlCardSanitizer.Result.Ok -> HtmlCard(
                    html = sanitized.html,
                    meta = HtmlCardMeta(displayMode = HtmlCardDisplayMode.INLINE),
                    modifier = modifier.fillMaxWidth(),
                )
                is HtmlCardSanitizer.Result.Rejected -> {
                    // CAPTION 弱色兜底文案（卡外 12/16 + onSurfaceVariant；卡内走次级规则——与空 html 降级同形）
                    OpenUiSecondaryCaptionText(
                        text = stringResource(R.string.chat_openui_card_unavailable),
                        modifier = modifier,
                    )
                }
            }
        }
        "List" -> OpenUiList(node, state, photoResolver, onAction, modifier)
        "Tabs" -> OpenUiTabs(node, state, photoResolver, onAction, modifier)
        "CheckBox" -> OpenUiCheckBox(node, state, onAction, modifier)
        "ChoicePicker" -> OpenUiChoicePicker(node, state, onAction, modifier)
        "Slider" -> OpenUiSlider(node, state, onAction, modifier)
        "Table" -> OpenUiTable(node, modifier)
        "PieChart" -> OpenUiPieChart(node, modifier)
        "LineChart" -> OpenUiLineChart(node, modifier)
        "Callout" -> OpenUiCallout(node, modifier)
        "Markdown" -> OpenUiMarkdown(node, state, modifier)
        "Accordion" -> OpenUiAccordion(node, state, photoResolver, onAction, modifier)
        "Switch" -> OpenUiSwitch(node, state, onAction, modifier)
        // M5（2026-10-25 全量补全）：68 新组件按域分派四个渲染文件（内容/布局、表单、
        // 图表、卡块）；元素形状组件（Series/Slice 等）不在任何集合 → else 空占位
        // （2026-10-31 起 ListItem 例外：经典 ListTile 实渲染化，入内容域集合）
        in openUiContentComponentNames -> OpenUiContentNode(node, state, photoResolver, onAction, modifier)
        in openUiFormComponentNames -> OpenUiFormNode(node, state, photoResolver, onAction, modifier)
        in openUiChartComponentNames -> OpenUiChartNode(node, state, photoResolver, onAction, modifier)
        in openUiCardBlockComponentNames -> OpenUiCardBlockNode(node, state, photoResolver, onAction, modifier)
        else -> Box(modifier = modifier) // 元素形状组件独立出现：空占位，不炸整卡
    }
}

/**
 * 未知组件占位节点（[OpenUiValue.UnknownComponent]，协议版本协商
 * `OpenUiContract.LANG_VERSION` 的前向兼容兜底）→ 可见降级块：小高度圆角块 +
 * colorScheme 语义色 + 五语文案；contentDescription 带原始组件名便于排查。
 * 服务端先部署新组件而 App 未发包时，旧端不再静默丢弃残卡。
 */
@Composable
internal fun OpenUiUnknownComponentPlaceholder(type: String, modifier: Modifier = Modifier) {
    val hint = stringResource(R.string.openui_unknown_component_hint)
    Text(
        text = hint,
        style = OpenUiCardTokens.textStyle(OpenUiTextRole.CAPTION),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .background(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(8.dp),
            )
            .semantics { contentDescription = "$hint [$type]" }
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

/**
 * 前向引用骨架占位（[OpenUiValue.Skeleton]，流式预览瞬态）：被引用但尚未流到的语句槽
 * 显示 pulse 骨架块（surfaceVariant 圆角块，对齐 [OpenUiUnknownComponentPlaceholder]
 * 的占位语言），定义流入后下一帧原位替换。contentDescription = 引用名（refName），
 * 无用户可见文案（瞬态，[I18N] 零面）。
 */
@Composable
internal fun OpenUiSkeletonPlaceholder(refName: String, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "openuiSkeleton")
    val pulse by transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(animation = tween(700), repeatMode = RepeatMode.Reverse),
        label = "openuiSkeletonPulse",
    )
    Box(
        modifier = modifier
            .height(48.dp)
            .background(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = pulse),
                shape = RoundedCornerShape(8.dp),
            )
            .semantics { contentDescription = refName },
    )
}

/**
 * Card/Column 内容排布（M4 §1.1 间距阶梯）：组件间默认 [spacingDp]（md），Section 起头
 * （SUBHEAD 标题/图表/表格）前升为 [OpenUiCardTokens.sectionGap]（lg）。null 字面量渲染
 * 零尺寸空占位但不贡献间距；Text/Markdown 的确定性丢弃形态（绑定解析不出/空绑定冒号尾，
 * §1.4）布局前预过滤不占隙（review 🟡2：被丢组件前后各贡献一个 Spacer 会形成双倍空隙）。
 */
@Composable
private fun OpenUiGappedChildren(
    node: OpenUiValue.ComponentVal,
    state: Map<String, OpenUiValue>,
    photoResolver: OpenUiPhotoResolver,
    onAction: (List<OpenUiAction>) -> Unit,
    // 2026-10-30 align 治理：stretch 语义由父容器传入（fillMaxWidth 撑满整宽），其余对齐缺省
    childModifier: Modifier = Modifier,
) {
    val children = (node.props["children"] as? OpenUiValue.Arr)?.v.orEmpty()
        .filter { child -> child !is OpenUiValue.ComponentVal || child.willRenderTextLike(state) }
    val gap = node.spacingDp()
    var first = true
    for (child in children) {
        when (child) {
            is OpenUiValue.ComponentVal -> {
                if (!first) {
                    Spacer(
                        modifier = Modifier.height(
                            if (child.isSectionStart()) maxOf(gap, OpenUiCardTokens.sectionGap) else gap
                        )
                    )
                }
                first = false
                OpenUiNodeRenderer(child, state, photoResolver, onAction, childModifier)
            }
            is OpenUiValue.UnknownComponent -> {
                // 未知组件占位（前向兼容）：按组件同径贡献间距，可见降级
                if (!first) Spacer(modifier = Modifier.height(gap))
                first = false
                OpenUiUnknownComponentPlaceholder(child.type, childModifier)
            }
            is OpenUiValue.Skeleton -> {
                // 流式前向引用骨架：按组件同径贡献间距（children 槽位稳定，dropped→resolved 跳变收敛）
                if (!first) Spacer(modifier = Modifier.height(gap))
                first = false
                OpenUiSkeletonPlaceholder(child.refName, childModifier)
            }
            else -> Box(modifier = Modifier) // null 字面量/被剔除元素：空占位
        }
    }
}

/**
 * Text/Markdown 可渲染性预判（与两处分支的丢弃口径严格同构）：Str 字面量恒渲染；
 * Binding 解析不出（state 缺/值形态不支持）或空绑定冒号尾（§1.4）→ 丢。
 */
private fun OpenUiValue.ComponentVal.willRenderTextLike(state: Map<String, OpenUiValue>): Boolean {
    if (type != "Text" && type != "Markdown") return true
    return when (val prop = props["text"]) {
        is OpenUiValue.Str -> !isEmptyBindingFallback(prop.v)
        is OpenUiValue.Binding -> {
            val resolved = state[prop.name]?.let { bound -> openUiPrimitiveText(bound) }
            resolved != null && !isEmptyBindingFallback(resolved)
        }
        else -> false
    }
}

/**
 * Section 起头判定（M4 §1.1）：SUBHEAD 标题 / 图表 / 表格；M5：新图表同档。
 * 与 prompt 文案耦合：DSL_RULES 7.6 ③「分区起头自动 ≥16dp」与「页内分区标题 → Text(…, "SUBHEAD")」
 * 两条（OpenUiPromptAssets.kt）按本集合口径写——改本集合必须同改那两处文案，反之亦然。
 */
private fun OpenUiValue.ComponentVal.isSectionStart(): Boolean =
    type == "BarChart" || type == "PieChart" || type == "LineChart" || type == "Table" ||
        type in openUiChartComponentNames ||
        (type == "Text" &&
            OpenUiStyleMapper.parseTextRole((props["role"] as? OpenUiValue.Str)?.v) == OpenUiTextRole.SUBHEAD)

/** 渲染任意组件数组槽（children / Tabs 页签内容）：非组件元素（null 字面量/被剔除）空占位；
 * 未知组件占位节点（前向兼容）可见降级；流式前向引用骨架占位（Skeleton）原位骨架块。 */
@Composable
private fun OpenUiChildList(
    children: List<OpenUiValue>,
    state: Map<String, OpenUiValue>,
    photoResolver: OpenUiPhotoResolver,
    onAction: (List<OpenUiAction>) -> Unit,
) {
    for (child in children) {
        if (child is OpenUiValue.ComponentVal) {
            OpenUiNodeRenderer(child, state, photoResolver, onAction)
        } else if (child is OpenUiValue.UnknownComponent) {
            OpenUiUnknownComponentPlaceholder(child.type)
        } else if (child is OpenUiValue.Skeleton) {
            OpenUiSkeletonPlaceholder(child.refName)
        } else {
            Box(modifier = Modifier) // null 字面量/被剔除元素：空占位
        }
    }
}

/** Image（图文混排）：photo = #photos 投影元素的 id（渲染期端侧 id→uri，[PRIVACY] uri 不出端）。 */
@Composable
private fun OpenUiPhotoImage(
    node: OpenUiValue.ComponentVal,
    photoResolver: OpenUiPhotoResolver,
    onAction: (List<OpenUiAction>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val photoId = (node.props["photo"] as? OpenUiValue.Num)?.v?.toLong()
    val propAspect = (node.props["aspect"] as? OpenUiValue.Num)?.v
    val frameBackground = MaterialTheme.colorScheme.surfaceVariant
    BoxWithConstraints(modifier = modifier) {
        // M4.2：无界宽上下文（HORIZONTAL List 横滑行内 fillMaxWidth 失效、aspectRatio
        // 双维无界塌成 0×0）落固定条目宽；有界上下文保持铺满
        fun frameFor(aspect: Double) = (
            if (maxWidth != Dp.Infinity) {
                Modifier.fillMaxWidth()
            } else {
                Modifier.width(OpenUiCardTokens.horizontalImageWidth)
            }
            )
            .aspectRatio(aspect.toFloat())
            .clip(RoundedCornerShape(OpenUiCardTokens.imageCornerRadius)) // M4 §1.1：直角 → 12dp
            .background(frameBackground)
        if (photoId == null) {
            // M5：photo 降可选后增 src（https 公网图，[PRIVACY] server 正则硬校验 + 端侧前缀
            // 防御双闸）通道；photo/src 皆无 → 同形占位，不炸整卡
            val src = (node.props["src"] as? OpenUiValue.Str)?.v?.takeIf { it.startsWith("https://") }
            if (src == null) {
                Box(modifier = frameFor(frameAspectOf(propAspect, null)))
                return@BoxWithConstraints
            }
            // 2026-10-31 图片比例治理：网络图加载成功后采 intrinsic 真实比例（端侧可信
            // 数据，元数据同口径宽界 [0.3,3.0]），帧随真实比例过渡——帧=真实比例时 Crop
            // 退化为无损铺满，竖图不再被缺省 4:3 横框拦腰裁
            var srcRatio by remember(src) { mutableStateOf<Float?>(null) }
            AsyncImage(
                model = src,
                contentDescription = (node.props["alt"] as? OpenUiValue.Str)?.v,
                contentScale = ContentScale.Crop,
                onSuccess = { successState ->
                    intrinsicAspectOf(successState.painter.intrinsicSize)?.let { srcRatio = it }
                },
                modifier = frameFor(frameAspectOf(propAspect, srcRatio)),
            )
            return@BoxWithConstraints
        }
        val photo by produceState<OpenUiPhoto?>(initialValue = null, photoId) {
            value = photoResolver.resolve(photoId)
        }
        val resolved = photo
        if (resolved == null) {
            // 解析中/解析失败（已删除/未索引）：同形同参 surfaceVariant 占位
            Box(modifier = frameFor(frameAspectOf(propAspect, null)))
        } else {
            AsyncImage(
                model = resolved.uri,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = faceAwareVerticalAlignment(resolved.faceFocusY),
                modifier = frameFor(frameAspectOf(propAspect, resolved.aspectRatio)).clickable(
                    // 点击看大图：宿主动作通道（OpenUrl 先例），ChatScreen 落 chat 内预览浮层
                    onClickLabel = stringResource(R.string.cd_image_preview),
                    role = Role.Image,
                ) {
                    onAction(listOf(OpenUiAction(OpenUiContract.Actions.OPEN_PHOTO, listOf(OpenUiValue.Str(resolved.uri)))))
                },
            )
        }
    }
}

/**
 * Video（2026-11-04 视频组件批次）：photo = #videos 投影元素的 id（渲染期端侧 id→uri，
 * 与 Image 同一 [OpenUiPhotoResolver] 双 id 空间接缝，uri 不出端 [PRIVACY]）；src = https
 * 公网视频（server 正则硬校验 + 端侧前缀防御双闸，同 Image 口径）。播放复用
 * [ChatVideoPlayer]（卡片语境不自动播、离组即释放）；photo/src 皆无 → 同形占位不炸整卡。
 */
@Composable
private fun OpenUiVideoPlayer(
    node: OpenUiValue.ComponentVal,
    photoResolver: OpenUiPhotoResolver,
    modifier: Modifier = Modifier,
) {
    val photoId = (node.props["photo"] as? OpenUiValue.Num)?.v?.toLong()
    val propAspect = (node.props["aspect"] as? OpenUiValue.Num)?.v
    val frameBackground = MaterialTheme.colorScheme.surfaceVariant
    BoxWithConstraints(modifier = modifier) {
        fun frameFor(aspect: Double) = (
            if (maxWidth != Dp.Infinity) {
                Modifier.fillMaxWidth()
            } else {
                Modifier.width(OpenUiCardTokens.horizontalImageWidth)
            }
            )
            .aspectRatio(aspect.toFloat())
            .clip(RoundedCornerShape(OpenUiCardTokens.imageCornerRadius))
            .background(frameBackground)
        // 视频真实比例首帧前不可得，帧决策链与 Image 同源、缺省框 16:9
        val frame = frameFor(frameAspectOf(propAspect, null, fallback = VIDEO_FALLBACK_ASPECT))
        if (photoId == null) {
            val src = (node.props["src"] as? OpenUiValue.Str)?.v?.takeIf { it.startsWith("https://") }
            if (src == null) {
                Box(modifier = frame)
            } else {
                ChatVideoPlayer(url = src, modifier = frame)
            }
            return@BoxWithConstraints
        }
        val media by produceState<OpenUiPhoto?>(initialValue = null, photoId) {
            value = photoResolver.resolve(photoId)
        }
        val uri = media?.uri
        if (uri == null) {
            // 解析中/解析失败（已删除/未索引）：同形同参 surfaceVariant 占位
            Box(modifier = frame)
        } else {
            ChatVideoPlayer(url = uri, modifier = frame)
        }
    }
}

/** Video 组件缺省框宽高比（16:9，主流拍摄视频比例）。 */
private const val VIDEO_FALLBACK_ASPECT = 16.0 / 9.0

/**
 * Image 框宽高比（宽/高）决策链（纯函数，OpenUiFrameAspectTest 钉住）：
 * LLM 显式 aspect（半信任输入，clamp [0.5, 2.5]）> 图片真实比例（端侧可信数据——相册
 * 元数据 / 网络图 intrinsic 同径，宽 sanity 界 [0.3, 3.0] 只防脏数据——不套 LLM 窄
 * clamp，9:19.5 竖屏截图 0.46 被夹到 0.5 仍会拦腰裁，2026-10-25 review 🟡1）> [fallback]
 * （组件缺省框：Image/ImageBlock 4:3、Banner/ImageTextLarge 16:9，2026-10-31 参数化）。
 */
internal fun frameAspectOf(
    propAspect: Double?,
    metadataRatio: Float?,
    fallback: Double = FALLBACK_ASPECT,
): Double =
    propAspect?.coerceIn(PROP_ASPECT_MIN, PROP_ASPECT_MAX)
        ?: metadataRatio?.toDouble()?.coerceIn(METADATA_ASPECT_MIN, METADATA_ASPECT_MAX)
        ?: fallback

/** coil intrinsic Size → 宽高比（Unspecified(NaN 维)/零维 → null：矢量图等无本征尺寸防御；NaN > 0f 恒 false 天然过滤）。 */
internal fun intrinsicAspectOf(size: Size): Float? =
    if (size.width > 0f && size.height > 0f) size.width / size.height else null

/**
 * Row.weights 单槽值域防御（半信任输入，2026-11-01 review 🔴1，OpenUiRowWeightsTest 钉住）：
 * 零/负值/NaN/Infinity 一律回退 1f 等宽——Compose Modifier.weight() 内部
 * require(weight > 0.0)，非法值直通会在 measure 期抛 IllegalArgumentException 击穿整卡。
 */
internal fun openUiSafeWeight(value: Float): Float =
    if (value > 0f && value.isFinite()) value else 1f

private const val PROP_ASPECT_MIN = 0.5
private const val PROP_ASPECT_MAX = 2.5
private const val METADATA_ASPECT_MIN = 0.3
private const val METADATA_ASPECT_MAX = 3.0
private const val FALLBACK_ASPECT = 4.0 / 3.0

private fun OpenUiValue.ComponentVal.spacingDp() =
    OpenUiCardTokens.spacingDpOf((props["spacing"] as? OpenUiValue.Str)?.v)

/** 2026-10-30 align 治理：三容器 align prop 原文（schema 已枚举校验五值，缺省 stretch 求值期物化）。 */
private fun OpenUiValue.ComponentVal.alignRaw() = (props["align"] as? OpenUiValue.Str)?.v

/**
 * Row 交叉轴（竖向，官方 align-items 语义）：start/center/end 容器直映射；
 * stretch（子栏 fillMaxHeight）/baseline（子栏 alignByBaseline）由子项修饰符承担，容器基线 Top。
 */
private fun openUiRowAlign(raw: String?): Alignment.Vertical = when (raw) {
    "center" -> Alignment.CenterVertically
    "end" -> Alignment.Bottom
    else -> Alignment.Top // start/stretch/baseline：stretch/baseline 见子项修饰符
}

/**
 * Column/Card 交叉轴（横向，官方 align-items 语义）：start/center/end 容器直映射；
 * stretch 由子项 fillMaxWidth 承担；baseline 无列向对应概念兜底 start（文档化偏差，
 * CSS baseline 在 column 主轴场景本就罕见）。
 */
private fun openUiColumnAlign(raw: String?): Alignment.Horizontal = when (raw) {
    "center" -> Alignment.CenterHorizontally
    "end" -> Alignment.End
    else -> Alignment.Start // start/stretch/baseline：stretch 见子项 fillMaxWidth
}

/** Box 叠放容器 contentAlignment 九值（2026-10-30 通用布局原语批次；缺省 topStart = Compose Box 官方缺省）。 */
private fun openUiBoxAlign(raw: String?): Alignment = when (raw) {
    "topCenter" -> Alignment.TopCenter
    "topEnd" -> Alignment.TopEnd
    "centerStart" -> Alignment.CenterStart
    "center" -> Alignment.Center
    "centerEnd" -> Alignment.CenterEnd
    "bottomStart" -> Alignment.BottomStart
    "bottomCenter" -> Alignment.BottomCenter
    "bottomEnd" -> Alignment.BottomEnd
    else -> Alignment.TopStart
}

/** Spacer 留白档位 → 统一间距映射（词汇统一批次 2026-11-01 收编，禁魔法数，缺省 m）。 */
private fun openUiSpacerSize(prop: OpenUiValue?): Dp =
    OpenUiCardTokens.spacingDpOf((prop as? OpenUiValue.Str)?.v)

/**
 * 空绑定兜底（M4 §1.4，M4.1 放宽）：解析结果 trim 后以 `:`/`：` 结尾（绑定值为空只剩
 * 「当前选中：」式前缀）→ 丢该组件不渲染。不再限 prop 形态：Str+Binding 拼接写法
 * （Text("当前选中: " + $selected)，黄金示例同款）eval 后槽位已是 Str、无法回溯绑定
 * 来源。已知误伤面：静态冒号尾文本（如「备注：」）同丢（review 🔵6 记录在案，可接受）。
 */
private fun isEmptyBindingFallback(resolved: String): Boolean {
    val trimmed = resolved.trim()
    return trimmed.endsWith(":") || trimmed.endsWith("：")
}

/** List VERTICAL 限高（spec §2：约 320dp，规避聊天 LazyColumn 内嵌滚动的嵌套滚动事故）。 */
private val LIST_VERTICAL_MAX_HEIGHT = 320.dp

/** 单 List 子项上限 / 单 Tabs 页签上限（review 🟡4：LLM 生成面无界，渲染端 take 兜底）。 */
private const val MAX_LIST_CHILDREN = 50
private const val MAX_TABS = 8

/** Icon：name → Material 图标映射（A2UI catalog v1 59 枚同口径，见 [openUiIcon]）。 */
@Composable
private fun OpenUiIcon(node: OpenUiValue.ComponentVal, modifier: Modifier = Modifier) {
    val name = (node.props["name"] as? OpenUiValue.Str)?.v ?: return
    // schema ENUM 域 + server 白名单双层已校验，null 仅防御兜底（丢组件不炸卡）
    val image = openUiIcon(name) ?: return
    // 设计规范 §1.1 职责分离：装饰 Icon 无 colorRole 时弱色（onSurfaceVariant），
    // primary 只留强调性图标（行为色面积收敛）
    val colorRole = OpenUiStyleMapper.parseColorRole((node.props["colorRole"] as? OpenUiValue.Str)?.v)
    val tint = colorRole?.let { role -> OpenUiStyleMapper.color(role) }
        ?: MaterialTheme.colorScheme.onSurfaceVariant
    // 任务卡 OpenUI 化（2026-11-02）：tonal = 图标嵌 surfaceContainerHigh 圆角容器块
    // （28dp r7 + 15dp 图标，通用「图标块」形态，对齐任务卡 ⚙ 块设计）
    if ((node.props["container"] as? OpenUiValue.Str)?.v == "tonal") {
        Box(
            modifier = modifier.size(28.dp).clip(RoundedCornerShape(7.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(imageVector = image, contentDescription = null, tint = tint, modifier = Modifier.size(15.dp))
        }
        return
    }
    Icon(
        imageVector = image,
        contentDescription = null,
        tint = tint,
        modifier = modifier,
    )
}

/** Divider：axis=HORIZONTAL（默认）横线 / VERTICAL 竖线；v16 §1.2：1dp `outlineVariant` hairline。 */
@Composable
private fun OpenUiDivider(node: OpenUiValue.ComponentVal, modifier: Modifier = Modifier) {
    val dividerColor = MaterialTheme.colorScheme.outlineVariant
    if ((node.props["axis"] as? OpenUiValue.Str)?.v == "VERTICAL") {
        VerticalDivider(
            modifier = modifier,
            thickness = OpenUiCardTokens.dividerThickness,
            color = dividerColor,
        )
    } else {
        HorizontalDivider(
            modifier = modifier.fillMaxWidth(),
            thickness = OpenUiCardTokens.dividerThickness,
            color = dividerColor,
        )
    }
}

/** List：VERTICAL（默认）限高纵向滚动列；HORIZONTAL 横滑行。 */
@Composable
private fun OpenUiList(
    node: OpenUiValue.ComponentVal,
    state: Map<String, OpenUiValue>,
    photoResolver: OpenUiPhotoResolver,
    onAction: (List<OpenUiAction>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val children = (node.props["children"] as? OpenUiValue.Arr)?.v.orEmpty().take(MAX_LIST_CHILDREN)
    val spacing = node.spacingDp()
    if ((node.props["direction"] as? OpenUiValue.Str)?.v == "HORIZONTAL") {
        Row(
            modifier = modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(spacing),
        ) {
            OpenUiChildList(children, state, photoResolver, onAction)
        }
    } else {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .heightIn(max = LIST_VERTICAL_MAX_HEIGHT)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            OpenUiChildList(children, state, photoResolver, onAction)
        }
    }
}

/** Tabs 页签数据（title + 组件数组内容）。 */
private data class OpenUiTab(val title: String, val children: List<OpenUiValue>)

/**
 * Tabs：选中页签是渲染期 remember 本地态，不进 OpenUI state（纯 UI 导航，无 LLM 语义）。
 * M4 §1.3：弃 M3 TabRow/ScrollableTabRow（亮绿指示条刺眼），改自绘胶囊分段控件。
 */
@Composable
private fun OpenUiTabs(
    node: OpenUiValue.ComponentVal,
    state: Map<String, OpenUiValue>,
    photoResolver: OpenUiPhotoResolver,
    onAction: (List<OpenUiAction>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tabs = (node.props["tabs"] as? OpenUiValue.Arr)?.v.orEmpty().mapNotNull { item ->
        val obj = (item as? OpenUiValue.Obj)?.v ?: return@mapNotNull null
        val title = (obj["title"] as? OpenUiValue.Str)?.v ?: return@mapNotNull null
        OpenUiTab(title = title, children = (obj["children"] as? OpenUiValue.Arr)?.v.orEmpty())
    }.take(MAX_TABS)
    if (tabs.isEmpty()) {
        Box(modifier = modifier)
        return
    }
    // 键 = 页签标题列表而非整颗 node：页签内容含 state 派生值时，@Set 回写重求值会改变
    // node 相等性，以 node 为键会把选中页签重置回 0（review 🟡3）
    var selectedTab by remember(tabs.map { tab -> tab.title }) { mutableIntStateOf(0) }
    val safeIndex = selectedTab.coerceIn(0, tabs.size - 1)
    Column(modifier = modifier.fillMaxWidth()) {
        OpenUiTabsCapsuleRow(
            titles = tabs.map { tab -> tab.title },
            selectedIndex = safeIndex,
            onSelect = { index -> selectedTab = index },
        )
        Column(modifier = Modifier.padding(top = Spacing.sm)) {
            OpenUiChildList(tabs[safeIndex].children, state, photoResolver, onAction)
        }
    }
}

/**
 * Tabs 分段控件（v16 §5，对帧 `style-template-samples`）：S2 `surfaceVariant` 容器 + hairline 描边 + 圆角 10 +
 * 内边距 3；**选中块 S3 `surfaceHigh` 提亮 + `onSurface` 字，不用 primary**；未选中 `onSurfaceVariant` 字；
 * ≤4 页签等分宽，>4 页签横滑（weight 在无限宽约束下崩，Table 同口径）。
 */
@Composable
private fun OpenUiTabsCapsuleRow(
    titles: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val scrollable = titles.size > 4
    val containerShape = RoundedCornerShape(OpenUiCardTokens.tabsCornerRadius)
    val itemShape = RoundedCornerShape(OpenUiCardTokens.controlCornerRadius)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(containerShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(OpenUiCardTokens.dividerThickness, MaterialTheme.colorScheme.outlineVariant, containerShape)
            .padding(OpenUiCardTokens.tabsContainerPadding)
            .then(if (scrollable) Modifier.horizontalScroll(rememberScrollState()) else Modifier),
        horizontalArrangement = Arrangement.spacedBy(OpenUiCardTokens.tabsItemGap),
    ) {
        titles.forEachIndexed { index, title ->
            val selected = index == selectedIndex
            Box(
                modifier = (if (scrollable) Modifier else Modifier.weight(1f))
                    // review 🔵3：自绘胶囊补齐 M3 Tab 内建的触达高度与选中语义（TalkBack 可读「已选中」）
                    .defaultMinSize(minHeight = 40.dp)
                    .clip(itemShape)
                    .background(
                        if (selected) MaterialTheme.colorScheme.surfaceHigh else Color.Transparent
                    )
                    .selectable(selected = selected, role = Role.Tab) { onSelect(index) }
                    .padding(
                        horizontal = OpenUiCardTokens.tabsItemPaddingH,
                        vertical = OpenUiCardTokens.tabsItemPaddingV,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = title,
                    style = OpenUiCardTokens.textStyle(OpenUiTextRole.CAPTION),
                    color = if (selected) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * CheckBox：checked BINDABLE_BOOLEAN——Binding → state 快照读，点按 → @Set(绑定变量, !当前值)；
 * 裸 Bool 字面量 → 只读展示不写入（BarChart 裸字面量口径）。解析不出/类型不符 → 丢组件不炸卡。
 */
@Composable
private fun OpenUiCheckBox(
    node: OpenUiValue.ComponentVal,
    state: Map<String, OpenUiValue>,
    onAction: (List<OpenUiAction>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = (node.props["label"] as? OpenUiValue.Str)?.v ?: return
    val checkedProp = node.props["checked"]
    val bindingName = (checkedProp as? OpenUiValue.Binding)?.name
    val checked = when (checkedProp) {
        is OpenUiValue.Binding -> (state[checkedProp.name] as? OpenUiValue.Bool)?.v
        is OpenUiValue.Bool -> checkedProp.v
        else -> null
    } ?: return
    val toggle: (Boolean) -> Unit = { newValue ->
        bindingName?.let { name ->
            onAction(
                listOf(
                    OpenUiAction(
                        name = OpenUiContract.Actions.SET,
                        args = listOf(OpenUiValue.Bool(newValue)),
                        target = name,
                    )
                )
            )
        }
    }
    // 整行 toggleable（label 也可点，扩大热区 + 无障碍，review 🔵3）；Checkbox 本体挂 null 防双击
    Row(
        modifier = modifier.toggleable(value = checked, role = Role.Checkbox, onValueChange = toggle),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * ChoicePicker：单选 chips 行；selected BINDABLE_STRING——Binding → state 快照读（未解析 =
 * 无选中态），点选 → @Set(绑定变量, value)；裸字面量只读展示不写入。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OpenUiChoicePicker(
    node: OpenUiValue.ComponentVal,
    state: Map<String, OpenUiValue>,
    onAction: (List<OpenUiAction>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val options = (node.props["options"] as? OpenUiValue.Arr)?.v.orEmpty().mapNotNull { item ->
        val obj = (item as? OpenUiValue.Obj)?.v ?: return@mapNotNull null
        val label = (obj["label"] as? OpenUiValue.Str)?.v ?: return@mapNotNull null
        val value = (obj["value"] as? OpenUiValue.Str)?.v ?: return@mapNotNull null
        label to value
    }
    if (options.isEmpty()) {
        Box(modifier = modifier)
        return
    }
    val label = (node.props["label"] as? OpenUiValue.Str)?.v
    val selectedProp = node.props["selected"]
    val bindingName = (selectedProp as? OpenUiValue.Binding)?.name
    val selected = when (selectedProp) {
        is OpenUiValue.Binding -> (state[selectedProp.name] as? OpenUiValue.Str)?.v
        is OpenUiValue.Str -> selectedProp.v
        else -> null
    }
    Column(modifier = modifier.fillMaxWidth()) {
        label?.let { text ->
            OpenUiSecondaryCaptionText(text = text, micro = true)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            options.forEach { (optionLabel, optionValue) ->
                FilterChip(
                    selected = optionValue == selected,
                    onClick = {
                        bindingName?.let { name ->
                            onAction(
                                listOf(
                                    OpenUiAction(
                                        name = OpenUiContract.Actions.SET,
                                        args = listOf(OpenUiValue.Str(optionValue)),
                                        target = name,
                                    )
                                )
                            )
                        }
                    },
                    label = { Text(text = optionLabel) },
                )
            }
        }
    }
}

/**
 * Slider：value BINDABLE_NUMBER（AppSlider 渲染，全 app 滑杆红线）——拖动期本地态，
 * 拖动结束 → @Set(绑定变量, 数值)；裸数字字面量只读展示不写入。解析不出 → 丢组件不炸卡。
 */
@Composable
private fun OpenUiSlider(
    node: OpenUiValue.ComponentVal,
    state: Map<String, OpenUiValue>,
    onAction: (List<OpenUiAction>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = (node.props["label"] as? OpenUiValue.Str)?.v
    val min = ((node.props["min"] as? OpenUiValue.Num)?.v ?: 0.0).toFloat()
    val maxRaw = ((node.props["max"] as? OpenUiValue.Num)?.v ?: 100.0).toFloat()
    val max = if (maxRaw > min) maxRaw else min + 1f // min>=max 是 LLM 笔误：钳成非空区间不炸卡
    val valueProp = node.props["value"]
    val bindingName = (valueProp as? OpenUiValue.Binding)?.name
    val resolved = when (valueProp) {
        is OpenUiValue.Binding -> (state[valueProp.name] as? OpenUiValue.Num)?.v
        is OpenUiValue.Num -> valueProp.v
        else -> null
    } ?: return
    // 拖动态跨重组保持；外部写入（其他组件 @Set 同变量 / 重开卡重种）经
    // LaunchedEffect 回写同步 thumb（review 🟡3）；拖动期 resolved 不变（Set 只在拖动结束发）
    var dragValue by remember(node) { mutableStateOf(resolved.toFloat().coerceIn(min, max)) }
    LaunchedEffect(resolved) { dragValue = resolved.toFloat().coerceIn(min, max) }
    Column(modifier = modifier.fillMaxWidth()) {
        label?.let { text ->
            OpenUiSecondaryCaptionText(text = text, micro = true)
        }
        AppSlider(
            value = dragValue,
            onValueChange = { newValue -> dragValue = newValue },
            valueRange = min..max,
            onValueChangeFinished = {
                bindingName?.let { name ->
                    onAction(
                        listOf(
                            OpenUiAction(
                                name = OpenUiContract.Actions.SET,
                                args = listOf(OpenUiValue.Num(dragValue.toDouble())),
                                target = name,
                            )
                        )
                    )
                }
            },
        )
    }
}

private data class Bucket(val label: String, val count: Int)

/**
 * BarChart（单系列 buckets 形态）：几何与 PolangBarChartComponent 逐项对齐；点桶 = @Set(selected 绑定变量, label)。
 * v14（2026-11-29，spec《openui-card-refinement-design》§4 + §10 D1）：柱色统一 primary（无选中态全部实色，
 * 有选中态只压暗未选中柱 [isBarChartBarDimmed]）、去掉满高柱道、绘图区高 [OpenUiCardTokens.barPlotHeight]
 * （Row 高 = 轴标签带 + 柱区 120 → 92dp）；标题走卡内 CAPTION 规则（卡内 13/17 次级色）、轴标签 12sp 卡内
 * 次级色（抽稀标签同字阶同色——评审修复，原回落 labelSmall 10sp）；抽稀标签首尾按越界量内收
 * （[barChartEdgeLabelInset]，中间居中）；横滑 / 点选回写不变。多系列 / 官方形态见 [OpenUiSeriesBarChart]，
 * 不在本批变更面。
 */
@Composable
private fun OpenUiBarChart(
    node: OpenUiValue.ComponentVal,
    state: Map<String, OpenUiValue>,
    onAction: (List<OpenUiAction>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val title = (node.props["title"] as? OpenUiValue.Str)?.v
    val buckets = (node.props["buckets"] as? OpenUiValue.Arr)?.v.orEmpty().mapNotNull { item ->
        val obj = (item as? OpenUiValue.Obj)?.v ?: return@mapNotNull null
        val label = (obj["label"] as? OpenUiValue.Str)?.v ?: return@mapNotNull null
        val count = (obj["count"] as? OpenUiValue.Num)?.v?.toInt() ?: return@mapNotNull null
        Bucket(label = label, count = count.coerceAtLeast(0))
    }
    if (buckets.isEmpty()) {
        // M5 官方对齐（2026-10-25）：buckets 缺省时启用 labels+series+variant 官方形态；
        // 两形态皆无 → 空占位（schema 已降为二缺一，渲染层防御兜底）
        OpenUiSeriesBarChart(node, modifier)
        return
    }
    // selected 是 BINDABLE_STRING：Binding → 从 state 快照读；Str 字面量 → 直接用（LLM 意图预选）
    val selectedProp = node.props["selected"]
    // M4.2：点桶回写目标跟随 selected 的绑定变量（LLM 会自定义变量名，如 $month——
    // 2026-10-25 真机事故：硬写 $selected 而卡读 $month → 点了没反应）；未绑定回落 $selected
    val selectedTarget = (selectedProp as? OpenUiValue.Binding)?.name ?: OpenUiContract.STATE_SELECTED
    val selected = when (selectedProp) {
        is OpenUiValue.Binding -> (state[selectedProp.name] as? OpenUiValue.Str)?.v
        is OpenUiValue.Str -> selectedProp.v
        else -> null
    }
    val maxCount = buckets.maxOf { bucket -> bucket.count }.coerceAtLeast(1)
    // v14 D1：单系列柱色 = primary（与整理首页同源，M4 色板首色蓝退役）；有选中态时未选中柱压暗
    val barColor = MaterialTheme.colorScheme.primary
    // v14 评审修复 B：selected 命中任一桶才算有选中态——失配（state 残留 / 预选写错）时原 `!= null` 会把整图所有柱压暗
    val hasSelection = hasBarChartSelection(selected = selected, labels = buckets.map { bucket -> bucket.label })
    // v16：轴标签 / 抽稀标签 = MICRO 11，卡内次级色 / 卡外 onSurfaceVariant（普通 / 抽稀同一字阶同一颜色——
    // 抽稀标签曾回落 labelSmall 10sp，与同图普通标签两种字阶并排，v14 评审修复）
    val secondaryCaption = OpenUiCardTokens.isSecondaryCaption(
        inCard = LocalOpenUiInCard.current,
        role = OpenUiTextRole.CAPTION,
        colorRole = null,
    )
    val labelColor = if (secondaryCaption) OpenUiCardTokens.secondaryText() else MaterialTheme.colorScheme.onSurfaceVariant
    val labelStyle = OpenUiCardTokens.microStyle()
    // 多桶抽稀：与 PolangBarChartComponent 同一 barChartLabelInterval（all_years ~80 桶
    // 全量标签叠成数字串的事故在 A2UI 侧已修，此处保持逐项对齐）
    val labelInterval = barChartLabelInterval(buckets.size)
    // 超多桶横滑模式（同 PolangBarChartComponent：桶数过阈 weight 列归零，柱体隐身）
    val scrollMode = buckets.size > BAR_CHART_SCROLL_THRESHOLD
    Column(
        modifier = modifier.fillMaxWidth().semantics {
            contentDescription = openUiChartSummary(
                title = title,
                labels = buckets.map { bucket -> bucket.label },
                values = buckets.map { bucket -> bucket.count.toDouble() },
            )
        },
    ) {
        title?.let { text ->
            // v16 §3.1：图表标题统一入口（卡内 SUBHEAD 14 / ChartGrid 内 MICRO 11 / 卡外 CAPTION 12）
            OpenUiChartHeading(text)
        }
        // v16：Row 高 = 轴标签带（barLabelHeight）+ 柱区（barPlotHeight 84dp）= 104dp
        Row(
            modifier = (
                if (scrollMode) {
                    Modifier.horizontalScroll(rememberScrollState())
                } else {
                    Modifier.fillMaxWidth()
                }
                ).height(A2uiCardTokens.barLabelHeight + OpenUiCardTokens.barPlotHeight),
            horizontalArrangement = Arrangement.spacedBy(A2uiCardTokens.barGap),
            verticalAlignment = Alignment.Bottom,
        ) {
            buckets.forEachIndexed { index, bucket ->
                val isSelected = bucket.label == selected
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = if (scrollMode) {
                        Modifier.width(BAR_CHART_SCROLL_BAR_WIDTH)
                    } else {
                        Modifier.weight(1f)
                    },
                ) {
                    // v14：去掉满高柱道（M4 §3.1 的 onSurface × barTrackAlpha 轨道退役）；柱顶圆角 barCornerRadius、
                    // 柱底直角；柱底对齐靠 Row 的 Bottom 对齐（柱 + 标签 ≤ Row 高）
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(barChartBarHeight(bucket.count, maxCount))
                            .clip(
                                RoundedCornerShape(
                                    topStart = OpenUiCardTokens.barCornerRadius,
                                    topEnd = OpenUiCardTokens.barCornerRadius,
                                )
                            )
                            .background(
                                if (isBarChartBarDimmed(isSelected = isSelected, hasSelection = hasSelection)) {
                                    barColor.copy(alpha = OpenUiCardTokens.barUnselectedAlpha)
                                } else {
                                    barColor
                                }
                            )
                            .clickable {
                                onAction(
                                    listOf(
                                        OpenUiAction(
                                            name = OpenUiContract.Actions.SET,
                                            args = listOf(OpenUiValue.Str(bucket.label)),
                                            target = selectedTarget,
                                        )
                                    )
                                )
                            },
                    )
                    // 抽稀位也占满标签高：柱底对齐依赖「柱+标签」恒高（barChartBarHeight KDoc）
                    if (index % labelInterval == 0 || isSelected) {
                        if (labelInterval > 1) {
                            // 抽稀标签：与普通轴标签同字阶同色（卡内次级色 / 卡外 onSurfaceVariant），定宽 68dp 保持；
                            // 首尾附近标签按越界量内收（barChartEdgeLabelInset），中间标签居中
                            BarChartBucketLabel(
                                label = bucket.label,
                                modifier = Modifier.barChartEdgeLabelInset(
                                    index = index,
                                    bucketCount = buckets.size,
                                    gap = A2uiCardTokens.barGap,
                                ),
                                color = labelColor,
                                style = labelStyle,
                            )
                        } else {
                            // 2026-10-31 对帧校准（OpenUILayouts）：轴标签 CAPTION 12sp；v14：卡内次级色（字号不变）；
                            // 单行不折行（v14 评审修复 D）：长标签折行会撑破「轴标签带 20dp + 柱区 72dp」的定高行；
                            // 超宽省略号 + 居中（与抽稀分支同形；maxLines = 1 下 Text 缺省 Clip 会把 2025-01 硬切成 202）
                            Text(
                                text = bucket.label,
                                style = labelStyle,
                                color = labelColor,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                        }
                    } else {
                        Box(modifier = Modifier.height(A2uiCardTokens.barLabelHeight))
                    }
                }
            }
        }
    }
}

/**
 * BarChart 官方形态（M5，2026-10-25 全量补全）：labels + series[{name, values}] +
 * variant=grouped（默认，每 label 一组并排柱，柱宽均分）/stacked（每 label 单柱分段堆叠）；
 * series>1 加图例行。几何仍走 A2uiCardTokens 档（barAreaHeight 120dp 行高 / barGap /
 * barChartLabelInterval / 满高柱道 barTrackAlpha + 圆角柱端），与单系列 buckets 形态
 * [OpenUiBarChart] 自 v14 起已分道：单系列绘图区 [OpenUiCardTokens.barPlotHeight] 72dp、无柱道、
 * 柱色 primary；本形态（多系列 / 官方形态）不在 v14 变更面，色板 / 柱道 / 120dp 行高原样。
 * 官方形态无 selected 绑定语义——不点选不回写（buckets 形态点桶回写不变）。labels/series
 * 解析不出 → 空占位不炸卡。
 */
@Composable
private fun OpenUiSeriesBarChart(node: OpenUiValue.ComponentVal, modifier: Modifier = Modifier) {
    val title = (node.props["title"] as? OpenUiValue.Str)?.v
    val labels = (node.props["labels"] as? OpenUiValue.Arr)?.v.orEmpty()
        .take(MAX_LINE_LABELS)
        .map { value -> openUiPrimitiveText(value) ?: "" }
    val series = (node.props["series"] as? OpenUiValue.Arr)?.v.orEmpty().mapNotNull { item ->
        val obj = (item as? OpenUiValue.Obj)?.v ?: return@mapNotNull null
        val name = (obj["name"] as? OpenUiValue.Str)?.v ?: return@mapNotNull null
        val rawValues = (obj["values"] as? OpenUiValue.Arr)?.v.orEmpty()
        LineSeries(
            name = name,
            values = (0 until labels.size).map { index ->
                (rawValues.getOrNull(index) as? OpenUiValue.Num)?.v
            },
        )
    }.filter { serie -> serie.values.any { value -> value != null } }.take(MAX_LINE_SERIES)
    if (labels.isEmpty() || series.isEmpty()) {
        Box(modifier = modifier)
        return
    }
    val stacked = (node.props["variant"] as? OpenUiValue.Str)?.v == "stacked"
    val palette = OpenUiCardTokens.chartPalette
    val labelInterval = barChartLabelInterval(labels.size)
    val scrollMode = labels.size > BAR_CHART_SCROLL_THRESHOLD
    val plotHeight = A2uiCardTokens.barAreaHeight - A2uiCardTokens.barLabelHeight
    // v16：轴标签 MICRO 11，卡内次级色 / 卡外 onSurfaceVariant（单系列柱图同径）
    val secondaryCaption = OpenUiCardTokens.isSecondaryCaption(
        inCard = LocalOpenUiInCard.current,
        role = OpenUiTextRole.CAPTION,
        colorRole = null,
    )
    val labelColor = if (secondaryCaption) OpenUiCardTokens.secondaryText() else MaterialTheme.colorScheme.onSurfaceVariant
    val labelStyle = OpenUiCardTokens.microStyle()
    val globalMax = series.flatMap { serie -> serie.values.filterNotNull() }.max().coerceAtLeast(1.0)
    val maxGroupTotal = labels.indices
        .maxOf { index -> series.sumOf { serie -> serie.values[index] ?: 0.0 } }
        .coerceAtLeast(1.0)
    val barShape = RoundedCornerShape(
        topStart = OpenUiCardTokens.barCornerRadius,
        topEnd = OpenUiCardTokens.barCornerRadius,
    )
    Column(modifier = modifier.fillMaxWidth()) {
        title?.let { text -> OpenUiChartHeading(text) }
        Row(
            modifier = (
                if (scrollMode) {
                    Modifier.horizontalScroll(rememberScrollState())
                } else {
                    Modifier.fillMaxWidth()
                }
                ).height(A2uiCardTokens.barAreaHeight),
            horizontalArrangement = Arrangement.spacedBy(A2uiCardTokens.barGap),
            verticalAlignment = Alignment.Bottom,
        ) {
            labels.forEachIndexed { index, label ->
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = if (scrollMode) {
                        Modifier.width(BAR_CHART_SCROLL_BAR_WIDTH * (if (stacked) 1 else series.size))
                    } else {
                        Modifier.weight(1f)
                    },
                ) {
                    if (stacked) {
                        // 单柱分段堆叠：满高柱道 + 按组总值占比定高的段柱（series[0] 在底部）
                        val groupTotal = series.sumOf { serie -> serie.values[index] ?: 0.0 }
                        Box(contentAlignment = Alignment.BottomCenter) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(plotHeight)
                                    .clip(barShape)
                                    .background(
                                        MaterialTheme.colorScheme.onSurface
                                            .copy(alpha = OpenUiCardTokens.barTrackAlpha)
                                    )
                            )
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(plotHeight * (groupTotal / maxGroupTotal).toFloat())
                                    .clip(barShape),
                            ) {
                                for (seriesIndex in series.indices.reversed()) {
                                    val value = series[seriesIndex].values[index] ?: 0.0
                                    if (value > 0.0 && groupTotal > 0.0) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .weight(value.toFloat())
                                                .background(palette[seriesIndex % palette.size]),
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        // grouped：每 series 一根并排柱，柱宽均分，柱高按值/全局 max
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(A2uiCardTokens.barGap),
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            series.forEachIndexed { seriesIndex, serie ->
                                val value = (serie.values[index] ?: 0.0).coerceAtLeast(0.0)
                                Box(
                                    contentAlignment = Alignment.BottomCenter,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(plotHeight)
                                            .clip(barShape)
                                            .background(
                                                MaterialTheme.colorScheme.onSurface
                                                    .copy(alpha = OpenUiCardTokens.barTrackAlpha)
                                            )
                                    )
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(plotHeight * (value / globalMax).toFloat())
                                            .clip(barShape)
                                            .background(palette[seriesIndex % palette.size])
                                    )
                                }
                            }
                        }
                    }
                    // 抽稀位也占满标签高：柱底对齐依赖「柱+标签」恒高（barChartBarHeight KDoc）
                    if (index % labelInterval == 0) {
                        if (labelInterval > 1) {
                            BarChartBucketLabel(label, color = labelColor, style = labelStyle)
                        } else {
                            OpenUiSecondaryCaptionText(text = label, micro = true, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    } else {
                        Box(modifier = Modifier.height(A2uiCardTokens.barLabelHeight))
                    }
                }
            }
        }
        if (series.size > 1) {
            Row(
                modifier = Modifier.padding(top = Spacing.xs),
                horizontalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                series.forEachIndexed { index, serie ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(Spacing.sm)
                                .clip(CircleShape)
                                .background(palette[index % palette.size]),
                        )
                        OpenUiSecondaryCaptionText(text = serie.name, micro = true, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

// ── M3 七组件（2026-10-24，spec《openui-component-library-m3-design》§4.3） ──────

/** 原始值单元格/标签的文本形态（Num 整数不带小数点，同 Text 绑定回退口径；null/其他 → null）。 */
private fun openUiPrimitiveText(value: OpenUiValue): String? = when (value) {
    is OpenUiValue.Str -> value.v
    is OpenUiValue.Num -> if (value.v % 1.0 == 0.0) value.v.toLong().toString() else value.v.toString()
    is OpenUiValue.Bool -> value.v.toString()
    else -> null
}

private const val MAX_TABLE_ROWS = 50
private val TABLE_CELL_MIN_WIDTH = 88.dp

/**
 * action prop 统一解包（M5，review 🟡6）：eval 层收单个 ActionVal 或 Arr<ActionVal>
 * （含 OBJECT_ARRAY 元素内动作，OpenUiEval objectFieldOk ACTION 分支），渲染层三处
 * 消费点（Button / 内容域 contentActions / 卡块壳点击）都经此函数，数组形态逐个执行。
 */
internal fun openUiActionsOf(value: OpenUiValue?): List<OpenUiAction> = when (value) {
    is OpenUiValue.ActionVal -> value.actions
    is OpenUiValue.Arr -> value.v.filterIsInstance<OpenUiValue.ActionVal>().flatMap { it.actions }
    else -> emptyList()
}

/** Table：表头行 + 数据行（[MAX_TABLE_ROWS] 护栏）；等宽列，列宽合计超容器宽时横滑；缺 cell 渲染空串。 */
@Composable
private fun OpenUiTable(node: OpenUiValue.ComponentVal, modifier: Modifier = Modifier) {
    val columns = (node.props["columns"] as? OpenUiValue.Arr)?.v.orEmpty().mapNotNull { item ->
        ((item as? OpenUiValue.Obj)?.v?.get("label") as? OpenUiValue.Str)?.v
    }
    // 扁平元素（schema 合法的非嵌套行，LLM 笔误模式）剔除而非渲染成整行空单元格
    val rows = (node.props["rows"] as? OpenUiValue.Arr)?.v.orEmpty()
        .mapNotNull { rowValue -> (rowValue as? OpenUiValue.Arr)?.v }
        .take(MAX_TABLE_ROWS)
    if (columns.isEmpty()) {
        Box(modifier = modifier)
        return
    }
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        // 等宽列；列宽合计放得下就均铺满宽，放不下定宽横滑（weight 在无限宽约束下会崩）
        val fitsWidth = TABLE_CELL_MIN_WIDTH * columns.size <= maxWidth
        Column(
            modifier = if (fitsWidth) Modifier.fillMaxWidth() else Modifier.horizontalScroll(rememberScrollState()),
        ) {
            Row {
                columns.forEach { label ->
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (fitsWidth) Modifier.weight(1f) else Modifier.width(TABLE_CELL_MIN_WIDTH),
                    )
                }
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = Spacing.xs))
            rows.forEach { cells ->
                Row(modifier = Modifier.padding(vertical = Spacing.xs)) {
                    columns.forEachIndexed { index, _ ->
                        Text(
                            text = cells.getOrNull(index)?.let { cell -> openUiPrimitiveText(cell) } ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (fitsWidth) Modifier.weight(1f) else Modifier.width(TABLE_CELL_MIN_WIDTH),
                        )
                    }
                }
            }
        }
    }
}

private data class PieSlice(val label: String, val value: Double)

private const val MAX_PIE_SLICES = 12
private val PIE_CHART_SIZE = 120.dp

/** PieChart：Canvas 扇形（-90° 起顺时针）+ 图例列（色点 + label + value）；value 钳非负（BarChart 同口径）。M5：variant=donut（默认，环形+中心总值）/pie（实心扇形，无中心文本）。 */
@Composable
private fun OpenUiPieChart(node: OpenUiValue.ComponentVal, modifier: Modifier = Modifier) {
    val title = (node.props["title"] as? OpenUiValue.Str)?.v
    // M5 官方对齐（2026-10-25）：variant=donut（默认）/pie（实心扇形，内半径 0）
    val solidPie = (node.props["variant"] as? OpenUiValue.Str)?.v == "pie"
    val slices = (node.props["slices"] as? OpenUiValue.Arr)?.v.orEmpty().mapNotNull { item ->
        val obj = (item as? OpenUiValue.Obj)?.v ?: return@mapNotNull null
        val label = (obj["label"] as? OpenUiValue.Str)?.v ?: return@mapNotNull null
        val value = (obj["value"] as? OpenUiValue.Num)?.v ?: return@mapNotNull null
        PieSlice(label = label, value = value.coerceAtLeast(0.0))
    }.take(MAX_PIE_SLICES)
    val total = slices.sumOf { slice -> slice.value }
    if (slices.isEmpty() || total <= 0.0) {
        Box(modifier = modifier)
        return
    }
    val palette = OpenUiCardTokens.chartPalette
    Column(
        modifier = modifier.fillMaxWidth().semantics {
            contentDescription = openUiChartSummary(
                title = title,
                labels = slices.map { slice -> slice.label },
                values = slices.map { slice -> slice.value },
            )
        },
    ) {
        title?.let { text -> OpenUiChartHeading(text) }
        Row(
            modifier = Modifier.padding(top = Spacing.sm),
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 设计规范 §3.2 + M5 variant：donut 环形 + 中心总值（数据文本无文案，[I18N]）；pie 实心扇形
            Box(
                modifier = Modifier.size(PIE_CHART_SIZE),
                contentAlignment = Alignment.Center,
            ) {
                val ringWidth = OpenUiCardTokens.pieRingWidth
                Canvas(modifier = Modifier.matchParentSize()) {
                    var startAngle = -90f
                    if (solidPie) {
                        // pie：实心扇形（useCenter，内半径 0）
                        slices.forEachIndexed { index, slice ->
                            val sweep = (slice.value / total * 360.0).toFloat()
                            if (sweep > 0f) {
                                drawArc(
                                    color = palette[index % palette.size],
                                    startAngle = startAngle,
                                    sweepAngle = sweep,
                                    useCenter = true,
                                )
                            }
                            startAngle += sweep
                        }
                    } else {
                        // donut：描边以弧形路径为中心向两侧各扩一半：内缩半描边，环外缘恰贴画布边界
                        val stroke = Stroke(width = ringWidth.toPx())
                        val inset = stroke.width / 2
                        val arcTopLeft = Offset(inset, inset)
                        val arcSize = Size(size.width - stroke.width, size.height - stroke.width)
                        slices.forEachIndexed { index, slice ->
                            val sweep = (slice.value / total * 360.0).toFloat()
                            if (sweep > 0f) {
                                drawArc(
                                    color = palette[index % palette.size],
                                    startAngle = startAngle,
                                    sweepAngle = sweep,
                                    useCenter = false,
                                    topLeft = arcTopLeft,
                                    size = arcSize,
                                    style = stroke,
                                )
                            }
                            startAngle += sweep
                        }
                    }
                }
                if (!solidPie) {
                    // v16 对帧：环心总值 Caption 12（正典帧 donutCenter = Caption 12 样式）
                    Text(
                        text = openUiPrimitiveText(OpenUiValue.Num(total)) ?: "",
                        style = OpenUiCardTokens.textStyle(OpenUiTextRole.CAPTION),
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                slices.forEachIndexed { index, slice ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(Spacing.sm)
                                .clip(CircleShape)
                                .background(palette[index % palette.size]),
                        )
                        // v16：图例 MICRO 11 次级色
                        OpenUiSecondaryCaptionText(text = slice.label, micro = true)
                        OpenUiSecondaryCaptionText(
                            text = openUiPrimitiveText(OpenUiValue.Num(slice.value)) ?: "",
                            micro = true,
                        )
                    }
                }
            }
        }
    }
}

private data class LineSeries(val name: String, val values: List<Double?>)

private const val MAX_LINE_SERIES = 4
private const val MAX_LINE_LABELS = 200

/**
 * LineChart：Canvas 折线 + 数据点 + 横轴标签抽稀（barChartLabelInterval 先例）；
 * values 与 labels 按位对齐，缺位补 null 断点（断开折线不连线）。
 * 点按槽中心布点（与标签行 weight Box 中心严格对齐，BarChart 桶列同径）；
 * min==max 平线居中（normalized=0.5，防贴底边裁点）。
 */
@Composable
private fun OpenUiLineChart(node: OpenUiValue.ComponentVal, modifier: Modifier = Modifier) {
    val title = (node.props["title"] as? OpenUiValue.Str)?.v
    val labels = (node.props["labels"] as? OpenUiValue.Arr)?.v.orEmpty()
        .take(MAX_LINE_LABELS)
        .map { value -> openUiPrimitiveText(value) ?: "" }
    val series = (node.props["series"] as? OpenUiValue.Arr)?.v.orEmpty().mapNotNull { item ->
        val obj = (item as? OpenUiValue.Obj)?.v ?: return@mapNotNull null
        val name = (obj["name"] as? OpenUiValue.Str)?.v ?: return@mapNotNull null
        val rawValues = (obj["values"] as? OpenUiValue.Arr)?.v.orEmpty()
        LineSeries(
            name = name,
            values = (0 until labels.size).map { index ->
                (rawValues.getOrNull(index) as? OpenUiValue.Num)?.v
            },
        )
    }.filter { serie -> serie.values.any { value -> value != null } }.take(MAX_LINE_SERIES)
    if (labels.isEmpty() || series.isEmpty()) {
        Box(modifier = modifier)
        return
    }
    val palette = OpenUiCardTokens.chartPalette
    // M5 官方对齐（2026-10-25）：variant=step 阶梯折线（水平→垂直两段）；
    // natural≈linear 简化（spec §3.1 口径），缺省 linear 直线段
    val stepVariant = (node.props["variant"] as? OpenUiValue.Str)?.v == "step"
    val allValues = series.flatMap { serie -> serie.values.filterNotNull() }
    val minValue = allValues.min()
    val maxValue = allValues.max()
    val range = if (maxValue > minValue) maxValue - minValue else 1.0
    val labelInterval = barChartLabelInterval(labels.size)
    Column(
        modifier = modifier.fillMaxWidth().semantics {
            contentDescription = openUiChartSummary(
                title = title,
                labels = labels,
                values = series.first().values,
            )
        },
    ) {
        title?.let { text -> OpenUiChartHeading(text) }
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(A2uiCardTokens.barAreaHeight),
        ) {
            val pointRadius = 3.dp.toPx()
            fun pointAt(index: Int, value: Double): Offset {
                val normalized =
                    if (maxValue > minValue) (value - minValue) / range else 0.5
                return Offset(
                    x = (index + 0.5f) * size.width / labels.size,
                    y = pointRadius + (size.height - pointRadius * 2) * (1f - normalized.toFloat()),
                )
            }
            series.forEachIndexed { seriesIndex, serie ->
                val color = palette[seriesIndex % palette.size]
                var previous: Offset? = null
                serie.values.forEachIndexed { index, value ->
                    if (value == null) {
                        previous = null // null 断点：断开折线
                    } else {
                        val point = pointAt(index, value)
                        previous?.let { from ->
                            if (stepVariant) {
                                // step：水平到本槽 x → 垂直到本槽值
                                drawLine(color = color, start = from, end = Offset(point.x, from.y), strokeWidth = 2.dp.toPx())
                                drawLine(color = color, start = Offset(point.x, from.y), end = point, strokeWidth = 2.dp.toPx())
                            } else {
                                drawLine(color = color, start = from, end = point, strokeWidth = 2.dp.toPx())
                            }
                        }
                        drawCircle(color = color, radius = pointRadius, center = point)
                        previous = point
                    }
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth().height(A2uiCardTokens.barLabelHeight)) {
            labels.forEachIndexed { index, label ->
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    if (index % labelInterval == 0) {
                        OpenUiSecondaryCaptionText(text = label, micro = true, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        if (series.size > 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                series.forEachIndexed { index, serie ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(Spacing.sm)
                                .clip(CircleShape)
                                .background(palette[index % palette.size]),
                        )
                        OpenUiSecondaryCaptionText(text = serie.name, micro = true, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/**
 * Callout：tone → 语义色 + Icon 映射（INFO=info/SUCCESS=check/WARNING=warning/ERROR=error）+ 可选 title，
 * v14（2026-11-29，spec《openui-card-refinement-design》§4）起画在 [OpenUiCalloutSurface] 左导轨表面上
 * （与 TextCallout 同源：底 surfaceVariant + 左缘 3dp 语义色竖条，正文通栏不再缩进在图标右侧）。
 * tone 颜色映射维持现状，仅 NEUTRAL（M5 官方五档对齐）的弱色由 onSurfaceVariant 改
 * [OpenUiCardTokens.secondaryText]（与 TextCallout(variant=neutral) 同口径）。
 * 协议尚无 actionLabel / action（P2 接入），动作参数恒传 null。无标题且正文空白 → 整件不渲染（不出空壳）。
 */
@Composable
private fun OpenUiCallout(node: OpenUiValue.ComponentVal, modifier: Modifier = Modifier) {
    val text = (node.props["text"] as? OpenUiValue.Str)?.v ?: return
    val title = (node.props["title"] as? OpenUiValue.Str)?.v
    // 无标题且正文空白 → 整件不渲染（v14 评审修复 D：原仍画出导轨 + 图标 + 内边距的空壳）
    if (text.isBlank() && title == null) return
    val tone = (node.props["tone"] as? OpenUiValue.Str)?.v ?: "INFO"
    val toneColor = when (tone) {
        "SUCCESS" -> StatusColor.success
        "WARNING" -> StatusColor.warning
        "ERROR" -> StatusColor.error
        // M5：NEUTRAL（官方五档对齐）→ 弱色，与 TextCallout(variant=neutral) 同口径
        "NEUTRAL" -> OpenUiCardTokens.secondaryText()
        else -> StatusColor.info
    }
    val iconName = when (tone) {
        "SUCCESS" -> "check"
        "WARNING" -> "warning"
        "ERROR" -> "error"
        else -> "info"
    }
    OpenUiCalloutSurface(
        toneColor = toneColor,
        icon = openUiIcon(iconName),
        title = title,
        text = text,
        modifier = modifier,
    )
}

/**
 * Markdown：复用 [AgentMarkdown]（mikepenz，全 app 唯一 Agent 正文 Markdown 入口，禁新引
 * markdown 依赖）；text BINDABLE_STRING——Binding 从 state 快照读，解析不出丢该组件不炸卡
 * （同 Text 口径）；M4：空绑定兜底（冒号尾前缀）同 Text 口径丢组件。
 */
@Composable
private fun OpenUiMarkdown(
    node: OpenUiValue.ComponentVal,
    state: Map<String, OpenUiValue>,
    modifier: Modifier = Modifier,
) {
    val textProp = node.props["text"]
    val text = when (textProp) {
        is OpenUiValue.Str -> textProp.v
        is OpenUiValue.Binding -> state[textProp.name]?.let { bound -> openUiPrimitiveText(bound) }
        else -> null
    } ?: return
    if (isEmptyBindingFallback(text)) return
    // v14（2026-11-29）：卡内正文降一档 15/22（卡内正文不再是视觉主体）；卡外仍与对话气泡同字号
    val typography = OpenUiCardTokens.markdownTypography(LocalOpenUiInCard.current)
    AgentMarkdown(
        content = text,
        color = MaterialTheme.colorScheme.onSurface,
        // 2026-11-01 回复活感批次：正文与对话气泡同字号（SegmentedAgentText 16/24 对齐，
        // 裸 Markdown 回复不再比提问小一号）
        fontSize = typography.fontSize,
        lineHeight = typography.lineHeight,
        modifier = modifier.fillMaxWidth(),
    )
}

private data class AccordionItem(val title: String, val children: List<OpenUiValue>)

/** Accordion 分区数护栏（Tabs MAX_TABS/List MAX_LIST_CHILDREN 同口径：LLM 生成面无界，渲染端 take 兜底）。 */
private const val MAX_ACCORDION_ITEMS = 12

/**
 * Accordion：展开集是渲染期 remember 本地态，不进 OpenUI state（纯 UI 导航，Tabs 同口径）；
 * 键 = items 标题列表（Tabs review 🟡3：node 相等性随 state 派生值变化会把展开态重置）。
 */
@Composable
private fun OpenUiAccordion(
    node: OpenUiValue.ComponentVal,
    state: Map<String, OpenUiValue>,
    photoResolver: OpenUiPhotoResolver,
    onAction: (List<OpenUiAction>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val items = (node.props["items"] as? OpenUiValue.Arr)?.v.orEmpty().mapNotNull { item ->
        val obj = (item as? OpenUiValue.Obj)?.v ?: return@mapNotNull null
        val title = (obj["title"] as? OpenUiValue.Str)?.v ?: return@mapNotNull null
        AccordionItem(title = title, children = (obj["children"] as? OpenUiValue.Arr)?.v.orEmpty())
    }.take(MAX_ACCORDION_ITEMS)
    if (items.isEmpty()) {
        Box(modifier = modifier)
        return
    }
    var expanded by remember(items.map { item -> item.title }) { mutableStateOf(emptySet<Int>()) }
    Column(modifier = modifier.fillMaxWidth()) {
        items.forEachIndexed { index, item ->
            val isExpanded = index in expanded
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        expanded = if (isExpanded) expanded - index else expanded + index
                    }
                    .padding(vertical = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = if (isExpanded) {
                        Icons.Filled.KeyboardArrowDown
                    } else {
                        // AutoMirrored：RTL 下箭头随布局方向翻转（Filled 版已弃用，OpenUiContentRenderers 同口径）
                        Icons.AutoMirrored.Filled.KeyboardArrowRight
                    },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                )
            }
            if (isExpanded) {
                Column(modifier = Modifier.padding(bottom = Spacing.xs)) {
                    OpenUiChildList(item.children, state, photoResolver, onAction)
                }
            }
        }
    }
}

/**
 * Switch：checked BINDABLE_BOOLEAN（CheckBox 同构）——Binding → state 快照读，点按 →
 * @Set(绑定变量, !当前值)；裸 Bool 字面量只读展示不写入。M3 Switch 配 token 色
 * （AppSlider 红线只管滑杆，Switch 无既有封装）。
 */
@Composable
private fun OpenUiSwitch(
    node: OpenUiValue.ComponentVal,
    state: Map<String, OpenUiValue>,
    onAction: (List<OpenUiAction>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = (node.props["label"] as? OpenUiValue.Str)?.v ?: return
    val checkedProp = node.props["checked"]
    val bindingName = (checkedProp as? OpenUiValue.Binding)?.name
    val checked = when (checkedProp) {
        is OpenUiValue.Binding -> (state[checkedProp.name] as? OpenUiValue.Bool)?.v
        is OpenUiValue.Bool -> checkedProp.v
        else -> null
    } ?: return
    val toggle: (Boolean) -> Unit = { newValue ->
        bindingName?.let { name ->
            onAction(
                listOf(
                    OpenUiAction(
                        name = OpenUiContract.Actions.SET,
                        args = listOf(OpenUiValue.Bool(newValue)),
                        target = name,
                    )
                )
            )
        }
    }
    // 整行 toggleable（同 CheckBox：扩大热区 + 无障碍）；Switch 本体挂 null 防双击
    Row(
        modifier = modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = toggle),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedTrackColor = MaterialTheme.colorScheme.primary,
                checkedThumbColor = AppSliderTokens.thumbColor,
            ),
        )
    }
}
