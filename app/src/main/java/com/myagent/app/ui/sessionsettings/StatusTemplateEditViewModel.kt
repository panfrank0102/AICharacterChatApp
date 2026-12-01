package com.myagent.app.ui.sessionsettings

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.myagent.app.data.repository.ConversationRepository
import com.myagent.app.domain.statusbar.StatusField
import com.myagent.app.domain.statusbar.StatusTemplate
import com.myagent.app.domain.statusbar.StatusTemplateSection
import com.myagent.app.ui.AppGraph
import com.myagent.app.ui.navigation.Routes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * 自定义状态栏编辑页的 ViewModel。
 *
 * 编辑的是一份「草稿」：分区与字段的修改只改内存状态，点击保存才写回会话；
 * 草稿里的每个分区/字段都带稳定的本地 id，供界面做列表 key 与定位修改。
 *
 * @param savedStateHandle 导航参数，必须包含会话 id。
 * @param conversationRepository 会话仓库，默认使用 [AppGraph] 中的单例。
 */
class StatusTemplateEditViewModel(
    savedStateHandle: SavedStateHandle,
    private val conversationRepository: ConversationRepository = AppGraph.conversationRepository,
) : ViewModel() {

    /** 草稿中的字段。 */
    data class FieldDraft(
        val id: Long,
        val name: String = "",
        val hint: String = "",
        val initial: String = "",
    )

    /** 草稿中的分区。 */
    data class SectionDraft(
        val id: Long,
        val title: String = "",
        val fields: List<FieldDraft> = emptyList(),
    )

    /** 当前会话 id，由导航参数 [Routes.ARG_CONVERSATION_ID] 传入。 */
    val conversationId: Long =
        savedStateHandle.get<Long>(Routes.ARG_CONVERSATION_ID) ?: error("缺少会话 id")

    private val _sections = MutableStateFlow<List<SectionDraft>>(emptyList())

    /** 编辑中的分区草稿。 */
    val sections: StateFlow<List<SectionDraft>> = _sections

    private val _loaded = MutableStateFlow(false)

    /** 已保存的定义是否已加载完成（加载前界面不应展示"空"状态）。 */
    val loaded: StateFlow<Boolean> = _loaded

    private var nextId = 1L

    /** 加载时（或最近一次保存后）的定义 JSON，用于判断是否有未保存的修改。 */
    private var savedJson = ""

    init {
        viewModelScope.launch {
            val saved = conversationRepository.getById(conversationId)
                ?.let { conversation -> StatusTemplate.parse(conversation.statusTemplate) }
            if (saved != null) {
                _sections.value = saved.sections.map { section ->
                    SectionDraft(
                        id = nextId++,
                        title = section.title,
                        fields = section.fields.map { field ->
                            FieldDraft(nextId++, field.name, field.hint, field.initial)
                        },
                    )
                }
                savedJson = saved.toJson()
            }
            _loaded.value = true
        }
    }

    /** 把草稿转换为领域模型（未清洗，空名称字段等会在保存/使用时由 normalized 处理）。 */
    fun currentTemplate(): StatusTemplate = StatusTemplate(
        sections = _sections.value.map { section ->
            StatusTemplateSection(
                title = section.title,
                fields = section.fields.map { field -> StatusField(field.name, field.hint, field.initial) },
            )
        },
    )

    /** 是否有尚未保存的修改。 */
    fun hasUnsavedChanges(): Boolean = currentTemplate().toJson() != savedJson

    /** 末尾追加一个新分区（自带一个空字段，方便直接填写）。 */
    fun addSection() {
        _sections.value += SectionDraft(id = nextId++, fields = listOf(FieldDraft(nextId++)))
    }

    /** 删除分区。 */
    fun removeSection(sectionId: Long) {
        _sections.value = _sections.value.filterNot { section -> section.id == sectionId }
    }

    /** 分区上移/下移一位（[delta] 为 -1 或 1）。 */
    fun moveSection(sectionId: Long, delta: Int) {
        _sections.value = move(_sections.value, delta) { section -> section.id == sectionId }
    }

    /** 修改分区标题。 */
    fun updateSectionTitle(sectionId: Long, title: String) {
        updateSection(sectionId) { section -> section.copy(title = title) }
    }

    /** 在分区末尾追加一个空字段。 */
    fun addField(sectionId: Long) {
        val field = FieldDraft(id = nextId++)
        updateSection(sectionId) { section -> section.copy(fields = section.fields + field) }
    }

    /** 删除字段。 */
    fun removeField(sectionId: Long, fieldId: Long) {
        updateSection(sectionId) { section ->
            section.copy(fields = section.fields.filterNot { field -> field.id == fieldId })
        }
    }

    /** 字段上移/下移一位（[delta] 为 -1 或 1），只在所属分区内移动。 */
    fun moveField(sectionId: Long, fieldId: Long, delta: Int) {
        updateSection(sectionId) { section ->
            section.copy(fields = move(section.fields, delta) { field -> field.id == fieldId })
        }
    }

    /** 修改字段（只覆盖传入的属性）。 */
    fun updateField(
        sectionId: Long,
        fieldId: Long,
        name: String? = null,
        hint: String? = null,
        initial: String? = null,
    ) {
        updateSection(sectionId) { section ->
            section.copy(
                fields = section.fields.map { field ->
                    if (field.id != fieldId) {
                        field
                    } else {
                        field.copy(
                            name = name ?: field.name,
                            hint = hint ?: field.hint,
                            initial = initial ?: field.initial,
                        )
                    }
                },
            )
        }
    }

    /** 清空全部分区（保存后即恢复为"未定义"）。 */
    fun clearAll() {
        _sections.value = emptyList()
    }

    /**
     * 保存草稿到会话。清洗后没有任何有效字段时保存为"未定义"。
     *
     * @param onSaved 保存完成后的回调（通常用于返回上一页）。
     */
    fun save(onSaved: () -> Unit) {
        viewModelScope.launch {
            val template = currentTemplate().normalized()
            conversationRepository.updateStatusTemplate(conversationId, template)
            savedJson = template.toJson()
            onSaved()
        }
    }

    private fun updateSection(sectionId: Long, transform: (SectionDraft) -> SectionDraft) {
        _sections.value = _sections.value.map { section ->
            if (section.id == sectionId) transform(section) else section
        }
    }

    /** 把满足条件的元素在列表中移动 [delta] 位；越界时保持原样。 */
    private fun <T> move(items: List<T>, delta: Int, matches: (T) -> Boolean): List<T> {
        val from = items.indexOfFirst(matches)
        val to = from + delta
        if (from < 0 || to !in items.indices) return items
        val mutable = items.toMutableList()
        mutable.add(to, mutable.removeAt(from))
        return mutable
    }
}
