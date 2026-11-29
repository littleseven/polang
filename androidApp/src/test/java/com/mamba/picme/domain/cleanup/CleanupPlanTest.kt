package com.mamba.picme.domain.cleanup

import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.organize.CleanupProtections
import com.mamba.picme.domain.organize.OrganizeItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupPlanTest {

    private val now = 1_800_000_000_000L

    @Test
    fun `build selects every suggested preselected member and never a keeper`() {
        val plan = CleanupPlanBuilder.build(
            items = listOf(
                item("a", size = 10, exact = "m1"),
                item("b", size = 30, exact = "m1"),
                item("big", size = 30L * 1024 * 1024, pixelArea = 60_000_000L),
            ),
            now = now,
            protections = CleanupProtections.NONE,
            id = "p1",
            createdAt = now,
        )
        assertEquals(CleanupPlanStatus.DRAFT, plan.status)
        assertEquals(setOf("a"), plan.selectedUris)
        assertEquals(10L, plan.totalReclaimBytes)
        val large = plan.groups.last()
        assertFalse(large.suggested)
        assertFalse("big" in plan.selectedUris)
    }

    @Test
    fun `scoped build keeps only the requested category and its baseline`() {
        // 用户 2026-11-29：整理首页点哪条清理建议行，就进只含那一类的方案页，批准也只清理这一类
        val items = listOf(
            item("a", size = 10, exact = "m1"),
            item("b", size = 30, exact = "m1"),
            wx("w1"),
            item("big", size = 30L * 1024 * 1024, pixelArea = 60_000_000L),
        )
        val scoped = CleanupPlanBuilder.build(
            items = items,
            now = now,
            protections = CleanupProtections.NONE,
            id = "p1",
            createdAt = now,
            category = CleanupCategory.APP_NOISE,
        )
        assertEquals(CleanupCategory.APP_NOISE, scoped.scopeCategory)
        assertEquals(listOf(CleanupCategory.APP_NOISE), scoped.groups.map { group -> group.category })
        assertEquals(setOf("w1"), scoped.selectedUris)

        // 不传类目 = 整份方案（Hero 主按钮 /「方案详情 ›」/ 聊天工具）
        val full = CleanupPlanBuilder.build(
            items = items,
            now = now,
            protections = CleanupProtections.NONE,
            id = "p2",
            createdAt = now,
        )
        assertNull(full.scopeCategory)
        assertEquals(3, full.groups.map { group -> group.category }.toSet().size)
    }

    @Test
    fun `scoped build spends the member cap on that category only`() {
        val items = (1..4).map { index -> wx("w$index") } + listOf(
            item("a", size = 10, exact = "m1"),
            item("b", size = 30, exact = "m1"),
        )
        val scoped = CleanupPlanBuilder.build(
            items = items, now = now, protections = CleanupProtections.NONE,
            id = "p1", createdAt = now, maxMembers = 4, category = CleanupCategory.APP_NOISE,
        )
        // 只含 App 转存：成员预算没被重复组占掉，四张全在
        assertEquals(4, scoped.groups.single().members.size)

        val full = CleanupPlanBuilder.build(
            items = items, now = now, protections = CleanupProtections.NONE,
            id = "p2", createdAt = now, maxMembers = 4,
        )
        // 整份方案：重复组先占 2 个名额，App 转存只剩 2 个
        val noise = full.groups.first { group -> group.category == CleanupCategory.APP_NOISE }
        assertEquals(2, noise.members.size)
    }

    @Test
    fun `toggle member cannot select a keeper and cannot leave the plan`() {
        val plan = planWithDup()
        assertEquals(plan, CleanupPlanOps.toggleMember(plan, "b"))
        assertEquals(plan, CleanupPlanOps.toggleMember(plan, "x"))
    }

    @Test
    fun `toggle deselected then reselected member round trips`() {
        val plan = planWithDup()
        val off = CleanupPlanOps.toggleMember(plan, "a")
        assertTrue(off.selectedUris.isEmpty())
        assertEquals(plan, CleanupPlanOps.toggleMember(off, "a"))
    }

    @Test
    fun `set group selected toggles only selectable members of that group`() {
        val plan = planWithDup()
        val group = plan.groups.single()
        val cleared = CleanupPlanOps.setGroupSelected(plan, group, selected = false)
        assertTrue(cleared.selectedUris.isEmpty())
        // 重新全选只收回可勾选成员：keeper b 不会因此进勾选集
        assertEquals(setOf("a"), CleanupPlanOps.setGroupSelected(cleared, group, selected = true).selectedUris)
    }

    @Test
    fun `isResumable requires the approval credential and a plan past the draft stage`() {
        val draft = planWithDup()
        // 作废的草稿与中途停止的方案同为 CANCELLED：只有凭据分得开
        assertFalse(CleanupPlanOps.isResumable(draft))
        assertFalse(CleanupPlanOps.isResumable(draft.copy(status = CleanupPlanStatus.CANCELLED)))
        assertFalse(CleanupPlanOps.isResumable(draft.copy(status = CleanupPlanStatus.EXECUTING)))
        assertFalse(CleanupPlanOps.isResumable(draft.copy(status = CleanupPlanStatus.APPROVED)))
        // 有凭据但仍是草稿（批准后被执行器退回）：也不可续跑
        assertFalse(CleanupPlanOps.isResumable(draft.copy(approvedAt = now)))
        // 批准过、且已离开草稿态
        for (status in listOf(CleanupPlanStatus.APPROVED, CleanupPlanStatus.EXECUTING, CleanupPlanStatus.CANCELLED)) {
            assertTrue(CleanupPlanOps.isResumable(draft.copy(status = status, approvedAt = now)))
        }
    }

    @Test
    fun `remaining uris exclude executed ones`() {
        val plan = planWithDup().copy(executedUris = listOf("a"))
        assertTrue(CleanupPlanOps.remainingUris(plan).isEmpty())
    }

    @Test
    fun `freed bytes sum executed members only`() {
        val plan = planWithDup().copy(executedUris = listOf("a"))
        assertEquals(10L, plan.freedBytes)
    }

    @Test
    fun `protected count is the number of photos protections dropped from the default selection`() {
        val items = listOf(
            item("wx", size = 7, path = "Pictures/WeChat/w.jpg"),
            item("kept", size = 7, path = "Pictures/WeChat/k.jpg"),
        )
        val plan = CleanupPlanBuilder.build(items, now, CleanupProtections(keepSuppressedUris = setOf("kept")), "p", now)
        assertEquals(1, plan.protectedCount)
        assertEquals(setOf("wx"), plan.selectedUris)
    }

    @Test
    fun `protected count includes intrinsic rule exclusions`() {
        // 基线 = 完全无保护：收藏与稀缺人物两条只看 item 自带信号，也必须计入「已自动排除」
        val items = listOf(
            item("fav", size = 7, path = "Pictures/WeChat/f.jpg", isFavorite = true),
            item("scarce", size = 7, path = "Pictures/WeChat/s.jpg", personPhotoCount = 2),
            item("plain", size = 7, path = "Pictures/WeChat/p.jpg"),
        )
        val plan = CleanupPlanBuilder.build(items, now, CleanupProtections.NONE, "p", now)
        assertEquals(setOf("plain"), plan.selectedUris)
        assertEquals(2, plan.protectedCount)
    }

    @Test
    fun `mustKeep member of a duplicate group is not selectable via member toggle or group select`() {
        // 用户明确保留过的重复组成员：不预选，也不允许被重新勾选（删除红线）
        val plan = CleanupPlanBuilder.build(
            items = listOf(item("K", size = 30, exact = "m1"), item("M", size = 10, exact = "m1")),
            now = now,
            protections = CleanupProtections(keepSuppressedUris = setOf("M")),
            id = "p1",
            createdAt = now,
        )
        val group = plan.groups.single()
        val kept = group.members.first { member -> member.uri == "M" }
        assertFalse(kept.keeper)
        assertTrue(kept.mustKeep)
        assertTrue(plan.selectedUris.isEmpty())
        assertFalse("M" in group.selectableUris)
        assertEquals(plan, CleanupPlanOps.toggleMember(plan, "M"))
        assertTrue(CleanupPlanOps.setGroupSelected(plan, group, selected = true).selectedUris.isEmpty())
    }

    @Test
    fun `user kept large photo is not selectable`() {
        // 大文件组只列出不预选：用户明确保留过的那张留在组内供参考，但带 mustKeep——方案页锁住，一键也勾不上
        val plan = CleanupPlanBuilder.build(
            items = listOf(
                item("big-kept", size = 30L * 1024 * 1024, pixelArea = 60_000_000L),
                item("big-plain", size = 30L * 1024 * 1024, pixelArea = 60_000_000L),
            ),
            now = now,
            protections = CleanupProtections(keepSuppressedUris = setOf("big-kept")),
            id = "p1",
            createdAt = now,
        )
        val group = plan.groups.single()
        assertEquals(CleanupCategory.LARGE_PHOTO, group.category)
        assertEquals(listOf("big-kept", "big-plain"), group.members.map { member -> member.uri })
        assertTrue(group.members.first { member -> member.uri == "big-kept" }.mustKeep)
        assertFalse("big-kept" in group.selectableUris)
        assertTrue(group.preselectedUris.isEmpty())
        assertEquals(plan, CleanupPlanOps.toggleMember(plan, "big-kept"))
        assertFalse("big-kept" in CleanupPlanOps.setGroupSelected(plan, group, selected = true).selectedUris)
        // 对照：没被保护的大文件照常可手动勾选
        assertEquals(setOf("big-plain"), CleanupPlanOps.toggleMember(plan, "big-plain").selectedUris)
    }

    @Test
    fun `set group selected ignores a group that does not belong to the plan`() {
        val plan = planWithDup()
        val foreign = CleanupPlanGroup(
            category = CleanupCategory.APP_NOISE,
            sourceApp = AppSource.WECHAT,
            members = listOf(CleanupPlanMember("stranger", 1L, 1L, keeper = false)),
            preselectedUris = setOf("stranger"),
        )
        assertEquals(plan, CleanupPlanOps.setGroupSelected(plan, foreign, selected = true))
        assertEquals(plan, CleanupPlanOps.setGroupSelected(plan, foreign, selected = false))
    }

    @Test
    fun `更新草稿时取消的勾选保持取消、加选的保持选中、新候选按默认勾选`() {
        // 旧方案 a/b/c 可选，默认勾 a/b；用户取消 a、加选 c
        val old = draft("old", uris = listOf("a", "b", "c"), selected = setOf("a", "b"))
            .let { plan -> CleanupPlanOps.toggleMember(CleanupPlanOps.toggleMember(plan, "a"), "c") }
        assertEquals(setOf("b", "c"), old.selectedUris)
        // 新快照：a/b/d 默认勾选，c 仍可选但不再默认勾
        val fresh = draft("fresh", uris = listOf("a", "b", "c", "d"), selected = setOf("a", "b", "d"))

        val merged = CleanupPlanOps.carryOverSelection(old, fresh)

        // 取消的 a 仍不勾；加选的 c 仍勾；新出现的 d 按新默认勾上
        assertEquals(setOf("b", "c", "d"), merged.selectedUris)
        // 除勾选集外一律用新方案（明细 / id / 生成时间）
        assertEquals(fresh.copy(selectedUris = setOf("b", "c", "d")), merged)
        // 新方案里已经没有的候选带不进来（c 被删了）：结果恒 ⊆ 新方案的可勾选集
        val withoutC = draft("fresh2", uris = listOf("a", "b", "d"), selected = setOf("a", "b", "d"))
        assertEquals(setOf("b", "d"), CleanupPlanOps.carryOverSelection(old, withoutC).selectedUris)
    }

    @Test
    fun `carryOverSelection 带不进新方案里不可勾选的成员`() {
        // 用户在旧方案里加选过 c；新快照里 c 成了重复组的 keeper——删除红线：keeper / mustKeep 带不进勾选集
        val old = draft("old", uris = listOf("a", "b", "c"), selected = setOf("a", "b"))
            .let { plan -> CleanupPlanOps.toggleMember(plan, "c") }
        assertEquals(setOf("a", "b", "c"), old.selectedUris)
        val fresh = CleanupPlan(
            id = "fresh",
            createdAt = 1L,
            groups = listOf(
                CleanupPlanGroup(
                    category = CleanupCategory.STALE_SCREENSHOT,
                    sourceApp = null,
                    members = listOf(
                        CleanupPlanMember("a", 10L, 0L, keeper = false),
                        CleanupPlanMember("c", 30L, 0L, keeper = true),
                    ),
                    preselectedUris = setOf("a"),
                ),
            ),
            selectedUris = setOf("a"),
        )

        val merged = CleanupPlanOps.carryOverSelection(old, fresh)

        // a 照旧勾着；旧方案里加选的 c 已是 keeper，带不进来
        assertEquals(setOf("a"), merged.selectedUris)
    }

    // ── 迟到的保护信号：方案生成之后才变成「必须保留」的成员 ──

    /** 重复组 a/b/c：a=30 是 keeper，b、c 默认勾选；生成时没有任何保护信号。 */
    private fun dupPlanWithThreeMembers(): CleanupPlan {
        val plan = CleanupPlanBuilder.build(
            items = listOf(
                item("a", size = 30, exact = "m1"),
                item("b", size = 10, exact = "m1"),
                item("c", size = 20, exact = "m1"),
            ),
            now = now,
            protections = CleanupProtections.NONE,
            id = "p1",
            createdAt = now,
        )
        assertEquals(setOf("b", "c"), plan.selectedUris)
        assertEquals(0, plan.protectedCount)
        return plan
    }

    @Test
    fun `迟到的保留项被标成必须保留并移出勾选集`() {
        val plan = dupPlanWithThreeMembers()

        // 生成之后用户在滑动整理里对 b 点了 KEEP
        val rechecked = CleanupPlanOps.applyLateProtections(
            plan,
            CleanupProtections(keepSuppressedUris = setOf("b")),
        )

        val group = rechecked.groups.single()
        assertTrue(group.members.first { member -> member.uri == "b" }.mustKeep)
        assertFalse("b" in group.selectableUris)
        assertEquals(setOf("c"), rechecked.selectedUris)
        assertEquals(setOf("c"), group.preselectedUris)
        // keeper 原样不动
        assertEquals(plan.groups.single().members.first { member -> member.uri == "a" }, group.members.first { member -> member.uri == "a" })
        assertEquals(plan.protectedCount + 1, rechecked.protectedCount)
    }

    @Test
    fun `迟到的用户保留项同样生效`() {
        val plan = dupPlanWithThreeMembers()

        // 生成之后用户在去重结果里把 c 改成了保留项
        val rechecked = CleanupPlanOps.applyLateProtections(plan, CleanupProtections(userKeptUris = setOf("c")))

        val group = rechecked.groups.single()
        assertTrue(group.members.first { member -> member.uri == "c" }.mustKeep)
        assertFalse("c" in group.selectableUris)
        assertEquals(setOf("b"), rechecked.selectedUris)
        assertEquals(setOf("b"), group.preselectedUris)
        assertFalse(group.members.first { member -> member.uri == "b" }.mustKeep)
        assertEquals(plan.protectedCount + 1, rechecked.protectedCount)
    }

    @Test
    fun `人物保护只作用于 App 转存与过期截图`() {
        val person = CleanupProtections(protectedPersonUris = setOf("w1"))
        val noise = CleanupPlanBuilder.build(
            items = listOf(item("w1", size = 7, path = "Pictures/WeChat/w1.jpg"), item("w2", size = 7, path = "Pictures/WeChat/w2.jpg")),
            now = now,
            protections = CleanupProtections.NONE,
            id = "noise",
            createdAt = now,
        )
        assertEquals(setOf("w1", "w2"), noise.selectedUris)

        // App 转存组里的 w1 所在的人物聚类被命名了 → 必须保留、移出勾选集
        val rechecked = CleanupPlanOps.applyLateProtections(noise, person)
        assertTrue(rechecked.groups.single().members.first { member -> member.uri == "w1" }.mustKeep)
        assertEquals(setOf("w2"), rechecked.selectedUris)

        // 同一个 uri 出现在另一份方案的重复组里：人物保护不作用于重复类目，整份原样返回
        val dup = CleanupPlanBuilder.build(
            items = listOf(item("k", size = 30, exact = "m1"), item("w1", size = 10, exact = "m1")),
            now = now,
            protections = CleanupProtections.NONE,
            id = "dup",
            createdAt = now,
        )
        assertEquals(setOf("w1"), dup.selectedUris)
        assertSame(dup, CleanupPlanOps.applyLateProtections(dup, person))
    }

    @Test
    fun `没有迟到保护时返回同一实例`() {
        val plan = dupPlanWithThreeMembers()
        assertSame(plan, CleanupPlanOps.applyLateProtections(plan, CleanupProtections.NONE))
        // 信号里全是方案里没有的 uri：同样没有变化
        assertSame(plan, CleanupPlanOps.applyLateProtections(plan, CleanupProtections(keepSuppressedUris = setOf("stranger"))))

        // 生成时就已经生效的保护信号（成员早已 mustKeep / 不在组内）再补一次：没有变化
        val alreadyProtected = CleanupPlanBuilder.build(
            items = listOf(item("a", size = 30, exact = "m1"), item("M", size = 10, exact = "m1"), item("c", size = 20, exact = "m1")),
            now = now,
            protections = CleanupProtections(keepSuppressedUris = setOf("M")),
            id = "p2",
            createdAt = now,
        )
        assertSame(alreadyProtected, CleanupPlanOps.applyLateProtections(alreadyProtected, CleanupProtections(keepSuppressedUris = setOf("M"))))
    }

    @Test
    fun `duplicate groups are kept whole when the cap truncates`() {
        // 3 个完全重复组 × 2 成员、预算 3：只有第一组整组收录（keeper + 1 成员，余 1 放不下第二组）——
        // 第二、三组整组缺席，而不是被截成只剩 keeper 的半组（前缀截断会多出一个 1 人组、且预算恰好用完）
        val items = (1..3).flatMap { index ->
            listOf(item("k$index", size = 30, exact = "m$index"), item("d$index", size = 10, exact = "m$index"))
        }
        val plan = CleanupPlanBuilder.build(items, now, CleanupProtections.NONE, "p", now, maxMembers = 3)
        assertEquals(1, plan.groups.size)
        val group = plan.groups.single()
        assertEquals(setOf("k1", "d1"), group.members.map { member -> member.uri }.toSet())
        assertEquals(1, group.members.count { member -> member.keeper })
        assertEquals(setOf("d1"), plan.selectedUris)
    }

    @Test
    fun `large photos are capped at the listed-only limit`() {
        // 大文件只列出不预选，且另有更小的上限：5 张、预算 3 → 只留 3 张，一张都不预选
        val items = (1..5).map { index -> item("big$index", size = 30L * 1024 * 1024, pixelArea = 60_000_000L) }
        val plan = CleanupPlanBuilder.build(items, now, CleanupProtections.NONE, "p", now, maxMembers = 3)
        assertEquals(3, plan.groups.single().members.size)
        assertTrue(plan.selectedUris.isEmpty())
        // 默认预算下也只列到 MAX_LISTED_ONLY_MEMBERS，远低于成员总上限
        val many = (1..250).map { index -> item("big$index", size = 30L * 1024 * 1024, pixelArea = 60_000_000L) }
        val listed = CleanupPlanBuilder.build(many, now, CleanupProtections.NONE, "p", now)
        assertEquals(CleanupPlanBuilder.MAX_LISTED_ONLY_MEMBERS, listed.groups.single().members.size)
    }

    @Test
    fun `selection only contains kept members`() {
        // App 转存组 3 张、预算 1：只留第 1 张，默认勾选集与预选集都只剩它
        val items = (1..3).map { index -> item("wx$index", size = 7, path = "Pictures/WeChat/$index.jpg") }
        val plan = CleanupPlanBuilder.build(items, now, CleanupProtections.NONE, "p", now, maxMembers = 1)
        val group = plan.groups.single()
        assertEquals(listOf("wx1"), group.members.map { member -> member.uri })
        assertEquals(setOf("wx1"), group.preselectedUris)
        assertEquals(setOf("wx1"), plan.selectedUris)
    }

    @Test
    fun `protected count applies the same member cap to the baseline pass`() {
        // 3 张微信图、其中 1 张用户保留过、预算 2：方案留 2 张全预选；基线同样封顶 2 张 → 因保护规则排除 0 张（不是 1）
        val items = (1..3).map { index -> item("wx$index", size = 7, path = "Pictures/WeChat/$index.jpg") }
        val plan = CleanupPlanBuilder.build(
            items, now, CleanupProtections(keepSuppressedUris = setOf("wx2")), "p", now, maxMembers = 2,
        )
        assertEquals(setOf("wx1", "wx3"), plan.selectedUris)
        assertEquals(0, plan.protectedCount)
    }

    private fun planWithDup(): CleanupPlan = CleanupPlanBuilder.build(
        items = listOf(item("a", size = 10, exact = "m1"), item("b", size = 30, exact = "m1")),
        now = now,
        protections = CleanupProtections.NONE,
        id = "p1",
        createdAt = now,
    )

    private fun item(
        name: String,
        size: Long = 10L,
        exact: String? = null,
        path: String = "DCIM/Camera",
        pixelArea: Long? = null,
        isFavorite: Boolean = false,
        personPhotoCount: Int? = null,
    ): OrganizeItem = OrganizeItem(
        uri = name,
        isVideo = false,
        captureDate = now - 30L * DAY_MILLIS,
        sizeBytes = size,
        relativePath = path,
        ocrText = null,
        pixelArea = pixelArea,
        labels = null,
        hasFace = false,
        aestheticScore = null,
        faceQualityScore = null,
        isFavorite = isFavorite,
        personPhotoCount = personPhotoCount,
        exactDupGroupSize = if (exact != null) EXACT_GROUP_SIZE else 0,
        exactDupGroupKey = exact,
    )

    companion object {
        private const val DAY_MILLIS = 24L * 60 * 60 * 1000
        private const val EXACT_GROUP_SIZE = 2
    }
}
