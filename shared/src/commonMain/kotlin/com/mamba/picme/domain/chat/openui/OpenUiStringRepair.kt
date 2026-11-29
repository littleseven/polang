package com.mamba.picme.domain.chat.openui

/**
 * OpenUI 程序字符串字面量边界矫正器（2026-11-28 回复截断事故修复）。
 *
 * 背景：turn-native 下模型把自然语言写进双引号字面量时，会给词语加**未转义的半角双引号**
 * （真机实录：中文回复里 `"模糊"` `"截图"` 共 10 处）。[OpenUiLexer] 是严格词法——字面量在
 * 首个未转义引号处闭合，整段文案被切成多个 STR token、被 [OpenUiParser] 收成多个位置实参，
 * 组件只读第 1 个 → 回复只剩开头。终结链路的门禁（[OpenUiCallTree] / [OpenUiStringScan] /
 * 注释剥离）全是「见引号翻转」的奇偶扫描，内引号恰为偶数个时自洽，拦不住。
 *
 * 口径：按 OpenUI 语法上下文恢复字面量边界，把内引号转义成 `\"`（无损——渲染文案与模型
 * 原意逐字一致）。闭合引号候选**由近到远**逐个试（最近候选 = 严格词法的现行解释），候选
 * 之后必须能按语法继续（实参分隔符 / 括号 / 算符），否则回溯换下一个候选。由此保证：
 * - 严格词法本就自洽的程序：首个候选即被接受，原文同一引用返回（零扰动、单遍 O(n)）；
 * - 扫描不一致（非程序文本、语法超出近似文法）或超出步数预算：原文放行，行为退回现状
 *   （宁可不修，不做没把握的改写）。
 *
 * 近似文法（够用即可——判错只会导致「不修」，不会误改合法程序）：语句 = `名 = 表达式`，
 * depth-0 行首非该形态的行整行跳过（对齐 [OpenUiParser] 的 shapeless line 口径）；表达式
 * 原子 = 字面量 / 数字 / `$var` / `@fn` / 标识符 / 括号；原子之后只许 `, : ? =` 比较与四则
 * 算符、`&&` `||`、`.`、`[`、`(`。最后一个字面量的候选耗尽时按流式未闭合尾段处理
 * （字面量延伸到文末）。
 *
 * 近似边界（2026-11-29 独立 fuzz 评审：1 万条合法程序零误改；5,617 条注入样本中未被修成单一
 * 字面量的残余，全部落在「内引号之后紧跟 ASCII 分隔符 / 算符、且余文恰能续成表达式」一类）——
 * 就近候选在近似文法下成立，矫正器无法与真语法区分（`OpenUiStringRepairTest` 钉住现状，
 * 改动须有意为之）：
 * - `Text("He said "hi", "bye" now")` → `"He said \"hi", "bye\" now"`：`,` 是合法后继，就近
 *   候选被接受，修成两个字面量 `He said "hi` + `bye" now`——不可恢复为一个字符串；
 * - `Text("写法 "a"="b" 这样")` → `"写法 \"a"="b\" 这样"`：`=` 两侧的就近候选都成立，被当成
 *   `X = Y` 绑定形态改写（端上解析为 3 个位置实参，Text 只读首实参 `写法 "a`），并非原文放行；
 * - 内引号后紧跟 `//` 或 `#`（`Text("a "//b" c")`）：注释起首也算合法后继 → 就近候选被接受、
 *   原文同一引用放行；其后整行被 [OpenUiParser] 的注释剥离当注释吃掉，字面量不修；
 * - 相邻 `""`（`Text("叫"小明"")`）固有歧义：候选 `明"` 之后是 `"`（不合法）→ 回溯到尾 `"`
 *   （其后是 `)`）→ 修成 `叫\"小明\"`——此形态恰好读作「词尾引号 + 闭合引号」，但与空串 /
 *   已转义引号的读法无法区分。
 *
 * 安全无操作（原文同一引用返回，不误改）：BOM 起首的行整行跳过（`lineHeadStep` 不认 BOM 为
 * 名字起首——该行字面量不修；BOM 落在注释行则无影响）；depth-0 续行上的字面量不扫（三元
 * `?` / `:` 或 `+` 跨行——括号栈空时换行置 lineHead，续行非 `名 =` 形态整行跳过）；语句之后
 * 同一行出现近似文法不认识的游离 token → 回溯耗尽、整程序扫描返回 null、全部不修
 * （all-or-nothing，前面本可修复的字面量一并不修）。回溯在「每个错误候选的下一字符即失败」
 * 的形态下是线性的（24 段赋值样片段实测约 350 步、200 段约 3200 步，远低于 [MAX_STEPS]）。
 *
 * 结论：以上都是文法级歧义，矫正是兜底不是万能——源头预防靠 `OpenUiPromptAssets.DSL_RULES`
 * 规则 1（字符串内部再出现双引号必须写成 `\"`），矫正器只覆盖「词外加引号」这一常见形态。
 *
 * commonMain 纯 Kotlin（K/N 同源）：括号栈用不可变 String（common stdlib 无 setLength）。
 */
