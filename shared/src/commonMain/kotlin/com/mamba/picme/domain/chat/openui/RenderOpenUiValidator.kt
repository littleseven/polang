package com.mamba.picme.domain.chat.openui

/**
 * OpenUI 程序负载校验器——把「LLM 写错 OpenUI 线格式」从端侧静默降级提前为
 * 服务端同轮纠错。
 *
 * 消费点（GenUI 唯一化后收编为终结链路，同源规则零漂移）：
 * 1. ProgramGuard 策略层纠正回环（server 侧，[validateProgramToError]：先 normalize 再
 *    结构校验 + 布局门禁，非法 → correctInvalidProgram 节点携带错误清单回环）；
 * 2. OpenUiTurnNative.ensureValidProgram 终结落流前兜底校验（server 侧薄壳 →
 *    shared OpenUiTurnNativeContract）。
 *
 * 结构级轻量校验（OpenUI 白名单资产真引用 shared——分层 runtime M1.5 起
 * `OpenUiLibrary.componentNames`/`iconNames` 与 `OpenUiContract` 常量为唯一出处，
 * 原字面量副本已收口）：
 * 不跑完整 parser，只做正则级——root 入口存在性 / 组件名白名单 /
 * Query local_handle 形态 / program 长度上限
 * （对齐 render_html 128_000 先例）+ 隐私投影禁令（媒体路径禁入 program）+
 * Image 图片来源校验（photo/src 二缺一）+ 图片地址键 https 限（src/bgImageSrc/image，
 * [PRIVACY] 同 A2UI Image.url 口径）。规则与 shared
 * `OpenUiContract`/`OpenUiLibrary` 同源。
 * （2026-10-24 起不再禁内联 Query：端侧引擎已支持内联提升（fix/a2ui 0e5856b10），
 * 原「内联判 inline-reserved 静默丢弃」根因已根治，服务端不再误杀合法负载。）
 *
 * 近似边界：扫描前剥离字符串字面量与行注释防文案误伤；剥离后仍非完整语法分析，
 * 漏判（放行坏负载）由端侧 engine 降级兜底，误判（错杀好负载）优先避免。
 */
object RenderOpenUiValidator {

    /** program 长度上限（对齐 render_html 128_000 字符先例）。 */
    const val MAX_PROGRAM_LENGTH = 128_000

    /**
     * 组件白名单（生成引导面）——真引用 shared `OpenUiLibrary.componentNames`
     * （分层 runtime M1.5，原 103 项字面量副本已收口；逐项治理史见 shared 侧
     * `OpenUiLibrary` KDoc 与 `OpenUiLibraryM2Test`）。
     * 元素形状组件（TabItem/Series/Slice/… 仅作父组件数组元素的对象形状）同收白名单，
     * 独立出现的位置约束由端侧 schema/渲染层兜底（半信任口径：白名单 + 明显结构错误，
     * 不做 per-component prop schema 校验；ListItem 2026-10-31 起例外——经典 ListTile
     * 实渲染化，独立/列表内皆可）。
     * public（U1 上提：server 经 typealias 跨模块消费）；测试钉住派生关系。
     */
    val ALLOWED_COMPONENTS: Set<String> = OpenUiLibrary.componentNames

    /**
     * Icon.name 预定义图标名白名单（M2，禁 svgPath 同口径）——真引用 [OpenUiLibrary.iconNames]
     * （分层 runtime M1.5，原三处字面量副本已收口：
     * 本清单 ↔ shared ENUM 域 ↔ `OpenUiPromptAssets.ICON_NAMES_TEXT`）。
     * public（U1 上提：server 测试跨模块钉住派生关系）。
     */
    val ICON_NAMES: Set<String> = OpenUiLibrary.iconNames.toSet()

    /** 组件外允许的大写调用：Query（宿主取数语句）/ Mutation（写工具语句，@Run 执行，
     *  2026-11-01 官方对齐）/ Action（官方多动作包装语法）。 */
    private val ALLOWED_CALLS = ALLOWED_COMPONENTS + listOf(
        OpenUiContract.CALL_QUERY,
        OpenUiContract.CALL_MUTATION,
        OpenUiContract.Actions.WRAPPER,
    )

