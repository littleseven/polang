package com.mamba.picme.features.chat.components

import androidx.annotation.ArrayRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mamba.picme.R
import com.mamba.picme.core.designsystem.Spacing

/**
 * 聊天空状态（设计稿 Ardot chat/empty，spec `chat.yaml` §4 empty_state）：
 * 40dp r12 全出血 Logo + 20sp 纯色欢迎标题 + 能力副标题 + 访客注册胶囊 + 底部**分组**示例 chips（找照片/问相册各 3 条）。
 * 内容组在可用空间内垂直居中；页面横向 padding 20dp；chips 用 FlowRow 自适应换行。
 *
 * 注册引导不以前置卡片占位：访客模式仅在副标题下显示一枚注册胶囊；
 * 渐进引导由 ChatViewModel 的 20 条阈值 + quota 兜底触发（guest_nudge）。
 */
@Composable
fun ChatEmptyState(
    isGuestMode: Boolean,
    onExampleClick: (String) -> Unit,
    onRegisterClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // verticalScroll 以无限高度测量内容，Column 上的 Arrangement.Center 没有空余空间可分配；
    // 由外层 Box 居中：内容不足一屏时垂直居中，超出一屏时滚动列钳到视口高、照常滚动
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = Spacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Logo 块（40dp r12 图像填充）：launcher 前景是 108dp 自适应图标画布，主体只占中心约 60%，
            // 放大 1.75 倍后浅色圆底盖满盒角，裁切出无底色的图像方块
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp)),
            ) {
                Image(
                    painter = painterResource(R.mipmap.ic_launcher_foreground),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .scale(1.75f),
                )
            }

            Spacer(Modifier.height(Spacing.md))

            Text(
                text = stringResource(R.string.chat_empty_welcome),
                style = MaterialTheme.typography.titleLarge.copy(
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(6.dp))

            Text(
                text = stringResource(R.string.chat_empty_capabilities),
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            if (isGuestMode) {
                Spacer(Modifier.height(Spacing.md))
                GuestRegisterCapsule(onClick = onRegisterClick)
            }

            Spacer(Modifier.height(26.dp))

            ExampleGroup(
                labelRes = R.string.chat_example_group_search,
                promptsRes = R.array.chat_example_prompts_search,
                accents = SEARCH_GROUP_ACCENTS,
                onExampleClick = onExampleClick,
            )
            Spacer(Modifier.height(Spacing.md))
            ExampleGroup(
                labelRes = R.string.chat_example_group_ask,
                promptsRes = R.array.chat_example_prompts_ask,
                accents = ASK_GROUP_ACCENTS,
                onExampleClick = onExampleClick,
            )
        }
    }
}

/** 找照片组图标配色：日历蓝 / 人物粉 / 夜色紫（各对应 3 条示例词）。 */
private val SEARCH_GROUP_ACCENTS = listOf(
    Icons.Rounded.CalendarMonth to Color(0xFF6BA6FF),
    Icons.Rounded.Person to Color(0xFFFF7EB0),
    Icons.Rounded.DarkMode to Color(0xFF9B8CFF),
)

/** 问相册组图标配色：统计绿 / 相册青 / 人物粉（各对应 3 条示例词）。 */
private val ASK_GROUP_ACCENTS = listOf(
    Icons.Rounded.QueryStats to Color(0xFF4ADE80),
    Icons.Rounded.Image to Color(0xFF22D3EE),
    Icons.Rounded.Person to Color(0xFFFF7EB0),
)

/**
 * 访客注册入口胶囊：r16 surfaceContainerHigh 底 + primary 12sp Medium 文案 + 尾部 12dp primary chevron。
 * 用 Row + clickable 而非可点击 Surface：后者强制 48dp 最小交互尺寸，会撑破设计稿的紧凑高度。
 */
@Composable
private fun GuestRegisterCapsule(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 14.dp, top = 12.dp, end = 7.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Text(
            text = stringResource(R.string.chat_guest_link),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(12.dp),
        )
    }
}

/**
 * 单组示例：居中组小标题（13sp onSurfaceVariant）+ FlowRow 流式 chips（行距 8 / 列距 14）。
 * chip 随行宽不足自动落到下一行；文本强制单行，极端窄屏/大字体下省略号截断而不是折行撑高 chip。
 */
@Composable
private fun ExampleGroup(
    @StringRes labelRes: Int,
    @ArrayRes promptsRes: Int,
    accents: List<Pair<ImageVector, Color>>,
    onExampleClick: (String) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(labelRes),
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val prompts = stringArrayResource(promptsRes)
            prompts.forEachIndexed { index, prompt ->
                val (icon, iconColor) = accents[index % accents.size]
                ExampleChip(
                    text = prompt,
                    icon = icon,
                    iconColor = iconColor,
                    onClick = { onExampleClick(prompt) },
                )
            }
        }
    }
}

/**
 * 单个示例 chip：surfaceContainerHigh 底 r22 h44，彩色图标 16 + onSurface 14sp 单行文本（溢出省略号截断）。
 * 同 [GuestRegisterCapsule]，用 Row + clickable 钉住 44dp 高度（可点击 Surface 会强制 48dp 最小交互尺寸）。
 */
@Composable
private fun ExampleChip(
    text: String,
    icon: ImageVector,
    iconColor: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 12.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconColor,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
