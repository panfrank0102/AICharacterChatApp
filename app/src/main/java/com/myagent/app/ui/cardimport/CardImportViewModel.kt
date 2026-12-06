package com.myagent.app.ui.cardimport

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.myagent.app.data.db.entity.ModelPresetEntity
import com.myagent.app.data.prefs.ApiKeyCrypto
import com.myagent.app.data.repository.CharacterCardImporter
import com.myagent.app.data.repository.PresetRepository
import com.myagent.app.data.repository.SettingsRepository
import com.myagent.app.data.storage.AvatarStorage
import com.myagent.app.domain.adapter.AdaptationProgress
import com.myagent.app.domain.adapter.CardAdaptationEngine
import com.myagent.app.domain.adapter.CardAdaptationOptions
import com.myagent.app.domain.adapter.CardAdaptationResult
import com.myagent.app.domain.import.CharacterCard
import com.myagent.app.domain.import.CharacterCardBuilder
import com.myagent.app.domain.import.PngCardWriter
import com.myagent.app.ui.AppGraph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 角色卡导入预览页的 ViewModel。
 *
 * 读取 [ImportState] 中暂存的角色卡与 PNG 头像字节，对外提供提示词预览、世界书统计、
 * AI 自动适配（多阶段进度/取消/逐条撤销/导出新 PNG 或 JSON 角色卡）与导入执行能力。
 */
