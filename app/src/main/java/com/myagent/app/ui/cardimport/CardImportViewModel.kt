package com.myagent.app.ui.cardimport

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.myagent.app.data.repository.CharacterCardImporter
import com.myagent.app.data.storage.AvatarStorage
import com.myagent.app.domain.import.CharacterCard
import com.myagent.app.ui.AppGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 角色卡导入预览页的 ViewModel。
 *
 * 读取 [ImportState] 中暂存的角色卡与 PNG 头像字节，对外提供提示词预览、世界书统计与导入执行能力。
 * 仓库默认取自 [AppGraph]，因此界面层可直接用无参 `viewModel()` 创建，测试时可注入假实现。
 */
class CardImportViewModel(
    private val importer: CharacterCardImporter = AppGraph.characterCardImporter,
    private val avatarSaver: (ByteArray) -> String = AvatarStorage::saveFromBytes,
) : ViewModel() {

    /** 待导入的角色卡；没有暂存卡片时为 null。 */
    val card: StateFlow<CharacterCard?> = MutableStateFlow(ImportState.pendingCard)

    /** 待导入 PNG 角色卡的原图字节（供预览）；纯 JSON 卡为 null。 */
    val avatarBytes: StateFlow<ByteArray?> = MutableStateFlow(ImportState.pendingAvatarBytes)

    /** 导入后将写入会话的系统提示词预览。 */
    val promptPreview: String
        get() = card.value?.let { currentCard -> CharacterCardImporter.buildSystemPrompt(currentCard) }.orEmpty()

    /** 常驻注入（`constant = true`）的世界书条目数。 */
    val constantWorldbookCount: Int
        get() = card.value?.worldBook?.entries?.count { it.constant } ?: 0

    /** 非「常驻」且没有关键词的条目数（导入后需补充关键词或开启常驻才会触发）。 */
    val keywordlessWorldbookCount: Int
        get() = card.value?.worldBook?.entries?.count { entry ->
            !entry.constant && CharacterCardImporter.splitKeywords(entry.keys, entry.secondaryKeys).isEmpty()
        } ?: 0

    /** 世界书条目总数。 */
    val totalWorldbookCount: Int
        get() = card.value?.worldBook?.entries?.size ?: 0

    /** 是否正在执行导入。 */
    val importing = MutableStateFlow(false)

    /** 最近一次导入失败的错误信息；null 表示当前没有错误。 */
    val error = MutableStateFlow<String?>(null)

    /**
     * 执行导入。
     */
    fun import(
        includeFirstMes: Boolean,
        selectedGreetingIndexes: Set<Int>,
        customOpening: String,
        storyEnhancement: Boolean,
        onDone: (Long) -> Unit,
    ) {
        viewModelScope.launch {
            importing.value = true
            error.value = null
            try {
                val currentCard = card.value ?: return@launch
                val rawAvatar = avatarBytes.value
                val savedAvatarPath = if (rawAvatar != null) {
                    withContext(Dispatchers.IO) { avatarSaver(rawAvatar) }
                } else {
                    ""
                }
                val result = importer.import(
                    CharacterCardImporter.Options(
                        card = currentCard,
                        includeFirstMes = includeFirstMes,
                        selectedGreetingIndexes = selectedGreetingIndexes,
                        customOpening = customOpening,
                        storyEnhancement = storyEnhancement,
                        avatarPath = savedAvatarPath,
                    ),
                )
                ImportState.pendingCard = null
                ImportState.pendingAvatarBytes = null
                onDone(result.conversationId)
            } catch (e: Exception) {
                error.value = e.message ?: "导入失败"
            } finally {
                importing.value = false
            }
        }
    }

    /** 清除当前错误信息（Snackbar 展示后调用）。 */
    fun clearError() {
        error.value = null
    }
}
