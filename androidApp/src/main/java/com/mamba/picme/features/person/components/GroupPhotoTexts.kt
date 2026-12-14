package com.mamba.picme.features.person.components

import android.content.Context
import com.mamba.picme.R
import com.mamba.picme.domain.person.GroupPhotoCombo
import com.mamba.picme.domain.person.GroupPhotoMember

/**
 * 合影组合文案收口（I18N 红线）：组合名/副行只在这里拼装，
 * Compose 卡片与相册 COMBO 过滤态的 label（MainPagerHost/MainActivity 跳转方）共用同一口径。
 */
object GroupPhotoTexts {

    /** 组合名：成员展示序以本地化分隔符连接；未命名"我"显示 group_photo_self_name，其余未命名显示 person_unnamed。 */
    fun title(context: Context, combo: GroupPhotoCombo): String =
        combo.members.joinToString(context.getString(R.string.group_photo_name_separator)) { member ->
            memberName(context, member)
        }

    /** 副行：N 人 · M 张（人数取 memberIds.size；张数走 plurals，单张组合显示单数）。 */
    fun subtitle(context: Context, combo: GroupPhotoCombo): String =
        context.resources.getQuantityString(
            R.plurals.group_photo_card_subtitle,
            combo.photoCount,
            combo.memberIds.size,
            combo.photoCount,
        )

    private fun memberName(context: Context, member: GroupPhotoMember): String {
        member.name?.takeIf { it.isNotBlank() }?.let { return it }
        return if (member.isSelf) {
            context.getString(R.string.group_photo_self_name)
        } else {
            context.getString(R.string.person_unnamed, member.personId.toString())
        }
    }
}
