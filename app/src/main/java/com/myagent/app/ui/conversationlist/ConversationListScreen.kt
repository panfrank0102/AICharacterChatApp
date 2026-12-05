package com.myagent.app.ui.conversationlist

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.myagent.app.data.db.dao.ConversationWithPreview
import com.myagent.app.data.db.entity.ConversationEntity
import com.myagent.app.data.storage.AvatarStorage
import com.myagent.app.domain.chat.ConversationPreviewFormatter
import com.myagent.app.domain.import.CharacterCardParser
import com.myagent.app.ui.cardimport.ImportState
import com.myagent.app.ui.common.CharacterAvatar
import com.myagent.app.ui.theme.LocalChatPalette
import kotlinx.coroutines.launch

/**
 * 会话列表页：展示全部会话（含角色头像、最新消息摘要、相对时间），
 * 支持新建、进入会话、长按底部菜单管理（设置 / 重命名 / 删除），并提供角色卡导入与全局设置入口。
 *
 * @param onOpenChat 打开指定会话的聊天页。
 * @param onOpenSessionSettings 打开指定会话的设置页。
 * @param onOpenSettings 打开全局设置页。
 * @param onImportCard 角色卡解析成功后跳转导入预览页。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationListScreen(
    onOpenChat: (Long) -> Unit,
    onOpenSessionSettings: (Long) -> Unit = {},
    onOpenSettings: () -> Unit,
    onImportCard: () -> Unit,
) {
    val vm: ConversationListViewModel = viewModel()
    val conversations by vm.conversations.collectAsState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    // 通过系统文件选择器读取角色卡（PNG 内嵌卡数据或 JSON 文件），解析成功后暂存卡片与 PNG 原图字节并跳转预览页。
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val bytes = runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input -> input.readBytes() }
                }.getOrNull()
                if (bytes == null) {
                    snackbarHostState.showSnackbar("读取文件失败")
                    return@launch
                }
                val card = runCatching { CharacterCardParser.parse(bytes) }.getOrElse { e ->
                    snackbarHostState.showSnackbar(e.message ?: "角色卡解析失败")
                    return@launch
                }
                ImportState.pendingCard = card
                ImportState.pendingAvatarBytes = if (AvatarStorage.isPngBytes(bytes)) bytes else null
                onImportCard()
            }
        }
    }

    val launchImport: () -> Unit = {
        importLauncher.launch(arrayOf("image/png", "application/json"))
    }

    var managedConversation by remember { mutableStateOf<ConversationEntity?>(null) }
    var renameConversation by remember { mutableStateOf<ConversationEntity?>(null) }
    var deleteConversation by remember { mutableStateOf<ConversationEntity?>(null) }
    var renameText by remember { mutableStateOf("") }

    // 新建会话对话框状态（标题可留空；剧情增强创建后不可更改）。
    var showCreateDialog by remember { mutableStateOf(false) }
    var createTitle by remember { mutableStateOf("") }
    var createStoryEnhancement by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Text(
                            text = "酒馆会话",
                            fontWeight = FontWeight.SemiBold,
                        )
                    },
                    actions = {
                        TextButton(onClick = launchImport) {
                            Text("导入角色卡")
                        }
                        IconButton(onClick = onOpenSettings) {
                            Icon(Icons.Default.Settings, contentDescription = "全局设置")
                        }
                    },
                )
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            if (conversations.isNotEmpty()) {
                FloatingActionButton(
                    onClick = { showCreateDialog = true },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Icon(Icons.Default.Add, contentDescription = "新建会话")
                }
            }
        },
    ) { innerPadding ->
        if (conversations.isEmpty()) {
            EmptyConversationPlaceholder(
                onCreate = { showCreateDialog = true },
                onImport = launchImport,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            )
        } else {
            val nowMillis = remember(conversations) { System.currentTimeMillis() }
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 88.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(items = conversations, key = { it.conversation.id }) { item ->
                    ConversationListItem(
                        item = item,
                        relativeTimeText = ConversationPreviewFormatter.formatRelativeTime(
                            timestampMillis = item.conversation.updatedAt,
                            nowMillis = nowMillis,
                        ),
                        onClick = { onOpenChat(item.conversation.id) },
                        onLongClick = { managedConversation = item.conversation },
                    )
                }
            }
        }
    }

    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("新建会话") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = createTitle,
                        onValueChange = { createTitle = it },
                        label = { Text("会话标题（可留空）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { createStoryEnhancement = !createStoryEnhancement }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = createStoryEnhancement,
                            onCheckedChange = { createStoryEnhancement = it },
                        )
                        Column {
                            Text("剧情增强", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = "开启后不可更改；每轮回复生成剧情总结以节省 Token 与上下文",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showCreateDialog = false
                        val title = createTitle.trim()
                        val enhancement = createStoryEnhancement
                        createTitle = ""
                        createStoryEnhancement = false
                        scope.launch {
                            val id = vm.createConversation(title, enhancement)
                            onOpenChat(id)
                        }
                    },
                ) {
                    Text("创建")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) {
                    Text("取消")
                }
            },
        )
    }

    // 长按会话底部操作菜单
    managedConversation?.let { conversation ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { managedConversation = null },
            sheetState = sheetState,
        ) {
            Column(modifier = Modifier.padding(bottom = 20.dp)) {
                val displayTitle = conversation.title.ifBlank { "新会话" }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CharacterAvatar(
                        name = displayTitle,
                        avatarPath = conversation.avatarPath,
                        size = 40.dp,
                        shape = RoundedCornerShape(12.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = displayTitle,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (conversation.storyEnhancement) {
                            Text(
                                text = "剧情增强模式",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant,
                )

                ListItem(
                    headlineContent = { Text("会话设置") },
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    modifier = Modifier.clickable {
                        val id = conversation.id
                        managedConversation = null
                        onOpenSessionSettings(id)
                    },
                )
                ListItem(
                    headlineContent = { Text("重命名") },
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    modifier = Modifier.clickable {
                        renameText = conversation.title
                        renameConversation = conversation
                        managedConversation = null
                    },
                )
                ListItem(
                    headlineContent = {
                        Text(
                            text = "删除会话",
                            color = MaterialTheme.colorScheme.error,
                        )
                    },
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    modifier = Modifier.clickable {
                        deleteConversation = conversation
                        managedConversation = null
                    },
                )
            }
        }
    }

    renameConversation?.let { conversation ->
        AlertDialog(
            onDismissRequest = { renameConversation = null },
            title = { Text("重命名会话") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("会话标题") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = renameText.isNotBlank(),
                    onClick = {
                        val newTitle = renameText.trim()
                        if (newTitle.isNotEmpty()) {
                            vm.rename(conversation.id, newTitle)
                        }
                        renameConversation = null
                    },
                ) {
                    Text("确认")
                }
            },
            dismissButton = {
                TextButton(onClick = { renameConversation = null }) {
                    Text("取消")
                }
            },
        )
    }

    deleteConversation?.let { conversation ->
        AlertDialog(
            onDismissRequest = { deleteConversation = null },
            title = { Text("删除会话") },
            text = { Text("删除该会话？聊天记录与世界书将一并删除，此操作不可撤销。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.delete(conversation.id)
                        deleteConversation = null
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Text("删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConversation = null }) {
                    Text("取消")
                }
            },
        )
    }
}

/** 空状态引导页：提供图标与导入角色卡 / 新建会话快捷入口。 */
@Composable
private fun EmptyConversationPlaceholder(
    onCreate: () -> Unit,
    onImport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Surface(
            modifier = Modifier.size(68.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Default.Star,
                    contentDescription = null,
                    modifier = Modifier.size(32.dp),
                )
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "酒馆此刻很安静",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "导入一张 PNG / JSON 角色卡，或直接新建会话开启故事",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(22.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onImport) {
                Text("导入角色卡")
            }
            Button(onClick = onCreate) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("新建会话")
            }
        }
    }
}

