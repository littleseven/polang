package com.mamba.picme.domain.cleanup

import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.organize.StorageStory
import java.util.Locale

/**
 * 聊天清理工具给 LLM 的结论文案（中文；模型按用户语言转述）。只含计数、字节与引导，
 * 不含任何 uri / 文件路径（[PRIVACY]：方案明细不进 LLM 上下文）。
 */
internal object CleanupToolTexts {
    const val UNSUPPORTED =
        "当前设备不支持系统回收站（需要 Android 11 及以上），无法在这里清理。请如实告诉用户，并建议在系统相册里手动整理。"
    const val PREPARING =
        "清理方案正在生成，完成后方案卡会自动出现在聊天里。请告诉用户稍等片刻；不要重复调用本工具，也不要自己编造数字。"
    const val NOTHING_TO_CLEAN =
        "没有找到可以清理的内容：相册里没有重复照片、过期截图、低价值应用转存或大文件照片。请如实告诉用户，相册已经很干净。"
    const val NOT_APPROVED =
        "方案还没有被批准，所以没有执行任何清理。清理只会在用户亲自确认后进行：请用户点聊天里方案卡上的「查看方案」，" +
            "在方案页核对明细后点「批准清理」。不要替用户批准，也不要说已经开始清理。"
    const val DISCARDED =
        "这份方案已经作废（用户放弃了它，且从未批准），不能执行。用户想清理的话，请重新调用 prepare_cleanup_plan 生成新方案。"
    const val NO_PLAN = "还没有清理方案。请先调用 prepare_cleanup_plan 生成方案。"
    const val BUSY = "已有清理任务正在进行，完成后会自动发送战报。请用户等它结束，不要重复发起。"
    const val NOTHING_LEFT = "这份方案没有剩余可清理的内容。"
    const val STARTED =
        "已开始执行清理方案（用户此前已批准），进度可以在任务中心查看，完成后会自动发送战报。请简短告知用户即可。"

    /** D5：重复照片分析相对这份方案的状态——分析中 / 过旧 / 有新结果各一句（新鲜不提）。 */
    const val DEDUP_ANALYZING_NOTE = "重复照片正在后台分析，完成后这份方案会自动更新（聊天里的方案卡会跟着变）。"
    const val DEDUP_STALE_NOTE = "重复照片还没有分析过，这份方案暂时不含重复照片；后台分析已经启动，完成后会自动更新。"
    const val DEDUP_UPDATABLE_NOTE = "重复照片分析刚有了新结果，这份方案可以更新（用户在方案页点「更新方案」）。"

    private const val KB: Long = 1L shl 10
    private const val MB: Long = 1L shl 20
    private const val GB: Long = 1L shl 30
    private const val SOURCE_TOP_N = 5

    /** [dedupCoverage]（D5）默认新鲜 = 不提去重分析；其余三种状态在数字之后、引导之前追加一句。 */
    fun summary(plan: CleanupPlan, dedupCoverage: DedupCoverage = DedupCoverage.Fresh): String {
        val categories = CleanupCategory.entries.mapNotNull { category -> categorySummary(plan, category) }
        val listed = plan.groups
            .filter { group -> group.category == CleanupCategory.LARGE_PHOTO }
            .sumOf { group -> group.members.size } - selected(plan, CleanupCategory.LARGE_PHOTO).size
        // 卡在工具执行时落库，排在模型这条回复的上方——位置要告诉模型（真机：不说时它答「方案卡就在下面」）
        return "清理方案已生成，方案卡已由端侧插入聊天、排在你的回复上方（planId: ${plan.id}）。" +
            "默认勾选 ${plan.selectedUris.size} 项，预计释放 ${bytes(plan.totalReclaimBytes)}。" +
            (if (categories.isEmpty()) "当前没有勾选任何内容。" else "分类：${categories.joinToString("、")}。") +
            (if (listed > 0) "另有 $listed 张大文件照片只是列出来供参考、默认不勾选。" else "") +
            (if (plan.protectedCount > 0) "已自动排除 ${plan.protectedCount} 张受保护的照片。" else "") +
            dedupNote(dedupCoverage) +
            "下一步：请用户点方案卡上的「查看方案」，在方案页核对后点「批准清理」——清理只在用户批准后执行。" +
            "用一两句对话文字说明并引导即可，不要再画卡片重复展示这些数字；不要替用户批准，也不要说已经开始清理。"
    }

