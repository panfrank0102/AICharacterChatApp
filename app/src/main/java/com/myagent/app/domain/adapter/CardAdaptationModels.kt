package com.myagent.app.domain.adapter

import com.myagent.app.domain.import.CharacterCard
import com.myagent.app.domain.import.CharacterCardChatSettings
import com.myagent.app.domain.import.WorldBookEntry
import com.myagent.app.domain.statusbar.StatusTemplate

/** 状态栏适配目标模式（3A：默认提取为状态栏优化 + 自定义模板，用户可切换）。 */
enum class StatusAdaptationMode(val label: String, val description: String) {
    OPTIMIZED_TEMPLATE(
        label = "状态栏优化 + 自定义模板（推荐）",
        description = "提取为本应用原生 StatusTemplate 分区与字段，并开启双请求状态栏优化",
    ),
    SINGLE_REQUEST_BLOCK(
        label = "单请求 <StatusBlock> 规则",
        description = "不开启双请求，转为一条标准常驻 <StatusBlock><details> 世界书规则",
    ),
    KEEP_ORIGINAL(
        label = "保持状态栏原样",
        description = "不额外提取或改写原卡状态栏设置",
    ),
}

/** 角色卡自动适配的用户选项。 */
data class CardAdaptationOptions(
    val statusMode: StatusAdaptationMode = StatusAdaptationMode.OPTIMIZED_TEMPLATE,
    /** 是否允许精简压缩冗长世界书正文（4A：默认 false=保原文模式）。 */
    val compressVerboseWorldbook: Boolean = false,
    /** 用户补充的简短额外适配要求（可选）。 */
    val userNote: String = "",
)

/** 适配流程的实时进度快照，供 UI 展示分步进度与累计 Token。 */
data class AdaptationProgress(
    val stageTitle: String,
    val detail: String,
    val completedSteps: Int,
    val totalSteps: Int,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
) {
    val fraction: Float
        get() = if (totalSteps <= 0) 0f else (completedSteps.toFloat() / totalSteps.toFloat()).coerceIn(0f, 1f)
}

/** 单条世界书在适配中的变更类型。 */
enum class WorldbookChangeKind(val badge: String) {
    UNCHANGED("保持原样"),
    META_UPDATED("优化触发/状态"),
    REWRITTEN("清洗重写"),
    DROPPED("已移除"),
    ADDED("新增"),
}

/** 适配结果中单条世界书的对照记录（支持用户在确认页逐条查看或一键恢复原条）。 */
data class AdaptedWorldbookItem(
    /** 对应原卡世界书的下标；新增条目为 null。 */
    val sourceIndex: Int?,
    /** 原始条目快照（新增条目为 null，用于一键恢复）。 */
    val original: WorldBookEntry?,
    /** 适配后的条目（DROPPED 时为 null）。 */
    val adapted: WorldBookEntry?,
    val changeKind: WorldbookChangeKind,
    val reason: String = "",
)

/** 一次完整适配任务的最终产物（不可变快照，供对比预览页、导出与直接建会话使用）。 */
data class CardAdaptationResult(
    val originalCard: CharacterCard,
    val adaptedCard: CharacterCard,
    val recommendedSettings: CharacterCardChatSettings,
    val extractedStatusTemplate: StatusTemplate?,
    val diagnosisSummary: String,
    val firstMesChangedReason: String = "",
    val worldbookItems: List<AdaptedWorldbookItem>,
    val totalPromptTokens: Int,
    val totalCompletionTokens: Int,
    val warnings: List<String> = emptyList(),
) {
    /** 统计各变更类型条数，方便预览页展示摘要。 */
    fun countByKind(kind: WorldbookChangeKind): Int = worldbookItems.count { it.changeKind == kind }

    /**
     * 基于用户勾选“恢复原样”的下标集合，动态合成最终要导出或入库的 [CharacterCard]。
     *
     * @param revertedItemIndexes 用户在预览页选择撤销改动的 [worldbookItems] 下标集合。
     */
    fun buildFinalCard(revertedItemIndexes: Set<Int> = emptySet()): CharacterCard {
        if (revertedItemIndexes.isEmpty()) return adaptedCard
        val finalEntries = worldbookItems.mapIndexedNotNull { idx, item ->
            if (idx in revertedItemIndexes) {
                item.original
            } else {
                item.adapted
            }
        }
        val book = adaptedCard.worldBook?.copy(entries = finalEntries)
            ?: if (finalEntries.isEmpty()) null else com.myagent.app.domain.import.WorldBook(
                name = adaptedCard.name,
                entries = finalEntries,
            )
        return adaptedCard.copy(worldBook = book)
    }
}
