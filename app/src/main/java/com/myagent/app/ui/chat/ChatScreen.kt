package com.myagent.app.ui.chat

import android.content.ClipData
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.myagent.app.data.db.entity.MessageEntity
import com.myagent.app.domain.chat.WorldbookTitles
import com.myagent.app.ui.common.CharacterAvatar
import com.myagent.app.ui.theme.LocalChatPalette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 用户消息的 role 取值。 */
private const val ROLE_USER = "user"

/** AI 回复消息的 role 取值。 */
private const val ROLE_ASSISTANT = "assistant"

/** 流式气泡在 LazyColumn 中的固定 key。 */
private const val STREAMING_ITEM_KEY = "streaming"

/** 当前弹窗/底部操作菜单选中的消息上下文。 */
private data class MessageActionTarget(
    val message: MessageEntity,
    val canRegenerate: Boolean,
)

/**
 * 聊天页：展示当前会话的消息列表，支持流式输出、停止生成、重新生成、复制与删除。
 *
 * 采用非对称双排版：用户消息为右对齐紧凑气泡，AI 回复为宽幅剧场卡片（内嵌轻量 Markdown、
 * HUD 状态栏、可折叠剧情总结与 AVG 风格剧情分支），底部操作区克制收拢，长按或点 `⋮`
 * 通过底部操作菜单管理消息。
 *
 * @param onBack 返回上一页。
 * @param onOpenSessionSettings 打开当前会话的设置页。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    onBack: () -> Unit,
    onOpenSessionSettings: () -> Unit,
) {
    val vm: ChatViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                ChatViewModel(createSavedStateHandle())
            }
        },
    )

    val page by vm.page.collectAsState()
    val conversation by vm.conversation.collectAsState()
    val inputText by vm.inputText.collectAsState()
    val streaming by vm.streaming.collectAsState()
    val streamingText by vm.streamingText.collectAsState()
    val statusStreamText by vm.statusStreamText.collectAsState()
    val error by vm.error.collectAsState()
    val notice by vm.notice.collectAsState()

    val snackbarHostState = remember { SnackbarHostState() }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var actionTarget by remember { mutableStateOf<MessageActionTarget?>(null) }
    var pendingDeleteId by remember { mutableStateOf<Long?>(null) }

    /** 当前展开 token 详情的消息 id（同时只展开一条）；null=全部收起。 */
    var expandedUsageId by remember { mutableStateOf<Long?>(null) }

    /** 当前展开世界书详情的消息 id（只有最新一条 AI 有按钮）；null=收起。 */
    var expandedWorldbookId by remember { mutableStateOf<Long?>(null) }

    val showScrollToBottom by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 220
        }
    }

    LaunchedEffect(error) {
        val message = error ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = message,
            actionLabel = "重试",
        )
        if (result == SnackbarResult.ActionPerformed) {
            vm.retry()
        }
        vm.clearError()
    }

    LaunchedEffect(notice) {
        val message = notice ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message = message)
        vm.clearNotice()
    }

    val titleText = conversation?.title?.ifBlank { "新会话" } ?: "聊天"
    val avatarPath = conversation?.avatarPath.orEmpty()

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CharacterAvatar(
                                name = titleText,
                                avatarPath = avatarPath,
                                size = 34.dp,
                            )
                            Column {
                                Text(
                                    text = titleText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (conversation?.storyEnhancement == true) {
                                    Text(
                                        text = "剧情增强模式",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "返回",
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = onOpenSessionSettings) {
                            Icon(imageVector = Icons.Default.Settings, contentDescription = "会话设置")
                        }
                    },
                )
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                )
            }
        },
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState)
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding(),
        ) {
            val latestAssistantId = page.messages.lastOrNull { it.role == ROLE_ASSISTANT }?.id

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    reverseLayout = true,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // 流式卡片只在最新页展示；翻到旧页时隐藏，用户回到最新页即可继续查看。
                    if (streaming && !page.hasNewer) {
                        item(key = STREAMING_ITEM_KEY) {
                            AssistantMessageCard(
                                characterName = titleText,
                                avatarPath = avatarPath,
                                content = streamingText,
                                streamingStatusText = statusStreamText,
                                isStreaming = true,
                                isLatestAssistant = true,
                                showRegenerate = false,
                                onCopy = {},
                                onRegenerate = {},
                                onOpenMenu = null,
                            )
                        }
                    }

                    items(page.messages.asReversed(), key = { it.id }) { message ->
                        val isLastMessage = message.id == page.messages.lastOrNull()?.id
                        val isAssistant = message.role == ROLE_ASSISTANT
                        val isLatestAssistant = isAssistant && !page.hasNewer && message.id == latestAssistantId
                        val canRegenerate = !streaming && isAssistant && !page.hasNewer && isLastMessage

                        if (!isAssistant) {
                            UserMessageBubble(
                                content = message.content,
                                onLongClick = {
                                    actionTarget = MessageActionTarget(
                                        message = message,
                                        canRegenerate = false,
                                    )
                                },
                            )
                        } else {
                            val usageText = tokenUsageText(message)
                            val worldbookTitles = remember(message.worldbookTitles) {
                                if (message.worldbookTitles.isBlank()) {
                                    null
                                } else {
                                    WorldbookTitles.decode(message.worldbookTitles)
                                }
                            }
                            AssistantMessageCard(
                                characterName = titleText,
                                avatarPath = avatarPath,
                                content = message.content,
                                summary = message.summary,
                                branches = message.branches,
                                isStreaming = false,
                                isLatestAssistant = isLatestAssistant,
                                tokenUsageText = usageText,
                                showUsageChip = usageText.isNotBlank(),
                                usageExpanded = expandedUsageId == message.id,
                                onUsageClick = {
                                    expandedUsageId = if (expandedUsageId == message.id) null else message.id
                                },
                                worldbookCount = worldbookTitles?.size,
                                showWorldbookChip = worldbookTitles != null && isLatestAssistant,
                                worldbookText = worldbookText(worldbookTitles),
                                worldbookExpanded = expandedWorldbookId == message.id,
                                onWorldbookClick = {
                                    expandedWorldbookId = if (expandedWorldbookId == message.id) null else message.id
                                },
                                showRegenerate = canRegenerate,
                                onCopy = {
                                    copyToClipboard(
                                        clipboard = clipboard,
                                        scope = scope,
                                        snackbarHostState = snackbarHostState,
                                        text = message.content,
                                    )
                                },
                                onRegenerate = { vm.regenerate() },
                                onOpenMenu = {
                                    actionTarget = MessageActionTarget(
                                        message = message,
                                        canRegenerate = canRegenerate,
                                    )
                                },
                                onBranchClick = { branch -> vm.inputText.value = branch },
                            )
                        }
                    }
                }

                // 向上浏览历史时浮现的回到底部按钮
                androidx.compose.animation.AnimatedVisibility(
                    visible = showScrollToBottom,
                    enter = fadeIn() + scaleIn(),
                    exit = fadeOut() + scaleOut(),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 14.dp, bottom = 12.dp),
                ) {
                    SmallFloatingActionButton(
                        onClick = {
                            scope.launch { listState.animateScrollToItem(0) }
                        },
                        shape = CircleShape,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ) {
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = "回到底部",
                        )
                    }
                }
            }

            if (page.totalPages > 1) {
                PagerBar(
                    pageNumber = page.pageNumber,
                    totalPages = page.totalPages,
                    hasOlder = page.hasOlder,
                    hasNewer = page.hasNewer,
                    onOlder = vm::goOlderPage,
                    onNewer = vm::goNewerPage,
                )
            }

            ChatInputBar(
                inputText = inputText,
                streaming = streaming,
                onInputChange = { vm.inputText.value = it },
                onSend = { vm.send() },
                onStop = { vm.stop() },
            )
        }
    }

    // 消息操作底部菜单（长按气泡或点 AI 卡片右上/底部的更多按钮呼出）
    val currentAction = actionTarget
    if (currentAction != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { actionTarget = null },
            sheetState = sheetState,
        ) {
            Column(modifier = Modifier.padding(bottom = 20.dp)) {
                val preview = currentAction.message.content
                    .replace('\n', ' ')
                    .trim()
                    .let { if (it.length > 42) it.take(42) + "…" else it }
                if (preview.isNotEmpty()) {
                    Text(
                        text = preview,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    )
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                }

                ListItem(
                    headlineContent = { Text("复制全文") },
                    leadingContent = {
                        Icon(
                            imageVector = CopyIcon,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    modifier = Modifier.clickable {
                        val content = currentAction.message.content
                        actionTarget = null
                        copyToClipboard(
                            clipboard = clipboard,
                            scope = scope,
                            snackbarHostState = snackbarHostState,
                            text = content,
                        )
                    },
                )

                if (currentAction.canRegenerate) {
                    ListItem(
                        headlineContent = { Text("重新生成") },
                        leadingContent = {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        modifier = Modifier.clickable {
                            actionTarget = null
                            vm.regenerate()
                        },
                    )
                }

                ListItem(
                    headlineContent = {
                        Text(
                            text = "删除此条及之后消息",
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
                        val id = currentAction.message.id
                        actionTarget = null
                        pendingDeleteId = id
                    },
                )
            }
        }
    }

    val deleteTargetId = pendingDeleteId
    if (deleteTargetId != null) {
        AlertDialog(
            onDismissRequest = { pendingDeleteId = null },
            title = { Text(text = "删除消息") },
            text = { Text(text = "删除该消息及之后所有消息？此操作不可撤销。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.deleteFrom(deleteTargetId)
                        pendingDeleteId = null
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Text(text = "删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteId = null }) {
                    Text(text = "取消")
                }
            },
        )
    }
}

/**
 * 用户消息气泡：靠右对齐、不对称圆角，长按呼出操作菜单（复制 / 删除）。
 */
@Composable
private fun UserMessageBubble(
    content: String,
    onLongClick: () -> Unit,
) {
    val chatPalette = LocalChatPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 52.dp),
        horizontalAlignment = Alignment.End,
    ) {
        Surface(
            modifier = Modifier
                .clip(UserBubbleShape)
                .combinedClickable(
                    onClick = {},
                    onLongClick = onLongClick,
                ),
            shape = UserBubbleShape,
            color = chatPalette.userBubbleContainer,
            contentColor = chatPalette.userBubbleContent,
        ) {
            ChatMessageContent(
                content = content,
                enableMarkdown = false,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }
    }
}

/**
 * AI 回复宽幅剧场卡片：提供充裕的横向阅读宽度，内置轻量 Markdown 排版、HUD 状态栏、
 * 可折叠剧情总结、AVG 风格剧情分支，以及克制的底部工具条。
 */
@Composable
private fun AssistantMessageCard(
    characterName: String,
    avatarPath: String,
    content: String,
    isStreaming: Boolean,
    isLatestAssistant: Boolean,
    showRegenerate: Boolean,
    onCopy: () -> Unit,
    onRegenerate: () -> Unit,
    onOpenMenu: (() -> Unit)?,
    streamingStatusText: String = "",
    summary: String = "",
    branches: String = "",
    tokenUsageText: String = "",
    showUsageChip: Boolean = false,
    usageExpanded: Boolean = false,
    onUsageClick: () -> Unit = {},
    worldbookCount: Int? = null,
    showWorldbookChip: Boolean = false,
    worldbookText: String = "",
    worldbookExpanded: Boolean = false,
    onWorldbookClick: () -> Unit = {},
    onBranchClick: (String) -> Unit = {},
) {
    val chatPalette = LocalChatPalette.current
    val branchList = remember(branches) {
        branches.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(AiCardShape)
                .combinedClickable(
                    onClick = {},
                    onLongClick = { onOpenMenu?.invoke() },
                ),
            shape = AiCardShape,
            color = chatPalette.aiCardContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(0.6.dp, chatPalette.aiCardBorder),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // 轻量化卡片头：角色头像 + 名称 + 生成状态
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CharacterAvatar(
                        name = characterName,
                        avatarPath = avatarPath,
                        size = 24.dp,
                    )
                    Text(
                        text = characterName,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (isStreaming) {
                        Text(
                            text = "生成中",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                // 正文与状态栏
                ChatMessageContent(
                    content = content,
                    streamingStatusText = streamingStatusText,
                    isStreamingBody = isStreaming,
                    enableMarkdown = true,
                )

                // 剧情总结（历史默认折叠，最新 AI 可展开）
                if (summary.isNotBlank()) {
                    StorySummaryBlock(
                        summary = summary,
                        initiallyExpanded = isLatestAssistant,
                    )
                }

                // 剧情分支（最新 AI 默认展开，历史折叠收起）
                if (branchList.isNotEmpty()) {
                    BranchOptionsBlock(
                        branches = branchList,
                        initiallyExpanded = isLatestAssistant,
                        onBranchClick = onBranchClick,
                    )
                }

                // 底部轻量操作栏（流式输出期间隐藏）
                if (!isStreaming) {
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = chatPalette.aiCardBorder.copy(alpha = 0.7f),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (showUsageChip) {
                            MetaPillChip(
                                label = "消耗",
                                active = usageExpanded,
                                onClick = onUsageClick,
                            )
                        }
                        if (showWorldbookChip) {
                            val wbLabel = if (worldbookCount != null && worldbookCount > 0) {
                                "世界书 · $worldbookCount"
                            } else {
                                "世界书"
                            }
                            MetaPillChip(
                                label = wbLabel,
                                active = worldbookExpanded,
                                onClick = onWorldbookClick,
                            )
                        }

                        Spacer(modifier = Modifier.weight(1f))

                        CompactIconAction(
                            icon = CopyIcon,
                            contentDescription = "复制",
                            onClick = onCopy,
                        )
                        if (showRegenerate) {
                            CompactIconAction(
                                icon = Icons.Default.Refresh,
                                contentDescription = "重新生成",
                                onClick = onRegenerate,
                            )
                        }
                        if (onOpenMenu != null) {
                            CompactIconAction(
                                icon = Icons.Default.MoreVert,
                                contentDescription = "更多操作",
                                onClick = onOpenMenu,
                            )
                        }
                    }
                }

                // 展开的 Token 详情卡
                AnimatedVisibility(visible = usageExpanded && tokenUsageText.isNotBlank()) {
                    MetaDetailCard(text = tokenUsageText)
                }

                // 展开的世界书详情卡
                AnimatedVisibility(visible = worldbookExpanded && worldbookText.isNotBlank()) {
                    MetaDetailCard(text = worldbookText)
                }
            }
        }
    }
}

/** 底部轻量元信息胶囊芯片（消耗 / 世界书）。 */
@Composable
private fun MetaPillChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val containerColor = if (active) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f)
    }
    val contentColor = if (active) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
        contentColor = contentColor,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
        )
    }
}