    /** D5：去重分析状态对应的那一句（只说状态与下一步，不含方案明细）；新鲜不提。 */
    private fun dedupNote(coverage: DedupCoverage): String = when (coverage) {
        DedupCoverage.Analyzing -> DEDUP_ANALYZING_NOTE
        DedupCoverage.Stale -> DEDUP_STALE_NOTE
        DedupCoverage.Updatable -> DEDUP_UPDATABLE_NOTE
        DedupCoverage.Fresh -> ""
    }

    fun done(plan: CleanupPlan): String =
        "这份方案已经清理完成：移入回收站 ${plan.executedUris.size} 项，释放 ${bytes(plan.freedBytes)}。" +
            "战报卡已发在聊天里。请简短告知用户，不需要再做任何操作。"

    fun story(story: StorageStory): String {
        val sources = story.sourceLedgers.take(SOURCE_TOP_N)
            .joinToString("、") { ledger -> "${label(ledger.source)} ${bytes(ledger.bytes)}" }
        return "存储概况（端侧统计）：相册共 ${bytes(story.totalBytes)}；" +
            "照片 ${bytes(story.photoPartBytes)}（不含截图）、视频 ${bytes(story.videoPartBytes)}（不含录屏）、" +
            "截图 ${bytes(story.screenshotPartBytes)}（含录屏）。" +
            "一年以上的旧截图 ${story.staleScreenshotCount} 张（${bytes(story.staleScreenshotBytes)}）。" +
            "占用最多的来源：$sources。" +
            "AI 清理口径预计可释放 ${bytes(story.reclaimBytes)}" +
            "（只含重复照片、过期截图、低价值应用转存，不含低质量照片）。" +
            if (story.reclaimBytes > 0) "用户想清理时调用 prepare_cleanup_plan 生成方案。" else ""
    }

    internal fun bytes(bytes: Long): String = when {
        bytes >= GB -> String.format(Locale.US, "%.2f GB", bytes.toDouble() / GB)
        bytes >= MB -> String.format(Locale.US, "%.1f MB", bytes.toDouble() / MB)
        bytes >= KB -> String.format(Locale.US, "%.0f KB", bytes.toDouble() / KB)
        else -> "$bytes B"
    }

    private fun categorySummary(plan: CleanupPlan, category: CleanupCategory): String? {
        val chosen = selected(plan, category)
        if (chosen.isEmpty()) return null
        val total = chosen.sumOf { member -> member.sizeBytes }
        return "${label(category)} ${chosen.size} 项（${bytes(total)}）"
    }

    private fun selected(plan: CleanupPlan, category: CleanupCategory): List<CleanupPlanMember> = plan.groups
        .filter { group -> group.category == category }
        .flatMap { group -> group.members }
        .filter { member -> member.uri in plan.selectedUris }

    private fun label(category: CleanupCategory): String = when (category) {
        CleanupCategory.EXACT_DUP -> "完全重复的照片"
        CleanupCategory.VISUAL_DUP -> "相似的照片"
        CleanupCategory.STALE_SCREENSHOT -> "过期截图"
        CleanupCategory.APP_NOISE -> "低价值应用转存"
        CleanupCategory.LARGE_PHOTO -> "大文件照片"
    }

    private fun label(source: AppSource): String = when (source) {
        AppSource.CAMERA -> "相机"
        AppSource.WECHAT -> "微信"
        AppSource.QQ -> "QQ"
        AppSource.DOUYIN -> "抖音"
        AppSource.XIAOHONGSHU -> "小红书"
        AppSource.KUAISHOU -> "快手"
        AppSource.WEIBO -> "微博"
        AppSource.WHATSAPP -> "WhatsApp"
        AppSource.TELEGRAM -> "Telegram"
        AppSource.INSTAGRAM -> "Instagram"
        AppSource.MESSENGER -> "Messenger"
        AppSource.FACEBOOK -> "Facebook"
        AppSource.TIKTOK -> "TikTok"
        AppSource.SNAPCHAT -> "Snapchat"
        AppSource.X -> "X"
        AppSource.PINTEREST -> "Pinterest"
        AppSource.SIGNAL -> "Signal"
        AppSource.LINE -> "LINE"
        AppSource.KAKAO_TALK -> "KakaoTalk"
        AppSource.ZALO -> "Zalo"
        AppSource.VIBER -> "Viber"
        AppSource.DOWNLOAD -> "下载"
        AppSource.SCREENSHOTS -> "截图"
        AppSource.OTHER -> "其他"
    }
}