class CardImportViewModel(
    private val importer: CharacterCardImporter = AppGraph.characterCardImporter,
    private val presetRepository: PresetRepository = AppGraph.presetRepository,
    private val settingsRepository: SettingsRepository = AppGraph.settingsRepository,
    private val adaptationEngine: CardAdaptationEngine = AppGraph.cardAdaptationEngine,
    private val keyDecryptor: (String) -> String? = ApiKeyCrypto::decrypt,
    private val avatarSaver: (ByteArray) -> String = AvatarStorage::saveFromBytes,
) : ViewModel() {

    /** 导出适配后新角色卡的文件数据载体（PNG 写回原图块或纯 JSON）。 */
    data class ExportedCardPayload(
        val fileName: String,
        val mimeType: String,
        val bytes: ByteArray,
    )

    /** 原始待导入的角色卡；没有暂存卡片时为 null。 */
    val card: StateFlow<CharacterCard?> = MutableStateFlow(ImportState.pendingCard)

    /** 待导入 PNG 角色卡的原图字节（供头像预览与写回新 PNG）；纯 JSON 卡为 null。 */
    val avatarBytes: StateFlow<ByteArray?> = MutableStateFlow(ImportState.pendingAvatarBytes)

    /** 全部可用模型预设，供 AI 自动适配选择模型。 */
    val presets: StateFlow<List<ModelPresetEntity>> = presetRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 全局默认模型预设 id。 */
    val defaultPresetId: StateFlow<Long?> = settingsRepository.settingsFlow
        .map { it.defaultPresetId }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** 是否正在执行 AI 自动适配。 */
    val adapting = MutableStateFlow(false)

    /** AI 自动适配的实时步骤进度。 */
    val adaptationProgress = MutableStateFlow<AdaptationProgress?>(null)

    /** AI 自动适配完成后的完整结果（null 表示尚未适配或已放弃适配）。 */
    val adaptationResult = MutableStateFlow<CardAdaptationResult?>(null)

    /** 用户在对比预览中选择“撤销改动、恢复原条目”的 [CardAdaptationResult.worldbookItems] 下标集合。 */
    val revertedItemIndexes = MutableStateFlow<Set<Int>>(emptySet())

    /** 是否正在执行导入。 */
    val importing = MutableStateFlow(false)

    /** 最近一次失败的错误信息；null 表示当前没有错误。 */
    val error = MutableStateFlow<String?>(null)

    /** 轻提示信息（如导出成功）。 */
    val notice = MutableStateFlow<String?>(null)

    private var adaptJob: Job? = null

    /** 当前实际生效的角色卡（若已完成适配则取合并撤销后的适配卡，否则取原卡）。 */
    fun effectiveCard(): CharacterCard? {
        val result = adaptationResult.value
        return result?.buildFinalCard(revertedItemIndexes.value) ?: card.value
    }

    /** 计算某张角色卡的系统提示词预览。 */
    fun promptPreviewFor(target: CharacterCard): String =
        CharacterCardImporter.buildSystemPrompt(target)

    /** 计算某张角色卡的常驻世界书条目数。 */
    fun constantWorldbookCountFor(target: CharacterCard): Int =
        target.worldBook?.entries?.count { it.constant } ?: 0

    /** 计算某张角色卡的非「常驻」无关键词条目数。 */
    fun keywordlessWorldbookCountFor(target: CharacterCard): Int =
        target.worldBook?.entries?.count { entry ->
            !entry.constant && CharacterCardImporter.splitKeywords(entry.keys, entry.secondaryKeys).isEmpty()
        } ?: 0

    /** 计算某张角色卡的世界书条目总数。 */
    fun totalWorldbookCountFor(target: CharacterCard): Int =
        target.worldBook?.entries?.size ?: 0

    /**
     * 启动多阶段 AI 自动适配。
     *
     * @param presetId 选用的模型预设 id（null 时自动回退全局默认预设或首个预设）。
     * @param options 状态栏模式、正文压缩开关与用户额外要求。
     */
    fun startAdaptation(
        presetId: Long?,
        options: CardAdaptationOptions,
    ) {
        if (adapting.value) return
        val sourceCard = card.value ?: return
        val preset = resolvePreset(presetId)
        if (preset == null) {
            error.value = "请先在「全局设置 → 模型预设管理」中配置至少一个模型预设"
            return
        }
        val apiKey = keyDecryptor(preset.apiKeyEncrypted)
        if (apiKey.isNullOrBlank()) {
            error.value = "所选预设的 API Key 解密失败，请重新保存预设"
            return
        }

        adaptJob = viewModelScope.launch {
            adapting.value = true
            error.value = null
            adaptationProgress.value = AdaptationProgress(
                stageTitle = "准备中",
                detail = "正在进行本地预检与分批规划…",
                completedSteps = 0,
                totalSteps = 1,
            )
            try {
                val result = withContext(Dispatchers.IO) {
                    adaptationEngine.adapt(
                        card = sourceCard,
                        endpoint = CardAdaptationEngine.Endpoint(
                            baseUrl = preset.baseUrl,
                            apiKey = apiKey,
                            model = preset.model,
                            reasoningEffort = preset.reasoningEffort,
                        ),
                        options = options,
                        onProgress = { progress ->
                            adaptationProgress.value = progress
                        },
                    )
                }
                revertedItemIndexes.value = emptySet()
                adaptationResult.value = result
            } catch (_: CancellationException) {
                notice.value = "已取消自动适配"
            } catch (e: Exception) {
                error.value = e.message ?: "自动适配失败，请重试"
            } finally {
                adapting.value = false
                adaptationProgress.value = null
                adaptJob = null
            }
        }
    }

    /** 取消正在进行的 AI 自动适配。 */
    fun cancelAdaptation() {
        adaptJob?.cancel()
    }

    /** 切换某条世界书改动的「撤销/保留适配」状态。 */
    fun toggleRevertWorldbookItem(index: Int) {
        val current = revertedItemIndexes.value
        revertedItemIndexes.value = if (index in current) current - index else current + index
    }

    /** 放弃当前适配结果，恢复为原角色卡预览。 */
    fun discardAdaptation() {
        adaptationResult.value = null
        revertedItemIndexes.value = emptySet()
    }

    /**
     * 构造导出适配后新角色卡的字节数据：
     * 原卡为 PNG 时将干净的 V3 JSON 写回原 PNG 图片块并导出 `.png`；否则导出 `.json`。
     */
    suspend fun buildAdaptedExportPayload(): ExportedCardPayload? {
        val result = adaptationResult.value ?: return null
        val finalCard = result.buildFinalCard(revertedItemIndexes.value)
        val baseName = sanitizeFileName(finalCard.name.ifBlank { "未命名角色" })
        val rawPng = avatarBytes.value

        return withContext(Dispatchers.IO) {
            val json = CharacterCardBuilder.buildAdaptedCardJson(
                card = finalCard,
                settings = result.recommendedSettings,
            )
            if (rawPng != null && AvatarStorage.isPngBytes(rawPng)) {
                val pngBytes = PngCardWriter.embedCardJson(rawPng, json)
                ExportedCardPayload(
                    fileName = "${baseName}_适配.png",
                    mimeType = "image/png",
                    bytes = pngBytes,
                )
            } else {
                ExportedCardPayload(
                    fileName = "${baseName}_适配.json",
                    mimeType = "application/json",
                    bytes = json.toByteArray(Charsets.UTF_8),
                )
            }
        }
    }

    /**
     * 执行导入（若已完成 AI 适配则导入适配后的新卡与推荐状态栏/扫描设置，否则导入原卡）。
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
                val currentCard = effectiveCard() ?: return@launch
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

    fun showNotice(message: String) {
        notice.value = message
    }

    fun clearError() {
        error.value = null
    }

    fun clearNotice() {
        notice.value = null
    }

    private fun resolvePreset(presetId: Long?): ModelPresetEntity? {
        val list = presets.value
        if (list.isEmpty()) return null
        if (presetId != null) {
            list.firstOrNull { it.id == presetId }?.let { return it }
        }
        val defId = defaultPresetId.value
        if (defId != null) {
            list.firstOrNull { it.id == defId }?.let { return it }
        }
        return list.first()
    }

    private fun sanitizeFileName(raw: String): String {
        val illegal = charArrayOf('\\', '/', ':', '*', '?', '"', '<', '>', '|')
        return raw.map { ch -> if (ch in illegal || ch.isISOControl()) '_' else ch }
            .joinToString("")
            .trim()
            .trim('.')
            .ifBlank { "character" }
            .take(50)
    }
}