/** 卡片底部的紧凑图标操作按钮。 */
@Composable
private fun CompactIconAction(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(17.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Token / 世界书详情展开后的圆角轻底卡片。 */
@Composable
private fun MetaDetailCard(text: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                lineHeight = MaterialTheme.typography.bodySmall.lineHeight,
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
        )
    }
}

/**
 * 底部胶囊式输入区：浅底无硬边框多行输入框 + 圆形发送/停止按钮。
 */
@Composable
private fun ChatInputBar(
    inputText: String,
    streaming: Boolean,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextField(
                    value = inputText,
                    onValueChange = onInputChange,
                    modifier = Modifier.weight(1f),
                    placeholder = {
                        Text(
                            text = "输入消息或行动描写…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        )
                    },
                    textStyle = MaterialTheme.typography.bodyMedium,
                    shape = RoundedCornerShape(24.dp),
                    maxLines = 5,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent,
                    ),
                )

                val canClick = streaming || inputText.isNotBlank()
                val buttonContainer = when {
                    streaming -> MaterialTheme.colorScheme.errorContainer
                    canClick -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.surfaceContainerHighest
                }
                val buttonContent = when {
                    streaming -> MaterialTheme.colorScheme.onErrorContainer
                    canClick -> MaterialTheme.colorScheme.onPrimary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                }

                Surface(
                    modifier = Modifier
                        .padding(bottom = 4.dp)
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(enabled = canClick) {
                            if (streaming) onStop() else onSend()
                        },
                    shape = CircleShape,
                    color = buttonContainer,
                    contentColor = buttonContent,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (streaming) {
                            // 停止图标：干脆的圆角小方块
                            Box(
                                modifier = Modifier
                                    .size(14.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(buttonContent),
                            )
                        } else {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = "发送",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 轻量化分页胶囊条：居中悬停于输入区上方，减少视觉干扰与垂直占位。
 */
@Composable
private fun PagerBar(
    pageNumber: Int,
    totalPages: Int,
    hasOlder: Boolean,
    hasNewer: Boolean,
    onOlder: () -> Unit,
    onNewer: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            ) {
                IconButton(
                    onClick = onOlder,
                    enabled = hasOlder,
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                        contentDescription = "上一页",
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(
                    text = "第 $pageNumber / $totalPages 页",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
                IconButton(
                    onClick = onNewer,
                    enabled = hasNewer,
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = "下一页",
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

/**
 * 把文本写入剪贴板并弹出「已复制」提示（使用新版 Compose [Clipboard] API）。
 */
private fun copyToClipboard(
    clipboard: Clipboard,
    scope: CoroutineScope,
    snackbarHostState: SnackbarHostState,
    text: String,
) {
    scope.launch {
        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("chat_message", text)))
        snackbarHostState.showSnackbar("已复制")
    }
}

/**
 * 可折叠剧情总结卡片：最新 AI 默认展开，历史消息默认折叠成单行摘要，点击平滑展开。
 */
@Composable
private fun StorySummaryBlock(
    summary: String,
    initiallyExpanded: Boolean,
    modifier: Modifier = Modifier,
) {
    val chatPalette = LocalChatPalette.current
    var expanded by rememberSaveable(initiallyExpanded) { mutableStateOf(initiallyExpanded) }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize()
            .clip(RoundedCornerShape(10.dp))
            .clickable { expanded = !expanded },
        shape = RoundedCornerShape(10.dp),
        color = chatPalette.summaryContainer,
        contentColor = chatPalette.summaryContent,
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "剧情总结",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (!expanded) {
                    Text(
                        text = summary.replace('\n', ' ').trim(),
                        style = MaterialTheme.typography.bodySmall,
                        color = chatPalette.summaryContent.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = if (expanded) "收起剧情总结" else "展开剧情总结",
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (expanded) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = chatPalette.summaryContent,
                )
            }
        }
    }
}

/**
 * AVG 风格剧情分支选项：带序号徽章的圆角轻卡片，点击填入输入框（不发送）。
 * 最新 AI 默认展开，历史消息默认折叠避免堆满屏幕。
 */
@Composable
private fun BranchOptionsBlock(
    branches: List<String>,
    initiallyExpanded: Boolean,
    onBranchClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val chatPalette = LocalChatPalette.current
    var expanded by rememberSaveable(initiallyExpanded) { mutableStateOf(initiallyExpanded) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .clickable { expanded = !expanded }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = if (expanded) "剧情分支" else "剧情分支（${branches.size} 个选项）",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                contentDescription = if (expanded) "收起剧情分支" else "展开剧情分支",
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (expanded) {
            branches.forEachIndexed { index, branch ->
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onBranchClick(branch) },
                    shape = RoundedCornerShape(10.dp),
                    color = chatPalette.branchOptionContainer,
                    border = BorderStroke(0.8.dp, chatPalette.branchOptionBorder),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(chatPalette.branchBadgeContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "${index + 1}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = chatPalette.branchBadgeContent,
                            )
                        }
                        Text(
                            text = branch,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

/** 拼出一条 AI 消息的「世界书」详情文本：本轮标题快照逐条列出；未命中时提示。 */
private fun worldbookText(titles: List<String>?): String {
    if (titles == null) return ""
    if (titles.isEmpty()) return "本轮未命中世界书"
    return "本轮命中世界书\n" + titles.joinToString(separator = "\n") { "· $it" }
}

/** 拼出一条 AI 消息的 token 统计文本：正文 / 状态栏 / 剧情总结三路请求分别显示。 */
private fun tokenUsageText(message: MessageEntity): String = listOfNotNull(
    formatTokenLine(
        "正文",
        message.bodyPromptTokens,
        message.bodyCompletionTokens,
        message.bodyTokensEstimated,
    ),
    formatTokenLine(
        "状态栏",
        message.statusPromptTokens,
        message.statusCompletionTokens,
        message.statusTokensEstimated,
    ),
    formatTokenLine(
        "剧情总结",
        message.storyPromptTokens,
        message.storyCompletionTokens,
        message.storyTokensEstimated,
    ),
).joinToString(separator = "\n")

/** 单行 token 统计：「正文 发送 812 · 生成 356」；本地估算时写作「发送约812 · 生成约356」。 */
private fun formatTokenLine(
    label: String,
    promptTokens: Int?,
    completionTokens: Int?,
    estimated: Boolean?,
): String? {
    if (promptTokens == null && completionTokens == null) return null
    val mark = if (estimated == true) "约" else ""
    return "$label 发送$mark${promptTokens ?: 0} · 生成$mark${completionTokens ?: 0}"
}

/** 用户消息气泡的非对称圆角。 */
private val UserBubbleShape = RoundedCornerShape(
    topStart = 18.dp,
    topEnd = 18.dp,
    bottomStart = 18.dp,
    bottomEnd = 4.dp,
)

/** AI 宽幅剧场卡片圆角。 */
private val AiCardShape = RoundedCornerShape(16.dp)

/** 轻量内置复制图标（避免额外引入庞大的 material-icons-extended 依赖）。 */
private val CopyIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "Copy",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        // 后层轮廓（左上）
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(16f, 4f)
            horizontalLineTo(6f)
            curveTo(4.9f, 4f, 4f, 4.9f, 4f, 6f)
            verticalLineTo(16f)
        }
        // 前层矩形（右下）
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(9f, 8f)
            horizontalLineTo(18f)
            curveTo(19.1f, 8f, 20f, 8.9f, 20f, 10f)
            verticalLineTo(19f)
            curveTo(20f, 20.1f, 19.1f, 21f, 18f, 21f)
            horizontalLineTo(9f)
            curveTo(7.9f, 21f, 7f, 20.1f, 7f, 19f)
            verticalLineTo(10f)
            curveTo(7f, 8.9f, 7.9f, 8f, 9f, 8f)
            close()
        }
    }.build()
}
