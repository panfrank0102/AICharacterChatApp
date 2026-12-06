package com.myagent.app.domain.adapter

import com.myagent.app.data.repository.CharacterCardImporter
import com.myagent.app.domain.import.CharacterCard
import com.myagent.app.domain.import.WorldBookEntry

/** 本地规则预检对单条世界书的分类桶。 */
internal enum class EntryBucket {
    /** 疑似状态栏或属性表定义：交由阶段 3 状态栏专项处理。 */
    STATUS_CANDIDATE,

    /** 需全文送入轻模型小批精修（含常驻规则、无效宏、HTML/脚本、格式标签、粗糙关键词或开启精简时的长条）。 */
    NEEDS_FULL_REVIEW,

    /** 疑似被原卡填表插件关闭的普通百科（仅传标题+原关键词+短摘要做轻量批次审查，不回吐正文）。 */
    DISABLED_META_REVIEW,

    /** 已启用且干净、自带合理短关键词的普通百科：免调 LLM，零 Token 直接保留。 */
    CLEAN_FAST_PASS,
}

/** 单条世界书的本地规则诊断结果。 */
internal data class AnalyzedEntry(
    val index: Int,
    val entry: WorldBookEntry,
    val normalizedKeywords: List<String>,
    val resolvedPriority: Int,
    val invalidMacros: List<String>,
    val hasHtmlOrScript: Boolean,
    val hasFormatTags: Boolean,
    val looksLikeStatusBar: Boolean,
    val hasCoarseKeywords: Boolean,
    val bucket: EntryBucket,
) {
    /** 给 Prompt 附带的简短问题标签，帮助 Flash 级轻模型快速聚焦。 */
    fun issueTags(): List<String> = buildList {
        if (entry.constant) add("原常驻")
        if (!entry.enabled) add("原关闭")
        if (invalidMacros.isNotEmpty()) add("含无效宏:${invalidMacros.take(3).joinToString(",")}")
        if (hasHtmlOrScript) add("含HTML/前端脚本")
        if (hasFormatTags) add("含特殊输出标签")
        if (looksLikeStatusBar) add("疑似状态栏/属性")
        if (hasCoarseKeywords) add("关键词粗糙或缺失")
    }
}

/** 整张角色卡的本地规则预检与分批规划结果。 */
internal data class CardPreAnalysis(
    val analyzedEntries: List<AnalyzedEntry>,
    val fullReviewBatches: List<List<AnalyzedEntry>>,
    val disabledMetaBatches: List<List<AnalyzedEntry>>,
    val statusCandidates: List<AnalyzedEntry>,
    val cleanFastPassEntries: List<AnalyzedEntry>,
    val firstMesLooksLikePluginGuide: Boolean,
    val detectedWrapperTags: List<String>,
)

/**
 * 角色卡本地确定性预检器（0 Token，纯 Kotlin，可单元测试）。
 *
 * 为 Gemini 2.0 Flash / 2.5 Flash-Lite 级轻模型大幅减负：
 * - 先用确定性规则识别无效宏、HTML/JS 前端代码、裸格式标签、插件配置指南、状态栏候选；
 * - 将 70+ 条大卡切分为可控的小批次（规则/冲突条目每批 ≤4 条且 ≤7000 字；禁用百科元数据每批 ≤12 条）；
 * - 干净且关键词合理的普通百科直接走快速通道，不浪费 Token 也不冒缩水风险。
 */
internal object CardPreAnalyzer {

    private const val INSERTION_ORDER_BASE = 1000
    private const val DEFAULT_PRIORITY = 10

    private const val FULL_BATCH_MAX_ITEMS = 4
    private const val FULL_BATCH_MAX_CHARS = 7000
    private const val META_BATCH_MAX_ITEMS = 12
    private const val VERBOSE_COMPRESS_THRESHOLD = 1500