internal object OpenUiStringRepair {

    /** 回溯搜索步数预算（主循环每步、候选引号检索每字符各计 1 步）；超限放弃矫正、原文放行。 */
    internal const val MAX_STEPS = 2_000_000

    /** 需转义的修复区间：start = 开引号下标，contentEnd = 闭合引号下标（尾段 = 文末）。 */
    internal data class Span(val start: Int, val contentEnd: Int)

    fun repair(text: String): String {
        if (text.indexOf('"') < 0) return text
        val spans = Scanner(text).run() ?: return text
        if (spans.isEmpty()) return text
        val out = StringBuilder(text.length + spans.size)
        var copied = 0
        spans.forEach { span ->
            out.append(text, copied, span.start + 1)
            var index = span.start + 1
            while (index < span.contentEnd) {
                val c = text[index]
                if (c == '\\' && index + 1 < span.contentEnd) {
                    out.append(c).append(text[index + 1])
                    index += 2
                    continue
                }
                if (c == '"') out.append('\\')
                out.append(c)
                index++
            }
            copied = span.contentEnd
        }
        out.append(text, copied, text.length)
        return out.toString()
    }

    private class BudgetExceeded : Exception("string repair search over $MAX_STEPS steps")

    /** 一个字面量的选择点：候选闭合引号由近到远逐个试；stack/spans 快照供回溯还原。 */
    private class ChoicePoint(val start: Int, val stack: String, val spanCount: Int) {
        var scan = start + 1
        var tried = 0

        /** 是否已有候选闭合引号紧跟合法语法（= 字面量其实已闭合，非流式未闭合尾段）。 */
        var closedSyntactically = false
    }

    private class Scanner(private val text: String) {
        private val n = text.length
        private val choices = ArrayList<ChoicePoint>()
        private val spans = ArrayList<Span>()
        private var stack = ""
        private var expectAtom = true
        private var lineHead = true
        private var index = 0
        private var steps = 0

        /** 扫描结果：需修复的字面量区间（空 = 无需修复）；null = 不一致/超预算（原文放行）。 */
        fun run(): List<Span>? = try {
            while (index < n) {
                if (!step() && !backtrack()) return null
            }
            spans
        } catch (budget: BudgetExceeded) {
            null
        }

        private fun tick() {
            if (++steps > MAX_STEPS) throw BudgetExceeded()
        }

        /** 消费一个有意义字符；false = 当前假设下语法不成立（交 [backtrack] 换候选）。 */
        private fun step(): Boolean {
            tick()
            val c = text[index]
            when {
                c == ' ' || c == '\t' || c == '\r' -> index++
                c == '\n' -> {
                    if (stack.isEmpty()) lineHead = true
                    index++
                }
                c == '#' || (c == '/' && index + 1 < n && text[index + 1] == '/') -> index = lineEnd(index)
                lineHead -> return lineHeadStep()
                else -> return tokenStep(c)
            }
            return true
        }

        /** depth-0 行首：`名 =`（含 `$name =`）开启语句；其余整行跳过。 */
        private fun lineHeadStep(): Boolean {
            val c = text[index]
            val nameEnd = if (c == '$' || isIdentStart(c)) scanName(index) else -1
            val assigns = nameEnd > 0 && run {
                var probe = nameEnd
                while (probe < n && (text[probe] == ' ' || text[probe] == '\t')) probe++
                probe < n && text[probe] == '=' && (probe + 1 >= n || text[probe + 1] != '=')
            }
            if (!assigns) {
                index = lineEnd(index)
                return true
            }
            index = text.indexOf('=', nameEnd) + 1
            expectAtom = true
            lineHead = false
            return true
        }

