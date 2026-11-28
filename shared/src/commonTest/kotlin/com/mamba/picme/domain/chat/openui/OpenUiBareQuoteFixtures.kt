package com.mamba.picme.domain.chat.openui

/**
 * 真机缺陷程序夹具（2026-11-28 17:56 回复，partsJson 逐字原文）：模型在 Markdown 字面量里
 * 给词语加**未转义半角双引号**（10 处），且第三个 Button 少一个右括号、尾部多两个闭括号。
 * 修复前严格词法在首个内引号处闭合字面量，端上只渲染出「先说结论：**现在还挑不出」。
 */
internal object OpenUiBareQuoteFixtures {

    val realDefectiveProgram: String = """// summary: 无法按模糊或重复筛出废片——相册未打标，仅 898 张完成人脸检测
root = Column([Markdown("先说结论：**现在还挑不出"模糊"或"重复"的照片**，不是我不愿意找，是相册里根本没这类数据。\n\n我查了一圈当前状态：\n\n- 9,125 张照片里，**打标 0 张**，标签库是空的——没有"截图""文档""模糊"这类标签可筛；\n- 人脸只覆盖了 898 张，语义向量编码了 6,920 张，但**没有任何活跃的扫描会话**，最后一轮扫描停在很久以前；\n- 还有 2,553 张照片**从未被扫过**，连基础信息都不完整。\n\n模糊度、重复相似度这类判断，要靠扫描产出的质量分和向量比对，现在这些结果都还没生成。硬猜的话只会给你一堆误删的麻烦。\n\n**建议：** 先去设置里启动一轮扫描（第一遍建档），跑完再回来，我就能按模糊度、相似度、截图标签给你精确圈废片，甚至成组对比让你自己挑。"), FollowupBar([Button("怎么启动扫描", @ToAssistant("怎么启动相册扫描，第一遍建档要多久")), Button("先找截图", @ToAssistant("帮我找出相册里的截图，截图通常可以清理")), Button("看扫描进度", @ToAssistant("看看相册扫描现在进行到哪一步了")])])])"""

    /** Markdown 组件应收到的完整 text（字面量反转义：`\n` → 换行，内引号原样）。 */
    val realMarkdownText: String
        get() {
            val open = realDefectiveProgram.indexOf("Markdown(\"") + "Markdown(\"".length
            val close = realDefectiveProgram.indexOf("\"), FollowupBar(")
            return realDefectiveProgram.substring(open, close).replace("\\n", "\n")
        }
}
