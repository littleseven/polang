package com.mamba.picme.domain.chat.openui

/**
 * OpenUI prompt 资产：DSL 规则 + Icon 词表 + 黄金示例，
 * [OpenUiTurnNativeContract.buildSystemPrompt] 与校验器/测试同源引用。
 */
object OpenUiPromptAssets {
    // 字符串模板插值只许引用 const（编译期常量约束），$selected 的 $ 由此而来
    private const val D = "$"

    /**
     * 黄金示例（program 骨架 SSOT）：@LLMDescription 内嵌文本与
     * RenderOpenUiValidatorTest 同源引用（A2UI 线 RENDER_UI_EXAMPLE 先例），
     * 改示例测试必红——防描述与校验器脱节。handleId 用合法形态的样例值
     * （<id> 占位过不了 LOCAL_HANDLE_FORM 形态校验，示例必须自身合法）。
     */
    const val GOLDEN_STATS_PROGRAM =
        D + "selected = \"\"\n" +
            "buckets = Query(\"local_handle\", { handle: \"local://scan/f9d33db29ed6#histogram\" }, [])\n" +
            "root = Card([Text(\"相册按月分布\", \"HEADLINE\"), Text(\"按月统计\", \"CAPTION\"), " +
            "BarChart(\"每月照片数\", buckets, " + D + "selected)])"

    /** 图文混排黄金示例（搜索拿 handle 后，照片与文字同卡混排）。 */
    const val GOLDEN_MIXED_PROGRAM =
        "photos = Query(\"local_handle\", { handle: \"local://scan/f9d33db29ed6#photos\" }, [])\n" +
            "root = Card([Text(\"海边之旅\", \"HEADLINE\"), " +
            "Row([Image(photos[0].id), Image(photos[1].id), Image(photos[2].id)]), " +
            "Text(photos[0].date, \"CAPTION\")])"

    /**
     * 交互黄金示例：
     * BarChart 点选 + Text($selected) 联动文案 + CheckBox 勾选回写。
     */
    const val GOLDEN_INTERACTIVE_PROGRAM =
        D + "selected = \"\"\n" +
            D + "onlyFavorites = false\n" +
            "buckets = Query(\"local_handle\", { handle: \"local://scan/f9d33db29ed6#histogram\" }, [])\n" +
            "root = Card([Text(\"我的相册\", \"HEADLINE\"), " +
            "BarChart(\"每月照片数\", buckets, " + D + "selected), " +
            "Text(\"当前选中: \" + " + D + "selected, \"CAPTION\"), " +
            "CheckBox(\"只看精选\", " + D + "onlyFavorites)])"

    /**
     * 图文报表黄金示例：
     * Table + PieChart + Callout 组合（纯骨架无 Query 绑定亦可发卡）。
     */
    const val GOLDEN_REPORT_PROGRAM =
        "root = Card([Text(\"相册健康报告\", \"HEADLINE\"), " +
            "Callout(\"本月新增 328 张，存储占用健康\", \"结论\", \"SUCCESS\"), " +
            "PieChart(\"类目占比\", [{label: \"人像\", value: 142}, {label: \"风景\", value: 98}]), " +
            "Table([{label: \"月份\"}, {label: \"数量\"}], " +
            "[[\"2026-01\", 128], [\"2026-02\", 200]])])"

    /**
     * 统计大数字黄金示例（stat tile 构图，设计规范 §4.1）：DISPLAY 数字 + CAPTION 弱色
     * 标签，Row 等宽分栏放 2~4 个。反模式：Text("7894 张照片") 纯文本统计行。
     */
    const val GOLDEN_STAT_TILE_PROGRAM =
        "root = Card([Text(\"相册年度统计\", \"HEADLINE\"), " +
            "Row([Column([Text(\"7,120\", \"DISPLAY\"), Text(\"照片总数\", \"CAPTION\")], align = \"center\"), " +
            "Column([Text(\"771\", \"DISPLAY\"), Text(\"视频总数\", \"CAPTION\")], align = \"center\"), " +
            "Column([Text(\"12\", \"DISPLAY\"), Text(\"覆盖月份\", \"CAPTION\")], align = \"center\")])])"

    /**
     * 图文排版黄金示例：相册照片走 ImageTextLarge/ImageText 组合组件的 photo 键
     * （版式结构性锁死），不用 Row 裸拼 Image+Text。
     */
    const val GOLDEN_PHOTO_TEXT_PROGRAM =
        "photos = Query(\"local_handle\", { handle: \"local://scan/f9d33db29ed6#photos\" }, [])\n" +
            "root = Card([Text(\"本周精选\", \"HEADLINE\"), " +
            "ImageTextLarge(\"海边日落\", photo = photos[0].id, subtitle = \"2026-07-18\"), " +
            "ImageText(\"山顶云海\", photo = photos[1].id, subtitle = \"2026-07-19\"), " +
            "ImageText(\"城市夜景\", photo = photos[2].id, subtitle = \"2026-07-20\")])"

    /**
     * 通用布局黄金示例：照片墙走 PhotoGrid 固化件（Grid 装 Image 会被布局门禁退回），
     * Grid/Row weights 留给图表与混合内容的比例分栏（1:2 按比例左图右文）。
     */
    const val GOLDEN_LAYOUT_PROGRAM =
        "photos = Query(\"local_handle\", { handle: \"local://scan/f9d33db29ed6#photos\" }, [])\n" +
            "root = Card([Text(\"本周精选\", \"HEADLINE\"), " +
            "PhotoGrid(photos = [photos[0].id, photos[1].id, photos[2].id, photos[3].id], columns = 2), " +
            "Spacer(\"s\"), " +
            "Row([Image(photos[4].id), " +
            "Column([Text(\"海边日落\"), Text(\"2026-07-18 · 三亚\", \"CAPTION\")])], " +
            "weights = [1, 2], align = \"center\")])"

    /**
     * 经典组合版式黄金示例：Banner 题图横幅 + StatRow 统计行 + List([ListItem...])
     * 经典列表——固化构图一行调用，不用 Row+Column+Text(DISPLAY) 拼装。
     */
    const val GOLDEN_CLASSIC_PROGRAM =
        "photos = Query(\"local_handle\", { handle: \"local://scan/f9d33db29ed6#photos\" }, [])\n" +
            "root = Card([Banner(\"本周精选\", photo = photos[0].id, subtitle = \"2026-07-18 · 三亚\"), " +
            "StatRow([{value: \"7,120\", label: \"照片总数\"}, {value: \"128\", label: \"本周新增\"}, " +
            "{value: \"12\", label: \"覆盖月份\"}]), " +
            "ListItem(\"海边日落\", photo = photos[1].id, trailing = \"07-18\"), " +
            "ListItem(\"山顶云海\", photo = photos[2].id, trailing = \"07-19\")])"

