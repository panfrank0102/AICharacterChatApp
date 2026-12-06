package com.myagent.app.ui.cardimport

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.myagent.app.data.db.entity.ModelPresetEntity
import com.myagent.app.domain.adapter.AdaptationProgress
import com.myagent.app.domain.adapter.AdaptedWorldbookItem
import com.myagent.app.domain.adapter.CardAdaptationOptions
import com.myagent.app.domain.adapter.CardAdaptationResult
import com.myagent.app.domain.adapter.StatusAdaptationMode
import com.myagent.app.domain.adapter.WorldbookChangeKind
import com.myagent.app.domain.import.CharacterCard
import com.myagent.app.ui.common.CharacterAvatar
import com.myagent.app.ui.common.PresetDropdownField
import com.myagent.app.ui.theme.LocalChatPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 描述摘要的最大展示字符数。 */
private const val DESCRIPTION_PREVIEW_LENGTH = 200

/** 提示词预览的最大展示字符数。 */
private const val PROMPT_PREVIEW_LENGTH = 360

/** 开场白预览的最大展示字符数。 */
private const val GREETING_PREVIEW_LENGTH = 80

/**
 * 角色卡导入预览页：支持直接导入，也支持通过多阶段 AI 自动适配清理酒馆不兼容规则、
 * 优化世界书触发、提取原生状态栏，并导出为新的 `.png` / `.json` 角色卡或直接创建会话。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardImportScreen(onBack: () -> Unit, onImported: (Long) -> Unit) {
    val vm: CardImportViewModel = viewModel()
    val originalCard by vm.card.collectAsState()
    val avatarBytes by vm.avatarBytes.collectAsState()
    val presets by vm.presets.collectAsState()
    val defaultPresetId by vm.defaultPresetId.collectAsState()
    val adapting by vm.adapting.collectAsState()
    val adaptationProgress by vm.adaptationProgress.collectAsState()
    val adaptationResult by vm.adaptationResult.collectAsState()
    val revertedIndexes by vm.revertedItemIndexes.collectAsState()
    val importing by vm.importing.collectAsState()
    val error by vm.error.collectAsState()
    val notice by vm.notice.collectAsState()

    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showAdaptSheet by remember { mutableStateOf(false) }
    var pendingExport by remember { mutableStateOf<CardImportViewModel.ExportedCardPayload?>(null) }

    val exportPngLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/png"),
    ) { uri ->
        val payload = pendingExport
        pendingExport = null
        if (uri != null && payload != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(payload.bytes)
                        } ?: error("无法打开文件")
                    }.isSuccess
                }
                vm.showNotice(if (ok) "已导出新角色卡：${payload.fileName}" else "导出文件失败")
            }
        }
    }

    val exportJsonLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val payload = pendingExport
        pendingExport = null
        if (uri != null && payload != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(payload.bytes)
                        } ?: error("无法打开文件")
                    }.isSuccess
                }
                vm.showNotice(if (ok) "已导出新角色卡：${payload.fileName}" else "导出文件失败")
            }
        }
    }

    LaunchedEffect(error) {
        val message = error ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        vm.clearError()
    }

    LaunchedEffect(notice) {
        val message = notice ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        vm.clearNotice()
    }

    val displayedCard = remember(originalCard, adaptationResult, revertedIndexes) {
        adaptationResult?.buildFinalCard(revertedIndexes) ?: originalCard
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Text(if (adaptationResult != null) "导入角色卡（已适配）" else "导入角色卡")
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack, enabled = !adapting) {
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
        val currentCard = displayedCard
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
                originalDescription = originalCard?.description.orEmpty(),
                avatarBytes = avatarBytes,
                promptPreview = vm.promptPreviewFor(currentCard),
                totalWorldbookCount = vm.totalWorldbookCountFor(currentCard),
                constantWorldbookCount = vm.constantWorldbookCountFor(currentCard),
                keywordlessWorldbookCount = vm.keywordlessWorldbookCountFor(currentCard),
                adapting = adapting,
                adaptationResult = adaptationResult,
                revertedIndexes = revertedIndexes,
                importing = importing,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                onRequestAdapt = { showAdaptSheet = true },
                onDiscardAdaptation = vm::discardAdaptation,
                onToggleRevertItem = vm::toggleRevertWorldbookItem,
                onExportAdaptedCard = {
                    scope.launch {
                        val payload = vm.buildAdaptedExportPayload()
                        if (payload == null) {
                            vm.showNotice("无可导出的适配结果")
                            return@launch
                        }
                        pendingExport = payload
                        if (payload.mimeType == "image/png") {
                            exportPngLauncher.launch(payload.fileName)
                        } else {
                            exportJsonLauncher.launch(payload.fileName)
                        }
                    }
                },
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

    // AI 自动适配配置面板
    if (showAdaptSheet) {
        AdaptConfigSheet(
            presets = presets,
            defaultPresetId = defaultPresetId,
            onDismiss = { showAdaptSheet = false },
            onStart = { presetId, options ->
                showAdaptSheet = false
                vm.startAdaptation(presetId = presetId, options = options)
            },
        )
    }

    // 多阶段适配进度弹窗
    val progress = adaptationProgress
    if (adapting && progress != null) {
        AdaptProgressDialog(
            progress = progress,
            onCancel = vm::cancelAdaptation,
        )
    }
}

@Composable
private fun CardImportContent(
    card: CharacterCard,
    originalDescription: String,
    avatarBytes: ByteArray?,
    promptPreview: String,
    totalWorldbookCount: Int,
    constantWorldbookCount: Int,
    keywordlessWorldbookCount: Int,
    adapting: Boolean,
    adaptationResult: CardAdaptationResult?,
    revertedIndexes: Set<Int>,
    importing: Boolean,
    modifier: Modifier = Modifier,
    onRequestAdapt: () -> Unit,
    onDiscardAdaptation: () -> Unit,
    onToggleRevertItem: (Int) -> Unit,
    onExportAdaptedCard: () -> Unit,
    onImport: (Boolean, Set<Int>, String, Boolean) -> Unit,
) {
    val chatPalette = LocalChatPalette.current
    val hasFirstMes = card.firstMes.isNotBlank()
    var includeFirstMes by remember(card.firstMes) { mutableStateOf(hasFirstMes) }
    var selectedGreetings by remember(card.alternateGreetings) { mutableStateOf(emptySet<Int>()) }
    var customOpeningChecked by remember { mutableStateOf(false) }
    var customOpeningText by remember { mutableStateOf("") }
    var storyEnhancement by remember { mutableStateOf(false) }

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
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (avatarBytes != null) {
                                SmallBadge(text = "PNG 角色头像")
                            }
                            if (adaptationResult != null) {
                                SmallBadge(
                                    text = "AI 已适配",
                                    accent = true,
                                )
                            }
                        }
                    }
                }

                val descToShow = card.description.ifBlank { originalDescription }
                if (descToShow.isNotBlank()) {
                    HorizontalDivider(thickness = 0.5.dp, color = chatPalette.aiCardBorder)
                    Text(
                        text = previewText(descToShow, DESCRIPTION_PREVIEW_LENGTH),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }

        // 2) AI 自动适配入口（未内嵌聊天记录时显示）
        if (!hasChatLog) {
            if (adaptationResult == null) {
                AdaptEntryBanner(
                    enabled = !adapting && !importing,
                    onClick = onRequestAdapt,
                )
            } else {
                AdaptedSummaryCard(
                    result = adaptationResult,
                    revertedIndexes = revertedIndexes,
                    isPngSource = avatarBytes != null,
                    onToggleRevert = onToggleRevertItem,
                    onReAdapt = onRequestAdapt,
                    onDiscard = onDiscardAdaptation,
                    onExport = onExportAdaptedCard,
                )
            }
        }

        // 3) 世界书统计与聊天记录提示卡片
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

        // 4) 导入后的会话提示词预览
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
                    text = "导入后的前置提示词",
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
                if (card.postHistoryInstructions.isNotBlank()) {
                    HorizontalDivider(thickness = 0.5.dp, color = chatPalette.aiCardBorder)
                    Text(
                        text = "导入后的后置提示词",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = previewText(card.postHistoryInstructions, PROMPT_PREVIEW_LENGTH),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // 5) 开场白选择（主开场白 first_mes + 备用开场白 alternate_greetings）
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

        // 6) 自定义开场与剧情增强选项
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

        // 7) 宏替换说明
        Text(
            text = "{{user}} 会在发送时替换为会话设置中的用户称呼（默认\"用户\"）；{{char}} 已替换为卡名。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )

        // 8) 确认导入
        Button(
            onClick = {
                onImport(
                    includeFirstMes,
                    selectedGreetings,
                    if (customOpeningChecked) customOpeningText else "",
                    storyEnhancement,
                )
            },
            enabled = !importing && !adapting,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(
                text = when {
                    importing -> "导入中…"
                    adaptationResult != null -> "使用适配结果创建会话"
                    else -> "确认导入"
                },
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }
    }
}

/** AI 自动适配入口横幅卡片。 */
@Composable
private fun AdaptEntryBanner(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f),
        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Star,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "AI 自动适配角色卡",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = "分阶段清理酒馆前端脚本与无效宏、优化世界书触发关键词与常驻设置、提取原生状态栏，并可导出为新的适配角色卡。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = onClick,
                enabled = enabled,
                shape = RoundedCornerShape(10.dp),
            ) {
                Text("开始 AI 自动适配")
            }
        }
    }
}

