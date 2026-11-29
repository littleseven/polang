package com.mamba.picme.agent.core.intent

/**
 * 只在端侧处理的请求：云端 Agent 会话（设置页实验开关，ADR-018）开着时也不送云端编排，改走本地 agent loop。
 *
 * AI 清理（Agent 清理 spec §10）的能力是端侧的、带批准闸门——`prepare_cleanup_plan` / `execute_cleanup_plan` /
 * `get_storage_story` 只注册在端侧 `ChatToolService` → `CapabilityRegistry`；云端会话至今只读，没有这三个设备工具
 * （首个写类设备工具入云端属 ADR-018 决策 1a 层面的产品决定，未做）。真机实证（2026-11-29）：云端开关开着时
 * 「帮我清理相册」被云端 Agent 当成相册盘点，只回了一段建议，不出方案卡。
 *
 * 判定故意保守（只认明确的清理说法）。命中只是让这一回合换到本地循环——本地循环里仍有意图路由器，
 * 误命中的请求会被路由到它本来的意图，只是换成本地模型回答，不会多做任何事。
 */
object ChatLocalOnlyRequests {

    private val CLEANUP_PHRASES = listOf(
        "清理", "整理相册", "腾空间", "腾出空间", "释放空间", "空间不够", "空间不足", "空间满了",
        // 路由器 / 工具描述里引用的说法（不带「清理」二字）：「相册太乱了」「删掉重复照片」「空间去哪了」
        "相册太乱", "太乱了", "删掉重复", "删除重复", "重复照片", "重复的照片", "空间去哪", "被什么占", "存储被",
        // 英 / 西 / 法：都带着「我的 …」或「空间 / 相册」，不拦「clean up this table」「tidy up the layout」这类无关请求
        "clean up my", "cleanup my", "tidy up my", "free up space", "free up storage", "duplicate photos",
        "libera espacio", "limpiar mi galería", "limpiar el álbum", "hacer sitio",
        "nettoyer mon album", "nettoyer la galerie", "libérer de l'espace", "faire de la place",
    )

    fun isLocalOnly(text: String): Boolean = CLEANUP_PHRASES.any { phrase -> text.contains(phrase, ignoreCase = true) }

    /** 汉字区间（CJK 统一表意文字，U+4E00–U+9FFF）：文本里出现即按中文规则判接续指令。 */
    private const val CJK_FIRST = '一'
    private const val CJK_LAST = '鿿'

    /** 中文接续指令的长度上限（去标点后的字符数）：再长就是一条完整的请求。 */
    private const val CJK_FOLLOW_UP_MAX_CHARS = 12

    /** 拉丁文字接续指令的上限：词数与字符数（含空格与标点）。 */
    private const val LATIN_FOLLOW_UP_MAX_WORDS = 5
    private const val LATIN_FOLLOW_UP_MAX_CHARS = 30

    /** 匹配前去掉的标点（中英文逗号 / 句号 / 叹号 / 问号 / 波浪号 / 省略号 / 连字符 / 破折号；空白另算）。 */
    private const val FOLLOW_UP_PUNCTUATION = ",，.。!！?？~～…-—"

    /** 拉丁文字切词时算作词内字符的两个符号（撇号 / 连字符）：`d'accord`、`vas-y` 是一个词。 */
    private const val LATIN_WORD_CHARACTERS = "'-"

    /**
     * 中文接续指令的判定词（简繁并列；至少出现一个才算接续指令）。`来` / `去` 是「来吧」「去吧」「就按这个方案来」里的
     * 放行动词，所以也算判定词而不是填充词。
     */
    private val CJK_DECISION_WORDS = setOf(
        "执行", "執行", "开始", "開始", "继续", "繼續", "批准", "确认", "確認", "同意", "删除", "刪除", "清理",
        "好", "可以", "行", "是", "对", "對", "嗯", "来", "來", "去",
    )

    /** 中文接续指令的填充词：单独出现不算接续指令，但可以和判定词拼成一句话。 */
    private val CJK_FILLERS = setOf(
        "请", "請", "就", "按", "这个", "這個", "方案", "的", "吧", "呗", "唄", "呀", "啊", "呢", "了",
    )

    /** 中文词表（判定词 ∪ 填充词），长的在前：最长优先切分。 */
    private val CJK_VOCABULARY: List<String> = (CJK_DECISION_WORDS + CJK_FILLERS).sortedByDescending { word -> word.length }

    /** 拉丁文字（英 / 西 / 法）的整词放行短语，不分大小写。 */
    private val LATIN_GO_AHEADS = setOf(
        "go ahead", "do it", "run it", "proceed", "start", "continue", "confirm", "approve", "yes", "ok", "okay", "sure",
        "looks good", "sounds good", "delete them", "go",
        "adelante", "hazlo", "sí", "vale", "sigue", "continúa", "limpia", "borra", "vas-y", "fais-le", "oui", "d'accord",
        "nettoie", "allez-y",
    )