/**
 * 单个会话卡片：左侧角色头像（PNG 原图或首字渐变），右侧标题、剧情徽章、相对时间与最后一条消息单行预览；
 * 开启剧情增强的会话左侧带精致竖色条。单击进入会话，长按弹出底部管理菜单。
 */
@Composable
private fun ConversationListItem(
    item: ConversationWithPreview,
    relativeTimeText: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val conversation = item.conversation
    val chatPalette = LocalChatPalette.current
    val displayTitle = conversation.title.ifBlank { "新会话" }
    val preview = remember(item.lastMessageContent, item.lastMessageRole) {
        ConversationPreviewFormatter.formatLastMessagePreview(
            content = item.lastMessageContent,
            role = item.lastMessageRole,
        )
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ConversationCardShape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            ),
        shape = ConversationCardShape,
        color = chatPalette.aiCardContainer,
        border = BorderStroke(0.6.dp, chatPalette.aiCardBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (conversation.storyEnhancement) {
                Box(
                    modifier = Modifier
                        .width(3.5.dp)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.primary),
                )
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CharacterAvatar(
                    name = displayTitle,
                    avatarPath = conversation.avatarPath,
                    size = 48.dp,
                    shape = RoundedCornerShape(14.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = displayTitle,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (conversation.storyEnhancement) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                contentColor = MaterialTheme.colorScheme.primary,
                            ) {
                                Text(
                                    text = "剧情",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                )
                            }
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        Text(
                            text = relativeTimeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = preview,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private val ConversationCardShape = RoundedCornerShape(16.dp)
