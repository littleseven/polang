package com.mamba.picme.data.local.cleanup

import com.mamba.picme.core.common.Logger
import com.mamba.picme.data.local.entity.CleanupPlanEntity
import com.mamba.picme.domain.cleanup.CleanupCategory
import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.domain.cleanup.CleanupPlanGroup
import com.mamba.picme.domain.cleanup.CleanupPlanMember
import com.mamba.picme.domain.cleanup.CleanupPlanStatus
import com.mamba.picme.domain.organize.AppOrigin
import com.mamba.picme.domain.organize.AppSource
import org.json.JSONArray
import org.json.JSONObject

/**
 * [CleanupPlanEntity] ↔ [CleanupPlan]：成员明细（分组 / 成员 / 勾选集）用 `org.json` 手工编解码进
 * TEXT 列（模块无 kotlinx.serialization 插件与 TypeConverter，先例 `LocalHandleEntity.payloadJson`）。
 * `id` / `createdAt` / `status` / `approvedAt` / `completedAt` 以实体列为单一事实来源，payload 里不再重复存
 * （旧版 codec 写进去的 `id` / `createdAt` 键解码时直接忽略）。
 * [decode] 任何解析失败返回 null 并 `Logger.w`，不让一条坏行拖垮方案页。
 * 解码时勾选集与可勾选集求交（keeper / mustKeep 永不进勾选集）：行里混进的不可选 uri 在这里剔掉，
 * 「勾选 ⊆ 可勾选」对每个解出的方案对象都成立；已执行集是续跑依据，不清洗。
 */
object CleanupPlanCodec {
    private const val TAG = "CleanupPlan"

    fun toEntity(plan: CleanupPlan, updatedAt: Long): CleanupPlanEntity = CleanupPlanEntity(
        id = plan.id,
        createdAt = plan.createdAt,
        updatedAt = updatedAt,
        status = plan.status.name,
        payloadJson = encodePayload(plan),
        executedJson = encodeExecuted(plan.executedUris),
        approvedAt = plan.approvedAt,
        completedAt = plan.completedAt,
    )

    fun encodePayload(plan: CleanupPlan): String = JSONObject()
        .put("protectedCount", plan.protectedCount)
        // 值为 null 时 JSONObject.put 会移除该键：整份方案的 payload 里没有这个键
        .put("scopeCategory", plan.scopeCategory?.name)
        .put("selectedUris", JSONArray(plan.selectedUris.toList()))
        .put("groups", JSONArray().also { array -> plan.groups.forEach { group -> array.put(encodeGroup(group)) } })
        .toString()

    fun decode(entity: CleanupPlanEntity): CleanupPlan? = runCatching {
        val root = JSONObject(entity.payloadJson)
        val groupsJson = root.getJSONArray("groups")
        val groups = (0 until groupsJson.length()).map { index -> decodeGroup(groupsJson.getJSONObject(index)) }
        val selectable = groups.flatMapTo(mutableSetOf()) { group -> group.selectableUris }
        CleanupPlan(
            id = entity.id,
            createdAt = entity.createdAt,
            groups = groups,
            selectedUris = toStringSet(root.getJSONArray("selectedUris")).intersect(selectable),
            executedUris = toStringList(JSONArray(entity.executedJson)),
            protectedCount = root.optInt("protectedCount", 0),
            status = CleanupPlanStatus.valueOf(entity.status),
            approvedAt = entity.approvedAt,
            completedAt = entity.completedAt,
            // 范围是后加的键：没有它 = 整份方案；认不出的值也按整份处理，别让一条方案因为枚举改名而解不出来
            scopeCategory = root.optString("scopeCategory", "")
                .takeIf { name -> name.isNotEmpty() }
                ?.let { name -> CleanupCategory.entries.firstOrNull { category -> category.name == name } },
        )
    }.onFailure { error -> Logger.w(TAG, "cleanup plan decode failed id=${entity.id}", error) }
        .getOrNull()

    internal fun encodeExecuted(uris: List<String>): String = JSONArray(uris).toString()

    /**
     * 已执行集单独解析（appendExecuted 用）：坏 JSON 返回 null 并记 error——调用方据此中止写入，
     * 绝不把损坏的轨迹当成空集、拿新 uri 覆盖掉。
     */
    internal fun decodeExecuted(json: String): List<String>? = runCatching { toStringList(JSONArray(json)) }
        .onFailure { error -> Logger.e(TAG, "cleanup plan executed decode failed", error) }
        .getOrNull()

    private fun encodeGroup(group: CleanupPlanGroup): JSONObject = JSONObject()
        .put("category", group.category.name)
        .put("sourceApp", group.sourceApp?.name)
        .put("origin", group.origin?.name)
        .put("preselectedUris", JSONArray(group.preselectedUris.toList()))
        .put(
            "members",
            JSONArray().also { array -> group.members.forEach { member -> array.put(encodeMember(member)) } },
        )

    private fun encodeMember(member: CleanupPlanMember): JSONObject = JSONObject()
        .put("uri", member.uri)
        .put("sizeBytes", member.sizeBytes)
        .put("captureDate", member.captureDate)
        .put("keeper", member.keeper)
        .put("mustKeep", member.mustKeep)

    private fun decodeGroup(json: JSONObject): CleanupPlanGroup {
        val membersJson = json.getJSONArray("members")
        val members = (0 until membersJson.length()).map { index ->
            val member = membersJson.getJSONObject(index)
            CleanupPlanMember(
                uri = member.getString("uri"),
                sizeBytes = member.getLong("sizeBytes"),
                captureDate = member.getLong("captureDate"),
                keeper = member.getBoolean("keeper"),
                // mustKeep 键是后加的：早期构建写出的行没有它，按 false 解，别让整条方案解码失败
                mustKeep = member.optBoolean("mustKeep", false),
            )
        }
        return CleanupPlanGroup(
            category = CleanupCategory.valueOf(json.getString("category")),
            sourceApp = json.optString("sourceApp", "").takeIf { name -> name.isNotEmpty() }
                ?.let { name -> AppSource.valueOf(name) },
            members = members,
            preselectedUris = toStringSet(json.getJSONArray("preselectedUris")),
            origin = json.optString("origin", "").takeIf { name -> name.isNotEmpty() }
                ?.let { name -> AppOrigin.entries.firstOrNull { origin -> origin.name == name } },
        )
    }

    private fun toStringSet(array: JSONArray): Set<String> = toStringList(array).toSet()

    private fun toStringList(array: JSONArray): List<String> =
        (0 until array.length()).map { index -> array.getString(index) }
}
