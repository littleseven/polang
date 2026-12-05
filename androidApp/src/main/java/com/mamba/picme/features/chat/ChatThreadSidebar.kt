package com.mamba.picme.features.chat

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mamba.picme.R
import com.mamba.picme.domain.usertask.UserTask
import com.mamba.picme.domain.usertask.UserTaskKind
import com.mamba.picme.domain.usertask.UserTaskStatus
import com.mamba.picme.features.chat.taskcenter.userTaskStatusRes
import com.mamba.picme.features.chat.taskcenter.userTaskTitleRes
import com.mamba.picme.features.common.SearchField

/**
 * 聊天历史侧边栏 —「对话 | 任务」双 Tab（UI spec：docs/08-UI-SPECS/screens/chat.yaml §2.5）
 *
 * - 对话 Tab：全宽「+ 新建对话」主按钮 + 搜索 + 会话线程列表（切换 / 重命名 / 删除）；
 *   线程由调用方按 [searchQuery] 预过滤（title / lastMessagePreview contains），本组件不再过滤
 * - 任务 Tab：搜索 + 用户任务轻量列表，点击行进任务中心；标题 / 状态文案映射复用 taskcenter/UserTaskLabels.kt
 * - 关侧栏由调用方负责（切会话 / 新建会话 / 进任务中心的回调内自行 dismiss）
 */
@Suppress("LongParameterList") // Compose sidebar: visible state + data + callbacks
@Composable
fun ChatThreadSidebar(
    visible: Boolean,
    threads: List<ChatThreadUi>,
    userTasks: List<UserTask>,
    currentSessionId: String,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onThreadSelected: (String) -> Unit,
    onOpenTaskCenter: () -> Unit,
    onNewChat: () -> Unit,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    // Tab 态挂在外壳层（AnimatedVisibility 之外）：关侧栏再打开仍停在原 Tab
    var selectedTab by rememberSaveable { mutableStateOf(SidebarTab.CHATS) }

    // 背景遮罩
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.3f))
                .clickable { onDismiss() }
        )
    }

    // 侧边栏面板
    AnimatedVisibility(
        visible = visible,
        enter = slideInHorizontally(initialOffsetX = { fullWidth -> -fullWidth }) + fadeIn(),
        exit = slideOutHorizontally(targetOffsetX = { fullWidth -> -fullWidth }) + fadeOut()
    ) {
        Surface(
            modifier = modifier
                .width(280.dp)
                .fillMaxHeight(),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 8.dp
        ) {
            Column {
                // 头部：Tab 切换器 + 关闭
                SidebarHeader(
                    selectedTab = selectedTab,
                    onTabSelected = { tab -> selectedTab = tab },
                    onDismiss = onDismiss
                )

                // 新建对话主按钮（仅对话 Tab）
                if (selectedTab == SidebarTab.CHATS) {
                    NewChatButton(onClick = onNewChat)
                }

                // 搜索框（placeholder 随 Tab 切换）
                SearchField(
                    query = searchQuery,
                    onQueryChange = onSearchQueryChange,
                    placeholder = stringResource(selectedTab.searchPlaceholderRes),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    shape = RoundedCornerShape(8.dp)
                )

                Spacer(modifier = Modifier.height(8.dp))

                when (selectedTab) {
                    SidebarTab.CHATS -> ThreadList(
                        threads = threads,
                        currentSessionId = currentSessionId,
                        onThreadSelected = onThreadSelected,
                        onRename = onRename,
                        onDelete = onDelete
                    )
                    SidebarTab.TASKS -> TaskList(
                        userTasks = userTasks,
                        searchQuery = searchQuery,
                        onOpenTaskCenter = onOpenTaskCenter
                    )
                }
            }
        }
    }
}

/** 头部：「对话 | 任务」分段切换器 + 关闭 X。 */
@Composable
private fun SidebarHeader(
    selectedTab: SidebarTab,
    onTabSelected: (SidebarTab) -> Unit,
    onDismiss: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SidebarTabSwitcher(
            selectedTab = selectedTab,
            onTabSelected = onTabSelected,
            modifier = Modifier.weight(1f)
        )
        // 不用 IconButton：M3 会强制 48dp 最小触控区占位，把头部撑出 34dp 带
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onDismiss),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = stringResource(R.string.close),
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

