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

    /** 接续指令的长度上限（字符）：「执行吧」「go ahead」这类一句话的回复；再长就是一条完整的请求。 */
    private const val FOLLOW_UP_MAX_CHARS = 16

    private val FOLLOW_UP_PHRASES = listOf(
        "执行", "开始", "继续", "批准", "确认", "好的", "可以", "去吧", "来吧", "行吧",
        "go ahead", "do it", "run it", "proceed", "start", "continue", "yes", "ok", "okay", "sure",
        "adelante", "hazlo", "sí", "vale", "sigue", "vas-y", "fais-le", "oui", "d'accord",
    )

    fun isLocalOnly(text: String): Boolean = CLEANUP_PHRASES.any { phrase -> text.contains(phrase, ignoreCase = true) }

    /**
     * 是不是一句接续指令（「执行吧」「开始」「继续」「go ahead」…）：去掉首尾空白后非空、不超过 [FOLLOW_UP_MAX_CHARS]
     * 个字符、且含 [FOLLOW_UP_PHRASES] 之一（不分大小写）。只看这一句本身，不看会话上下文——
     * 它是否真的接着清理对话，由 [staysLocal] 结合会话里有没有清理卡来判。
     */
    fun isFollowUp(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.length > FOLLOW_UP_MAX_CHARS) return false
        return FOLLOW_UP_PHRASES.any { phrase -> trimmed.contains(phrase, ignoreCase = true) }
    }

    /**
     * 这一回合是否留在本地循环：清理类说法（[isLocalOnly]）一律留下；接续指令（[isFollowUp]）只在本会话已经有
     * AI 清理方案卡或战报卡（`data_cleanup_*`，即 [sessionHasCleanupCards]）时才算——没有那张卡，「继续」可能在说别的事，
     * 云端照样能答。误判的代价只是这一回合换成本地模型回答。
     */
    fun staysLocal(text: String, sessionHasCleanupCards: Boolean): Boolean =
        isLocalOnly(text) || (sessionHasCleanupCards && isFollowUp(text))
}