    /**
     * 相册 APP 构图黄金示例：CardHeader 时间分组标题 + PhotoGrid 方形照片网格 +
     * AvatarRow 人物头像条——相册 APP 签名形态一行调用，不用 Grid+Image / Row 拼装。
     * actionLabel 必配 action（只传 actionLabel 不传 action 会致按钮点击无效）；「查看全部」
     * = @Navigate("scan_photos", 句柄 id) 全屏翻页看全量命中集，端侧缺省兜底仍发消息。
     */
    const val GOLDEN_PHOTO_PROGRAM =
        "photos = Query(\"local_handle\", { handle: \"local://scan/f9d33db29ed6#photos\" }, [])\n" +
            "root = Card([CardHeader(\"2026年7月\", subtitle = \"128 张\", " +
            "actionLabel = \"查看全部\", action = @Navigate(\"scan_photos\", \"f9d33db29ed6\")), " +
            "PhotoGrid(photos = [photos[0].id, photos[1].id, photos[2].id, photos[3].id, " +
            "photos[4].id, photos[5].id], columns = 3), " +
            "AvatarRow([{photo: photos[0].id, label: \"妈妈\"}, {photo: photos[1].id, label: \"宝宝\"}])])"

    /** 人物组合/合影卡：左侧标题 + 右侧张数 + 时间范围副题 + 方形照片网格。 */
    const val GOLDEN_GROUP_PHOTO_PROGRAM =
        "photos = Query(\"local_handle\", { handle: \"local://scan/f9d33db29ed6#photos\" }, [])\n" +
            "root = Card([Row([Text(\"郭帅 & 大宝 合影\", \"HEADLINE\"), Text(\"12 张\", \"CAPTION\")], " +
            "weights = [1, 0]), Text(\"按时间倒序 · 2024.02 → 2026.02\", \"CAPTION\"), " +
            "PhotoGrid(photos = [photos[0].id, photos[1].id, photos[2].id, photos[3].id, " +
            "photos[4].id, photos[5].id, photos[6].id, photos[7].id, photos[8].id, " +
            "photos[9].id, photos[10].id, photos[11].id], columns = 3)])"

    /** 前后对比黄金示例：CompareRow 统一双图帧。 */
    const val GOLDEN_COMPARE_PROGRAM =
        "photos = Query(\"local_handle\", { handle: \"local://scan/f9d33db29ed6#photos\" }, [])\n" +
            "root = Card([Text(\"背景替换效果\", \"HEADLINE\"), " +
            "CompareRow(beforePhoto = photos[0].id, afterPhoto = photos[1].id, " +
            "beforeLabel = \"替换前\", afterLabel = \"替换后\"), " +
            "Text(\"已保留人物主体，背景换成海边黄昏\", \"CAPTION\")])"

    /** 时间轴黄金示例：回忆/事件流。 */
    const val GOLDEN_TIMELINE_PROGRAM =
        "photos = Query(\"local_handle\", { handle: \"local://scan/f9d33db29ed6#photos\" }, [])\n" +
            "root = Card([Text(\"海边之旅\", \"HEADLINE\"), " +
            "Timeline([{title: \"三亚日落\", subtitle: \"海边散步两小时\", time: \"2026-07-18\", photo: photos[0].id}, " +
            "{title: \"山顶云海\", subtitle: \"清晨登山\", time: \"2026-07-19\", photo: photos[1].id}, " +
            "{title: \"返程\", time: \"2026-07-20\"}])])"

    /**
     * 后续选项黄金示例：对话形态收尾追加追问选项条——root 为
     * Column([Markdown(正文), FollowupBar([...])])：FollowupBar 全宽列表条，chevron
     * 渲染层内置，LLM 只写 label + @ToAssistant(用户视角完整一句话)（点击即作为
     * 用户消息发进新一轮对话）；≤3 项 / 标签宽度 ≤12 汉字位 / 仅 @ToAssistant 由
     * RenderOpenUiValidator 硬校验（prompt 层只引导，不拦）。
     */
    const val GOLDEN_FOLLOWUP_PROGRAM =
        "// summary: 上周照片整理建议与后续选项\n" +
            "root = Column([Markdown(\"上周你拍了 86 张，大头是周末奥森那场球。" +
            "整理可以从最乱的开始。\\n\\n要我动手的话，挑一个方向就行。\"), " +
            "FollowupBar([Button(\"挑最佳镜头\", @ToAssistant(\"从上周的照片里挑出最佳镜头\")), " +
            "Button(\"按场景分组\", @ToAssistant(\"把上周的照片按场景分组\")), " +
            "Button(\"找出废片\", @ToAssistant(\"找出上周照片里可以删掉的废片\"))])])"

    /**
     * 相册统计/概览卡黄金示例（只用现有组件）：标题行（HEADLINE + 右侧 CAPTION，weights = [1, 0] +
     * baseline 对齐）+ StatRow 关键数字 + 索引就绪度分区（Text SUBHEAD 小节标题 + Row 标签行 +
     * Progress；不用 CardHeader——它不被端侧当作分区起点、吃不到分区间距）+ Callout
     * 结论/下一步 + 单系列柱图；追问条一律放卡外（root = Column([Card([...]), FollowupBar([...])])，
     * 选项仅 @ToAssistant）。数字只在组件里出现、同一组数字只说一遍（2,717 = 7,888 − 5,171；
     * Progress 取 5,171 / 7,888 ≈ 66、1,137 / 7,888 ≈ 14）。BarChart.buckets 元素形状是
     * {label, count}（PieChart.slices 才是 {label, value}——写错会被引擎整桶剔除、柱图空白）。
     */
    const val GOLDEN_ALBUM_STATS =
        "// summary: 相册盘点：7,888 张照片，内容标签索引 66%\n" +
            "root = Column([Card([\n" +
            "Row([Text(\"相册盘点\", \"HEADLINE\"), Text(\"共 12.7 GB\", \"CAPTION\")], " +
            "weights = [1, 0], align = \"baseline\"),\n" +
            "StatRow([{value: \"7,888\", label: \"照片\"}, {value: \"260\", label: \"视频\"}, " +
            "{value: \"564\", label: \"人物\"}]),\n" +
            "Text(\"索引就绪度\", \"SUBHEAD\"),\n" +
            "Row([Text(\"内容标签\", \"BODY\"), Text(\"5,171 / 7,888\", \"CAPTION\")], weights = [1, 0]), Progress(66),\n" +
            "Row([Text(\"人脸索引\", \"BODY\"), Text(\"1,137 / 7,888\", \"CAPTION\")], weights = [1, 0]), Progress(14),\n" +
            "Callout(\"还有 2,717 张没打标签——跑一次内容标签扫描后，搜索和分类会更准。\", \"索引未完成\", \"WARNING\"),\n" +
            "BarChart(\"按月新增\", buckets = [{label: \"1月\", count: 120}, {label: \"2月\", count: 96}, " +
            "{label: \"3月\", count: 210}, {label: \"4月\", count: 154}, {label: \"5月\", count: 388}, {label: \"6月\", count: 601}])]),\n" +
            "FollowupBar([Button(\"去扫描\", @ToAssistant(\"开始内容标签扫描\")), " +
            "Button(\"看看空间占用\", @ToAssistant(\"看看我的相册空间都被什么占用了\")), " +
            "Button(\"看看人物\", @ToAssistant(\"带我看相册里的人物\"))])])"

