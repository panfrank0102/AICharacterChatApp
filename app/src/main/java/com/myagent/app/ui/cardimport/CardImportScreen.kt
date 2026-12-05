package com.myagent.app.ui.cardimport

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.myagent.app.domain.import.CharacterCard
import com.myagent.app.ui.common.CharacterAvatar
import com.myagent.app.ui.theme.LocalChatPalette

/** 描述摘要的最大展示字符数。 */
private const val DESCRIPTION_PREVIEW_LENGTH = 200

/** 提示词预览的最大展示字符数。 */
private const val PROMPT_PREVIEW_LENGTH = 300

/** 开场白预览的最大展示字符数。 */
private const val GREETING_PREVIEW_LENGTH = 80

/**
 * 角色卡导入预览页。
 *
 * 展示待导入卡片的头像（PNG 角色卡）、名称、作者/版本、描述摘要、世界书统计、导入后的会话提示词，
 * 并提供备用开场白多选、自定义开场输入与剧情增强选项，确认后创建会话并跳转到新会话的聊天页。
 *
 * @param onBack 返回上一页。
 * @param onImported 导入成功后的回调，参数为新建会话 id。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardImportScreen(onBack: () -> Unit, onImported: (Long) -> Unit) {
    val vm: CardImportViewModel = viewModel()
    val card by vm.card.collectAsState()
    val avatarBytes by vm.avatarBytes.collectAsState()
    val importing by vm.importing.collectAsState()
    val error by vm.error.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(error) {
        val message = error ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        vm.clearError()
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("导入角色卡") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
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
    ) { innerPadding ->
        val currentCard = card
        if (currentCard == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("未选择角色卡，请返回会话列表重新选择")
            }
        } else {
            CardImportContent(
                card = currentCard,
                avatarBytes = avatarBytes,
                promptPreview = vm.promptPreview,
                totalWorldbookCount = vm.totalWorldbookCount,
                constantWorldbookCount = vm.constantWorldbookCount,
                keywordlessWorldbookCount = vm.keywordlessWorldbookCount,
                importing = importing,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                onImport = { includeFirstMes, selectedIndexes, customOpening, storyEnhancement ->
                    vm.import(
                        includeFirstMes = includeFirstMes,
                        selectedGreetingIndexes = selectedIndexes,
                        customOpening = customOpening,
                        storyEnhancement = storyEnhancement,
                        onDone = onImported,
                    )
                },
            )
        }
    }
}

@Composable
private fun CardImportContent(
    card: CharacterCard,
    avatarBytes: ByteArray?,
    promptPreview: String,
    totalWorldbookCount: Int,
    constantWorldbookCount: Int,
    keywordlessWorldbookCount: Int,
    importing: Boolean,
    modifier: Modifier = Modifier,
    onImport: (Boolean, Set<Int>, String, Boolean) -> Unit,
) {
    val chatPalette = LocalChatPalette.current
    val hasFirstMes = card.firstMes.isNotBlank()
    // 卡片带有 first_mes 时默认勾选（若同时有备用开场白，用户可按需改选备用开场白并取消勾选默认开场白）。
    var includeFirstMes by remember(card) { mutableStateOf(hasFirstMes) }
    var selectedGreetings by remember { mutableStateOf(emptySet<Int>()) }
    var customOpeningChecked by remember { mutableStateOf(false) }
    var customOpeningText by remember { mutableStateOf("") }
    var storyEnhancement by remember { mutableStateOf(false) }

    // 卡片内嵌本应用导出的聊天记录时：导入会恢复聊天记录与会话设置，开场白/自定义开场/剧情增强选项不再适用。
    val chatMessageCount = card.chat?.messages?.size ?: 0
    val hasChatLog = chatMessageCount > 0

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1) 角色头图与基本信息卡片
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = chatPalette.aiCardContainer,
            border = BorderStroke(0.6.dp, chatPalette.aiCardBorder),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    CharacterAvatar(
                        name = card.name,
                        avatarBytes = avatarBytes,
                        size = 72.dp,
                        shape = RoundedCornerShape(16.dp),
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = card.name,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val creatorAndVersion = buildList {
                            if (card.creator.isNotBlank()) add("作者：${card.creator}")
                            if (card.characterVersion.isNotBlank()) add("版本：${card.characterVersion}")
                        }.joinToString(" · ")
                        if (creatorAndVersion.isNotEmpty()) {
                            Text(
                                text = creatorAndVersion,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (avatarBytes != null) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                contentColor = MaterialTheme.colorScheme.primary,
                            ) {
                                Text(
                                    text = "将保存 PNG 角色头像",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }

                if (card.description.isNotBlank()) {
                    HorizontalDivider(thickness = 0.5.dp, color = chatPalette.aiCardBorder)
                    Text(
                        text = previewText(card.description, DESCRIPTION_PREVIEW_LENGTH),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }

        // 2) 世界书统计与聊天记录提示卡片
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = chatPalette.aiCardContainer,
            border = BorderStroke(0.6.dp, chatPalette.aiCardBorder),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = buildString {
                        append("世界书：共 $totalWorldbookCount 条")
                        if (constantWorldbookCount > 0) {
                            append("（含常驻 $constantWorldbookCount 条）")
                        }
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                if (keywordlessWorldbookCount > 0) {
                    Text(
                        text = "注意：有 $keywordlessWorldbookCount 条普通条目没有关键词，导入后将暂时不会触发，" +
                            "可在世界书中补充关键词或开启常驻",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (hasChatLog) {
                    Text(
                        text = "该卡包含 $chatMessageCount 条聊天记录，导入时将一并恢复；" +
                            "开场白、自定义开场与剧情增强选项已隐藏（会话设置随记录恢复）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        // 3) 导入后的会话提示词预览
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = chatPalette.aiCardContainer,
            border = BorderStroke(0.6.dp, chatPalette.aiCardBorder),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "导入后的会话提示词",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = if (promptPreview.isEmpty()) {
                        "（无）"
                    } else {
                        previewText(promptPreview, PROMPT_PREVIEW_LENGTH)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // 4) 开场白选择（主开场白 first_mes + 备用开场白 alternate_greetings；未内嵌聊天记录时显示）
        if (!hasChatLog && (hasFirstMes || card.alternateGreetings.isNotEmpty())) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = chatPalette.aiCardContainer,
                border = BorderStroke(0.6.dp, chatPalette.aiCardBorder),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "开场白（勾选项将作为 AI 初始消息插入）",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (hasFirstMes) {
                        val cleanedFirstMes = remember(card.firstMes, card.name) {
                            card.firstMes.replace("{{char}}", card.name).trim()
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { includeFirstMes = !includeFirstMes }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Checkbox(
                                checked = includeFirstMes,
                                onCheckedChange = { includeFirstMes = it },
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "默认开场白（${cleanedFirstMes.length} 字）",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    text = previewText(cleanedFirstMes, GREETING_PREVIEW_LENGTH),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    card.alternateGreetings.forEachIndexed { index, greeting ->
                        val checked = index in selectedGreetings
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    selectedGreetings = if (checked) {
                                        (selectedGreetings - index).toSet()
                                    } else {
                                        (selectedGreetings + index).toSet()
                                    }
                                }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { isChecked ->
                                    selectedGreetings = if (isChecked) {
                                        (selectedGreetings + index).toSet()
                                    } else {
                                        (selectedGreetings - index).toSet()
                                    }
                                },
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "备用开场白 ${index + 1}（${greeting.length} 字）",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    text = previewText(greeting, GREETING_PREVIEW_LENGTH),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 5) 自定义开场与剧情增强选项
        if (!hasChatLog) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = chatPalette.aiCardContainer,
                border = BorderStroke(0.6.dp, chatPalette.aiCardBorder),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { customOpeningChecked = !customOpeningChecked },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = customOpeningChecked,
                            onCheckedChange = { customOpeningChecked = it },
                        )
                        Text(
                            text = "自定义开场（作为第一条用户消息插入）",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    if (customOpeningChecked) {
                        OutlinedTextField(
                            value = customOpeningText,
                            onValueChange = { customOpeningText = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("输入开场内容…") },
                            minLines = 3,
                            maxLines = 4,
                        )
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = chatPalette.aiCardBorder)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { storyEnhancement = !storyEnhancement },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = storyEnhancement,
                            onCheckedChange = { storyEnhancement = it },
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "剧情增强",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = "开启后不可更改；每轮回复生成剧情总结以节省 Token 与上下文",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        // 6) 宏替换说明
        Text(
            text = "{{user}} 会在发送时替换为会话设置中的用户称呼（默认\"用户\"）；{{char}} 已替换为卡名。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )

        // 7) 确认导入
        Button(
            onClick = {
                onImport(
                    includeFirstMes,
                    selectedGreetings,
                    if (customOpeningChecked) customOpeningText else "",
                    storyEnhancement,
                )
            },
            enabled = !importing,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(
                text = if (importing) "导入中…" else "确认导入",
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }
    }
}

/** 截断过长文本，超出长度时在末尾追加省略号。 */
private fun previewText(text: String, maxLength: Int): String =
    if (text.length <= maxLength) text else text.take(maxLength) + "…"