/** 适配完成后的结果汇总、逐条撤销与导出新角色卡卡片。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AdaptedSummaryCard(
    result: CardAdaptationResult,
    revertedIndexes: Set<Int>,
    isPngSource: Boolean,
    onToggleRevert: (Int) -> Unit,
    onReAdapt: () -> Unit,
    onDiscard: () -> Unit,
    onExport: () -> Unit,
) {
    var detailsExpanded by remember { mutableStateOf(false) }
    val changedItems = remember(result) {
        result.worldbookItems.withIndex()
            .filter { (_, item) -> item.changeKind != WorldbookChangeKind.UNCHANGED }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f),
        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "AI 自动适配完成",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onReAdapt) { Text("重跑") }
                TextButton(onClick = onDiscard) { Text("恢复原卡") }
            }

            Text(
                text = result.diagnosisSummary,
                style = MaterialTheme.typography.bodySmall,
            )

            if (result.firstMesChangedReason.isNotBlank()) {
                Text(
                    text = "开场白：${result.firstMesChangedReason}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // 变更统计标签
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SmallBadge("扫描 ${result.recommendedSettings.scanCount} 条 · 递归 ${result.recommendedSettings.recursionDepth}")
                if (result.extractedStatusTemplate != null) {
                    SmallBadge(
                        "原生状态栏 ${result.extractedStatusTemplate.sections.size}分区/${result.extractedStatusTemplate.fieldCount}字段",
                        accent = true,
                    )
                }
                val metaCount = result.countByKind(WorldbookChangeKind.META_UPDATED)
                val rewriteCount = result.countByKind(WorldbookChangeKind.REWRITTEN)
                val dropCount = result.countByKind(WorldbookChangeKind.DROPPED)
                val addCount = result.countByKind(WorldbookChangeKind.ADDED)
                if (metaCount > 0) SmallBadge("优化触发 $metaCount")
                if (rewriteCount > 0) SmallBadge("重写 $rewriteCount")
                if (dropCount > 0) SmallBadge("移除 $dropCount")
                if (addCount > 0) SmallBadge("新增 $addCount")
            }

            Text(
                text = "本次适配消耗：发送 ${result.totalPromptTokens} · 生成 ${result.totalCompletionTokens} tokens",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (result.warnings.isNotEmpty()) {
                Text(
                    text = "提示：${result.warnings.joinToString("；")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            // 导出为新角色卡文件按钮（PNG 卡导出 .png，JSON 卡导出 .json）
            OutlinedButton(
                onClick = onExport,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
            ) {
                Text(
                    text = if (isPngSource) {
                        "保存为新的适配角色卡（.png）"
                    } else {
                        "保存为新的适配角色卡（.json）"
                    },
                )
            }

            // 展开查看状态栏模板与世界书逐条改动（支持单条撤销）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { detailsExpanded = !detailsExpanded }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "查看改动明细（${changedItems.size} 条世界书变更）",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = if (detailsExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }

            AnimatedVisibility(visible = detailsExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    result.extractedStatusTemplate?.let { template ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface,
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = "提取的自定义状态栏模板",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                template.sections.forEach { sec ->
                                    Text(
                                        text = "· ${sec.title}：${sec.fields.joinToString(" / ") { it.name }}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    changedItems.forEach { (listIdx, item) ->
                        WorldbookDiffRow(
                            item = item,
                            reverted = listIdx in revertedIndexes,
                            onToggleRevert = { onToggleRevert(listIdx) },
                        )
                    }
                }
            }
        }
    }
}

/** 单条世界书变更行（支持一键撤销恢复原条目）。 */
@Composable
private fun WorldbookDiffRow(
    item: AdaptedWorldbookItem,
    reverted: Boolean,
    onToggleRevert: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SmallBadge(
                        text = if (reverted) "已撤销" else item.changeKind.badge,
                        accent = !reverted && item.changeKind != WorldbookChangeKind.DROPPED,
                    )
                    Text(
                        text = item.adapted?.comment ?: item.original?.comment ?: "条目",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (item.reason.isNotBlank()) {
                    Text(
                        text = item.reason,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            TextButton(onClick = onToggleRevert) {
                Text(
                    text = if (reverted) "应用" else "撤销",
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

/** AI 自动适配配置底部表单。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AdaptConfigSheet(
    presets: List<ModelPresetEntity>,
    defaultPresetId: Long?,
    onDismiss: () -> Unit,
    onStart: (Long?, CardAdaptationOptions) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedPresetId by remember(defaultPresetId, presets) {
        mutableStateOf(defaultPresetId ?: presets.firstOrNull()?.id)
    }
    var statusMode by remember { mutableStateOf(StatusAdaptationMode.OPTIMIZED_TEMPLATE) }
    var compressVerbose by remember { mutableStateOf(false) }
    var userNote by remember { mutableStateOf("") }

    val selectedPresetName = presets.firstOrNull { it.id == selectedPresetId }?.name
        ?: if (presets.isEmpty()) "请先在全局设置配置模型预设" else "默认预设"

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "AI 自动适配配置",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )

            // 1) 选择模型预设
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("适配模型预设", style = MaterialTheme.typography.titleSmall)
                PresetDropdownField(
                    selectedName = selectedPresetName,
                    defaultLabel = "跟随全局默认预设",
                    presets = presets,
                    onSelect = { id -> selectedPresetId = id },
                )
            }

            // 2) 状态栏适配目标（3A）
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("状态栏适配方式", style = MaterialTheme.typography.titleSmall)
                StatusAdaptationMode.entries.forEach { mode ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { statusMode = mode }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = statusMode == mode,
                            onClick = { statusMode = mode },
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(mode.label, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = mode.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // 3) 世界书改写力度（4A）
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("精简压缩冗长世界书", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "关闭时保护背景原文一字不改（仅修关键词与冲突脚本）；开启后会压缩超过 1500 字的冗长条目",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = compressVerbose,
                    onCheckedChange = { compressVerbose = it },
                )
            }

            // 4) 可选额外说明
            OutlinedTextField(
                value = userNote,
                onValueChange = { userNote = it.take(200) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("额外适配要求（可选）") },
                placeholder = { Text("例如：尽量减少常驻条目以省 Token") },
                maxLines = 2,
            )

            Spacer(modifier = Modifier.height(2.dp))
            Button(
                onClick = {
                    onStart(
                        selectedPresetId,
                        CardAdaptationOptions(
                            statusMode = statusMode,
                            compressVerboseWorldbook = compressVerbose,
                            userNote = userNote.trim(),
                        ),
                    )
                },
                enabled = presets.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text("开始适配", modifier = Modifier.padding(vertical = 4.dp))
            }
        }
    }
}

/** 多阶段适配实时进度对话框（支持随时取消）。 */
@Composable
private fun AdaptProgressDialog(
    progress: AdaptationProgress,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(progress.stageTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = progress.detail,
                    style = MaterialTheme.typography.bodySmall,
                )
                LinearProgressIndicator(
                    progress = { progress.fraction },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "进度：${progress.completedSteps} / ${progress.totalSteps}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (progress.promptTokens > 0 || progress.completionTokens > 0) {
                        Text(
                            text = "已用 ${progress.promptTokens + progress.completionTokens} tokens",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text("取消")
            }
        },
    )
}

@Composable
private fun SmallBadge(text: String, accent: Boolean = false) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (accent) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        contentColor = if (accent) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** 截断过长文本，超出长度时在末尾追加省略号。 */
private fun previewText(text: String, maxLength: Int): String =
    if (text.length <= maxLength) text else text.take(maxLength) + "…"