    private val macroRegex = Regex("\\{\\{[^\\{\\}\\r\\n]{1,60}\\}\\}")
    private val htmlOrScriptRegex = Regex(
        "<(?:script|style|div|img|html|iframe|svg)\\b|<%|pollinations\\.ai|UpdateVariable|_\\.set\\(",
        RegexOption.IGNORE_CASE,
    )
    private val formatTagRegex = Regex(
        "</?(?:gametext|content|statusblock|status|thinking|think|request|start)(?:\\s[^>]*)?>",
        RegexOption.IGNORE_CASE,
    )
    private val statusTitleRegex = Regex("状态栏|状态面板|属性计算|属性面板|status\\s*bar|status\\s*block", RegexOption.IGNORE_CASE)
    private val statusBodyRegex = Regex("<statusblock|<status\\b|【[▓█■]+[░▒□]+】", RegexOption.IGNORE_CASE)
    private val pluginGuideRegex = Regex("扩展|填表\\s*API|推进\\s*API|数据库配置|向右滑动|酒馆助手|CheckList", RegexOption.IGNORE_CASE)
    private val optionalDisabledTitleRegex = Regex("性转|（女）|\\(女\\)|关了|停用|废弃|旧版|测试", RegexOption.IGNORE_CASE)
    private val wrapperTagRegex = Regex("<(start|gametext|content)(?:\\s[^>]*)?>", RegexOption.IGNORE_CASE)

    /** 分析整张角色卡并生成分批计划。 */
    fun analyze(card: CharacterCard, options: CardAdaptationOptions): CardPreAnalysis {
        val rawEntries = card.worldBook?.entries.orEmpty()
        val orderBase = rawEntries.mapNotNull { it.insertionOrder }
            .maxOrNull()
            ?.coerceAtLeast(INSERTION_ORDER_BASE)
            ?: INSERTION_ORDER_BASE

        val analyzed = rawEntries.mapIndexed { index, entry ->
            val keywords = CharacterCardImporter.splitKeywords(entry.keys, entry.secondaryKeys)
            val resolvedPriority = entry.priority
                ?: entry.insertionOrder?.let { order -> orderBase - order }
                ?: DEFAULT_PRIORITY

            val invalidMacros = findInvalidMacros(entry.content)
            val hasHtmlOrScript = htmlOrScriptRegex.containsMatchIn(entry.content)
            val hasFormatTags = formatTagRegex.containsMatchIn(entry.content)
            val looksLikeStatusBar = statusTitleRegex.containsMatchIn(entry.comment) ||
                statusBodyRegex.containsMatchIn(entry.content)
            val hasCoarseKeywords = !entry.constant && isCoarseKeywords(entry.comment, keywords)

            val bucket = classifyEntry(
                entry = entry,
                keywords = keywords,
                invalidMacros = invalidMacros,
                hasHtmlOrScript = hasHtmlOrScript,
                hasFormatTags = hasFormatTags,
                looksLikeStatusBar = looksLikeStatusBar,
                hasCoarseKeywords = hasCoarseKeywords,
                options = options,
            )

            AnalyzedEntry(
                index = index,
                entry = entry,
                normalizedKeywords = keywords,
                resolvedPriority = resolvedPriority,
                invalidMacros = invalidMacros,
                hasHtmlOrScript = hasHtmlOrScript,
                hasFormatTags = hasFormatTags,
                looksLikeStatusBar = looksLikeStatusBar,
                hasCoarseKeywords = hasCoarseKeywords,
                bucket = bucket,
            )
        }

        val statusCandidates = analyzed.filter { it.bucket == EntryBucket.STATUS_CANDIDATE }
        val fullReviewEntries = analyzed.filter { it.bucket == EntryBucket.NEEDS_FULL_REVIEW }
        val disabledMetaEntries = analyzed.filter { it.bucket == EntryBucket.DISABLED_META_REVIEW }
        val cleanEntries = analyzed.filter { it.bucket == EntryBucket.CLEAN_FAST_PASS }

        val firstMesLooksLikePluginGuide = card.firstMes.isNotBlank() &&
            card.firstMes.length < 800 &&
            pluginGuideRegex.findAll(card.firstMes).count() >= 2

        val greetingSources = listOf(card.firstMes) + card.alternateGreetings
        val wrapperTags = greetingSources
            .flatMap { text -> wrapperTagRegex.findAll(text).map { it.groupValues[1].lowercase() } }
            .distinct()

        return CardPreAnalysis(
            analyzedEntries = analyzed,
            fullReviewBatches = batchBySizeAndChars(fullReviewEntries, FULL_BATCH_MAX_ITEMS, FULL_BATCH_MAX_CHARS),
            disabledMetaBatches = disabledMetaEntries.chunked(META_BATCH_MAX_ITEMS),
            statusCandidates = statusCandidates,
            cleanFastPassEntries = cleanEntries,
            firstMesLooksLikePluginGuide = firstMesLooksLikePluginGuide,
            detectedWrapperTags = wrapperTags,
        )
    }

