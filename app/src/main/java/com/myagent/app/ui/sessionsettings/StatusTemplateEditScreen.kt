package com.myagent.app.ui.sessionsettings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.myagent.app.domain.StatusBarInstructions
import com.myagent.app.ui.sessionsettings.StatusTemplateEditViewModel.FieldDraft
import com.myagent.app.ui.sessionsettings.StatusTemplateEditViewModel.SectionDraft

/**
 * 自定义状态栏编辑页（结构化编辑器）。
 *
 * 在这里定义状态栏的分区与固定字段：每个字段有名称、填写说明与可选的初始值。
 * 保存后，状态栏请求会按这份结构生成指令，状态栏显示为"名称：值"文本行。
 * 修改只保存在草稿里，点右上角"保存"才写回会话；有未保存的修改时返回会先确认。
 *
 * @param onBack 返回上一页；保存成功后也通过它返回。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatusTemplateEditScreen(onBack: () -> Unit) {
    val vm: StatusTemplateEditViewModel = viewModel(
        factory = viewModelFactory {
            initializer { StatusTemplateEditViewModel(createSavedStateHandle()) }
        },
    )
    val sections by vm.sections.collectAsState()
    val loaded by vm.loaded.collectAsState()

    var showDiscardDialog by remember { mutableStateOf(false) }
    var showPreview by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }

    val requestBack: () -> Unit = {
        if (vm.hasUnsavedChanges()) showDiscardDialog = true else onBack()
    }
    BackHandler(onBack = requestBack)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("自定义状态栏") },
                navigationIcon = {
                    IconButton(onClick = requestBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(onClick = { vm.save(onSaved = onBack) }) {
                        Text("保存")
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "定义状态栏有哪些分区、每个分区里有哪些固定字段。保存后，每轮状态栏请求会按这份" +
                    "结构让模型更新各字段的值，聊天里显示为“名称：值”。全部清空并保存即恢复为默认状态栏。" +
                    "字段不能被模型增删。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (loaded && sections.isEmpty()) {
                Text(
                    text = "还没有定义分区，点下方“添加分区”开始。",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            sections.forEachIndexed { index, section ->
                SectionEditor(
                    section = section,
                    isFirst = index == 0,
                    isLast = index == sections.lastIndex,
                    vm = vm,
                )
            }

            OutlinedButton(onClick = vm::addSection, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("添加分区", modifier = Modifier.padding(start = 4.dp))
            }

            HorizontalDivider()
            TextButton(onClick = { showPreview = !showPreview }) {
                Text(if (showPreview) "收起发给模型的指令" else "预览发给模型的指令")
            }
            if (showPreview) {
                val template = vm.currentTemplate().normalized()
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.small,
                ) {
                    Text(
                        text = if (template.isActive) {
                            StatusBarInstructions.buildTemplateInstruction(template)
                        } else {
                            "（还没有有效字段，保存后将使用默认状态栏）"
                        },
                        modifier = Modifier.padding(10.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (sections.isNotEmpty()) {
                TextButton(onClick = { showClearDialog = true }) {
                    Text("清空全部分区")
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            title = { Text("放弃修改？") },
            text = { Text("有尚未保存的修改，返回后将丢失。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDiscardDialog = false
                        onBack()
                    },
                ) { Text("放弃") }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardDialog = false }) { Text("继续编辑") }
            },
        )
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("清空全部分区？") },
            text = { Text("清空后需点“保存”才会生效；保存后恢复为默认状态栏。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearDialog = false
                        vm.clearAll()
                    },
                ) { Text("清空") }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("取消") }
            },
        )
    }
}

/** 单个分区的编辑卡片：标题、排序/删除按钮、字段列表与"添加字段"。 */
@Composable
private fun SectionEditor(
    section: SectionDraft,
    isFirst: Boolean,
    isLast: Boolean,
    vm: StatusTemplateEditViewModel,
) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = section.title,
                    onValueChange = { input -> vm.updateSectionTitle(section.id, input.take(MAX_TITLE_LENGTH)) },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    label = { Text("分区标题") },
                    placeholder = { Text("如：角色状态") },
                )
                MoveDeleteButtons(
                    canMoveUp = !isFirst,
                    canMoveDown = !isLast,
                    onMoveUp = { vm.moveSection(section.id, -1) },
                    onMoveDown = { vm.moveSection(section.id, 1) },
                    onDelete = { vm.removeSection(section.id) },
                    deleteDescription = "删除分区",
                )
            }

            section.fields.forEachIndexed { index, field ->
                FieldEditor(
                    sectionId = section.id,
                    field = field,
                    isFirst = index == 0,
                    isLast = index == section.fields.lastIndex,
                    vm = vm,
                )
            }

            TextButton(onClick = { vm.addField(section.id) }) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("添加字段", modifier = Modifier.padding(start = 4.dp))
            }
        }
    }
}

/** 单个字段的编辑区：名称、填写说明、初始值与排序/删除按钮。 */
@Composable
private fun FieldEditor(
    sectionId: Long,
    field: FieldDraft,
    isFirst: Boolean,
    isLast: Boolean,
    vm: StatusTemplateEditViewModel,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        shape = MaterialTheme.shapes.small,
    ) {
        Row(
            modifier = Modifier.padding(start = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedTextField(
                    value = field.name,
                    onValueChange = { input ->
                        vm.updateField(sectionId, field.id, name = input.take(MAX_NAME_LENGTH))
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("字段名称") },
                    placeholder = { Text("如：好感度") },
                )
                OutlinedTextField(
                    value = field.hint,
                    onValueChange = { input -> vm.updateField(sectionId, field.id, hint = input) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("填写说明（可选）") },
                    placeholder = { Text("如：0~100 的整数，随互动增减") },
                    maxLines = 3,
                )
                OutlinedTextField(
                    value = field.initial,
                    onValueChange = { input -> vm.updateField(sectionId, field.id, initial = input) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("初始值（可选，留空由模型推断）") },
                    maxLines = 2,
                )
            }
            Column {
                IconButton(onClick = { vm.moveField(sectionId, field.id, -1) }, enabled = !isFirst) {
                    Icon(Icons.Default.KeyboardArrowUp, contentDescription = "字段上移")
                }
                IconButton(onClick = { vm.moveField(sectionId, field.id, 1) }, enabled = !isLast) {
                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = "字段下移")
                }
                IconButton(onClick = { vm.removeField(sectionId, field.id) }) {
                    Icon(Icons.Default.Delete, contentDescription = "删除字段")
                }
            }
        }
    }
}

/** 分区标题右侧的上移/下移/删除按钮。 */
@Composable
private fun MoveDeleteButtons(
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
    deleteDescription: String,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onMoveUp, enabled = canMoveUp) {
            Icon(Icons.Default.KeyboardArrowUp, contentDescription = "分区上移")
        }
        IconButton(onClick = onMoveDown, enabled = canMoveDown) {
            Icon(Icons.Default.KeyboardArrowDown, contentDescription = "分区下移")
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Default.Delete, contentDescription = deleteDescription)
        }
    }
}

/** 分区标题最大长度。 */
private const val MAX_TITLE_LENGTH = 30

/** 字段名称最大长度。 */
private const val MAX_NAME_LENGTH = 30
