package com.mamba.picme.domain.chat.openui

import com.mamba.picme.agent.core.platform.logging.Logger

/**
 * OpenUI 布局无声矫正器（2026-10-31 布局可控性批次，spec §2.1）——只做「有唯一
 * 正确解」的机械性改写，不改组件选型与内容（不替 LLM 做语义决策）：
 * - N1 图文 Row 缺 weights：恰好两个组件子项其一为 Image → 按图位补 [1,2]/[2,1]；
 * - N2 节奏归一：连续 Spacer ≥2 合并取最大档；Column/Card 纵向流内 xs 降 s、xl/2xl 降 l；
 * - N3 单子裸容器解包：Row/Column/Grid/Box/Stack 仅一个子项且无命名实参 → 解包；
 * - N4 stat 拼装居中：Row 直接子级 Column 含 DISPLAY 大数字未 align="center" → 补。
 * - N5 DSML 尾标剥离（2026-11-01 故宫卡事故）：模型（deepseek-v4-flash）偶发把其
 *   DSML 工具调用收尾标记（`</｜｜DSML｜｜ parameter>` 等，全角｜）吐在程序尾部——
 *   turn-native「响应即程序」语境下无工具可收、标记纯属污染——尾部标记行整体剥除。
 * - N6 字符串字面量内裸双引号转义（2026-11-28 回复截断事故）：模型给文案里的词语加
 *   未转义半角引号，端侧严格词法在首个内引号处闭合字面量、回复只剩开头——按语法上下文
 *   恢复字面量边界后转义（[OpenUiStringRepair]，无损）；ensureValidProgram / ProgramGuard
 *   两条终结通路共用本漏斗，落库文本即矫正后文本。
 * - N7 追问条出卡（2026-11-29 卡精致化 v14，spec §7）：Card 直接子级出现 FollowupBar →
 *   根语句层机械上提：根自身是 Card → 整句包成 Column([Card([...其余子级]), FollowupBar([...])])；
 *   根已是 Column → 追问条插到该 Card 闭括号之后（多卡各提各的、顺序不变）；根是其它
 *   容器 → 整句值包一层 Column 再落追问条。只看根语句值的直接子级 Card，更深层的 Card 不动；
 *   追问条原文逐字保留、只带走一个分隔逗号。排在 N1–N4 之后（N3 解包会把 Card 提升为根的
 *   直接子级），上提改了树形后 N1–N4 再过一遍到不动点。
 * 自底向上重写（span 锚定原文，非调用区文本原样保留）；幂等。扫描失败/任何意外
 * 原文返回（runCatching 安全网：挂生产发射路径，宁可放过不可崩）。
 *
 * 近似边界（已知保守口径，设计如此）：
 * - N1/N4：键检测扫节点 args 全区间（含子树原文），子树出现过 weights/align 即跳过追加（漏补无害）。
 * - N3：「裸」同样扫全区间原文——唯一子自带命名实参的容器不解包（多一层壳无害）；裸判定只认
 *   命名实参，位置实参（如 spacing 枚举）随解包丢弃属规格内行为。
 * - 行注释：属死输入域——客户端 lexer 不支持注释，注释程序本就整卡致命降级、与矫正器无关
 *   （可忽略）；其活变体 args 尾随逗号已由分离符归一吸收（见 appendNamedArg）。
 * - N7 两个保守口径：①上提后卡内不剩任何内容件（只剩追问条 / Spacer 等留白件）不动——空卡比
 *   追问条在卡内更糟，存量渲染本就合法；②跳过只看追问条**本身**是不是数组元素（前一个非空白
 *   字符是 `,` 或 `[`）——它本身就是命名实参值（`title = FollowupBar(…)`，前一个字符 `=`）或对象
 *   字段（前一个字符 `:`）时所在 Card 整体不动；命名数组值内的元素（`children = [Text(…),
 *   FollowupBar(…)]`，前一个字符 `,` / `[`）与裸数组元素同样上提。
 */
object OpenUiLayoutNormalizer {

    /** 规则开关（spec §2.3：误伤止血——把规则名（"N1"~"N7"）加进集合即关该条，不改代码）。 */
    internal val DISABLED_RULES: Set<String> = emptySet()

    private val UNWRAP_CONTAINERS = setOf("Row", "Column", "Grid", "Box", "Stack")
    private val VERTICAL_FLOW_PARENTS = setOf("Column", "Card")
    private val SPACER_RANK = mapOf("xs" to 0, "s" to 1, "m" to 2, "l" to 3, "xl" to 4, "2xl" to 5)

