package com.mamba.picme.server.admin

import com.mamba.picme.server.agent.AgentEventPayload
import com.mamba.picme.server.agent.SkillCenter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdminViewsTest {

    private fun rangeFixture(days: List<DayBucket> = emptyList(), byModel: List<DimStat> = emptyList()): RangeStats =
        RangeStats(
            days, byModel, emptyList(), emptyList(), emptyList(), LatencyStats(0, 0, 0),
            DayBucket("合计", 0, 0, 0, 0, 0, 0.0, 0, 0),
        )

    private fun usersFixture(): UserOverview = UserOverview(
        activeAccounts = 120L, revokedAccounts = 8L, deletedAccounts = 3L, quotaExhausted = 5L,
        dau = 12L, dauYest = 8L, wau = 34L, mau = 56L, returning7d = 20L,
        platformUsers = mapOf("android" to 100L, "ios" to 25L, "unknown" to 3L),
        platformDevices = mapOf("android" to 300L, "ios" to 120L, "unknown" to 10L),
        activeDevices7d = 45L,
    )

    private fun llmRow(
        id: Long,
        emailMasked: String? = "a***@x.com",
        model: String = "glm-5.2",
        provider: String = "CLOUDFLARE",
        status: String = "ok",
    ) = LlmCallListRow(
        id = id, accountId = 7, emailMasked = emailMasked, model = model, provider = provider,
        promptTokens = 100, completionTokens = 50, cachedTokens = 10, costCny = 0.0044,
        status = status, latencyMs = 1234, platform = "android", createdAt = 1_700_000_000_000L + id,
    )

    private fun sessionRow(
        id: String = "abcdef1234567890",
        status: String = "running",
        lastEventAt: Long? = System.currentTimeMillis() - 31 * 60_000L,
        createdAt: Long = 1_700_000_000_000L,
        seq: Long = 99,
    ) = AgentSessionRow(
        id = id, userLabel = "a***@x.com", status = status, channelKind = "gateway",
        model = "glm-5.2", eventCount = 12, lastEventAt = lastEventAt,
        createdAt = createdAt, updatedAt = 1_700_000_100_000L, seq = seq,
    )

    private fun eventRow(
        id: Long,
        type: String,
        payload: AgentEventPayload?,
        role: String = "assistant",
        payloadRaw: String? = null,
        createdAt: Long = 1_700_000_000_000L + id * 1000,
    ) = AgentEventRow(
        id = id, type = type, source = "agent", role = role, parentId = null,
        payload = payload, payloadRaw = payloadRaw, createdAt = createdAt,
    )

    private fun skillFixture(
        name: String = "html-card",
        description: String = "当需要生成任务卡/结果卡 HTML 时，先加载本技能",
        body: String = "# html-card 任务卡生成\n\n## 何时使用\n用户需要生成任务卡 HTML 时。\n\n## 步骤\n1. 取 UserTask JSON\n2. 套模板\n",
        updatedAtMs: Long = 1_760_000_000_000L,
        rawChars: Int = 1204,
    ) = SkillCenter.SkillDetail(
        meta = SkillCenter.SkillMeta(name, description),
        body = body, updatedAtMs = updatedAtMs, rawChars = rawChars,
    )

    private fun debugSessionFixture() = AgentSessionRow(
        id = "abcd1234-0000-0000-0000-000000000000", userLabel = "admin", status = "running",
        channelKind = "gateway", model = "skill-debug", eventCount = 5,
        lastEventAt = 1_760_000_005_000L, createdAt = 1_760_000_000_000L,
        updatedAt = 1_760_000_005_000L, seq = 1L,
    )

    private fun finishedEvents(finalProgram: String) = listOf(
        AgentEventRow(1, "message", "user", "user", null, AgentEventPayload.Message("帮我生成一个投票卡片"), createdAt = 1_760_000_001_000L),
        AgentEventRow(2, "action", "agent", "assistant", null, AgentEventPayload.Action("load_skill", "{\"name\":\"html-card\"}", false), createdAt = 1_760_000_002_000L),
        AgentEventRow(3, "observation", "environment", "tool", null, AgentEventPayload.Observation(2, "# 草稿版 html-card\n\n正文指令"), createdAt = 1_760_000_003_000L),
        AgentEventRow(4, "message", "agent", "assistant", null, AgentEventPayload.Message(finalProgram), createdAt = 1_760_000_004_000L),
        AgentEventRow(5, "finish", "agent", "assistant", null, AgentEventPayload.Finish("done"), createdAt = 1_760_000_005_000L),
    )

    @Test
    fun `overview, traffic, and login pages render kpis, sub-cent cost, and forms`() {
        val ov = OverviewRow(2L, 1L, 5L, 1234L, 0.0044, 4096L, 1L, 0L, 0L, 0L, 0.0)
        val range = rangeFixture(
            days = listOf(DayBucket("2026-07-12", 5L, 1L, 600L, 634L, 1234L, 1.5, 4096L, 0L)),
            byModel = listOf(DimStat("glm-5.2", 3L, 1000L, 5.0)),
        )
        val ovCalls = AdminViews.overviewPage(ov, range, days = 7, metric = "calls", users = usersFixture())
        assertTrue(ovCalls.contains("<svg") && ovCalls.contains("ovBarGrad") && ovCalls.contains("0.0044"))

        val ovUsers = AdminViews.overviewPage(ov, rangeFixture(), days = 7, metric = "users", users = usersFixture())
        assertTrue(ovUsers.contains("活跃 120 · 停用 8 · 已注销 3"))
        assertTrue(ovUsers.contains("占注册 26.6% · 回访 20"))
        assertTrue(ovUsers.contains("93.8%") && ovUsers.contains("78.1%") && ovUsers.contains("69.8%"))
        assertTrue(ovUsers.contains("days=7&amp;metric=active") && ovUsers.contains("days=30&amp;metric=users"))

        val trafficRange = RangeStats(
            days = listOf(DayBucket("2026-07-12", 1L, 0L, 10L, 5L, 15L, 0.1, 100L, 0L)),
            byModel = listOf(DimStat("deepseek-chat", 1L, 15L, 0.1)),
            byProvider = listOf(DimStat("CLOUDFLARE", 1L, 15L, 0.1)),
            topUsers = listOf(TopStat(1, "a***@x.com", 1L, 15L, 0.1)),
            topDevices = emptyList(),
            latency = LatencyStats(1, 120, 120),
            totals = DayBucket("合计", 1L, 0L, 10L, 5L, 15L, 0.1, 100L, 0L),
        )
        val traffic = AdminViews.trafficPage(trafficRange, days = 30, metric = "calls")
        assertTrue(traffic.contains("2026-07-12") && traffic.contains("合计") && traffic.contains("blocked 率"))

        val login = AdminViews.loginPage(failed = true)
        assertTrue(login.contains("<form") && login.contains("name=\"password\"") && login.contains("密码错误"))
    }

    @Test
    fun `users, user detail, and devices pages render links, masked tokens, and platform filters`() {
        val usersHtml = AdminViews.usersPage(
            listOf(
                UserRow(1, "a@x.com", "active", 0L, 3L, 100L, 0.5, null, "picm••••wxyz", true, "device••••1234", "android"),
                UserRow(2, "b@x.com", "active", 0L, 0L, 0L, 0.0, null, "—", false, "—", "—"),
            ),
            devicesCount = 0L,
        )
        assertTrue(usersHtml.contains("/admin/users/1") && usersHtml.contains("picm••••wxyz") && usersHtml.contains("tokCopy(1, this)"))
        assertTrue(usersHtml.contains("href=\"/admin/llm/calls\"") && usersHtml.contains("href=\"/admin/agent/sessions\""))

        val detailHtml = AdminViews.userDetailPage(
            UserDetail(42, "a@x.com", "active", 1_700_000_000_000L, 3, 100, 3L, 1000L, 0.5, 0L, 2048L, null),
            emptyList(),
        )
        assertTrue(detailHtml.contains("href=\"/admin/llm/calls?account_id=42\""))
        assertTrue(detailHtml.contains("href=\"/admin/agent/sessions?account_id=42\""))

        val deviceRows = listOf(
            DeviceRow(1, "abcdef••••7890", 5, 1_700_000_000_000L, 1_700_000_001_000L, "android"),
            DeviceRow(2, "zzzzzz••••1111", 100, 1_700_000_000_000L, 1_700_000_002_000L, null),
        )
        val devAll = AdminViews.devicesPage(deviceRows, usersCount = 3L, guestLimit = 100)
        assertTrue(devAll.contains("注册用户 (3)") && devAll.contains("未注册设备 (2)"))
        assertTrue(devAll.contains("5 / 100") && devAll.contains("100 / 100") && devAll.contains("/admin/devices/1/delete") && devAll.contains("—"))
        assertTrue(devAll.contains("""href="/admin/devices" class="ctrl active">全部"""))

        val devIos = AdminViews.devicesPage(deviceRows.take(1), usersCount = 1L, guestLimit = 100, platformFilter = "ios")
        assertTrue(devIos.contains("""href="/admin/devices?platform=ios" class="ctrl active">iOS"""))
    }

    @Test
    fun `llm calls page renders rows, preserves filter pagination, and escapes xss`() {
        val rows = listOf(
            llmRow(id = 101),
            llmRow(id = 100, emailMasked = null, status = "upstream_error"),
            llmRow(id = 99, status = "blocked_quota"),
        )
        val html = AdminViews.llmCallsPage(rows, status = null, provider = null, model = null, accountId = null, nextBefore = 99)
        assertTrue(html.contains("a***@x.com") && html.contains("已注销") && html.contains("st-ok") && html.contains("st-error") && html.contains("st-blocked"))
        assertTrue(html.contains("href=\"/admin/llm/calls?before=99"))

        val xssHtml = AdminViews.llmCallsPage(listOf(llmRow(id = 1, model = "<script>alert(1)</script>")), null, null, null, null, null)
        assertFalse(xssHtml.contains("<script>alert(1)</script>"))
        assertTrue(xssHtml.contains("&lt;script&gt;alert(1)&lt;/script&gt;"))

        val filtered = AdminViews.llmCallsPage(listOf(llmRow(id = 50)), status = "ok", provider = "TOKENHUB", model = "deep seek", accountId = 7, nextBefore = 50)
        assertTrue(filtered.contains("按用户筛选中"))
        assertTrue(filtered.contains("href=\"/admin/llm/calls?status=ok&amp;provider=TOKENHUB&amp;model=deep+seek\""))
        assertTrue(filtered.contains("before=50") && filtered.contains("model=deep+seek") && filtered.contains("account_id=7"))
    }

    @Test
    fun `agent sessions and detail pages render stalled status, events, escaping, and degradation`() {
        val now = System.currentTimeMillis()
        val listHtml = AdminViews.agentSessionsPage(
            listOf(
                sessionRow(id = "abcdef1234567890", status = "running", lastEventAt = now - 31 * 60_000L, seq = 99),
                sessionRow(id = "bbbbbbbb99999999", status = "running", lastEventAt = now - 60_000L, seq = 98),
                sessionRow(id = "cccccccc88888888", status = "finished", lastEventAt = null, seq = 97),
            ),
            accountId = null, nextBeforeSeq = 97,
        )
        assertEquals(1, listHtml.split(">stalled<").size - 1)
        assertEquals(1, listHtml.split(">running<").size - 1)
        assertTrue(listHtml.contains("href=\"/admin/agent/sessions?before_seq=97\""))

        // Young running session without events is NOT stalled; abandoned >30m IS stalled
        val noEventsHtml = AdminViews.agentSessionsPage(
            listOf(
                sessionRow(id = "ddddddddd0000001", status = "running", lastEventAt = null, createdAt = now - 5 * 60_000L, seq = 100),
                sessionRow(id = "eeeeeeeee0000002", status = "running", lastEventAt = null, createdAt = now - 45 * 60_000L, seq = 99),
            ),
            accountId = null, nextBeforeSeq = null,
        )
        assertEquals(1, noEventsHtml.split("stalled").size - 1)

        val stalledDetail = AdminViews.agentSessionDetailPage(sessionRow(status = "running", lastEventAt = now - 31 * 60_000L), emptyList(), null)
        assertTrue(stalledDetail.contains(">stalled<") && !stalledDetail.contains(">running<"))
        val activeDetail = AdminViews.agentSessionDetailPage(sessionRow(status = "running", lastEventAt = now - 60_000L), emptyList(), null)
        assertTrue(activeDetail.contains(">running<") && !activeDetail.contains(">stalled<"))

        val t0 = 1_700_000_000_000L
        val eventsHtml = AdminViews.agentSessionDetailPage(
            sessionRow(),
            listOf(
                eventRow(1, "message", AgentEventPayload.Message("你好 <b>世界</b>"), role = "user", createdAt = t0),
                eventRow(2, "action", AgentEventPayload.Action("search_media", "{\"q\":\"<script>alert(1)</script>\"}", true), createdAt = t0 + 1000),
                eventRow(3, "observation", AgentEventPayload.Observation(2, "ok 3 条"), role = "tool", createdAt = t0 + 1500),
                eventRow(4, "observation", AgentEventPayload.Observation(0, "error: gated by validator"), role = "tool", createdAt = t0 + 2500),
                eventRow(5, "observation", AgentEventPayload.Observation(999, "no parent on this page"), role = "tool", createdAt = t0 + 3000),
            ),
            nextAfter = 5,
        )
        assertFalse(eventsHtml.contains("<b>世界</b>"))
        assertFalse(eventsHtml.contains("<script>alert(1)</script>"))
        assertTrue(eventsHtml.contains("&lt;b&gt;世界&lt;/b&gt;") && eventsHtml.contains("&lt;script&gt;alert(1)&lt;/script&gt;"))
        assertTrue(eventsHtml.contains("+1000ms") && eventsHtml.contains("+500ms") && eventsHtml.contains("ev-err"))
        assertEquals(2, eventsHtml.split("门控拦截").size - 1)
        assertTrue(eventsHtml.contains("href=\"/admin/agent/sessions/abcdef1234567890?after=5\"") && eventsHtml.contains("后续事件"))

        val specialHtml = AdminViews.agentSessionDetailPage(
            sessionRow(),
            listOf(
                eventRow(1, "html_card", AgentEventPayload.HtmlCard("<div>secret-html-body</div>", "照片墙卡片"), createdAt = t0),
                eventRow(2, "condensation", AgentEventPayload.Condensation("前文压缩摘要", 1), createdAt = t0 + 100),
                eventRow(3, "finish", AgentEventPayload.Finish("done"), createdAt = t0 + 200),
                eventRow(4, "action", payload = null, payloadRaw = "x".repeat(500), createdAt = t0 + 300),
            ),
            nextAfter = null,
        )
        assertTrue(specialHtml.contains("照片墙卡片") && !specialHtml.contains("secret-html-body"))
        assertTrue(specialHtml.contains("前文压缩摘要") && specialHtml.contains("ev-finish"))
        assertTrue(specialHtml.contains("无法解析的事件载荷") && specialHtml.contains("x".repeat(200)) && !specialHtml.contains("x".repeat(201)))
    }

    @Test
    fun `skills list, edit, and preview pages render tabs and escape markdown xss`() {
        val listHtml = AdminViews.skillsPage(
            skills = listOf(skillFixture(), skillFixture("tag-report", rawChars = 862)),
            promptSection = "可用技能（SKILL）清单……\n- html-card: 当需要生成任务卡…",
        )
        assertTrue(listHtml.contains("2,066") && listHtml.contains("href=\"/admin/skills/html-card/preview\""))

        val editExisting = AdminViews.skillEditPage(existing = skillFixture())
        assertTrue(editExisting.contains("删除技能") && !editExisting.contains("readonly=\"readonly\"") && editExisting.contains("<h1>"))

        val editNew = AdminViews.skillEditPage(existing = null)
        assertTrue(editNew.contains("新增技能") && !editNew.contains("删除技能") && editNew.contains("# 技能标题"))

        val llmTab = AdminViews.skillPreviewPage(skillFixture(), tab = "llm")
        assertTrue(llmTab.contains("① system prompt 清单段") && llmTab.contains("② load_skill"))
        val rawTab = AdminViews.skillPreviewPage(skillFixture(), tab = "raw")
        assertTrue(rawTab.contains("name: html-card") && rawTab.contains("---"))
        val renderedTab = AdminViews.skillPreviewPage(skillFixture(), tab = "rendered")
        assertTrue(renderedTab.contains("<h1>html-card 任务卡生成</h1>") && renderedTab.contains("<ol>"))
        val unknownTab = AdminViews.skillPreviewPage(skillFixture(), tab = "evil")
        assertTrue(unknownTab.contains("\"/admin/skills/html-card/preview?tab=llm\"") && !unknownTab.contains("?tab=evil"))

        val escapedMd = AdminViews.renderMarkdown("# t\n\n<script>alert(1)</script>")
        assertFalse(escapedMd.contains("<script>"))
        assertTrue(escapedMd.contains("&lt;script&gt;"))
    }

    @Test
    fun `skill debug page renders draft form, history qr gating, and empty states`() {
        val formHtml = AdminViews.skillDebugPage(
            skills = listOf(skillFixture(), skillFixture("tag-report", rawChars = 862)),
            name = "html-card", description = "草稿描述", body = "草稿正文", testMessage = "生成一个投票卡片",
        )
        assertTrue(formHtml.contains("/admin/skills/debug/run") && formHtml.contains("草稿描述") && formHtml.contains("/admin/skills/debug?name=tag-report"))

        val errHtml = AdminViews.skillDebugPage(skills = emptyList(), error = "正文不能为空")
        assertTrue(errHtml.contains("toast-err") && errHtml.contains("正文不能为空") && errHtml.contains("尚无调试记录"))

        val historyHtml = AdminViews.skillDebugPage(
            skills = emptyList(),
            history = listOf(
                SkillDebugHistoryRow(debugSessionFixture(), "帮我生成一个 HTML 投票卡片", "html-card", "done", 4000L, hasFinalProgram = true),
                SkillDebugHistoryRow(debugSessionFixture().copy(id = "bbbb2222-0000-0000-0000-000000000000"), "再试一次", null, null, null, hasFinalProgram = false),
            ),
        )
        assertTrue(historyHtml.contains("调试历史（2）") && historyHtml.contains("（未触发）") && historyHtml.contains("4000ms"))
        assertEquals(2, historyHtml.split("class=\"qr-cell\"").size - 1)
        assertEquals(1, historyHtml.split("shape-rendering=\"crispEdges\"").size - 1)
        assertTrue(historyHtml.contains("无最终程序"))
    }

    @Test
    fun `skill debug result page renders html iframe, markdown, running refresh, and plain qr`() {
        val htmlProg = "// summary: 投票卡\nroot = Html(\"<!DOCTYPE html><html><body><h1>投票</h1><script>var a=\\\"x\\\";</script></body></html>\")"
        val htmlRes = AdminViews.skillDebugResultPage(debugSessionFixture(), finishedEvents(htmlProg))
        assertTrue(htmlRes.contains("耗时 4000ms") && htmlRes.contains("sandbox=\"allow-scripts\""))
        assertTrue(htmlRes.contains("srcdoc=\"&lt;!DOCTYPE html&gt;") && htmlRes.contains("var a=&quot;x&quot;;"))
        assertTrue(htmlRes.contains("polang://openui-preview?session=abcd1234-0000-0000-0000-000000000000"))

        val mdRes = AdminViews.skillDebugResultPage(debugSessionFixture(), finishedEvents("root = Markdown(\"# 标题\\n\\n正文 **加粗**\")"))
        assertTrue(mdRes.contains("<h1>标题</h1>") && mdRes.contains("<strong>加粗</strong>") && !mdRes.contains("无可视化预览形态"))

        val runningRes = AdminViews.skillDebugResultPage(debugSessionFixture(), finishedEvents("root = Markdown(\"x\")").dropLast(2))
        assertTrue(runningRes.contains("运行中") && runningRes.contains("location.reload()") && !runningRes.contains("耗时"))

        val plainRes = AdminViews.skillDebugResultPage(debugSessionFixture(), finishedEvents("root = Column(spacing = \"m\") { Text(\"你好\") }"))
        assertTrue(plainRes.contains("无可视化预览形态") && !plainRes.contains("<iframe"))
        assertTrue(plainRes.contains("polang://openui-preview?session=abcd1234-0000-0000-0000-000000000000"))
    }

    @Test
    fun `release page renders dual track cards, split history, and upload ids`() {
        val debugTrack = AdminViews.AndroidTrackInfo(true, "86.4 MB", "11-06 22:18", "1.0.84", 10084, "https://cos/debug.apk")
        val releaseTrack = debugTrack.copy(version = "1.0.83", versionCode = 10083, fileSize = "91.2 MB", lastModified = "11-05 18:02", cosUrl = "https://cos/rel.apk")
        val history = listOf(
            AdminQueries.ApkUploadRow(1, "debug", "1.0.84", "polang-debug-1.0.84.apk", 86_400_000L, "success", null, 1_760_000_000_000L),
            AdminQueries.ApkUploadRow(2, "release", "1.0.83", "polang-release-1.0.83.apk", 91_200_000L, "success", null, 1_759_900_000_000L),
            AdminQueries.ApkUploadRow(3, "debug", "1.0.83", "polang-debug-1.0.83.apk", 86_200_000L, "failed", "COS 签名失败", 1_759_800_000_000L),
        )
        val html = AdminViews.releasePage(tab = "android", android = AdminViews.AndroidReleaseData(debugTrack, releaseTrack, true, history))
        assertTrue(html.contains("versionCode 10084") && html.contains("versionCode 10083"))
        assertTrue(html.contains("上传历史（2）") && html.contains("上传历史（1）") && html.contains("COS 签名失败") && !html.contains("<th>渠道</th>"))
        listOf("apk-channel", "apk-version", "apk-version-code", "apk-changelog", "drop-zone", "apk-file", "file-preview", "progress-wrap", "upload-btn")
            .forEach { assertTrue("missing id $it", html.contains("\"$it\"")) }
    }
}
