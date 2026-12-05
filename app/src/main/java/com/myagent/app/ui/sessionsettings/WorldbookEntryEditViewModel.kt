package com.myagent.app.ui.sessionsettings

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.myagent.app.data.db.entity.WorldBookEntryEntity
import com.myagent.app.data.repository.WorldbookRepository
import com.myagent.app.ui.AppGraph
import com.myagent.app.ui.navigation.Routes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 世界书条目编辑页的 ViewModel。
 */
class WorldbookEntryEditViewModel(
    savedStateHandle: SavedStateHandle,
    private val worldbookRepository: WorldbookRepository = AppGraph.worldbookRepository,
) : ViewModel() {

    /** 当前会话 id，由导航参数 [Routes.ARG_CONVERSATION_ID] 传入。 */
    val conversationId: Long =
        savedStateHandle.get<Long>(Routes.ARG_CONVERSATION_ID) ?: error("缺少会话 id")

    /** 待编辑条目 id；-1 或小于等于 0 表示新建条目。 */
    val entryId: Long = savedStateHandle.get<Long>(Routes.ARG_ENTRY_ID) ?: -1L

    private val _entry = MutableStateFlow<WorldBookEntryEntity?>(null)

    /** 待编辑条目的最新内容；新建条目时为 null。 */
    val entry: StateFlow<WorldBookEntryEntity?> = _entry.asStateFlow()

    init {
        if (entryId > 0L) {
            viewModelScope.launch {
                _entry.value = worldbookRepository.getById(entryId)
            }
        }
    }

    /**
     * 保存条目，保存成功后回调 [onSaved]。
     */
    fun save(
        title: String,
        keywordsText: String,
        content: String,
        priorityText: String,
        enabled: Boolean,
        constant: Boolean,
        onSaved: () -> Unit,
    ) {
        viewModelScope.launch {
            val keywords = keywordsText.split('\n', ',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            val priority = priorityText.trim().toIntOrNull() ?: 0
            worldbookRepository.save(
                id = if (entryId > 0L) entryId else 0L,
                conversationId = conversationId,
                title = title.trim(),
                keywords = keywords,
                content = content,
                priority = priority,
                enabled = enabled,
                constant = constant,
            )
            onSaved()
        }
    }
}