    /** 留白件（同 OpenUiLayoutValidator.INERT_PIECES）——N7：上提后卡内只剩这些 = 没有内容，不动。 */
    private val INERT_PIECES = setOf("Spacer", "Divider", "Separator")

    /** N7 与 N1–N4 交替到不动点的轮数上限（实际 2 轮必静止；留余量防病态输入空转）。 */
    private const val MAX_LIFT_PASSES = 3

    /** N7 的源文本编辑：删除闭区间 [cut]，或在 [offset] 处（该下标字符之前）插入 [text]——二者互斥。 */
    private data class Edit(val offset: Int, val cut: IntRange?, val text: String)

    /** 纵向流降档表（2026-11-01 间距词汇统一批次改为显式映射）：xs→s、xl/2xl→l。 */
    private val DOWNGRADE_VERTICAL = mapOf("xs" to "s", "xl" to "l", "2xl" to "l")
    private val NAMED_ARG = Regex("""[A-Za-z_][A-Za-z0-9_]*\s*=""")
    private val NAMED_WEIGHTS = Regex("""(?<![A-Za-z0-9_])weights\s*=""")
    private val NAMED_ALIGN = Regex("""(?<![A-Za-z0-9_])align\s*=""")
    private val QUOTED_SIZE = Regex(""""(2xl|xs|s|m|l|xl)"""")
    // 字符串剥离走 OpenUiStringScan 字符级扫描（2026-11-04 SOE 修复——
    // Html 节点 args 内含整页 HTML，旧交替-星号字面量正则逐字符递归必爆栈）

    /**
     * N5：模型响应尾部的 DSML 工具调用边界标记块（`</｜｜DSML｜｜ parameter>` /
     * `</｜｜DSML｜｜ invoke>` / `</｜｜DSML｜｜ calls>` 等，全角｜，兼容 ASCII | 变体）。
     * 尾锚定 + 标签体内不含换行——程序正文里的 DSML 字样（极端文案引用）不受影响。
     */
    private val DSML_TAIL_TAGS = Regex("""(?:\s*</?[｜|]{2}DSML[｜|]{2}[^>\n]*>)+\s*$""")

    /** 入口：无需矫正/扫描失败/内部异常 → 原文返回。幂等。 */
    fun normalize(program: String): String {
        // N5 前置剥离（try 之前）：DSML 尾标会让 parse/矫正器在垃圾文本上空转
        val stripped = if ("N5" in DISABLED_RULES) program else program.replace(DSML_TAIL_TAGS, "")
        // N6 前置矫正（try 之前）：字面量边界不恢复，parse / stripStrings 的奇偶配对会在
        // 错位文本上空转（内引号奇数个时调用树扫不出，布局门禁静默放行）
        val repaired = if ("N6" in DISABLED_RULES) {
            stripped
        } else {
            runCatching { OpenUiStringRepair.repair(stripped) }.getOrDefault(stripped)
        }
        return runCatching { normalizeInternal(repaired) }
            // warn 而非 debug：runCatching 只兜矫正器自身 bug（残缺程序走 parse null 不到此）——
            // 稀有 + 高信号；生产 INFO 级下 debug 会让安全网成黑洞（Task 12+13 质量 I-1）
            .onFailure { e ->
                Logger.w("picme-agent", "normalize 静默放行：$e | program 开头：${program.take(120)}")
            }
            .getOrDefault(repaired)
    }

    private fun normalizeInternal(program: String): String {
        var current = renderRoots(program)
        if ("N7" in DISABLED_RULES) return current
        // N7 排在 N1–N4 之后：N3 解包会把 Card 提升为根的直接子级（N7 的作用域），N7 须看改写后
        // 的树形；上提改了树形后 N1–N4 再过一遍——追问条出卡会让卡内原本被它隔开的两个 Spacer
        // 变连续（N2 合并条件），不补则二次 normalize 仍会改写（幂等反例）。二者交替到不动点：
        // 单次 normalize 的输出即终态。无卡内追问条的程序首轮即不动，N1–N6 行为不变。
        repeat(MAX_LIFT_PASSES) {
            val lifted = liftFollowupBars(current)
            if (lifted == current) return current
            current = renderRoots(lifted)
        }
        return current
    }

    /** N1–N4：自底向上重写各根语句（span 锚定原文，非调用区文本原样保留）。 */
    private fun renderRoots(program: String): String {
        val roots = OpenUiCallTree.parse(program) ?: return program
        var result = program
        roots.sortedByDescending { root -> root.spanStart }.forEach { root ->
            result = result.replaceRange(root.spanStart, root.spanEnd, renderNode(root, program, null))
        }
        return result
    }

    /**
     * N7：Card 直接子级 FollowupBar 上提。作用域 = 每条根语句值（[OpenUiCallTree.parse]
     * 顶层调用）的直接子级 Card：根自身是 Card，或根容器的直接子级里有 Card；更深层的
     * Card 不动。按源文本 span 改写：每条追问条原文连同恰好一个分隔逗号从 Card 参数里
     * 切出；根已是 Column → 插到该 Card 闭括号之后，否则整句值包一层 Column([...])。
     * 只动受影响的语句，其余字符逐字保留；扫描失败 → 原文。
     */
    private fun liftFollowupBars(program: String): String {
        val roots = OpenUiCallTree.parse(program) ?: return program
        val cuts = mutableListOf<IntRange>()
        val inserts = mutableListOf<Edit>()
        roots.forEach { root ->
            val cards = if (root.name == "Card") {
                listOf(root)
            } else {
                OpenUiCallTree.componentChildren(root).filter { child -> child.name == "Card" }
            }
            val wrapBars = mutableListOf<String>()
            cards.forEach { card ->
                val bars = OpenUiCallTree.componentChildren(card).filter { child -> child.name == "FollowupBar" }
                // 本卡没有追问条 → 无事可做（其余 N1–N4 已在 renderRoots 处理过）
                if (bars.isEmpty()) return@forEach
                // 上提后卡内须剩内容件：只剩追问条 / 留白件的空卡比追问条在卡内更糟——不动
                if (!keepsContentAfterLift(card)) return@forEach
                val claimedCommas = mutableSetOf<Int>()
                val spans = bars.map { bar -> followupBarCutSpan(bar, card, program, claimedCommas) }
                if (spans.any { span -> span == null }) return@forEach
                cuts += spans.filterNotNull()
                val lifted = bars.joinToString(", ") { bar -> program.substring(bar.spanStart, bar.spanEnd) }
                if (root.name == "Column") {
                    inserts += Edit(card.spanEnd, null, ", $lifted")
                } else {
                    wrapBars += lifted
                }
            }
            if (wrapBars.isNotEmpty()) {
                inserts += Edit(root.spanStart, null, "Column([")
                inserts += Edit(root.spanEnd, null, ", ${wrapBars.joinToString(", ")}])")
            }
        }
        if (cuts.isEmpty()) return program
        return applyEdits(program, cuts, inserts)
    }

    /** 上提后卡内是否仍有内容件（非追问条、非留白件的组件子项）。 */
    private fun keepsContentAfterLift(card: OpenUiCallTree.CallNode): Boolean =
        OpenUiCallTree.componentChildren(card).any { child ->
            child.name != "FollowupBar" && child.name !in INERT_PIECES
        }

    /**
     * 追问条连同恰好一个分隔逗号的删除区间（闭区间）；[claimedCommas] 记本卡已被吃掉的
     * 逗号下标——居首的追问条吃其后逗号，紧邻的下一条本该吃前导逗号（同一个）便改吃其后
     * 逗号，否则下一子级前会残留前导逗号。居中/居末吃前导逗号（卡内不留尾随分隔符）；
     * 居首连同 `[` 后空白一起吃。吃其后逗号时连同其后**行内**空白（换行缩进留给下一子级，
     * 多行卡保持原有行结构）。
     *
     * 数组元素形态的判定分两步，任一步不满足 → null（所在 Card 整体不动）：
     * ① 追问条前一个非空白字符是 `,` **或** `[`（二者任一即可）——都不是（命名实参值
     *   `title = FollowupBar(…)` 的 `=`、对象字段的 `:`、残缺程序越界）→ null；
     * ② 前一个是未被吃掉的 `,` → 直接吃「前导逗号 + 追问条」；否则（前一个是 `[`，或前导逗号
     *   已被紧邻的前一条吃掉）其后必须还有一个 `,` 可吃，没有 → null。
     */
    private fun followupBarCutSpan(
        bar: OpenUiCallTree.CallNode,
        card: OpenUiCallTree.CallNode,
        program: String,
        claimedCommas: MutableSet<Int>,
    ): IntRange? {
        var prev = bar.spanStart - 1
        while (prev >= card.argsStart && program[prev].isWhitespace()) prev--
        if (prev < card.argsStart) return null
        val afterComma = program[prev] == ','
        if (!afterComma && program[prev] != '[') return null
        if (afterComma && prev !in claimedCommas) {
            claimedCommas += prev
            return prev..(bar.spanEnd - 1)
        }
        var next = bar.spanEnd
        while (next < card.argsEnd && program[next].isWhitespace()) next++
        if (next >= card.argsEnd || program[next] != ',') return null
        claimedCommas += next
        var end = next + 1
        while (end < card.argsEnd && (program[end] == ' ' || program[end] == '\t')) end++
        return (prev + 1)..(end - 1)
    }

    /**
     * 按区间改写原文：删除区间先合并（相邻追问条各自吃其后逗号时区间首尾相接甚至重叠），
     * 再与插入点一起自后向前施加——偏移不位移；同一偏移先删后插（[Edit] 列表里删除项
     * 排在前面，sortedByDescending 稳定排序保证这一序）。
     */
    private fun applyEdits(program: String, cuts: List<IntRange>, inserts: List<Edit>): String {
        val merged = mutableListOf<IntRange>()
        cuts.sortedBy { span -> span.first }.forEach { span ->
            val last = merged.lastOrNull()
            if (last != null && span.first <= last.last + 1) {
                merged[merged.lastIndex] = last.first..maxOf(last.last, span.last)
            } else {
                merged += span
            }
        }
        val edits = merged.map { span -> Edit(span.first, span, "") } + inserts
        var result = program
        edits.sortedByDescending { edit -> edit.offset }.forEach { edit ->
            val cut = edit.cut
            result = if (cut != null) {
                result.replaceRange(cut.first, cut.last + 1, "")
            } else {
                result.replaceRange(edit.offset, edit.offset, edit.text)
            }
        }
        return result
    }

    /** 子树最终文本：先递归改子，再决定本节点（N3 解包在父级层面生效）。 */
    private fun renderNode(node: OpenUiCallTree.CallNode, original: String, parentName: String?): String {
        val comps = OpenUiCallTree.componentChildren(node)
        val childText = HashMap<OpenUiCallTree.CallNode, String>()

        // N2 之合并：连续 Spacer 兄弟（组件子项序）≥2 → 留首个、删其余，首个取最大档
        var runStart = -1
        fun closeRun(runEndExclusive: Int) {
            if ("N2" !in DISABLED_RULES && runStart >= 0 && runEndExclusive - runStart >= 2) {
                val run = comps.subList(runStart, runEndExclusive)
                val maxSize = run.maxOf { spacer -> spacerSize(spacer, original) }
                // 合并产出的字面量同样过纵向流降档（xs→s / xl、2xl→l）——否则最大档 xl
                // 绕过降档子规则在纵向流残留，二次 normalize 才修正（幂等反例）
                val size = rankToSize(maxSize)
                val finalSize = if (node.name in VERTICAL_FLOW_PARENTS) {
                    DOWNGRADE_VERTICAL[size] ?: size
                } else {
                    size
                }
                run.forEachIndexed { i, spacer ->
                    childText[spacer] = if (i == 0) "Spacer(\"$finalSize\")" else ""
                }
            }
            runStart = -1
        }
        comps.forEachIndexed { index, child ->
            if (child.name == "Spacer") {
                if (runStart < 0) runStart = index
            } else {
                closeRun(index)
            }
        }
        closeRun(comps.size)

        // 其余子节点递归；Spacer 单独改写（N2 之降档感知其父容器 = 本节点）
        comps.forEach { child ->
            if (childText.containsKey(child)) return@forEach
            childText[child] = if (child.name == "Spacer") {
                renderSpacer(child, original, node.name)
            } else {
                renderNode(child, original, node.name)
            }
        }

        var args = original.substring(node.argsStart, node.argsEnd)
        // 自后向前替换子节点 span；N2 删除（替换为空串）须连带吃掉前导逗号，避免数组空洞
        node.children.sortedByDescending { child -> child.spanStart }.forEach { child ->
            val replacement = childText[child] ?: original.substring(child.spanStart, child.spanEnd)
            var start = child.spanStart
            if (replacement.isEmpty()) {
                var probe = start - 1
                while (probe >= node.argsStart && original[probe].isWhitespace()) probe--
                if (probe >= node.argsStart && original[probe] == ',') start = probe
            }
            args = args.replaceRange(
                start - node.argsStart,
                child.spanEnd - node.argsStart,
                replacement,
            )
        }
        // N1 / N4：本节点命名实参追加（原文无该键才补）；n4Fired 供 N3 让位判定
        if ("N1" !in DISABLED_RULES && node.name == "Row" && needsWeights(node, comps, original)) {
            val imageFirst = comps.first().name == "Image"
            val weights = if (imageFirst) "[1, 2]" else "[2, 1]"
            args = appendNamedArg(args, "weights", weights)
        }
        val n4Fired = "N4" !in DISABLED_RULES && node.name == "Column" && parentName == "Row" &&
            containsDisplay(node, original) && !NAMED_ALIGN.containsMatchIn(stripStrings(args))
        if (n4Fired) {
            args = appendNamedArg(args, "align", "\"center\"")
        }
        // N3：单子裸容器解包。「裸」按容器自身**原文** args 判定——子项改写注入的命名
        // 实参不算数（唯一子 Row 被 N1 补 weights 不遮蔽父容器解包，但 N4 刚给本节点
        // 补的 align 算：stat 列须保壳居中）；唯一子须是组件且非 Spacer：非组件调用
        // （@动作/Query）的回退拼接会剥掉 @ 前缀产出白名单外裸调用，Spacer 单子解包
        // 会让 N2 合并腾空的容器在二次 normalize 再跳一层（幂等反例）——两者保守不解包。
        if ("N3" !in DISABLED_RULES && node.name in UNWRAP_CONTAINERS &&
            node.children.size == 1 && !n4Fired
        ) {
            val only = node.children.single()
            val bareOwnArgs = !NAMED_ARG.containsMatchIn(
                stripStrings(original.substring(node.argsStart, node.argsEnd)),
            )
            if (only.name != "Spacer" && bareOwnArgs) {
                childText[only]?.let { unwrapped -> return unwrapped }
            }
        }
        return original.substring(node.spanStart, node.argsStart) + args + ")"
    }

    /** Spacer 单件改写：纵向流降档 xs→s / xl、2xl→l（保留原 size 形态）。 */
    private fun renderSpacer(node: OpenUiCallTree.CallNode, original: String, parentName: String?): String {
        var text = original.substring(node.spanStart, node.spanEnd)
        if ("N2" !in DISABLED_RULES && parentName in VERTICAL_FLOW_PARENTS) {
            val quoted = QUOTED_SIZE.find(text)?.value?.removeSurrounding("\"")
            val downgraded = quoted?.let { size -> DOWNGRADE_VERTICAL[size] }
            if (quoted != null && downgraded != null) {
                text = text.replace("\"$quoted\"", "\"$downgraded\"")
            }
        }
        return text
    }

    /**
     * 追加命名实参——分离符归一：args 呈尾随逗号形态（`...],)` / `..., )`）时复用既有
     * 逗号（评审 I-1：双逗号会让客户端 parsePrefix 撞 COMMA 抛异常，整卡致命降级）。
     */
    private fun appendNamedArg(args: String, key: String, rendered: String): String {
        val base = args.trimEnd()
        val sep = if (base.endsWith(",")) " " else ", "
        return base + sep + key + " = " + rendered
    }

    private fun needsWeights(
        node: OpenUiCallTree.CallNode,
        comps: List<OpenUiCallTree.CallNode>,
        original: String,
    ): Boolean =
        comps.size == 2 &&
            comps.count { child -> child.name == "Image" } == 1 &&
            comps.none { child -> child.name == "Spacer" || child.name == "Divider" } &&
            !NAMED_WEIGHTS.containsMatchIn(stripStrings(original.substring(node.argsStart, node.argsEnd)))

    private fun containsDisplay(node: OpenUiCallTree.CallNode, original: String): Boolean =
        original.substring(node.spanStart, node.spanEnd).contains("\"DISPLAY\"")

    private fun stripStrings(text: String): String =
        OpenUiStringScan.stripLiterals(text)

    private fun spacerSize(node: OpenUiCallTree.CallNode, original: String): Int {
        val text = original.substring(node.spanStart, node.spanEnd)
        val quoted = QUOTED_SIZE.find(text)?.value?.removeSurrounding("\"")
        return SPACER_RANK[quoted] ?: 2 // 缺省 m
    }

    private fun rankToSize(rank: Int): String = SPACER_RANK.entries.first { entry -> entry.value == rank }.key
}
