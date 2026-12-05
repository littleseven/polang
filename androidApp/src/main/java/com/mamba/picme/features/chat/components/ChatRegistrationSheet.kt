package com.mamba.picme.features.chat.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mamba.picme.R
import com.mamba.picme.features.common.auth.EmailCodeAuthForm

/**
 * 聊天页注册引导弹层（spec `chat.yaml` §4.1 guest_nudge.sheet，Ardot component/chat_nudge_card）：
 * 二选一结构——主按钮「邮箱注册 · 领免费额度」展开 [EmailCodeAuthForm]，
 * 次按钮「配置自己的 Token」跳设置页供应商配置。触发时机见 ChatViewModel 阈值/quota 逻辑。
 *
 * 容器沿用 M3 ModalBottomSheet 默认形态（顶部 28dp 圆角 + 默认 drag handle）。
 * [guestMessageCount] 仅为签名兼容保留：底部 note 是静态文案，不再回显计数。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatRegistrationSheet(
    @Suppress("UNUSED_PARAMETER") guestMessageCount: Int,
    onDismiss: () -> Unit,
    onUseOwnKey: () -> Unit,
    sendCode: (String, (Result<Unit>) -> Unit) -> Unit,
    verifyCode: (String, String, (Result<*>) -> Unit) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showAuthForm by remember { mutableStateOf(false) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.chat_guest_nudge_title),
                style = MaterialTheme.typography.titleLarge.copy(
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.chat_guest_nudge_subtitle),
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (showAuthForm) {
                EmailCodeAuthForm(
                    sendCode = sendCode,
                    verifyCode = verifyCode,
                    modifier = Modifier.padding(top = 8.dp),
                )
            } else {
                RegisterPrimaryButton(onClick = { showAuthForm = true })
                OwnTokenOutlinedButton(onClick = onUseOwnKey)
            }
            Text(
                text = stringResource(R.string.chat_guest_nudge_note),
                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 17.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 6.dp, bottom = 12.dp),
            )
        }
    }
}

/** 主按钮：实色 primary 底 + onPrimary 字，r24 h48；高度只设下限，长文案（如西语）折行时撑高而不是裁切。 */
@Composable
private fun RegisterPrimaryButton(onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier
            .padding(top = 14.dp)
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        shape = RoundedCornerShape(24.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        ),
    ) {
        Text(
            text = stringResource(R.string.chat_guest_nudge_register),
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
    }
}

/** 次按钮：1dp outlineVariant 描边 + onSurface 字，r24 h48；高度同样只设下限。 */
@Composable
private fun OwnTokenOutlinedButton(onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Text(
            text = stringResource(R.string.chat_guest_nudge_own_key),
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
    }
}