    /**
     * 是不是一句接续指令（「执行吧」「开始」「繼續」「就按这个方案来」「go ahead」「yes please, do it」…）。
     * 先去掉首尾的空白与常见标点，再按文字分两种规则：
     * - 含汉字（[CJK_FIRST]–[CJK_LAST]）：**整句**匹配——去掉标点后不超过 [CJK_FOLLOW_UP_MAX_CHARS] 个字符，且整句能被
     *   「判定词 ∪ 填充词」的词表按最长优先切成完整的词序列、其中至少一个判定词。所以「可以」「好的」「行」算，
     *   「可以帮我P一下这张图吗」「可以吗」「执行了吗」不算（句子里有词表外的字）。
     * - 其它（拉丁文字）：**整词**匹配——小写后按「非字母 / 撇号 / 连字符」切词，不超过 [LATIN_FOLLOW_UP_MAX_WORDS] 个词、
     *   [LATIN_FOLLOW_UP_MAX_CHARS] 个字符，且词序列里含整词的放行短语。所以「ok」「confirm」「adelante」算，
     *   「book a flight」「adjust exposure」「yesterday」「Valencia photos」不算（只是含相同字母）。
     * 只看这一句本身，不看会话上下文——它是否真的接着清理对话，由 [staysLocal] 结合会话里有没有清理卡来判。
     */
    fun isFollowUp(text: String): Boolean {
        val stripped = stripEdges(text)
        if (stripped.isEmpty()) return false
        return if (stripped.any { ch -> ch in CJK_FIRST..CJK_LAST }) isCjkFollowUp(stripped) else isLatinFollowUp(stripped)
    }

    /** 去掉首尾的空白与 [FOLLOW_UP_PUNCTUATION] 里的标点（句中的标点由各规则自己处理）。 */
    private fun stripEdges(text: String): String =
        text.trim { ch -> ch.isWhitespace() || ch in FOLLOW_UP_PUNCTUATION }

    /** 中文规则：句中再去掉标点与空白（「对，执行吧」），然后按词表切分整句。 */
    private fun isCjkFollowUp(stripped: String): Boolean {
        val sentence = stripped.filterNot { ch -> ch.isWhitespace() || ch in FOLLOW_UP_PUNCTUATION }
        if (sentence.isEmpty() || sentence.length > CJK_FOLLOW_UP_MAX_CHARS) return false
        var index = 0
        var decisions = 0
        while (index < sentence.length) {
            val word = CJK_VOCABULARY.firstOrNull { candidate -> sentence.startsWith(candidate, index) }
                ?: return false // 词表外的字：这是一条完整的请求，不是接续指令
            if (word in CJK_DECISION_WORDS) decisions++
            index += word.length
        }
        return decisions > 0
    }

    /**
     * 拉丁规则。不用正则 `\b`（Kotlin/Native 的正则支持与 JVM 不一致）：把词用空格拼回去、两端再各补一个空格，
     * 在这个串上找「 短语 」即为整词匹配。
     */
    private fun isLatinFollowUp(stripped: String): Boolean {
        if (stripped.length > LATIN_FOLLOW_UP_MAX_CHARS) return false
        val words = latinWords(stripped.lowercase())
        if (words.isEmpty() || words.size > LATIN_FOLLOW_UP_MAX_WORDS) return false
        val padded = " ${words.joinToString(" ")} "
        return LATIN_GO_AHEADS.any { phrase -> padded.contains(" $phrase ") }
    }

    /** 按「非字母 / 撇号 / 连字符」切词（common 没有带谓词的 `split`，也不用正则：手写一遍）。 */
    private fun latinWords(lowercased: String): List<String> {
        val words = mutableListOf<String>()
        val current = StringBuilder()
        for (ch in lowercased) {
            if (ch.isLetter() || ch in LATIN_WORD_CHARACTERS) {
                current.append(ch)
            } else if (current.isNotEmpty()) {
                words += current.toString()
                current.clear()
            }
        }
        if (current.isNotEmpty()) words += current.toString()
        return words
    }

    /**
     * 这一回合是否留在本地循环：清理类说法（[isLocalOnly]）一律留下；接续指令（[isFollowUp]）只在本会话已经有
     * AI 清理方案卡或战报卡（`data_cleanup_*`，即 [sessionHasCleanupCards]）时才算——没有那张卡，「继续」可能在说别的事，
     * 云端照样能答。误判的代价只是这一回合换成本地模型回答。
     */
    fun staysLocal(text: String, sessionHasCleanupCards: Boolean): Boolean =
        isLocalOnly(text) || (sessionHasCleanupCards && isFollowUp(text))
}