        private fun tokenStep(c: Char): Boolean {
            if (expectAtom) {
                when {
                    c == '"' -> return startLiteral()
                    c == '\'' -> {
                        index = scanSingleQuoted(index)
                        expectAtom = false
                    }
                    c.isDigit() -> {
                        index = scanNumber(index)
                        expectAtom = false
                    }
                    c == '-' || c == '+' || c == '!' -> index++
                    c == '$' || c == '@' || isIdentStart(c) -> return nameStep()
                    c == '(' || c == '[' || c == '{' -> {
                        stack += c
                        index++
                    }
                    // 与栈顶配对的闭括号 = 空括号原子（[] / {} / Foo()）；不配对的被忽略、仍期待原子
                    isCloser(c) -> if (consumeCloser(c)) expectAtom = false
                    else -> return false
                }
                return true
            }
            when {
                isCloser(c) -> consumeCloser(c)
                c == ',' || c == ':' || c == '?' -> {
                    index++
                    expectAtom = true
                }
                c == '=' -> {
                    index += if (peekIs('=')) 2 else 1
                    expectAtom = true
                }
                c == '!' -> {
                    if (!peekIs('=')) return false
                    index += 2
                    expectAtom = true
                }
                c == '<' || c == '>' -> {
                    index += if (peekIs('=')) 2 else 1
                    expectAtom = true
                }
                c == '&' || c == '|' -> {
                    index += if (peekIs(c)) 2 else 1
                    expectAtom = true
                }
                c == '+' || c == '-' || c == '*' || c == '/' || c == '%' -> {
                    index++
                    expectAtom = true
                }
                c == '.' -> return memberStep()
                c == '(' || c == '[' -> {
                    stack += c
                    index++
                    expectAtom = true
                }
                else -> return false
            }
            return true
        }

        /** 原子位的名字（`$var` / `@fn` / 标识符）：后随 `=`（非 `==`）= 命名实参或赋值。 */
        private fun nameStep(): Boolean {
            var probe = scanName(index)
            while (probe < n && (text[probe] == ' ' || text[probe] == '\t')) probe++
            val assigns = probe < n && text[probe] == '=' && (probe + 1 >= n || text[probe + 1] != '=')
            index = if (assigns) probe + 1 else probe
            expectAtom = assigns
            return true
        }

        /** 成员访问 `.` 之后必须是字段名（标识符 / 数字 / `$name`）。 */
        private fun memberStep(): Boolean {
            index++
            while (index < n && (text[index] == ' ' || text[index] == '\t')) index++
            val c = if (index < n) text[index] else ' '
            return when {
                c.isDigit() -> {
                    index = scanNumber(index)
                    true
                }
                c == '$' || isIdentStart(c) -> {
                    index = scanName(index)
                    true
                }
                else -> false
            }
        }

        private fun startLiteral(): Boolean {
            val choice = ChoicePoint(index, stack, spans.size)
            choices += choice
            return advance(choice)
        }

        /**
         * 取选择点的下一个候选闭合引号并落到其后。候选耗尽按流式未闭合尾段处理（字面量
         * 延伸到文末），仅当：它是最后一个字面量，且从未有候选紧跟合法语法——否则说明
         * 字面量其实已闭合、只是其后语法超出近似文法，宁可不修也不吞到文末，返回 false
         * 交 [backtrack] 继续上溯。
         */
        private fun advance(choice: ChoicePoint): Boolean {
            val candidate = nextCandidate(choice)
            if (candidate < 0 && (choices.last() !== choice || choice.closedSyntactically)) return false
            stack = choice.stack
            while (spans.size > choice.spanCount) spans.removeAt(spans.lastIndex)
            if (candidate < 0) {
                if (choice.tried > 0) spans += Span(choice.start, n)
                index = n
            } else {
                // 第 2 个及以后的候选才意味着前面有内引号
                if (choice.tried > 1) spans += Span(choice.start, candidate)
                if (isPostLiteralStart(candidate + 1, choice.stack.isEmpty())) choice.closedSyntactically = true
                index = candidate + 1
            }
            expectAtom = false
            lineHead = false
            return true
        }