/** 分段切换器：容器 34dp 高 / r11 / 内缩 3dp，选中块 r8，段间 2dp。 */
@Composable
private fun SidebarTabSwitcher(
    selectedTab: SidebarTab,
    onTabSelected: (SidebarTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .selectableGroup()
            .height(34.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SidebarTab.entries.forEach { tab ->
            val selected = tab == selectedTab
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        if (selected) MaterialTheme.colorScheme.surfaceContainerHighest
                        else Color.Transparent
                    )
                    .selectable(
                        selected = selected,
                        role = Role.Tab,
                        onClick = { onTabSelected(tab) }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(tab.labelRes),
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

/** 全宽「+ 新建对话」主按钮。 */
@Composable
private fun NewChatButton(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.primary)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "+ " + stringResource(R.string.new_chat),
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onPrimary,
            maxLines = 1
        )
    }
}

/** 对话 Tab 线程列表（threads 已由调用方按搜索词过滤）。 */
@Composable
private fun ThreadList(
    threads: List<ChatThreadUi>,
    currentSessionId: String,
    onThreadSelected: (String) -> Unit,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit
) {
    LazyColumn(
        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(threads, key = { thread -> thread.sessionId }) { thread ->
            ChatThreadItem(
                thread = thread,
                isSelected = thread.sessionId == currentSessionId,
                onClick = { onThreadSelected(thread.sessionId) },
                onRename = { newTitle -> onRename(thread.sessionId, newTitle) },
                onDelete = { onDelete(thread.sessionId) }
            )
        }
    }
}

/**
 * 任务 Tab 轻量列表：updatedAt 倒序；搜索词按展示标题匹配（displayName 优先，为空回退 kind 文案）。
 * 无任务时居中空态提示。
 */
@Composable
private fun TaskList(
    userTasks: List<UserTask>,
    searchQuery: String,
    onOpenTaskCenter: () -> Unit
) {
    if (userTasks.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.sidebar_tasks_empty),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    // kind 兜底标题本地化：与任务中心卡片同契约（UserTaskLabels.kt）
    val kindTitles = UserTaskKind.entries
        .map { kind -> kind to stringResource(userTaskTitleRes(kind)) }
        .toMap()
    val visibleTasks = remember(userTasks, searchQuery, kindTitles) {
        userTasks
            .filter { task ->
                matchesTaskQuery(task.displayName ?: kindTitles.getValue(task.kind), searchQuery)
            }
            .sortedByDescending { task -> task.updatedAt }
    }
    LazyColumn(
        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(visibleTasks, key = { task -> task.id }) { task ->
            SidebarTaskRow(
                task = task,
                title = task.displayName ?: kindTitles.getValue(task.kind),
                onClick = onOpenTaskCenter
            )
        }
    }
}

/** 任务 Tab 搜索匹配：空搜索词全量放行，否则按展示标题 contains（ignoreCase），与线程过滤同口径。 */
private fun matchesTaskQuery(displayTitle: String, query: String): Boolean =
    query.isBlank() || displayTitle.contains(query, ignoreCase = true)

/** 任务行：状态点 + 标题 / 状态文案（有进度文案则并列）+ chevron；整行点击进任务中心。 */
@Composable
private fun SidebarTaskRow(
    task: UserTask,
    title: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(taskStatusDotColor(task.status))
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = title,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val statusText = stringResource(userTaskStatusRes(task.status))
            val progressText = task.progressText
            Text(
                text = if (progressText.isNullOrBlank()) statusText
                else statusText + " · " + progressText,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(12.dp)
        )
    }
}

/** 任务状态点：进行中绿、等待/暂停琥珀、失败红、终态灰。 */
@Composable
private fun taskStatusDotColor(status: UserTaskStatus): Color = when (status) {
    UserTaskStatus.RUNNING -> MaterialTheme.colorScheme.primary
    UserTaskStatus.PENDING,
    UserTaskStatus.PAUSED,
    -> MaterialTheme.colorScheme.tertiary
    UserTaskStatus.FAILED -> MaterialTheme.colorScheme.error
    UserTaskStatus.COMPLETED,
    UserTaskStatus.CANCELLED,
    -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Suppress("LongMethod") // Item row + overflow menu + rename/delete dialogs
@Composable
private fun ChatThreadItem(
    thread: ChatThreadUi,
    isSelected: Boolean,
    onClick: () -> Unit,
    onRename: (String) -> Unit,
    onDelete: () -> Unit
) {
    var showMenu by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }

    if (showRenameDialog) {
        RenameDialog(
            currentTitle = thread.title,
            onConfirm = { newTitle ->
                onRename(newTitle)
                showRenameDialog = false
            },
            onDismiss = { showRenameDialog = false }
        )
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text(stringResource(R.string.delete_chat_title)) },
            text = { Text(stringResource(R.string.delete_chat_confirm, thread.title)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDelete()
                        showDeleteDialog = false
                    }
                ) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (isSelected) MaterialTheme.colorScheme.surfaceContainerHigh
                else Color.Transparent
            )
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = thread.title,
                fontSize = 15.sp,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (isSelected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface
            )
            if (thread.lastMessagePreview.isNotBlank()) {
                Text(
                    text = thread.lastMessagePreview,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                    maxLines = 1,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }

        Box {
            IconButton(onClick = { showMenu = true }) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = stringResource(R.string.chat_options),
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                )
            }
            DropdownMenu(
                expanded = showMenu,
                onDismissRequest = { showMenu = false }
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.rename_chat)) },
                    onClick = {
                        showMenu = false
                        showRenameDialog = true
                    }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.delete_chat)) },
                    onClick = {
                        showMenu = false
                        showDeleteDialog = true
                    }
                )
            }
        }
    }
}

@Composable
private fun RenameDialog(
    currentTitle: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember(currentTitle) { mutableStateOf(currentTitle) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rename_chat)) },
        text = {
            BasicTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                textStyle = TextStyle(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 16.sp
                ),
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(text.trim()) },
                enabled = text.trim().isNotBlank()
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}

/** 侧栏 Tab：[labelRes] = 分段文案，[searchPlaceholderRes] = 该 Tab 搜索框 placeholder。 */
private enum class SidebarTab(
    @StringRes val labelRes: Int,
    @StringRes val searchPlaceholderRes: Int
) {
    CHATS(R.string.sidebar_tab_chats, R.string.search_history),
    TASKS(R.string.sidebar_tab_tasks, R.string.sidebar_search_tasks),
}

/**
 * 聊天线程 UI 数据类
 */
data class ChatThreadUi(
    val sessionId: String,
    val title: String,
    val lastMessagePreview: String = "",
    val updatedAt: Long = System.currentTimeMillis(),
    val isSelected: Boolean = false
)