    // 字符串字面量一律走 OpenUiStringScan 字符级扫描（2026-11-04 SOE 修复：
    // "([^"\\]|\\.)*" 交替-星号正则的 GroupCurly 对每个字符递归一层栈帧，
    // 512KB 栈实测 2288 字符字面量即 StackOverflowError——turn-native 线
    // Html("…") 内嵌整页 HTML 必崩）；此处正则只定位到开引号，字面量本体
    // 由 OpenUiStringScan.literalAt 扫描。
    private val LINE_COMMENT = Regex("""//[^\n]*|#[^\n]*""")
    private val CALL_NAME = Regex("""(?<![@${'$'}A-Za-z0-9_])([A-Z][A-Za-z0-9]*)\s*\(""")
    private val ROOT_STATEMENT = Regex("""(?m)^\s*root\s*=""")
    private val CARD_CALL = Regex("""(?<![@${'$'}A-Za-z0-9_])Card\s*\(""")
    private val QUERY_CALL = Regex("""(?<![@${'$'}A-Za-z0-9_])Query\s*\(\s*"""")

    /** Image 调用实参抽取（2026-10-25 官方对齐：photo 降可选 + src https 公网图）。
     *  实参全是标量无嵌套调用，`[^()]*` 足够；剥离字符串会丢 src 判定信息，扫原文
     *  （同 QUERY_CALL/ICON_CALL 口径——Markdown 文案内写 Image(…) 字样会被一并分析，
     *  属已记录的近似边界，漏判/误判优先保放行好负载）。 */
    private val IMAGE_CALL_ARGS = Regex("""(?<![@${'$'}A-Za-z0-9_])Image\s*\(([^()]*)\)""")

    /** Video 调用实参抽取（2026-11-04 视频组件批次，同 [IMAGE_CALL_ARGS] 口径：实参全是
     *  标量无嵌套调用，`[^()]*` 足够）。 */
    private val VIDEO_CALL_ARGS = Regex("""(?<![@${'$'}A-Za-z0-9_])Video\s*\(([^()]*)\)""")

    /** 图片地址键字符串字面量抽取（命名 `src = "…"` 与对象字段 `{src: "…"}` 两种形态；
     *  全组件生效——键名闭集 src / bgImageSrc（VisualCardBlock）/ image（ListBlock 缩略图）
     *  三种，词边界防误伤 images/imageSize 等近名键）。分组 1 = 键名，分组 2 = 地址。 */
    private val SRC_STRING =
        Regex("""(?<![A-Za-z0-9_])(bgImageSrc|src|image)\s*[:=]\s*"""")

    private val NAMED_ARG = Regex("""^[A-Za-z_][A-Za-z0-9_]*\s*=""")
    /** photo 类键（2026-10-31 扩 bgPhoto + 对象字段冒号形态：VisualCardBlock items 的
     *  `{bgPhoto: …}` 对象字面量字段同样产生位图，计入单卡图片上限；命名实参 `photo =`
     *  与对象字段 `photo:`/`bgPhoto:` 两种写法同规）。 */
    private val NAMED_PHOTO = Regex("""(?<![A-Za-z0-9_])(bgPhoto|photo)\s*[:=]""")
    private val NAMED_SRC = Regex("""(?<![A-Za-z0-9_])src\s*=""")

    /** photos 数组起始（2026-10-31 PhotoGrid 位图计数）：`photos = […]` / `{photos: […]}`。
     *  元素含嵌套下标括号（photos[0].id），正则 [^\]]* 会在首个 ] 截断，故只定位起始、
     *  元素计数走 [countPhotosArrayBitmaps] 括号配对扫描。`photos = Query(…)` 取数语句
     *  等号后是 Query 非 [，天然不匹配。 */
    private val PHOTOS_ARRAY_START = Regex("""(?<![A-Za-z0-9_])photos\s*[:=]\s*\[""")

    /** PhotoGrid photos 数组元素计数（每个元素 = 一张位图，计入单卡图片上限）：
     *  括号配对扫描数组区间，按顶层逗号分隔数元素（空数组 = 0）。 */
    private fun countPhotosArrayBitmaps(program: String): Int {
        var total = 0
        PHOTOS_ARRAY_START.findAll(program).forEach { match ->
            var depth = 1
            var index = match.range.last + 1
            var elements = 0
            var cellHasContent = false
            while (index < program.length && depth > 0) {
                when (program[index]) {
                    '[', '(' -> depth++
                    ']', ')' -> depth--
                    ',' -> if (depth == 1) {
                        if (cellHasContent) elements++
                        cellHasContent = false
                    }
                    else -> if (depth == 1 && !program[index].isWhitespace()) cellHasContent = true
                }
                index++
            }
            if (cellHasContent) elements++
            total += elements
        }
        return total
    }

    /** Image 实参分析时字符串字面量的占位符（与剥离替换同形，便于按占位符定位位置参数）。 */
    private const val STR_PLACEHOLDER = "\"\""

    /** Icon 首参字符串字面量抽取（M2 Icon name 白名单校验；须在字符串剥离前扫原文，
     *  同 QUERY_CALL 口径）。非字符串首参（如 $绑定）不匹配，由端侧 schema 兜底。 */
    private val ICON_CALL = Regex("""(?<![@${'$'}A-Za-z0-9_])Icon\s*\(\s*"([^"\\]*)"""")
    private val LOCAL_HANDLE_REF = Regex("""local://[^\s"}\],)]*""")

    /** fragment 闭集白名单（2026-10-24 review 🟡4）：typo（如 #photo）在服务端同轮纠错，
     *  不放行到端侧整卡降级。fragment 词表真引用 shared `OpenUiContract.FRAGMENT_*`
     * （分层 runtime M1.5；新增 fragment 只改 shared 常量 + OpenUiCardHost 端侧解析）。
     *  2026-11-04 +videos（Video 组件取数）。 */
    /** fragment 词表（顺序钉住 = 历史正则逐字节等价：histogram|photos|videos）。 */
    private val LOCAL_HANDLE_FRAGMENTS = listOf(
        OpenUiContract.FRAGMENT_HISTOGRAM,
        OpenUiContract.FRAGMENT_PHOTOS,
        OpenUiContract.FRAGMENT_VIDEOS,
    )

    /** handleId 收紧为 12 位小写 hex（2026-11-13 placeholder 假句柄事故修复）：端侧
     *  `LocalHandleStore`（随机 12-hex）与 iOS `IosLocalHandleStore`（UUID 前 12 位 hex）
     *  的生成格式闭集——宽口径 `[0-9A-Za-z]+` 放行过 "placeholder" 臆造句柄，端侧
     *  payloadOf 恒 null 整卡降级「卡片数据不可用」；收紧后服务端同轮纠正回环拦截。 */
    private val LOCAL_HANDLE_FORM =
        Regex("""local://scan/[0-9a-f]{12}(#(${LOCAL_HANDLE_FRAGMENTS.joinToString("|")}))?""")

    /** 本地媒体/路径禁令（2026-11-13 +media://：云端 LLM 拿不到真实媒体 id（隐私投影
     *  只回计数+句柄），Html 逃生舱里拼 media:// 必为臆造 id——端侧开流失败即「内嵌
     *  H5 相册空内容/id 找不到」事故形态；相册照片只能走句柄投影 PhotoGrid/Image(photo=…)）。 */
    private val MEDIA_PATH = Regex("""media://|content://|file://|/storage/""")

    /** QUOTED_ACTION 词表（顺序钉住 = 历史正则逐字节等价）：官方可 dispatch 动作
     *  （`OpenUiContract.Actions`，OPEN_PHOTO 为宿主合成不入 program 故不在列）
     *  + library 自定义动作名 + WRAPPER。 */
    private val QUOTED_ACTION_WORDS = listOf(
        OpenUiContract.Actions.OPEN_URL,
        OpenUiContract.Actions.SET,
        OpenUiContract.Actions.RESET,
        OpenUiContract.Actions.TO_ASSISTANT,
        OpenUiContract.Actions.RUN,
    ) + OpenUiLibrary.customActions.map { action -> action.name } +
        OpenUiContract.Actions.WRAPPER

    /** 动作表达式被包成字符串（2026-10-24 真机事故：LLM 写 "@OpenUrl(...)" 致端侧
     *  ACTION 校验 type-mismatch、按钮静默惰性）——须在字符串剥离前扫原文。
     *  词表真引用 shared `OpenUiContract.Actions` + `OpenUiLibrary.customActions`
     * （分层 runtime M1.5，原字面量副本已收口）。 */
    private val QUOTED_ACTION =
        Regex(""""@(${QUOTED_ACTION_WORDS.joinToString("|")})\s*\(""")

    /** @OpenUrl 字符串字面量首参抽取（2026-11-01 review Y5：与 Image src 的 https 硬校验
     *  同族——外链动作此前零闸，`@OpenUrl("file://…")` 等非法 scheme 直达端侧）。
     *  须在字符串剥离前扫原文（同 QUOTED_ACTION 口径）；表达式形态（@OpenUrl($url)）
     *  不可静态判定，端侧 dispatch 有 scheme 闸兜底。
     *  近似边界（同 IMAGE_CALL_ARGS 既有口径）：Markdown 文案/单引号串内写 @OpenUrl("…")
     *  字样会被一并分析——单引号串剥离阶段不识别，文案里的非 https 示例会以违规误伤，
     *  漏判/误判优先保放行好负载。 */
    private val OPEN_URL_LITERAL = Regex("""(?<![A-Za-z0-9_"])@OpenUrl\s*\(\s*"""")

    /** 单卡图片总数上限（2026-10-24 review 🟡3 OOM 护栏；2026-10-25 口径从 Image 调用数
     *  扩为整卡位图总数——Image 调用 + ImageGallery images / ImageBlock / ImageText /
     *  VisualCardBlock bgImageSrc / ListBlock image 等一切 src 类图片地址合计）：全宽图
     *  每张约 3.5MB 位图，整卡同屏组合存活，60 张投影上限是 token 保护而非内存保护——
     *  超过即同轮纠错。 */
    const val MAX_IMAGE_COMPONENTS = 12

    /** 单卡视频组件上限（2026-11-04）：ExoPlayer 实例远比位图重，独立限额，
     *  不计入 [MAX_IMAGE_COMPONENTS] 位图口径（Video 的 photo 投影不产生位图）。 */
    const val MAX_VIDEO_COMPONENTS = 4

    /** 构图软警告阈值（2026-10-25，设计规范 §1.1/§4.1）：与工具描述规则同源。 */
    const val MAX_DISPLAY_TEXTS = 4
    const val MAX_BUTTONS = 3

    /** DISPLAY role Text 计数：组件树递归（Text 节点 span 内含 `"DISPLAY"` 字面量）——
     *  替代旧交替-星号正则扫描（2026-11-04 SOE 修复：Text 长文案触发 GroupCurly
     *  逐字符递归爆栈；顺带根治旧漏判——首参含括号表达式 `Text(String($x), "DISPLAY")`
     *  现正确计数，注释内死代码不再误伤）。残缺程序 parse 失败 → 0：lint 软警告
     *  宁可漏报，残缺程序由硬校验先行拦截。 */
    private fun countDisplayTexts(program: String): Int {
        val roots = OpenUiCallTree.parse(program) ?: return 0
        var count = 0
        fun walk(nodes: List<OpenUiCallTree.CallNode>) {
            nodes.forEach { node ->
                if (node.name == "Text" &&
                    program.substring(node.spanStart, node.spanEnd).contains("\"DISPLAY\"")
                ) {
                    count++
                }
                walk(node.children)
            }
        }
        walk(roots)
        return count
    }

    private val BUTTON_CALL = Regex("""(?<![@${'$'}A-Za-z0-9_])Button\s*\(""")

    /** FollowupBar 追问选项条上限（2026-11-28 追问选项重设计，spec §3.1）：项数 ≤3（追问是
     *  轻引导不是菜单）；选项标签显示宽度 ≤12 个汉字位（全宽列表单行显示，超宽端侧 ellipsis
     *  ——prompt 层引导短标签，超宽在服务端同轮纠正）。与「一卡 Button ≤3」lint 口径解耦，
     *  自校验。 */
    private const val MAX_FOLLOWUP_ITEMS = 3

    /** 选项标签显示宽度上限，单位 = 半个汉字位（[labelWidth]）：24 = 12 个汉字位，等价于 spec
     *  「标签 ≤12 字」的宽度语义。按宽度而非字符数：ReplyLanguage 强制 EN/ES/FR 用户标签写
     *  本地语言，拉丁字母按字数计会把 "Pick best shots"（15 字符）这类正常标签硬拒 →
     *  纠正回环 → 整条回复可能降级裸文本（2026-11-28 终审）。 */
    private const val MAX_FOLLOWUP_LABEL_WIDTH = 24

    /** 宽字符码点区段（East Asian Wide/Fullwidth 主干 + Emoji 主块）：每个计 2 个宽度单位；
     *  区段外的码点（拉丁字母、数字、零散窄符号如 ✓）计 1。近似表——覆盖标签的常见字符集，
     *  不追求与平台字体度量逐字一致。 */
    private val WIDE_CODE_POINTS: List<IntRange> = listOf(
        0x1100..0x115F, // 谚文字母
        0x2E80..0x303E, // CJK 部首补充/康熙部首/CJK 符号与标点
        0x3041..0x33FF, // 平假名/片假名/注音/谚文兼容字母/CJK 笔画/封装 CJK/兼容用
        0x3400..0x4DBF, // CJK 统一表意扩展 A
        0x4E00..0x9FFF, // CJK 统一表意
        0xA000..0xA4CF, // 彝文
        0xAC00..0xD7A3, // 谚文音节
        0xF900..0xFAFF, // CJK 兼容表意
        0xFE10..0xFE19, // 竖排形式
        0xFE30..0xFE4F, // CJK 兼容形式
        0xFF00..0xFF60, // 全角形式（ASCII/标点）
        0xFFE0..0xFFE6, // 全角符号
        0x1F300..0x1F64F, // Emoji：符号与象形/表情
        0x1F680..0x1F6FF, // Emoji：交通/符号
        0x1F900..0x1F9FF, // Emoji：补充符号
        0x1FA70..0x1FAFF, // Emoji：扩展 A
        0x20000..0x3FFFF, // CJK 统一表意扩展 B 及以后
    )

    /** 标签显示宽度（单位 = 半个汉字位）：[WIDE_CODE_POINTS] 内码点计 2，其余计 1；代理对按
     *  单个码点计（不按 UTF-16 code unit 双算，commonMain 无 Character.codePointAt 故手工合并）。 */
    private fun labelWidth(text: String): Int {
        var width = 0
        var index = 0
        while (index < text.length) {
            val first = text[index]
            val codePoint = if (
                first in '\uD800'..'\uDBFF' && index + 1 < text.length &&
                text[index + 1] in '\uDC00'..'\uDFFF'
            ) {
                index++
                0x10000 + ((first - '\uD800') shl 10) + (text[index] - '\uDC00')
            } else {
                first.code
            }
            index++
            width += if (WIDE_CODE_POINTS.any { range -> codePoint in range }) 2 else 1
        }
        return width
    }

    /** `@动作` 调用名（FollowupBar 区间「动作仅 @ToAssistant」白名单扫描）：须在剥离字符串
     *  字面量后的区间结构上跑——标签/选项全文里提到 @Navigate 字样不算动作。 */
    private val ACTION_TOKEN = Regex("""@([A-Z][A-Za-z0-9]*)""")

    /** Button 命名键 `label =`（FollowupBar 标签长度校验的命名实参形态，与位置参数首参同规）。 */
    private val NAMED_BUTTON_LABEL = Regex("""(?<![A-Za-z0-9_])label\s*=\s*"""") // 以 " 结尾 → range.last 即开引号

    /** [text] 内全部 FollowupBar 调用节点（调用树递归，同 [countDisplayTexts] walk 口径）。
     *  扫描失败 → 空列表：硬校验侧残缺程序由前置规则（缺 root/超长等）先行拦截；lint 侧
     *  则不移除区间、FollowupBar 内 Button 照常计入——偏误报方向的软警告，不拒卡。
     *  节点 span 是**传入文本**上的半开区间 [spanStart, spanEnd)——原文与剥离字面量后的
     *  文本长度不同，调用方须在取区间用的同一份文本上解析。 */
    private fun compareRowNodes(text: String): List<OpenUiCallTree.CallNode> {
        val roots = OpenUiCallTree.parse(text) ?: return emptyList()
        val nodes = mutableListOf<OpenUiCallTree.CallNode>()
        fun walk(list: List<OpenUiCallTree.CallNode>) {
            list.forEach { node ->
                if (node.name == "CompareRow") nodes += node
                walk(node.children)
            }
        }
        walk(roots)
        return nodes
    }

    private fun followupBarNodes(text: String): List<OpenUiCallTree.CallNode> {
        val roots = OpenUiCallTree.parse(text) ?: return emptyList()
        val nodes = mutableListOf<OpenUiCallTree.CallNode>()
        fun walk(list: List<OpenUiCallTree.CallNode>) {
            list.forEach { node ->
                if (node.name == "FollowupBar") nodes += node
                walk(node.children)
            }
        }
        walk(roots)
        return nodes
    }

    /** [node] 子树（含自身）内是否有名为 [name] 的调用：Button 的动作经 Action([...]) 包装时
     *  ToAssistant 是孙节点，按子树找而非只看直接子节点。 */
    private fun subtreeHasCall(node: OpenUiCallTree.CallNode, name: String): Boolean =
        node.name == name || node.children.any { child -> subtreeHasCall(child, name) }

    /** 从文本中移除指定区间（[spans] 为索引闭区间 IntRange，即半开区间 [first, last + 1)）：
     *  先合并重叠/相邻区间（嵌套 FollowupBar 的外层区间已含内层，不合并会连带删掉外层闭合
     *  括号之后的文本），再按起点降序删除防位移。 */
    private fun removeSpans(text: String, spans: List<IntRange>): String {
        if (spans.isEmpty()) return text
        val merged = mutableListOf<IntRange>()
        spans.sortedBy { span -> span.first }.forEach { span ->
            val last = merged.lastOrNull()
            if (last != null && span.first <= last.last + 1) {
                merged[merged.lastIndex] = last.first..maxOf(last.last, span.last)
            } else {
                merged += span
            }
        }
        val sb = StringBuilder(text)
        merged.sortedByDescending { span -> span.first }.forEach { span ->
            // commonMain 须用 deleteRange：`delete(start, end)` 是 java.lang.StringBuilder 专有 API，
            // JVM/Android 因 typealias 可解析，Kotlin/Native（iOS SharedKit）编译即 Unresolved reference
            sb.deleteRange(span.first, (span.last + 1).coerceAtMost(sb.length))
        }
        return sb.toString()
    }

    /** 调用首个位置实参为字符串字面量时取其内容（从 [argsStart] 跳空白后须是开引号）；
     *  非字面量（表达式/$绑定）→ null，由端侧 ellipsis 兜底。 */
    private fun firstStringLiteral(text: String, argsStart: Int): String? {
        var index = argsStart
        while (index < text.length && text[index].isWhitespace()) index++
        return if (index < text.length && text[index] == '"') OpenUiStringScan.literalAt(text, index)?.content else null
    }

    /** Html 调用（lint：逃生舱治理——目录组件组合优先，Html 仅目录无法表达时落，
     *  2026-11-12 组合方案吸收；观测用软警告不触发纠正回环）。 */
    private val HTML_CALL = Regex("""(?<![@${'$'}A-Za-z0-9_])Html\s*\(""")

    /** CardHeader 调用（lint：actionLabel 无 action 配对 → 引导补 @ToAssistant，2026-10-31 真机回归）。 */
    private val CARD_HEADER_CALL = Regex("""(?<![@${'$'}A-Za-z0-9_])CardHeader\s*\(""")

    /** ListItem 调用（lint 同上，2026-11-01 review Y6 扩展）。 */
    private val LIST_ITEM_CALL = Regex("""(?<![@${'$'}A-Za-z0-9_])ListItem\s*\(""")

    /** ListBlock 调用（lint 同上；items 是对象数组，字段为冒号形态 `{actionLabel: "…"}`）。 */
    private val LIST_BLOCK_CALL = Regex("""(?<![@${'$'}A-Za-z0-9_])ListBlock\s*\(""")

    /** 对象字段冒号形态的 actionLabel/action 检测（ListBlock items 元素形状）。 */
    private val OBJ_ACTION_LABEL = Regex("""(?<![A-Za-z0-9_])actionLabel\s*:""")
    private val OBJ_ACTION = Regex("""(?<![A-Za-z0-9_])action\s*:""")

    /** actionLabel 命名键检测（「查看全部」类尾部动作位在场的依据）。 */
    private val NAMED_ACTION_LABEL = Regex("""(?<![A-Za-z0-9_])actionLabel\s*=""")

    /** action 命名键检测（不含 actionLabel——`action\s*=` 在 actionLabel 处因后跟 L 不命中）。 */
    private val NAMED_ACTION = Regex("""(?<![A-Za-z0-9_])action\s*=""")

    /**
     * 构图软警告（2026-10-25，设计规范第一刀配套）：不拒卡、不落违规，工具体
     * Observation 附带「本卡已下发、无需重发，下次发卡改进」提示——硬校验管合法性，
     * lint 管美观下限。规则来源：
     * - DISPLAY ≤4（规范 §4.1 stat tile：一屏大数字过多 = 没有重点）；
     * - Button ≤3（规范 §1.1 行为色面积：Button 是 primary 大色块面积的主要代理
     *   分量——Tabs 选中胶囊/Slider/Switch/图表选中高亮不在 lint 面内；FollowupBar
     *   追问条区间内的 Button 同样不计入——2026-11-28 追问选项重设计：追问选项自校验
     *   ≤3 项，语义域不同于卡内动作 Button）；
     * - Html 逃生舱在场提示（2026-11-12 组合谱系治理：目录组件组合是默认路径，
     *   Html 仅目录无法表达的一次性交互/可视化才落——对齐报告 GeneratedView 模式）。
     * （2026-10-31 布局可控性批次收编：stat 居中/图文 Row weights/Grid 照片墙三条软警告
     * 退役——前两条由 OpenUiLayoutNormalizer（N4/N1）无声矫正吸收，第三条升硬为
     * OpenUiLayoutValidator R4 门禁；本函数保留 DISPLAY≤4 与 Button≤3 两条计数软建议
     * 及 CardHeader actionLabel 配对提醒。）
     */
    fun lintComposition(program: String): List<String> {
        val warnings = mutableListOf<String>()
        val displayCount = countDisplayTexts(program)
        if (displayCount > MAX_DISPLAY_TEXTS) {
            warnings += "DISPLAY 大数字 $displayCount 个超建议上限（一屏 ≤$MAX_DISPLAY_TEXTS 个，stat tile 只放最关键指标，其余改 BODY/CAPTION 或收进 Table）"
        }
        val stripped = LINE_COMMENT.replace(OpenUiStringScan.stripLiterals(program), "")
        // FollowupBar 区间内 Button 不计入一卡 Button 计数（见上 KDoc）：区间在 stripped 上解析
        // （span 锚定传入文本坐标，原文区间与剥离后文本不对齐）；节点 span 是半开区间
        // [spanStart, spanEnd)，这里转成索引闭区间 IntRange [spanStart, spanEnd - 1]
        val followupSpans = followupBarNodes(stripped).map { node -> node.spanStart until node.spanEnd }
        val buttonCount = BUTTON_CALL.findAll(removeSpans(stripped, followupSpans)).count()
        if (buttonCount > MAX_BUTTONS) {
            warnings += "Button $buttonCount 个超建议上限（一卡 primary 大色块 ≤$MAX_BUTTONS 处，行为色面积收敛；次要动作并入一个主 Button 或改 Markdown 文本链接）"
        }
        // 组合谱系治理（2026-11-12 组合方案吸收）：Declarative 目录组件是默认路径，
        // Html 是组件级 Open-Ended 逃生舱——在场即提示「确认目录无法表达」。
        // 软警告：不拒卡、不落违规、不触发纠正回环，仅工具体 Observation 观测。
        if (HTML_CALL.containsMatchIn(stripped)) {
            warnings += "Html escape-hatch used——确认目录组件无法表达（Card/图表/表单族能组合出来的布局与交互不要落 Html 沙箱；Html 仅用于目录无法表达的一次性交互/可视化，内容清洗契约不变）"
        }
        callArgSpans(stripped, CARD_HEADER_CALL).forEach { args ->
            // 2026-10-31 真机回归「查看全部点击无效」：只传 actionLabel 不传 action 时端侧
            // 虽有同文案 @ToAssistant 兜底，但显式 action 文案语境更准（兜底只有标题上下文）
            if (NAMED_ACTION_LABEL.containsMatchIn(args) && !NAMED_ACTION.containsMatchIn(args)) {
                warnings += "CardHeader 有 actionLabel 但缺 action——尾部「查看全部」类动作位请显式配 action：照片浏览卡用 @Navigate(\"scan_photos\", \"<handleId>\")（端侧全屏翻页看全量命中集，handleId = 本卡 Query 句柄 id 段），其它语义用 @ToAssistant(\"<意图>\")（缺省端侧仅兜底发消息绕回模型，语境不准且无法全量展示）"
            }
        }
        // 2026-11-01 review Y6：同病灶扩展到 ListItem（命名键 = 形态）与 ListBlock（对象字段
        // 冒号形态，按调用区间近似判定——任一 actionLabel 在场而全区间无 action 才警告）
        callArgSpans(stripped, LIST_ITEM_CALL).forEach { args ->
            if (NAMED_ACTION_LABEL.containsMatchIn(args) && !NAMED_ACTION.containsMatchIn(args)) {
                warnings += "ListItem 有 actionLabel 但缺 action——行尾动作位请显式配 action = @ToAssistant(\"<动作> <行语境>\")（以用户消息上行回话；缺省端侧仅兜底发同文案，语境不准）"
            }
        }
        callArgSpans(stripped, LIST_BLOCK_CALL).forEach { args ->
            if (OBJ_ACTION_LABEL.containsMatchIn(args) && !OBJ_ACTION.containsMatchIn(args)) {
                warnings += "ListBlock 有 actionLabel 但缺 action——行尾动作位请显式配 action: @ToAssistant(\"<动作> <行语境>\")（以用户消息上行回话；缺省端侧仅兜底发同文案，语境不准）"
            }
        }
        return warnings
    }

    /** 大写调用的实参区间扫描：从 call 正则命中处起括号配对到闭合（嵌套调用/数组
     *  一并含入）。调用方须传剥离字符串后的文本（引号内括号已抹除，配对不受干扰）。 */
    private fun callArgSpans(stripped: String, call: Regex): List<String> {
        val spans = mutableListOf<String>()
        call.findAll(stripped).forEach { match ->
            var depth = 0
            var end = -1
            for (index in match.range.last until stripped.length) {
                when (stripped[index]) {
                    '(' -> depth++
                    ')' -> {
                        depth--
                        if (depth == 0) {
                            end = index
                            break
                        }
                    }
                }
            }
            if (end > match.range.last) {
                spans += stripped.substring(match.range.last + 1, end)
            }
        }
        return spans
    }

    /** 校验并直接给回错误文本：null = 合法放行。 */
    fun validateToError(program: String, turnNative: Boolean = false): String? =
        validate(program).takeIf { violations -> violations.isNotEmpty() }
            ?.let { violations -> errorText(violations, program, turnNative) }

    /**
     * 回合原生（turn-native）校验入口（spec§3.5 ProgramGuard 消费）：先 normalize 再对
     * normalized 全文做结构校验 + 布局门禁（与 [OpenUiTurnNative.ensureValidProgram]
     * 完全同口径）。normalize-first（2026-11-01 终审修复波）：raw 结构失败但 normalize
     * 后合法的程序（分歧面 = 长度——N2 连续 Spacer 合并 / N3 裸容器解包缩文本可把超长
     * 程序收回限内；normalize 不补 root、不改组件名与字符串字面量，其余结构规则两边
     * 恒等价）不再白烧 ProgramGuard 唯一纠正机会（ProgramGuard.MAX_CORRECTIONS=1）。
     * 错误文案指引「重新输出完整程序」（响应即程序，无工具可回调）；errorText 的
     * program 回显参数仍传原始 program，便于 LLM 对照自己写出的原文。
     */
    fun validateProgramToError(program: String): String? {
        val normalized = OpenUiLayoutNormalizer.normalize(program)
        validate(normalized).takeIf { violations -> violations.isNotEmpty() }
            ?.let { violations -> return errorText(violations, program, turnNative = true) }
        val layoutViolations = OpenUiLayoutValidator.validate(normalized)
        if (layoutViolations.isNotEmpty()) {
            return OpenUiLayoutValidator.errorText(layoutViolations, program, turnNative = true)
        }
        return null
    }

    /** 校验核心：返回全部违规描述（空 = 合法）。 */
    fun validate(program: String): List<String> {
        val violations = mutableListOf<String>()
        if (program.isBlank()) {
            violations += "program 为空"
            return violations
        }
        if (program.length > MAX_PROGRAM_LENGTH) {
            violations += "program 超长（${program.length} > $MAX_PROGRAM_LENGTH 字符上限，对齐 render_html 先例）"
        }
        if (MEDIA_PATH.containsMatchIn(program)) {
            violations += "禁止把媒体路径/uri 写进 program（隐私投影契约，media:///content:///file:// 本地引用含 Html 内一律禁止——云端拿不到真实媒体 id，臆造 id 端侧必然解析失败），相册照片/视频一律走 Query(\"local_handle\", …) 句柄投影 + PhotoGrid/Image(photo = photos[i].id)/Video(photo = videos[i].id) 展示"
        }
        QUOTED_ACTION.findAll(program).forEach { match ->
            violations += "动作表达式被包成了字符串（${match.value}…）：Button 的 action 是裸动作表达式，去掉最外层那对引号——写 Button(\"查看\", @OpenUrl(\"https://…\"))，不要 Button(\"查看\", \"@OpenUrl(…)\")"
        }
        // 2026-11-01 review Y5：@OpenUrl 字面量首参限 https（与图片 src https 硬校验同族，
        // [PRIVACY] 外链零闸补齐）；表达式形态端侧 dispatch scheme 闸兜底
        OPEN_URL_LITERAL.findAll(program).forEach { match ->
            val url = OpenUiStringScan.literalAt(program, match.range.last)?.content
                ?: return@forEach
            if (!url.startsWith("https://")) {
                violations += "@OpenUrl 只接受 https:// 公网地址（实际 \"$url\"）——外链动作禁本地路径/file 协议；相册照片用 Image(photo = photos[i].id) / PhotoGrid(photos = […]) 展示，Button 外链只用于 https 公网页"
            }
        }
        // 剥离字符串字面量与行注释后再扫结构（防文案内容误伤）。
        // 顺序必须是先字符串后注释：handle 里的 local:// 含 //，先剥注释会把
        // 字符串内部截断留下奇数引号，后续字符串全局配对跨行吞掉 root 语句
        // （2026-10-24 真机事故：合法两步写法被误报「缺 root」死循环烧光 20 迭代）
        val stripped = LINE_COMMENT.replace(OpenUiStringScan.stripLiterals(program), "")

        // 1. root 入口：root = 语句存在，或存在 Card 调用兜底 entry（spec §2.2）
        if (!ROOT_STATEMENT.containsMatchIn(stripped) && !CARD_CALL.containsMatchIn(stripped)) {
            violations += "缺 root = 语句（root 是组件树入口；无 root 时兜底的首个 Card 语句也缺失）"
        }

        // 2. 组件名白名单：大写开头调用只允许 104 组件 + Query
        CALL_NAME.findAll(stripped)
            .map { match -> match.groupValues[1] }
            .toSet()
            .filter { name -> name !in ALLOWED_CALLS }
            .forEach { name ->
                violations += "组件/调用 \"$name\" 不在白名单（组件全量清单见系统提示词，另有 Query 取数、Mutation 写工具、Action 多动作包装；官方 Col 列式组件刻意不收，表格用行式 Table）"
            }

        // 2b. FollowupBar 区间校验（2026-11-28 追问选项重设计，spec §3.1，上限见
        //     MAX_FOLLOWUP_ITEMS / MAX_FOLLOWUP_LABEL_WIDTH KDoc）：项数 ≤3、子项须为 Button、
        //     每项动作须带 @ToAssistant 且区间内不出现其它动作、标签显示宽度 ≤12 汉字位。
        //     区间走调用树（字符串感知——标签文案里的 Button( 字样不误计），标签取原文首参
        //     字面量；动作白名单扫描在剥离字面量后的区间结构上做（文案里提到动作字样不算）。
        //     按项而非栏级：端侧渲染不过滤非 ToAssistant 动作，缺动作的项是死 chip——server 是
        //     唯一关卡。近似边界：项列表走语句引用
        //     （items = $followups / FollowupBar(followups)）时区间内无内联 Button，静态不可
        //     分析——不报缺动作错杀好负载，漏判由端侧 schema/渲染兜底。
        followupBarNodes(program).forEach { node ->
            val items = node.children.filter { child -> child.name == "Button" }
            if (items.size > MAX_FOLLOWUP_ITEMS) {
                violations += "FollowupBar 选项数 ${items.size} 超上限（最多 $MAX_FOLLOWUP_ITEMS 项——追问是轻引导不是菜单，精选最相关的后续）"
            }
            node.children.filter { child -> child.name != "Button" }.forEach { child ->
                violations += "FollowupBar 子项须为 Button（实际 \"${child.name}\"——追问条只消费 Button 的 label + action，其它内容放卡内正文）"
            }
            val structure = LINE_COMMENT.replace(
                OpenUiStringScan.stripLiterals(program.substring(node.spanStart, node.spanEnd)),
                "",
            )
            val actions = ACTION_TOKEN.findAll(structure).map { match -> match.groupValues[1] }.toSet()
            actions.filter { action -> action != OpenUiContract.Actions.TO_ASSISTANT }.forEach { action ->
                violations += "FollowupBar 内不允许 @$action 动作（仅 @ToAssistant——页面跳转与工具写操作走卡内 Button 三通道）"
            }
            items.forEach { item ->
                // 标签 = 首个位置参数字符串字面量（prompt 教学形态）；命名实参 `label = "…"` 同规
                val args = program.substring(item.argsStart, item.argsEnd)
                val label = firstStringLiteral(program, item.argsStart)
                    ?: NAMED_BUTTON_LABEL.findAll(args).firstOrNull()
                        ?.let { match -> OpenUiStringScan.literalAt(args, match.range.last)?.content }
                if (!subtreeHasCall(item, OpenUiContract.Actions.TO_ASSISTANT)) {
                    val which = label?.let { text -> "「$text」" } ?: ""
                    violations += "FollowupBar 选项${which}缺 @ToAssistant 动作（每个选项都必须带 @ToAssistant——追问语义固定为「点选即作为用户消息发出」，跳页/写操作请用卡内 Button）"
                }
                if (label != null) {
                    val width = labelWidth(label)
                    if (width > MAX_FOLLOWUP_LABEL_WIDTH) {
                        violations += "FollowupBar 选项标签 \"$label\" 显示宽度 $width 超上限（最多 12 个汉字位 = $MAX_FOLLOWUP_LABEL_WIDTH 宽度单位，CJK/全角/Emoji 每字计 2、拉丁字母数字计 1；全宽列表单行显示，超宽会被拒；缩短标签，完整语境写进 @ToAssistant 的选项全文）"
                    }
                }
            }
        }

        // 2c. CompareRow 双源：photo 投影对或 https src 对必须完整提供一组。
        compareRowNodes(program).forEach { node ->
            val args = program.substring(node.argsStart, node.argsEnd)
            val tokenized = OpenUiStringScan.stripLiterals(args, STR_PLACEHOLDER)
            val positional = tokenized.split(',').map { part -> part.trim() }
                .filter { part -> part.isNotEmpty() && !NAMED_ARG.containsMatchIn(part) }
            val photoPair = (args.contains("beforePhoto") && args.contains("afterPhoto")) ||
                (positional.size >= 2 && positional[0] != STR_PLACEHOLDER && positional[1] != STR_PLACEHOLDER)
            val srcPair = (args.contains("beforeSrc") && args.contains("afterSrc")) ||
                (positional.getOrNull(4) == STR_PLACEHOLDER && positional.getOrNull(5) == STR_PLACEHOLDER)
            if (!photoPair && !srcPair) {
                violations += "CompareRow 缺完整对比来源：beforePhoto/afterPhoto（相册投影 id 对）与 beforeSrc/afterSrc（https 图片对）必须完整提供一组"
            }
        }

        // 3. Query 形态：唯一宿主工具 local_handle；handle 必须是 local://scan/<id> 形态
        var hasLocalHandleQuery = false
        QUERY_CALL.findAll(program).forEach { match ->
            val tool = OpenUiStringScan.literalAt(program, match.range.last)?.content
                ?: return@forEach
            if (tool != "local_handle") {
                violations += "Query 唯一允许的宿主工具是 \"local_handle\"（实际 \"$tool\"）"
            } else {
                hasLocalHandleQuery = true
            }
        }
        LOCAL_HANDLE_REF.findAll(program).forEach { match ->
            if (!LOCAL_HANDLE_FORM.matches(match.value)) {
                violations += "handle \"${match.value}\" 必须是 local://scan/<12位hex>(#fragment) 形态（fragment 只许 #histogram/#photos/#videos 或省略）；handleId 只许来自 search_media/refine_media_search/get_gallery_summary 结果尾部「handle: scan/<id>」，禁止臆造——没有合法 handle 就先调工具拿，或改用字面量数据（图表 labels/series）"
            }
        }
        if (hasLocalHandleQuery && !program.contains("local://scan/")) {
            violations += "Query(\"local_handle\", …) 缺 handle 参数：args 对象须含 { handle: \"local://scan/<id>#histogram\" }（取照片清单用 #photos，取视频清单用 #videos）"
        }

        // 4. 图片数量上限（OOM 护栏，见 MAX_IMAGE_COMPONENTS KDoc；2026-10-25 口径扩为
        //    整卡同屏位图总数）：Image(…) 调用数 + 全部图片地址键（src/bgImageSrc/image）
        //    字面量数 + Image 调用区间外的命名 photo 键数（2026-10-30 图文组合固化：
        //    ImageText/ImageTextLarge 的 photo = 投影同样产生位图）——Image(src=…) 的
        //    src 与 Image(photo=…) 的 photo 落在 Image 调用区间内，只计一次不双计
        val imageCalls = IMAGE_CALL_ARGS.findAll(program).toList()
        val imageCallRanges = imageCalls.map { match -> match.range }
        // Video 调用区间（2026-11-04）：Video(photo=…) 的 photo 是视频投影不产生位图，
        // 须从位图计数排除；Video(src=…) 的 https 校验走规则 6/7 的视频文案分支
        val videoCallRanges = VIDEO_CALL_ARGS.findAll(program).map { match -> match.range }.toList()
        // src 类键前缀正则只定位到开引号，字面量本体字符级扫描（SOE 修复，同上）；
        // 三元组 = (键起始下标, 键名, 字面量原文)；未闭合字面量不计（与旧正则同口径）
        val srcLiterals = SRC_STRING.findAll(program).mapNotNull { match ->
            OpenUiStringScan.literalAt(program, match.range.last)
                ?.let { literal -> Triple(match.range.first, match.groupValues[1], literal.content) }
        }.toList()
        val srcOutsideImage = srcLiterals
            .count { (start, _, _) ->
                imageCallRanges.none { range -> start in range } &&
                    videoCallRanges.none { range -> start in range }
            }
        val photoOutsideImage = NAMED_PHOTO.findAll(program)
            .count { match ->
                imageCallRanges.none { range -> match.range.first in range } &&
                    videoCallRanges.none { range -> match.range.first in range }
            }
        val imageCount = imageCalls.size + srcOutsideImage + photoOutsideImage +
            countPhotosArrayBitmaps(program)
        if (imageCount > MAX_IMAGE_COMPONENTS) {
            violations += "图片 $imageCount 张超上限（单卡最多 $MAX_IMAGE_COMPONENTS 张——Image 组件与 ImageGallery/ImageBlock/ImageText 等 src 类图片地址、ImageText/ImageTextLarge 的 photo 投影及 PhotoGrid photos 数组元素合计，防整卡同屏位图 OOM；精简到最关键的几张）"
        }

        // 4b. 视频数量上限（2026-11-04，ExoPlayer 实例内存护栏，见 MAX_VIDEO_COMPONENTS）
        val videoCount = videoCallRanges.size
        if (videoCount > MAX_VIDEO_COMPONENTS) {
            violations += "视频 $videoCount 个超上限（单卡最多 $MAX_VIDEO_COMPONENTS 个 Video 组件——每个实例一个播放器，防整卡同屏播放器 OOM；精简到最关键的几段）"
        }

        // 5. Icon name 白名单（M2，正则级）：禁臆造图标名在服务端同轮纠错
        ICON_CALL.findAll(program).forEach { match ->
            val iconName = match.groupValues[1]
            if (iconName !in ICON_NAMES) {
                violations += "Icon name \"$iconName\" 不在预定义图标集（59 枚，如 photo/person/star/check/warning/settings/search 等，禁臆造，全量清单见系统提示词）"
            }
        }

        // 6. 图片地址 https 硬校验（2026-10-25 官方对齐，[PRIVACY] 同 A2UI Image.url
        //    口径）：任意组件的 src/bgImageSrc/image 键（`键 = "…"` 或 `{键: "…"}` 形态）
        //    字符串字面量都必须 https 公网地址
        srcLiterals.forEach { (start, key, url) ->
            if (!url.startsWith("https://")) {
                if (videoCallRanges.any { range -> start in range }) {
                    violations += "$key 只接受 https:// 公网视频地址（实际 \"$url\"）——相册视频走 Video(photo) 投影 id，禁本地路径/uri"
                } else {
                    violations += "$key 只接受 https:// 公网图片地址（实际 \"$url\"）——相册照片走 Image(photo) 投影 id，禁本地路径/uri"
                }
            }
        }

        // 7. Image 图片来源（photo/src 二缺一）：渲染层虽兜底丢占位，prompt 层引导
        //    LLM 必给其一——皆无在服务端同轮纠错；位置参数形态 src（第三个位置参数是
        //    字符串字面量）同样限 https
        IMAGE_CALL_ARGS.findAll(program).forEach { match ->
            val args = match.groupValues[1]
            val tokenized = OpenUiStringScan.stripLiterals(args, STR_PLACEHOLDER)
            val parts = tokenized.split(',')
                .map { part -> part.trim() }
                .filter { part -> part.isNotEmpty() }
            val positional = parts.filter { part -> !NAMED_ARG.containsMatchIn(part) }
            val hasPhoto = NAMED_PHOTO.containsMatchIn(args) ||
                (positional.isNotEmpty() && positional[0] != STR_PLACEHOLDER)
            val hasSrc = NAMED_SRC.containsMatchIn(args) ||
                positional.getOrNull(2) == STR_PLACEHOLDER
            if (!hasPhoto && !hasSrc) {
                violations += "Image 缺图片来源：photo（相册投影 id，如 photos[0].id）与 src（\"https://…\" 公网图）必须给其一"
            }
            if (positional.getOrNull(2) == STR_PLACEHOLDER) {
                // 位置序 photo, aspect, src, alt——按占位符次序定位第三个位置参数
                // 对应的字符串字面量
                var literalOrdinal = 0
                var positionalIndex = 0
                var srcLiteralOrdinal = -1
                parts.forEach { part ->
                    val isNamed = NAMED_ARG.containsMatchIn(part)
                    if (!isNamed && part == STR_PLACEHOLDER && positionalIndex == 2 && srcLiteralOrdinal < 0) {
                        srcLiteralOrdinal = literalOrdinal
                    }
                    literalOrdinal += part.split(STR_PLACEHOLDER).size - 1
                    if (!isNamed) positionalIndex++
                }
                val srcLiteral = OpenUiStringScan.literals(args)
                    .map { literal -> literal.content }
                    .getOrNull(srcLiteralOrdinal)
                if (srcLiteral != null && !srcLiteral.startsWith("https://")) {
                    violations += "Image.src 只接受 https:// 公网图片地址（实际 \"$srcLiteral\"）——相册照片走 photo 投影 id，禁本地路径/uri"
                }
            }
        }

        // 8. Video 视频来源（photo/src 二缺一，2026-11-04）：与规则 7 Image 同构——
        //    位置序同为 photo, aspect, src（位置参数 src 同样在第三位），命名 src 的
        //    https 已由规则 6 视频文案分支覆盖
        VIDEO_CALL_ARGS.findAll(program).forEach { match ->
            val args = match.groupValues[1]
            val tokenized = OpenUiStringScan.stripLiterals(args, STR_PLACEHOLDER)
            val parts = tokenized.split(',')
                .map { part -> part.trim() }
                .filter { part -> part.isNotEmpty() }
            val positional = parts.filter { part -> !NAMED_ARG.containsMatchIn(part) }
            val hasPhoto = NAMED_PHOTO.containsMatchIn(args) ||
                (positional.isNotEmpty() && positional[0] != STR_PLACEHOLDER)
            val hasSrc = NAMED_SRC.containsMatchIn(args) ||
                positional.getOrNull(2) == STR_PLACEHOLDER
            if (!hasPhoto && !hasSrc) {
                violations += "Video 缺视频来源：photo（相册投影 id，如 videos[0].id）与 src（\"https://…\" 公网视频）必须给其一"
            }
            if (positional.getOrNull(2) == STR_PLACEHOLDER) {
                var literalOrdinal = 0
                var positionalIndex = 0
                var srcLiteralOrdinal = -1
                parts.forEach { part ->
                    val isNamed = NAMED_ARG.containsMatchIn(part)
                    if (!isNamed && part == STR_PLACEHOLDER && positionalIndex == 2 && srcLiteralOrdinal < 0) {
                        srcLiteralOrdinal = literalOrdinal
                    }
                    literalOrdinal += part.split(STR_PLACEHOLDER).size - 1
                    if (!isNamed) positionalIndex++
                }
                val srcLiteral = OpenUiStringScan.literals(args)
                    .map { literal -> literal.content }
                    .getOrNull(srcLiteralOrdinal)
                if (srcLiteral != null && !srcLiteral.startsWith("https://")) {
                    violations += "Video.src 只接受 https:// 公网视频地址（实际 \"$srcLiteral\"）——相册视频走 photo 投影 id，禁本地路径/uri"
                }
            }
        }

        return violations
    }

    private fun errorText(
        violations: List<String>,
        program: String = "",
        turnNative: Boolean = false,
    ): String = buildString {
        if (turnNative) {
            append("error: 你的回复（整颗 OpenUI 程序）校验未通过。逐条修正后重新输出完整程序：")
        } else {
            append("error: render_ui_openui 负载校验未通过，本次未下发端侧。逐条修正后重新调用 render_ui_openui：")
        }
        violations.forEach { violation -> append("\n- ").append(violation) }
        // 回显收到内容开头（2026-10-24 all_years 事故：LLM 连续 4 次「缺 root」却无法从错误文本
        // 自纠——回显可定位 markdown 围栏/单行程序/root 非行首类偏差，program 是 LLM 生成的
        // 骨架（数据禁令保证无用户数据），回显无隐私面）
        val preview = program.replace("\n", "\\n").take(120)
        append("\n本次收到 program 开头：").append(preview)
        if (violations.any { it.startsWith("缺 root") } && program.contains("root")) {
            append("（注意：你的 program 里出现了 root 但不在行首/被包裹——root = 必须独占一行行首，且 program 不要包 markdown 代码围栏）")
        }
    }
}