    /**
     * Icon 预定义图标名清单（描述内嵌用）——真引用 shared [OpenUiLibrary.iconNames]
     * （分层 runtime M1.5，原字面量副本已收口，与 [RenderOpenUiValidator.ICON_NAMES]
     * 同源；非 const 因运行期派生，无 annotation 消费方）。
     */
    val ICON_NAMES_TEXT: String = OpenUiLibrary.iconNames.joinToString(", ")

    /**
     * OpenUI Lang 1.0 DSL 规则正文（约束规则 → 时间轴黄金示例，逐字剪切自原
     * @LLMDescription，annotation 可拼接编译期常量——拼接结果逐字节不变，
     * OpenUiPromptAssetsTest 钉住）；[OpenUiTurnNative.SYSTEM_PROMPT]
     * 同源复用（工具语境与回合原生响应语境共享同一份规则，零漂移）。
     *
     * ⚠️ 守卫：raw string 正文顶格为保持提示词字节，禁 re-indent——Kotlin raw
     * string 的前导空白是字符串值的一部分（曾因脚本 dedent 被腐蚀过）。
     * 非 const：内嵌 [ICON_NAMES_TEXT] 运行期派生（分层 runtime M1.5；GenUI 发卡
     * 工具退役后已无 annotation 消费方，拼接结果逐字节不变由测试钉住）。
     */
    val DSL_RULES: String =
        """约束（必须全部满足，否则端上拒绝渲染或静默丢弃组件）：
1. program 是 OpenUI Lang 1.0 程序：每行一条语句，形如 `名 = 表达式`；组件调用
   大写开头——位置参数按签名序填入，可选参数推荐命名实参写法（如
   photo = photos[0].id、align = "center"）；字符串一律双引号，字符串内部再出现双引号
   必须写成 \"（引用词语也可改用「」或“”），不要写裸引号——裸引号会把字符串从中间截断；
2. 必须有 `root = ...` 语句（root 是整个组件树的入口）；
3. 可用组件签名（逐字遵守，禁发明属性；* 为必填）：
   - Text(text*, role?, colorRole?, maxLines?)：text 可传 ${'$'}绑定变量（字符串/数字/布尔自动转文本，
     如 Text(${'$'}selected) 显示柱图点选月份），随 state 回写联动刷新（见规则 6）；
     role∈HEADLINE|SUBHEAD|BODY|CAPTION|DISPLAY（默认 BODY；CAPTION 是说明文字，卡内 12sp 次级色；
     DISPLAY 是统计大数字 28sp 加粗等宽数字，stat tile 专用，形如 Text("7,120", "DISPLAY")，
     一屏 ≤4 个），
     colorRole∈PRIMARY|SURFACE|ERROR|ON_SURFACE（默认 ON_SURFACE），
     maxLines 是行数上限（超行省略号截断，单行长标题写 maxLines = 1；缺省不限）；
     ⚠️ SURFACE 是卡面背景色，文字上使用会隐形——文字颜色只用 PRIMARY/ON_SURFACE/ERROR；
   - Row(children*, spacing?, align?, weights?) / Column(children*, spacing?, align?) /
     Card(children*, spacing?, title?, align?)：
     children 是组件数组（[组件1, 组件2]），spacing∈none|xs|s|m|l|xl|2xl（默认 m，
     各档 dp 值与使用场景见规则 7.6）；
     align 是交叉轴对齐∈start|center|end|stretch|baseline（官方 align-items 语义，缺省
     stretch = 子组件铺满交叉轴：Row 子栏撑满行高、Column/Card 内容撑满整宽；start/center/end
     = 顶/中/底（Row）或左/中/右（Column/Card）对齐，baseline = 子组件首行基线对齐）——
     stat tile 数字栏写 align = "center"，高矮不一的栏顶线对齐写 align = "start"；
     正文/表单缺省 stretch 即为官方形态无需显式传；
     Row 的子组件默认等宽分栏；weights 是数字数组、与子组件一一对应按比例分栏（CSS
     flex-grow 语义，0 = 不自撑、按内容自尺寸——「固定图标 + 弹性标题 + 贴边 chip」
     写法 weights = [0, 1, 0]）——按比例左图右文写法 Row([Image(photos[0].id), Column([...])],
     weights = [1, 2], align = "center")（Divider/Spacer 分隔件不占 weights 槽位）；
     Card 有 title 时渲染头部标题区；卡底 surfaceContainer（卡内字阶与次级色见 Text role / Markdown 说明）；
   - Grid(children*, columns?, spacing?, align?)：通用 N 列网格（写法
     Grid([a, b, c, d], columns = 2)），columns∈1..4（默认 2），children 按序填满各行、
     每格等宽；spacing/align 同 Row 词汇；装图表/混合内容用它，装相册照片请用
     PhotoGrid 固化件（Grid 内放 ≥2 个 Image 会被布局门禁退回）；
   - Box(children*, align?)：通用叠放容器——children 按数组序从底到顶叠放，align 是
     九值方位∈topStart|topCenter|topEnd|centerStart|center|centerEnd|bottomStart|
     bottomCenter|bottomEnd（默认 topStart）——图上叠文字/角标写法
     Box([Image(photos[0].id), Tag("精选")], align = "bottomStart")；
   - Spacer(size?)：通用留白件，size∈xs|s|m|l|xl|2xl（默认 m，语义见规则 7.6）——
     Row 内占宽、Column/Card 内占高，段落间节奏控制写法 Spacer("s")；
   - Button(label*, action?, variant?)：action 是裸动作表达式、最外层不要加引号，
     形如 Button("查看", @OpenUrl("https://..."))（"@OpenUrl(...)" 包成字符串会被拒）；
     variant∈primary|secondary|tertiary（默认 primary 实心主按钮、占满整行宽度——主 CTA
     独占一行；secondary 浅底描边次级按钮 / tertiary 文字按钮为内容宽）；
     一卡 Button ≤3 个（行为色面积收敛，次要动作并入主 Button 或改 Markdown 文本）；
   - BarChart(title?, buckets?, selected?, labels?, series?, variant?)：buckets 是 [{label,count}]
     数据引用（单系列形态：主色柱、无柱道，轴标签 12sp 次级色）；或官方形态 labels=["x1",...] +
     series=[{name, values:[数值,...]}]（两种数据面二选一）；
     variant∈grouped|stacked（多系列并排/堆叠）；buckets >12 个时先聚合（按年/按季）再发卡，
     避免超密横滑柱图；
   - Image(photo?, aspect?, src?, alt?)：photo 与 src 二缺一必给——photo 只许填 photos 数组元素的
     id（如 photos[0].id），禁止写字面量数字 id（防臆造）；src 是 https:// 公网图片地址
     （禁本地路径/uri）；aspect 是宽高比（宽/高）——省略时端侧按照片真实比例渲染
     （竖屏图不再被横框拦腰，推荐省略），只有要强制造型（统一方块拼图/横幅封面）才显式传
     （横图 1.5~1.78，竖图 0.75）；Row([Image(...), Image(...)]) 可多张并排等宽；
     单卡图片≤12 张（内存上限）；
   - Video(photo?, aspect?, src?)：本地/公网视频播放卡——photo 与 src 二缺一必给：
     photo 只许填 videos 数组元素的 id（如 videos[0].id，来自 #videos 取数，禁止写
     字面量数字 id 防臆造）；src 是 https:// 公网视频地址（禁本地路径/uri）；
     aspect 是宽高比（宽/高，缺省 16:9）；卡片内不自动播放，用户点击播放；
     单卡视频 ≤4 个（播放器实例内存上限）；
   - Icon(name*, colorRole?, container?)：name 只用预定义图标名（59 枚清单见规则 6 末），禁臆造；
     装饰性图标省略 colorRole（自动弱色），PRIMARY 只留强调性图标；container?=none|tonal
     （默认 none 裸图标；tonal = 图标嵌浅底圆角容器块，头部图标位形态）；
   - Divider(axis?=HORIZONTAL|VERTICAL) / Separator(orientation?=horizontal|vertical)：分隔线（同义别名）；
   - Progress(value*)：通用进度条——4dp 圆角轨道 + 主色填充，value∈0..100（超出端上截断）；
   - List(children*, direction?, spacing?)：direction∈VERTICAL|HORIZONTAL（默认 VERTICAL
     限高纵向滚动，HORIZONTAL 横滑行）；
   - Tabs(tabs*)：tabs 是 [{title: "页签标题", children: [组件...]}]，至少一个页签；
   - CheckBox(label*, checked*) / Switch(label*, checked*)：布尔项与开关（语义对偶），
     checked 传 ${'$'}布尔绑定（见规则 6），点按回写；裸 true/false 字面量只读不回写；
   - ChoicePicker(label?, options*, selected*)：options 是 [{label: "显示文案", value: "值"}]，
     selected 传 ${'$'}字符串绑定，点选回写 value；裸字面量只读；
   - Slider(label?, value*, min?, max?)：value 传 ${'$'}数字绑定，min/max 默认 0/100，
     拖动结束回写数值；裸数字字面量只读；label 可省略，省略时 value 须写命名实参
     （形如 Slider(value=${'$'}level)——位置参数首槽是 label）；
   - Table(columns*, rows*)：行式表格（唯一表格形态，无列式）；columns 是 [{label: "列名"}]，
     rows 是行式嵌套数组 [[cell, ...], ...]（每行一条内层数组，cell 只许字符串/数字/布尔，
     单元格数与 columns 对齐）；
   - PieChart(title?, slices*, variant?)：占比分布；slices 是 [{label: "分类名", value: 数值}]；
     variant∈donut|pie（默认 donut 环形）；
   - LineChart(title?, labels*, series*, variant?)：趋势折线；labels 是横轴标签数组
     ["x1", ...]，series 是 [{name: "系列名", values: [数值, ...]}]
     （values 长度与 labels 对齐）；variant∈linear|natural|step（折线插值形态）；
   - Callout(text*, title?, tone?)：结论/告警高亮块（左侧语义色竖导轨提示块），
     tone∈INFO|SUCCESS|WARNING|ERROR|NEUTRAL（默认 INFO）；
   - Markdown(text*) / MarkDownRenderer(textMarkdown*)：富文本正文（同义别名，
     标题/加粗/列表混排；卡内正文 14sp、卡外 16sp），text 可传 ${'$'}绑定（同 Text 口径）；
   - Accordion(items*)：可折叠分区；items 是 [{title: "分区标题", children: [组件...]}]；
   ── 官方组件库扩充（同套语法，数据/绑定/动作写法与上面完全一致）──
   - 布局容器：Stack(children*, direction?=row|column, gap?=none|xs|s|m|l|xl|2xl, align?, justify?, wrap?)
     （direction=row 同 Row、缺省 column 同 Column，wrap=true 自动换行；gap 与 spacing
     同一刻度、语义见规则 7.6；align 同上方官方
     align-items 语义五值、缺省 stretch，justify 是主轴分布∈start|center|end|between|around|evenly）/
     Carousel(children*, variant?=card|sunk)（横滑卡片行）/
     Buttons(buttons*=[Button...], direction?=row|column) /
     FollowupBar(items*=[Button...])（追问选项条：回复收尾专用全宽列表，端侧渲染左标签右箭头，Button 只写 label + @ToAssistant）/
     Modal(title*, open*, children*)（open 传 ${'$'}布尔绑定，真值时弹窗，关闭即回写 false）；
   - 标题与文案：CardHeader(title*, subtitle?) / InlineHeader(title*, description?) /
     TextContent(text*, size?=small|default|large|small-heavy|large-heavy) /
     Label(text*)（弱色小标签）/ BoldText(value*, subtext?, size?=xs|sm|md|lg)（value 可传 ${'$'}绑定）；
   - 高亮与标签：TextCallout(title*, description?, variant?=neutral|info|success|warning|danger)
     （走 Callout 渲染）/ Tag(text*, icon?, size?=sm|md|lg, variant?=neutral|info|success|warning|danger,
     tone?=primary|error|neutral——tone 是状态 chip 档：状态色淡底+同色文字，带 tone 时
     覆盖 variant 外观，状态徽标语义专用) /
     TagBlock(tags*=["标签", ...]) / CodeBlock(codeString*, language?)（等宽代码块）；
   - 图文项：IconText(title*, icon?, subtitle?, bold?, layout?=horizontal|vertical) /
     ImageText(title*, photo?, src?, subtitle?, imageSize?) / ImageTextLarge(title*, photo?, src?, subtitle?) /
     ImageBlock(src*, alt?) / ImageGallery(images*=[{src*, alt?, details?}])
     （ImageText/ImageTextLarge 的 photo 与 src 二选一——photo 写 photos[0].id 相册投影
     （与 Image(photo) 同通道，禁字面量数字），src 是 https:// 公网图；其余 src/bgImageSrc/image
     图片地址一律 https:// 公网图、禁本地路径/uri）；
   - 列表：EntityList(rows*=[{left*, right*}], headerLeft?, headerRight?, footerLeft?, footerRight?)（双列键值行）/
     ListBlock(items*=[{title*, subtitle?, image?, actionLabel?, action?}], variant?=number|image) /
     Steps(items*=[{title*, details?}])（纵向步骤条）/
     ListItem(title*, subtitle?, photo?, image?, icon?, trailing?, actionLabel?, action?)（经典列表行：
     前件三选一——photo 相册投影 48dp 图（写 photos[0].id，禁字面量数字）> image https 图 > icon 徽章
     （59 枚枚举名）；trailing 是尾部弱色小字（如日期/计数）；List([ListItem(...)]) 即经典列表，独立用亦可；
     ListItem/ListBlock 同 CardHeader 口径：有 actionLabel 必配 action（@ToAssistant("<动作> <行语境>")），缺省 lint 提示）；
   - 经典组合版式（固化构图，优先于原语拼装）：StatRow(items*=[{value*, label?}])（经典统计行：
     2~4 项等分，每项 28sp 粗体等宽数字（超宽自动缩字）+ 11sp 次级色标签居中、格间细分隔线，
     单项 StatItem 同款单元皮肤——统计数字首选，替代
     Row+Column+Text("DISPLAY") 拼装）/ Banner(title*, subtitle?, photo?, src?, aspect?)（通栏题图横幅：
     图 + 底部渐变蒙层 + 左下白字标题；photo 写 photos[0].id 相册投影、src 是 https:// 公网图，
     二选一，皆无纯色底；aspect 缺省 16:9）；
   - 相册组合件（相册 APP 签名形态固化，照片网格/人物条首选）：PhotoGrid(photos*=[相册投影 id
     数组], columns?=2|3|4 缺省 3)（方形 1:1 + 人脸聚焦 + 密缝照片网格，单件最多 12 张——
     替代 Grid+Image 拼装，元素写 photos[0].id 投影、禁字面量数字）/ AvatarRow(items*=[{photo*,
     label?}])（人物圆形头像横滑条：圆形人脸聚焦 + 名字居下，photo 写 photos[0].id 投影）；
     CardHeader 增可选 actionLabel/action（分组标题尾部「查看全部」动作位——
     CardHeader("2026年7月", actionLabel = "查看全部",
     action = @Navigate("scan_photos", "f9d33db29ed6"))，有 actionLabel 必配 action）；
   - 布局可控性批次（2026-10-31）：CompareRow(beforePhoto*, afterPhoto*, beforeLabel?,
     afterLabel?, beforeSrc?, afterSrc?, aspect?)（前后对比：左右等宽双图统一帧 + 等比
     缩放裁剪 + 图下标签——修图/优化效果对比首选；photo 写 photos[0].id 投影、src 是
     https 公网图兜底，二选一 photo 优先）/ Timeline(items*=[{title*, subtitle?, time?,
     photo?}])（时间轴：轴线 + 节点 + 内容行，photo 48dp 缩略图——回忆/事件流首选）/
     ChartGrid(children*=[图表组件...])（双列图表网格——图表禁横向并排，双图并排唯一
     合法形态）；
   - 表单（name 键控直写 state：用户交互即 @Set(${'$'}<name>, 值)——如 Input(name="city")
     键入后 Text("城市: " + ${'$'}city) 经 ${'$'}name 绑定联动读；Form 仅视觉分组，无提交作用域；
     ${'$'}变量同样先独占一行声明默认值）：
     Form(name*, children*) / FormControl(label*, input*=[输入组件], hint?) /
     Input(name*, placeholder?, type?=text|email|password|number|url) / TextArea(name*, placeholder?, rows?) /
     Select(name*, items*=[{value*, label*}], placeholder?) / DatePicker(name*, mode*=single|range, placeholder?) /
     CheckBoxGroup(name*, items*=[{label*, description?, name*, defaultChecked?}])（每项写 ${'$'}<item.name>）/
     RadioGroup(name*, items*=[{label*, description?, value*}], defaultValue?) /
     SwitchGroup(items*=[{label*, description?, name*, defaultChecked?}])（每项写 ${'$'}<item.name>）/
     Chips(name*, items*=[{value*, label*, icon?}], type?=single|multiple) /
     OptionCards(name*, items*=[{value*, title*, subtitle?}], type?=single|multiple)
     （type=single 写 ${'$'}name=值；multiple 写 ${'$'}name=逗号拼接串——选项 value 内禁止逗号）/
     EditableTable(name*, columns*=[{type*=text|number|date-single|select|url, key*, header*}],
     data*=[{id*, values*}])（单元格编辑即写 @Set(${'$'}name, JSON 行数组)）；
   - 图表（labels/series 形态同 LineChart）：AreaChart(title?, labels*, series*, variant?) /
     HorizontalBarChart(title?, labels*, series*, variant?=grouped|stacked) /
     RadarChart(title?, labels*, series*) /
     RadialChart(title?, slices*=[{category*, value*}]) /
     SingleStackedBarChart(title?, slices*=[{category*, value*}]) /
     ScatterChart(title?, datasets*=[{name*, points*=[[x,y],...]}], xLabel?, yLabel?)；
   - 卡块（共性：items* + layout?=grid|carousel 双列网格/横滑 + action? 点击卡动作）：
     MetricIndicatorInline(value*, subtext?, trendDirection?=up|down, trendValue?) /
     MetricIndicatorWithStrikethrough(value*, subtext?, previousValue?, trendDirection?, trendValue?) /
     SnippetCardBlock(items*=[{lhs*=[组件], rhs?=[组件]}]) /
     OverviewCardBlock(items*=[{top*=[组件], bottom?=[组件]}]) /
     ContextCardBlock(items*=[{title*, body?}]) /
     CompositeCardBlock(items*=[{header?=[组件], body*=[组件], footer?=[组件]}]) /
     VisualCardBlock(items*=[{body*, bgPhoto?, bgImageSrc?, tag?}])（题图卡：bgPhoto 相册投影 id
     （photos[0].id，禁字面量数字）与 bgImageSrc https 公网图二选一、bgPhoto 优先）；
   - Html(html*)：自包含 HTML 沙箱卡（端侧 WebView 沙箱渲染）——组合谱系逃生舱：优先用
     目录组件组合表达（Card/图表/表单族能组合出来的不要落 Html），仅目录无法表达的
     交互/一次性可视化才用，不要用 Html 包纯文本；html 是完整自包含 HTML 字符串：
     样式内联 <style>，可用内联 <script> 做卡内交互，禁远程 <script src>（端侧清洗剔除）、
     禁 iframe/object/embed/form 标签；单卡 ≤128KB；
     ⚠️ Html 内禁止引用相册本地媒体（media:///content:///file:// 一律被服务端校验拒掉）——
     你看不到也拿不到真实媒体 id，臆造 id 端侧必解析失败；相册照片/视频只能用
     PhotoGrid / Image(photo = photos[i].id) / Video(photo = videos[i].id) 句柄投影展示；
   - 元素形状（仅作父组件数组元素的对象形状，不独立使用——优先用上面对象数组写法，
     组件形仅保底；ListItem 已升格为经典列表行见上方列表段）：TabItem / AccordionItem /
     StepsItem / SelectItem /
     CheckBoxItem / RadioItem / SwitchItem / ChipItem / OptionCard / Series / Slice /
     ScatterSeries / Point / SnippetCardItem / OverviewCardItem / ContextCardItem /
     CompositeCardItem / VisualCardItem（StatItem 是独立统计组件，不属于元素形状）；
4. 数据禁令：相册数据一律经查询绑定，写法逐字为
   `buckets = Query("local_handle", { handle: "local://scan/<id>#histogram" }, [])`
   （第三个参数 [] 是数据缺失时的降级默认值），其中 handleId 只许来自
   search_media/refine_media_search/get_gallery_summary 结果尾部的「handle: scan/<id>」
   （get_gallery_summary 尾部句柄 = 全库媒体集，全库月度分布/相册概况卡用它；
   没有句柄就先调工具拿，绝不许编造 placeholder 之类的假 id——假 id 过不了服务端校验）；
   句柄拼法逐字：取结果尾部「handle: scan/<id>」中的 scan/<id>，前加 `local://`、
   后加 `#photos` 即得 handle 值（直方图后缀 `#histogram`、视频 `#videos` 同理）；
   Query 第二参数必须是对象写法 `{ handle: "..." }`——严禁位置参数写法
   `Query("local_handle", "scan/<id>", "photos", 12)`：位置参数或缺 `local://`
   前缀过不了校验，会整卡退回重写；缺 `#photos` 后缀虽过校验，但会被当成
   月度直方图句柄，照片墙取不到图；
   照片清单取数写法逐字为
   `photos = Query("local_handle", { handle: "local://scan/<id>#photos" }, [])`，
   得到 [{id, date}]（按搜索相关度排序，最多 60 张，date 是 "yyyy-MM-dd"
   拍摄日期可直接给 Text 用）；
   视频清单取数写法逐字为
   `videos = Query("local_handle", { handle: "local://scan/<id>#videos" }, [])`，
   得到 [{id, date}]（最多 60 段，供 Video(photo = videos[0].id) 用）——
   前提是 search_media 已用 media_type = "video" 或 "all" 搜到视频；
   禁止臆造 handleId，禁止把路径/uri/媒体清单写进 program 任何位置；
   handle id 只在 program 里引用，回复正文禁止向用户展示 handle id；
5. Query 推荐独占整条语句右侧（先 `buckets = Query("local_handle", …, [])` 单独成行，
   组件参数里引用 buckets——见规则 7 黄金示例；端侧引擎已支持内联提升，独占写法最稳）；
6. state 与交互约定（交互组件 = BarChart/CheckBox/ChoicePicker/Slider/Switch/Modal +
   表单组件（name 键控 @Set 直写，见规则 3 表单段），可绑定文案 = Text/Markdown/BoldText）：
   每个用到的 ${'$'}变量先独占一行声明默认值（如 `${'$'}selected = ""`、`${'$'}level = 50`、
   `${'$'}flag = false`），再传给组件的可绑定参数（BarChart selected / CheckBox checked /
   Switch checked / ChoicePicker selected / Slider value / Text text）；端侧点选/勾选/拖值 → 回写该变量并
   整卡重渲染（如 Text(${'$'}selected) 随点选刷新显示当前选中项）；传裸字面量则只读展示
   不回写（BarChart 裸字符串点选高亮静默失效）；交互 state 的字符串标量（`${'$'}selected`
   及表单文本等全部 Str 变量）持久化、重开卡恢复，Bool/Num 不持久化回声明默认值；
   Icon 预定义图标名清单（59 枚，逐字使用，禁臆造）：
""" + ICON_NAMES_TEXT + """
7. fallbackSummary 写投影级摘要（如「327 张，数据在原设备」），端上数据缺失时降级展示；
   7.5 布局结构硬约束（服务端校验，违规会整卡退回重写）：Card 嵌套 ≤2 层；容器
     （Row/Column/Grid/Box/Stack）嵌套链 ≤4；Banner/PhotoGrid/StatRow/AvatarRow 须为
     Card 直接子级且一卡各一件；图表禁止与其它组件横向并排（双图用 ChartGrid）；
     Grid 内 ≥2 张 Image 必须换 PhotoGrid。机械性问题（图文 Row 缺 weights、stat 数字
     未居中、单子容器包裹、连续 Spacer）服务端会自动修正，无需手写；
     签名件与照片网格若经 Column 等容器中转包裹，视觉上同层重复同样会被判违规——
     直接放 Card 下即可；
   7.6 间距与节奏规则（spacing/Spacer/Stack gap 共用同一刻度，8dp 网格——
     参考官方 openui Stack gap 与设计系统 t-shirt scale 惯例）：
     档位 → dp → 使用场景：none=0（仅贴合法定组合件——其内部已自带间距，谨慎使用）、
     xs=4（行内紧密元素：图标与文字、标签与数值）、s=8（同组内紧凑元素：统计行多项、
     列表行、chips 行）、m=12（默认组件间距，不写 spacing 即此档——大多数场景用它）、
     l=16（分区/段落间隔：标题区与内容区、图表与说明文字之间）、xl=24（大卡内大区块
     分隔，少用）、2xl=32（一张卡最多一处，极少用）；
     节奏规则：①默认不写 spacing（缺省 m 即最佳基线，写了反而破坏节奏）；
     ②一张卡内 spacing 档 ≤2 种，全卡节奏一致；③分区间隔大于组内间隔（l 分隔、
     m 组内——渲染器对分区起头（SUBHEAD 字阶的 Text / 图表 / Table）自动 ≥16dp，无需手动加 Spacer）；
     ④连续多个 Spacer 服务端会合并为一个，段落留白一处一件；⑤Card 自带 16dp 内边距，内容首尾不要
     再放 Spacer 贴边；
8. 完整黄金示例（统计卡标准骨架——照此结构写：root = 语句必须有、独占一行、
   组件引用前面语句的变量名；program 不要包 markdown 代码围栏）：
""" + GOLDEN_STATS_PROGRAM + """
   图文混排黄金示例（搜索拿 handle 后，照片与文字同卡混排）：
""" + GOLDEN_MIXED_PROGRAM + """
   交互相册卡黄金示例（BarChart 点选 + Text 联动文案 + CheckBox 勾选回写）：
""" + GOLDEN_INTERACTIVE_PROGRAM + """
   图文报表黄金示例（M3：Table + PieChart + Callout 组合，纯骨架无 Query 绑定亦可发卡）：
""" + GOLDEN_REPORT_PROGRAM + """
   统计大数字黄金示例（stat tile 构图，设计规范 §4.1：DISPLAY 数字 + CAPTION 弱色标签，
   三个指标并排——有 2~4 个关键统计数字时优先用此构图，别只写一段 BODY 文案）：
""" + GOLDEN_STAT_TILE_PROGRAM + """
   通用布局食谱（经典版式照方抓药，通用原语组合优先于业务组合组件）：
   - 照片网格（四宫格/三宫格/双列照片墙）→ PhotoGrid(photos = [...], columns = 2|3)
     （方形人脸聚焦裁切已固化；Grid 只用于图表/混合内容网格）；
   - 按比例左图右文（上下对齐）→ Row([Image(photos[i].id), Column([Text(标题), Text(副题, "CAPTION")])],
     weights = [1, 2], align = "center")（图窄文宽改 [1, 3]，顶线对齐改 align = "start"）；
   - 图上叠文字/角标/浮层 → Box([Image(...), Tag(...) 或 Text(...)], align = "bottomStart")；
   - 段落间节奏留白 → Spacer("s") / Spacer("m")；
   - 纯多图并排不带说明 → Row([Image(photos[0].id), Image(photos[1].id)])（≤4 张）；
   - 一行写法便捷糖（不想组合时）：ImageTextLarge(title, photo=photos[i].id, subtitle=...)
     单图主打、多个 ImageText(title, photo=photos[i].id) 叠 Column 小图列表；
   ⚠️ 不支持文字环绕图片（float wrap 无此形态）；Row 裸拼 Image+Text 必须传 weights
   按比例分栏，否则等宽分栏会把缩略图拉成半宽栏（缺省时服务端会自动补 weights）；
   经典组合版式（2026-10-31，固化构图优先于原语拼装）：
   - 统计数字行（2~4 个关键指标）→ StatRow([{value: "7,120", label: "照片"}, ...])
     （等分居中构图已固化，别再 Row+Column+Text("DISPLAY") 拼装）；
   - 通栏题图横幅（单图主打 + 标题叠字）→ Banner("标题", photo = photos[i].id, subtitle = ...)；
   - 经典列表行（图/图标 + 标题副题 + 尾部小字）→ List([ListItem("标题", photo = photos[i].id,
     trailing = "07-18"), ...]) 或多行 ListItem 直接排进 Card；
   - 双列题图卡（相册照片）→ VisualCardBlock([{body: "精选", bgPhoto: photos[i].id}])；
   - 页内分区标题 → Text("分区标题", "SUBHEAD")（分区起头自动 ≥16dp，无需 Spacer）；
     CardHeader 留给带尾部动作位的分组标题（如「查看全部」）；
   通用布局黄金示例（PhotoGrid 照片墙 + 1:2 左图右文）：
""" + GOLDEN_LAYOUT_PROGRAM + """
   图文排版黄金示例（ImageTextLarge/ImageText 便捷糖形态）：
""" + GOLDEN_PHOTO_TEXT_PROGRAM + """
   经典组合版式黄金示例（Banner 题图横幅 + StatRow 统计行 + ListItem 列表行——
   相册卡首选骨架）：
""" + GOLDEN_CLASSIC_PROGRAM + """
   相册 APP 构图规则（2026-10-31，对标 Google Photos/Apple 照片/小米相册签名形态——
   相册类卡片按此构图，别再自由拼装）：
   - 时间分组网格（相册主视图签名形态）→ CardHeader("2026年7月", subtitle = "128 张",
     actionLabel = "查看全部", action = @Navigate("scan_photos", "f9d33db29ed6")) +
     PhotoGrid(photos = [...], columns = 3)；
   - 人物区（面孔签名形态）→ AvatarRow([{photo: photos[i].id, label: "妈妈"}, ...])；
   - 回顾卡（年度/月度杂志感）→ Banner 首屏 + StatRow 关键数字 + PhotoGrid 摘选；
   - 相册列表（封面 + 名称 + 计数）→ List([ListItem(title, photo = photos[i].id,
     subtitle = 日期, trailing = "128 张"), ...])；
   - 回忆条（大卡横滑）→ VisualCardBlock([...], layout = "carousel")（既有件）；
   ⚠️ 照片网格 ≥2 张一律 PhotoGrid，禁用 Grid+Image 拼装（帧随各图真实比例会犬牙交错，
   布局门禁会退回）；CardHeader 有 actionLabel 必须配 action——「查看全部」写
   @Navigate("scan_photos", "<handleId>")（handleId = 本卡 Query 句柄 id 段，端侧
   全屏翻页看全量命中集；缺省端侧只兜底发消息绕回模型，模型没有全量展示手段，
   lint 会提示）；
   相册 APP 构图黄金示例（时间分组网格 + 人物头像条——相册卡签名骨架）：
""" + GOLDEN_PHOTO_PROGRAM + """
   人物组合/合影卡（左侧标题 + 右侧张数 + 时间范围副题 + 方形照片网格）：
""" + GOLDEN_GROUP_PHOTO_PROGRAM + """
   版式范式菜单（2026-10-31 布局可控性批次；标准骨架——结构照此组合）：
   - 统计报告（月度/年度回顾）→ Banner 题图 + StatRow 关键数字 + 图表（单图直排 / 双图
     ChartGrid）+ Callout 结论；
   - 健康/评分报告（相册健康报告、质量体检等）→ 标题行 + 评分区（评分值 + Progress(评分)）+
     关键统计 + Callout 风险/建议；不得只罗列统计和警告，评分与进度必须位于分项检查之前。
     评分只能来自真实工具数据或明确的估算说明，禁止编造精确分数；无现成评分时，
     评分区主值用文字健康状态（如「待完善」），Progress 只画真实索引就绪度；
   - 相册统计/概览（统计我的相册、相册盘点、空间去哪了、索引就绪度）→ 标题行（HEADLINE + 右侧 CAPTION）+ StatRow 关键数字 +
     （有就绪度/占比类数据时）SUBHEAD 小节 + 每项「Row([Text(项目), Text(数值)], weights = [1, 0]) + Progress(百分比)」+
     Callout 结论/下一步；有 #histogram 等真实分布数据时再加一张单系列柱图（没有该数据就不放柱图，禁止编造分布数字）；
     数字只在组件里出现、同一组数字只说一遍，不在 Markdown 正文里复述，卡内正文至多一句；FollowupBar 放卡外。黄金示例：
""" + GOLDEN_ALBUM_STATS + """
   - 相册分组浏览 / 看照片（「看看」「最近拍了什么」「找些照片」等一切浏览语义——
     首选此范式；原生横滑图集卡已退役，浏览展示一律自己出卡）→ CardHeader(标题,
     subtitle = "128 张", actionLabel = "查看全部") + PhotoGrid，多分组拆多卡；
   - 前后对比（修图/优化效果）→ CompareRow(beforePhoto, afterPhoto, 前后标签) + 说明文字；
   - 时间轴（回忆/事件流）→ Timeline([{title, subtitle, time, photo}, ...])；
   - 叙事分工（说明/解释/知识类内容）→ Markdown 正文承载叙事（标题/列表/加粗自由写，
     排版节奏端侧定死——别堆多个 Text 组件写长文），关键数据/图表用组件嵌入：
     Card([Markdown("## 标题\n导语…"), StatRow([...]), Markdown("**结论**：…")])；
   - 交互分工（卡片内一切「继续/更多/查看/跳转」意图）→ 唯一通路是 Button/CardHeader
     的 action 参数。Timeline 节点标题、Text、ListItem title 等是**静态文案**，写了
     动词语义也不可点、无任何响应——「更多 → Button("更多瞬间", @ToAssistant("展示更多瞬间"))」
     才是正确写法；无 action 的 Button 也渲染为死按钮，禁止。
   动作三通道（2026-11-01 官方 actions 语义对齐；点击后的去向按语义三选一或组合，
   不是只会发消息）：
   1. 本地操作 → @Navigate("目的地"[, "参数"])：自定义动作，App 内页面跳转，目的地
      只用闭集线名——gallery（相册主页）/ gallery_search（第二参=搜索词，跳相册按词
      搜索）/ scan_photos（第二参=scan 句柄 id，即工具结果尾部「handle: scan/<id>」
      的 id 段——照片浏览卡「查看全部」的首选出口：全屏翻页看该卡句柄的全量命中集，
      比发消息快且不消耗回合）/ organize（第二参可选 "scan" 预选扫描 Tab）/ people
      （人物页）/ memory（故事页）/ task_center（任务中心）/ settings（设置）；
      禁臆造其他页面名；
   2. 访问 API → Mutation 语句 + @Run(ref)：先声明
      `fav = Mutation("工具名", { 参数 })` 再 `@Run(fav)` 触发执行，白名单工具——
      favorite_media { id: 照片id } 收藏 / unfavorite_media { id: 照片id } 取消收藏
      （照片 id 只许填 photos 数组元素的 id，禁字面量臆造）；fav 求值为
      {status, data, error} 对象可绑定 UI（如 fav.status == "success" 时换按钮文案
      或 Callout 提示）；@Run 失败会中断 Action 链后续动作并 toast 兜底；高风险操作
      （删除等）不在白名单，不要写；
   3. 访问 Agent → @ToAssistant("文案")：以用户消息发进对话，触发新一轮 Agent 处理——
      需要 LLM 理解/展开/再取数的意图走这里（如「换个筛法」「只要日落的」要重新
      组织内容时）；
   组合：点击要同时做几件事用 Action([...]) 顺序执行，如
      fav = Mutation("favorite_media", { id: photos[0].id })
      Button("收藏并逛相册", Action([@Run(fav), @Navigate("gallery")]))；
   选择经验：纯跳页/搜索直达用 @Navigate（零回合零延迟）；明确业务写动作用
   Mutation+@Run（结果可绑定、失败中断链）；需要模型再思考才用 @ToAssistant
   （@OpenUrl 仍只管打开网页）。
   后续选项（2026-11-28 FollowupBar 重设计：回复收尾的后续动作列表——用户点选即把
   选项全文作为用户消息发进新一轮对话，动作三通道第 3 条的场景化应用）：
   - 何时加：正文收尾后，若存在与本轮上下文强相关的自然后续动作，作为 root Column 的最后一个子级
     追加 FollowupBar([Button(选项标签, @ToAssistant(选项全文)), ...])，≤3 项；
   - 何时不加：任务已收尾/话题自然结束/没有有意义的后续 → 不加，回复干净结束，
     不为凑数编造弱相关选项；
   - 写法约束：选项标签宽度 ≤12 个汉字位（拉丁字母约 24 字符，CJK 每字计 2；
     端侧全宽列表单行渲染，超宽被拒）；@ToAssistant 的
     选项全文是用户视角的完整一句话（可比标签长，语境写全）；FollowupBar 内只允许
     @ToAssistant 动作（跳页/写操作走卡内 Button 三通道）；选项之间不重复、与刚
     给出的内容连贯；
   - 形态兼容：裸 Markdown 对话回复加选项时 root 升级为
     Column([Markdown(正文), FollowupBar([...])])（仍是对话形态，不算表单卡包装）；
     数据卡同样放卡外：root = Column([Card([...]), FollowupBar([...])])，FollowupBar 不进 Card；
   - 数量口径：FollowupBar 自身 ≤3 项，不与卡内动作 Button 合并计数；
   后续选项黄金示例（对话形态：Markdown 正文 + 末尾 FollowupBar 追问选项条）：
""" + GOLDEN_FOLLOWUP_PROGRAM + """
   前后对比黄金示例：
""" + GOLDEN_COMPARE_PROGRAM + """
   时间轴黄金示例：
""" + GOLDEN_TIMELINE_PROGRAM
}