    /** 查找除 `{{user}}` 与 `{{char}}` 之外的无效酒馆宏（去重）。 */
    fun findInvalidMacros(text: String): List<String> =
        macroRegex.findAll(text)
            .map { it.value }
            .filter { macro ->
                val lower = macro.lowercase()
                lower != "{{user}}" && lower != "{{char}}"
            }
            .distinct()
            .toList()

    /** 清理开场白外层包裹的纯前端占位标签（如 `<start>...</start>`、`<gametext>...</gametext>`）。 */
    fun stripGreetingWrapperTags(text: String): String {
        if (text.isBlank()) return ""
        var current = text.trim()
        val tags = listOf("start", "gametext", "content")
        for (tag in tags) {
            val open = Regex("^<$tag(?:\\s[^>]*)?>\\s*", RegexOption.IGNORE_CASE)
            val close = Regex("\\s*</$tag\\s*>$", RegexOption.IGNORE_CASE)
            if (open.containsMatchIn(current) && close.containsMatchIn(current)) {
                current = open.replaceFirst(current, "")
                current = close.replaceFirst(current, "")
                current = current.trim()
            }
        }
        return current
    }

    private fun isCoarseKeywords(title: String, keywords: List<String>): Boolean {
        if (keywords.isEmpty()) return true
        if (keywords.all { it.length >= 8 }) return true
        val trimmedTitle = title.trim()
        if (keywords.size == 1 && trimmedTitle.length >= 4 && keywords.single() == trimmedTitle) {
            // 仅有一条和长标题一模一样的关键词（例如 "政治结构与联邦间的关系" / "魔法系统设定" / "故事背景"），不易在自然对话命中。
            return true
        }
        return false
    }

    private fun classifyEntry(
        entry: WorldBookEntry,
        keywords: List<String>,
        invalidMacros: List<String>,
        hasHtmlOrScript: Boolean,
        hasFormatTags: Boolean,
        looksLikeStatusBar: Boolean,
        hasCoarseKeywords: Boolean,
        options: CardAdaptationOptions,
    ): EntryBucket {
        // 状态栏候选（当用户选择提取/转换状态栏时交给阶段 3；若选择“保持原样”则走普通检查）
        if (looksLikeStatusBar && options.statusMode != StatusAdaptationMode.KEEP_ORIGINAL) {
            return EntryBucket.STATUS_CANDIDATE
        }

        // 含脚本/无效宏/格式标签/常驻/粗糙关键词，或开启精简时的超长条目 → 全文小批精修
        val needsCompression = options.compressVerboseWorldbook && entry.content.length > VERBOSE_COMPRESS_THRESHOLD
        if (entry.constant ||
            invalidMacros.isNotEmpty() ||
            hasHtmlOrScript ||
            hasFormatTags ||
            hasCoarseKeywords ||
            needsCompression
        ) {
            // 但若是明确写明废弃/性转且已关闭的无常驻普通条目，不需要全文重写，交给轻量审查确认保持关闭即可
            if (!entry.enabled && !entry.constant && optionalDisabledTitleRegex.containsMatchIn(entry.comment)) {
                return EntryBucket.DISABLED_META_REVIEW
            }
            return EntryBucket.NEEDS_FULL_REVIEW
        }

        // 已关闭的干净百科条目（如绝世唐门里被填表脚本关闭的 40+ 条人物/地点详情）→ 轻量元数据审查决定是否开启
        if (!entry.enabled) {
            return EntryBucket.DISABLED_META_REVIEW
        }

        // 已启用、无脚本/无无效宏/无格式标签、关键词短小精干的百科 → 快速通道免调 LLM
        return EntryBucket.CLEAN_FAST_PASS
    }

    private fun batchBySizeAndChars(
        items: List<AnalyzedEntry>,
        maxItems: Int,
        maxChars: Int,
    ): List<List<AnalyzedEntry>> {
        if (items.isEmpty()) return emptyList()
        val batches = mutableListOf<List<AnalyzedEntry>>()
        val current = mutableListOf<AnalyzedEntry>()
        var currentChars = 0

        for (item in items) {
            val len = item.entry.content.length
            if (current.isNotEmpty() && (current.size >= maxItems || currentChars + len > maxChars)) {
                batches += current.toList()
                current.clear()
                currentChars = 0
            }
            current += item
            currentChars += len
        }
        if (current.isNotEmpty()) {
            batches += current.toList()
        }
        return batches
    }
}
