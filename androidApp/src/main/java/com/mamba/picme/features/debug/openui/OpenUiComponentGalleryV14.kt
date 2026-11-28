package com.mamba.picme.features.debug.openui

import com.mamba.picme.domain.chat.openui.OpenUiPromptAssets

/**
 * 调试画廊 v14 皮肤样例（2026-11-29 卡精致化 v14，spec《2026-11-29-openui-card-refinement-design》§4）：
 * 五条样例一一对应真机验收清单——统计条（StatRow 3 格 / 4 格长数值自动缩字 / 独立 StatItem）、
 * Callout 三态 + TextCallout 同源皮肤、Progress（8 / 66 / 100 三档 + 统计卡同款标签行）、单系列
 * 柱图（8 桶 / 14 桶抽稀）、相册统计卡（程序直接引用 shared 黄金示例 [OpenUiPromptAssets.GOLDEN_ALBUM_STATS]，
 * 不另抄一份）。名字固定（真机验收脚本按名字找），经 [openUiDemoGroups] 首位组接入画廊（免滚动即可见）；
 * 程序合法性由 OpenUiComponentGalleryV14Test 走 shared 引擎钉住。
 *
 * [I18N] 豁免同 [OpenUiComponentGallery]：卡内文案是演示 payload 数据，非应用 UI 文案。
 */
internal val openUiComponentDemosV14: List<OpenUiComponentDemo> = listOf(
    OpenUiComponentDemo(
        "v14 统计条",
        """root = Column([Card([StatRow([{value: "7,888", label: "照片"}, {value: "260", label: "视频"}, """ +
            """{value: "564", label: "人物"}])]), """ +
            """Card([StatRow([{value: "12,788", label: "照片"}, {value: "1,234,567", label: "总像素"}, """ +
            """{value: "260", label: "视频"}, {value: "564", label: "人物"}])]), """ +
            """Card([StatItem("2,717", "待打标签")])])""",
    ),
    OpenUiComponentDemo(
        "v14 Callout 三态",
        """root = Column([Card([Callout("内容标签索引已就绪，搜索和分类都会更准。", "索引就绪", "INFO")]), """ +
            """Card([Callout("还有 2,717 张没打标签——跑一次内容标签扫描后，搜索和分类会更准。", "索引未完成", "WARNING")]), """ +
            """Card([Callout("相册共 12.7 GB，其中视频占 8.9 GB。", tone = "NEUTRAL")]), """ +
            """Card([TextCallout("存储告急", "剩余空间不足 1 GB，建议清理缓存", "danger")])])""",
    ),
    OpenUiComponentDemo(
        "v14 Progress",
        """root = Card([Row([Text("已备份", "BODY"), Text("631 / 7,888", "CAPTION")], weights = [1, 0]), Progress(8), """ +
            """Spacer("s"), """ +
            """Row([Text("内容标签", "BODY"), Text("5,171 / 7,888", "CAPTION")], weights = [1, 0]), Progress(66), """ +
            """Spacer("s"), Progress(100)])""",
    ),
    OpenUiComponentDemo(
        "v14 柱图",
        """root = Column([Card([BarChart("按月新增", buckets = [{label: "1月", count: 120}, {label: "2月", count: 96}, """ +
            """{label: "3月", count: 210}, {label: "4月", count: 154}, {label: "5月", count: 388}, """ +
            """{label: "6月", count: 601}, {label: "7月", count: 472}, {label: "8月", count: 335}])]), """ +
            """Card([BarChart("近 14 个月新增", buckets = [{label: "去年11月", count: 88}, {label: "去年12月", count: 132}, """ +
            """{label: "1月", count: 120}, {label: "2月", count: 96}, {label: "3月", count: 210}, """ +
            """{label: "4月", count: 154}, {label: "5月", count: 388}, {label: "6月", count: 601}, """ +
            """{label: "7月", count: 472}, {label: "8月", count: 335}, {label: "9月", count: 296}, """ +
            """{label: "10月", count: 410}, {label: "11月", count: 233}, {label: "12月", count: 164}])])""",
    ),
    OpenUiComponentDemo(
        "v14 相册统计卡",
        OpenUiPromptAssets.GOLDEN_ALBUM_STATS,
    ),
)
