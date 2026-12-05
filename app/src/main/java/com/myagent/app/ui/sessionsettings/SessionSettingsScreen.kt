package com.myagent.app.ui.sessionsettings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.myagent.app.domain.StatusBarInstructions
import com.myagent.app.domain.statusbar.StatusTemplate
import com.myagent.app.ui.common.PresetDropdownField
import com.myagent.app.ui.common.SettingsNavRow
import com.myagent.app.ui.common.SettingsSectionCard
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** 扫描条数未加载时的兜底值，与需求文档的默认值一致。 */
private const val DEFAULT_SCAN_COUNT = 20

/** 递归深度未加载时的兜底值，与需求文档的默认值一致。 */
private const val DEFAULT_RECURSION_DEPTH = 2

/** 剧情增强发送轮次未加载时的兜底值，与需求文档的默认值一致。 */
private const val DEFAULT_STORY_ROUNDS = 2

/** 扫描条数输入框最多允许输入的字符数（200 为三位数）。 */
private const val SCAN_COUNT_MAX_LENGTH = 3

/**
 * 会话设置页：采用分组卡片布局，涵盖模型预设、人设与提示词、世界书配置、状态栏优化、剧情增强与导出。
 *
 * 所有修改即时写回数据库，从下一条消息起生效。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionSettingsScreen(
    onBack: () -> Unit,
    onOpenPromptEdit: (Long) -> Unit,
    onOpenPostHistoryEdit: (Long) -> Unit,
    onOpenWorldbook: () -> Unit,
    onOpenStatusBodyInstruction: (Long) -> Unit,
    onOpenStatusBarInstruction: (Long) -> Unit,
    onOpenStatusTemplate: (Long) -> Unit,
) {
    val vm: SessionSettingsViewModel = viewModel(
        factory = viewModelFactory {
            initializer { SessionSettingsViewModel(createSavedStateHandle()) }
        },
    )
    val conversation by vm.conversation.collectAsState()
    val presets by vm.presets.collectAsState()
    val exportRequest by vm.exportRequest.collectAsState()
    val exportError by vm.exportError.collectAsState()

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var pendingExport by remember { mutableStateOf<SessionSettingsViewModel.ExportRequest?>(null) }

    // 导出走系统"另存为"面板：用户自行选择保存位置后写入 JSON 文本。
    val createDocumentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val request = pendingExport
        pendingExport = null
        if (uri != null && request != null) {
            val written = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { output ->
                    output.write(request.json.toByteArray(Charsets.UTF_8))
                } ?: error("无法打开目标文件")
            }.isSuccess
            scope.launch {
                snackbarHostState.showSnackbar(
                    if (written) "已导出：${request.fileName}" else "写入文件失败",
                )
            }
        }
        vm.consumeExport()
    }
    LaunchedEffect(exportRequest) {
        val request = exportRequest ?: return@LaunchedEffect
        pendingExport = request
        createDocumentLauncher.launch(request.fileName)
    }
    LaunchedEffect(exportError) {
        val message = exportError ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        vm.clearExportError()
    }

    val selectedPresetName = presets.firstOrNull { preset -> preset.id == conversation?.presetId }?.name
        ?: "继承默认设置"
    val statusPresetName = presets.firstOrNull { preset -> preset.id == conversation?.statusPresetId }?.name
        ?: "跟随主预设"
    val storyPresetName = presets.firstOrNull { preset -> preset.id == conversation?.storyPresetId }?.name
        ?: "跟随主预设"

    var scanText by rememberSaveable { mutableStateOf(DEFAULT_SCAN_COUNT.toString()) }
    var scanFieldFocused by remember { mutableStateOf(false) }
    LaunchedEffect(conversation?.scanCount) {
        conversation?.scanCount?.let { scanCount -> scanText = scanCount.toString() }
    }
    val commitScanCount: () -> Unit = {
        val parsed = scanText.trim().toIntOrNull() ?: DEFAULT_SCAN_COUNT
        val clamped = parsed.coerceIn(0, 200)
        scanText = clamped.toString()
        vm.setScanCount(clamped)
    }

    var draggingDepth by remember { mutableStateOf<Float?>(null) }
    val depthValue = draggingDepth
        ?: (conversation?.recursionDepth ?: DEFAULT_RECURSION_DEPTH).toFloat()

    var userNameText by rememberSaveable { mutableStateOf("") }
    var userNameFieldFocused by remember { mutableStateOf(false) }
    LaunchedEffect(conversation?.userName) {
        conversation?.userName?.let { name -> userNameText = name }
    }
    val commitUserName: () -> Unit = {
        vm.setUserName(userNameText)
    }

    val statusTemplate = remember(conversation?.statusTemplate) {
        StatusTemplate.parse(conversation?.statusTemplate.orEmpty())
    }
    val statusTemplateSummary = statusTemplate?.let { template ->
        "已定义 ${template.sections.size} 个分区、${template.fieldCount} 个字段"
    } ?: "未定义（使用默认或文本指令）"

    var stripTagsText by rememberSaveable { mutableStateOf("") }
    var stripTagsFocused by remember { mutableStateOf(false) }
    LaunchedEffect(conversation?.statusStripTags) {
        conversation?.statusStripTags?.let { tags -> stripTagsText = tags }
    }
    val commitStripTags: () -> Unit = {
        vm.setStatusStripTags(stripTagsText)
    }

    var storyRoundsText by rememberSaveable { mutableStateOf(DEFAULT_STORY_ROUNDS.toString()) }
    var storyRoundsFocused by remember { mutableStateOf(false) }
    LaunchedEffect(conversation?.storyRounds) {
        conversation?.storyRounds?.let { rounds -> storyRoundsText = rounds.toString() }
    }
    val commitStoryRounds: () -> Unit = {
        val parsed = storyRoundsText.trim().toIntOrNull() ?: DEFAULT_STORY_ROUNDS
        val clamped = parsed.coerceIn(1, 10)
        storyRoundsText = clamped.toString()
        vm.setStoryRounds(clamped)
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("会话设置") },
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 1) 模型预设
            SettingsSectionCard(title = "模型预设") {
                PresetDropdownField(
                    selectedName = selectedPresetName,
                    defaultLabel = "继承默认设置",
                    presets = presets,
                    onSelect = vm::setPreset,
                )
            }

            // 2) 人设与提示词
            SettingsSectionCard(title = "人设与提示词") {
                SettingsNavRow(
                    title = "前置提示词",
                    subtitle = truncate(
                        text = conversation?.systemPrompt.orEmpty().ifBlank { "未设置" },
                        maxLength = 32,
                    ),
                    onClick = { onOpenPromptEdit(vm.conversationId) },
                )
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                SettingsNavRow(
                    title = "后置提示词",
                    subtitle = truncate(
                        text = conversation?.postHistoryPrompt.orEmpty().ifBlank { "未设置（插在对话历史之后）" },
                        maxLength = 32,
                    ),
                    onClick = { onOpenPostHistoryEdit(vm.conversationId) },
                )
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("用户称呼（{{user}}）", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "发送消息时，提示词与聊天记录中的 {{user}} 会被替换为这里的称呼",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedTextField(
                            value = userNameText,
                            onValueChange = { input -> userNameText = input.take(30) },
                            modifier = Modifier
                                .weight(1f)
                                .onFocusChanged { focusState ->
                                    if (userNameFieldFocused && !focusState.isFocused) {
                                        commitUserName()
                                    }
                                    userNameFieldFocused = focusState.isFocused
                                },
                            singleLine = true,
                            placeholder = { Text("用户") },
                        )
                        TextButton(onClick = commitUserName) {
                            Text("保存")
                        }
                    }
                }
            }

            // 3) 世界书配置
            SettingsSectionCard(title = "世界书") {
                SettingsNavRow(
                    title = "世界书条目",
                    subtitle = "查看、搜索与编辑本会话的世界书条目",
                    onClick = onOpenWorldbook,
                )
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("世界书扫描条数", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "参与关键词扫描的历史消息条数，0 表示关闭扫描",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedTextField(
                            value = scanText,
                            onValueChange = { input ->
                                scanText = input.filter { char -> char.isDigit() }.take(SCAN_COUNT_MAX_LENGTH)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .onFocusChanged { focusState ->
                                    if (scanFieldFocused && !focusState.isFocused) {
                                        commitScanCount()
                                    }
                                    scanFieldFocused = focusState.isFocused
                                },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            label = { Text("0 ~ 200") },
                        )
                        TextButton(onClick = commitScanCount) {
                            Text("保存")
                        }
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("世界书递归深度", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "${depthValue.roundToInt()} 层",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Text(
                        text = "命中的条目正文继续参与匹配的层数，0 表示不递归",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Slider(
                        value = depthValue,
                        onValueChange = { value -> draggingDepth = value },
                        valueRange = 0f..5f,
                        steps = 4,
                        onValueChangeFinished = {
                            val current = draggingDepth
                                ?: (conversation?.recursionDepth ?: DEFAULT_RECURSION_DEPTH).toFloat()
                            val rounded = current.roundToInt().coerceIn(0, 5)
                            draggingDepth = null
                            vm.setRecursionDepth(rounded)
                        },
                    )
                }
            }

            // 4) 状态栏优化（关闭时子项平滑折叠）
            val statusBarEnabled = conversation?.statusBarOptimization == true
            SettingsSectionCard(title = "状态栏优化") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("独立请求生成状态栏", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "开启后：正文与状态栏分两次请求分别流式生成，状态栏在正文完成后填入卡片",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = statusBarEnabled,
                        onCheckedChange = vm::setStatusBarOptimization,
                    )
                }

                AnimatedVisibility(visible = statusBarEnabled) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                        SettingsNavRow(
                            title = "自定义状态栏",
                            subtitle = statusTemplateSummary,
                            onClick = { onOpenStatusTemplate(vm.conversationId) },
                        )
                        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                        SettingsNavRow(
                            title = "正文指令",
                            subtitle = truncate(
                                text = resolveStatusBodyInstruction(
                                    conversation?.statusBodyInstruction.orEmpty(),
                                ).ifBlank { "（使用默认指令）" },
                                maxLength = 32,
                            ),
                            onClick = { onOpenStatusBodyInstruction(vm.conversationId) },
                        )
                        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                        SettingsNavRow(
                            title = "状态栏指令",
                            subtitle = if (statusTemplate != null) {
                                "已启用自定义状态栏，此处内容仅作补充要求"
                            } else {
                                truncate(
                                    text = resolveStatusBarInstruction(
                                        conversation?.statusBarInstruction.orEmpty(),
                                    ).ifBlank { "（使用默认指令）" },
                                    maxLength = 32,
                                )
                            },
                            onClick = { onOpenStatusBarInstruction(vm.conversationId) },
                        )
                        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("正文剔除标签", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "模型若仍在正文输出这些标签（如 status），整块内容会被剔除；多个用逗号分隔，StatusBlock 始终剔除",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                OutlinedTextField(
                                    value = stripTagsText,
                                    onValueChange = { input -> stripTagsText = input.take(120) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .onFocusChanged { focusState ->
                                            if (stripTagsFocused && !focusState.isFocused) {
                                                commitStripTags()
                                            }
                                            stripTagsFocused = focusState.isFocused
                                        },
                                    singleLine = true,
                                    placeholder = { Text("如：status, 状态") },
                                )
                                TextButton(onClick = commitStripTags) {
                                    Text("保存")
                                }
                            }
                        }
                        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("状态栏请求强制不思考", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = "开启后状态栏请求使用\"不思考\"（预设未设置思考强度时不生效）",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = conversation?.statusForceNoThinking == true,
                                onCheckedChange = vm::setStatusForceNoThinking,
                            )
                        }
                        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("状态栏请求模型", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "可选用其他预设（使用该预设的 API 与模型），默认跟随主预设",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            PresetDropdownField(
                                selectedName = statusPresetName,
                                defaultLabel = "跟随主预设",
                                presets = presets,
                                onSelect = vm::setStatusPreset,
                            )
                        }
                    }
                }
            }

            // 5) 剧情增强（仅开启剧情增强的会话显示）
            if (conversation?.storyEnhancement == true) {
                SettingsSectionCard(title = "剧情增强") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("剧情分支选择", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "开启后每轮剧情总结附带四个备选剧情选项",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = conversation?.storyBranches == true,
                            onCheckedChange = vm::setStoryBranches,
                        )
                    }
                    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("发送对话轮次", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "每轮请求发送最近 N 轮原话（N 条 AI 回复与夹在其中的用户输入），更早的历史仅发送剧情总结",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            OutlinedTextField(
                                value = storyRoundsText,
                                onValueChange = { input ->
                                    storyRoundsText = input.filter { char -> char.isDigit() }.take(2)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .onFocusChanged { focusState ->
                                        if (storyRoundsFocused && !focusState.isFocused) {
                                            commitStoryRounds()
                                        }
                                        storyRoundsFocused = focusState.isFocused
                                    },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                label = { Text("1 ~ 10") },
                            )
                            TextButton(onClick = commitStoryRounds) {
                                Text("保存")
                            }
                        }
                    }
                    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("剧情总结模型", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = "剧情总结（含剧情分支）请求可选用其他预设，默认跟随主预设",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        PresetDropdownField(
                            selectedName = storyPresetName,
                            defaultLabel = "跟随主预设",
                            presets = presets,
                            onSelect = vm::setStoryPreset,
                        )
                    }
                }
            }

            // 6) 导出角色卡
            SettingsSectionCard(title = "导出角色卡") {
                Text(
                    text = "导出为酒馆 V3 角色卡 JSON（UTF-8，美化缩进）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SettingsNavRow(
                    title = "导出角色卡（JSON）",
                    subtitle = "仅角色卡：名称、提示词与世界书，不含聊天记录",
                    onClick = { vm.prepareExport(includeChat = false) },
                )
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
                SettingsNavRow(
                    title = "导出角色卡+聊天记录（JSON）",
                    subtitle = "角色卡 + 聊天记录与会话设置（仅本应用可完整导回）",
                    onClick = { vm.prepareExport(includeChat = true) },
                )
            }
        }
    }
}

/** 把文本截断到 [maxLength] 个字符，超出时追加省略号。 */
private fun truncate(text: String, maxLength: Int): String =
    if (text.length <= maxLength) text else text.take(maxLength) + "…"

/** 解析状态栏优化·正文指令的展示文本：自定义为空时显示内置默认指令。 */
private fun resolveStatusBodyInstruction(custom: String): String =
    StatusBarInstructions.resolveBodyInstruction(custom)

/** 解析状态栏优化·状态栏指令的展示文本：自定义为空时显示内置默认指令。 */
private fun resolveStatusBarInstruction(custom: String): String =
    StatusBarInstructions.resolveStatusInstruction(custom)