        /** 闭合引号之后是否是合法的「原子之后」起首：算符位字符 / 注释 / depth-0 换行 / 文末。 */
        private fun isPostLiteralStart(from: Int, statementLevel: Boolean): Boolean {
            var probe = from
            while (probe < n && (text[probe] == ' ' || text[probe] == '\t' || text[probe] == '\r')) probe++
            if (probe >= n) return true
            val c = text[probe]
            return when {
                c == '\n' -> statementLevel
                c == '#' || (c == '/' && probe + 1 < n && text[probe + 1] == '/') -> true
                else -> isCloser(c) || c in POST_LITERAL_STARTS
            }
        }

        /** 最近一个尚有候选的选择点换下一个候选；全部耗尽 → false（放弃矫正）。 */
        private fun backtrack(): Boolean {
            while (choices.isNotEmpty()) {
                if (advance(choices.last())) return true
                choices.removeAt(choices.lastIndex)
            }
            return false
        }

        /** 原子之后合法起首的算符位字符（[tokenStep] 算符位分支的字符集，闭括号另判）。 */
        private val POST_LITERAL_STARTS = ",:?=!<>&|+-*/%.(["

        private fun nextCandidate(choice: ChoicePoint): Int {
            var candidate = choice.scan
            while (candidate < n) {
                tick()
                val c = text[candidate]
                if (c == '\\') {
                    candidate += 2
                    continue
                }
                if (c == '"') {
                    choice.scan = candidate + 1
                    choice.tried++
                    return candidate
                }
                candidate++
            }
            choice.scan = n
            return -1
        }

        /**
         * 消费闭括号；返回是否真的闭合了一个括号。与栈顶不配对（类型不符 / 栈空）的闭括号
         * **不动栈、直接跳过**——对齐 [OpenUiParser.autoClose] 与容错解析的口径：真机实录
         * 的缺陷程序里就有「少一个右括号 + 尾部多两个闭括号」仍照常渲染的形态，严格配对会
         * 把可修的程序误判成不一致。
         */
        private fun consumeCloser(closer: Char): Boolean {
            val open = stack.lastOrNull()
            val matched = open != null && matches(open, closer)
            if (matched) stack = stack.dropLast(1)
            index++
            return matched
        }

        private fun peekIs(expected: Char): Boolean = index + 1 < n && text[index + 1] == expected

        private fun lineEnd(from: Int): Int {
            val newline = text.indexOf('\n', from)
            return if (newline < 0) n else newline
        }

        /** `'…'` 单引号字面量（转义感知）；未闭合延伸到文末。 */
        private fun scanSingleQuoted(from: Int): Int {
            var candidate = from + 1
            while (candidate < n) {
                val c = text[candidate]
                if (c == '\\') {
                    candidate += 2
                    continue
                }
                if (c == '\'') return candidate + 1
                candidate++
            }
            return n
        }

        private fun scanNumber(from: Int): Int {
            var end = from
            while (end < n && text[end].isDigit()) end++
            if (end < n && text[end] == '.' && end + 1 < n && text[end + 1].isDigit()) {
                end++
                while (end < n && text[end].isDigit()) end++
            }
            if (end < n && (text[end] == 'e' || text[end] == 'E')) {
                end++
                if (end < n && (text[end] == '+' || text[end] == '-')) end++
                while (end < n && text[end].isDigit()) end++
            }
            return end
        }

        /** 名字：可选 `$` / `@` 前缀 + 标识符字符（字符集对齐 [OpenUiLexer]）。 */
        private fun scanName(from: Int): Int {
            var end = from
            if (text[end] == '$' || text[end] == '@') end++
            while (end < n && (isIdentStart(text[end]) || text[end].isDigit())) end++
            return end
        }

        private fun isIdentStart(c: Char): Boolean = c in 'a'..'z' || c in 'A'..'Z' || c == '_'

        private fun isCloser(c: Char): Boolean = c == ')' || c == ']' || c == '}'

        private fun matches(open: Char, closer: Char): Boolean =
            (open == '(' && closer == ')') || (open == '[' && closer == ']') || (open == '{' && closer == '}')
    }
}
