package com.myagent.app.domain.adapter

import com.myagent.app.domain.StatusBarInstructions
import com.myagent.app.domain.TokenEstimator
import com.myagent.app.domain.import.CharacterCard
import com.myagent.app.domain.import.CharacterCardChat
import com.myagent.app.domain.import.CharacterCardChatSettings
import com.myagent.app.domain.import.WorldBook
import com.myagent.app.domain.import.WorldBookEntry
import com.myagent.app.domain.statusbar.StatusBlockParser
import com.myagent.app.domain.statusbar.StatusTemplate
import com.myagent.app.network.ChatApi
import com.myagent.app.network.dto.ChatMessage
import kotlinx.coroutines.CancellationException

/**
 * 角色卡多阶段自动适配编排引擎（纯 Kotlin 领域层，不依赖 Android 框架，可直接单测与真实 API 测试）。
 *
 * 流水线分三阶段（动态按需，小卡 1~2 次请求，70+ 条大卡自动分小批，面向 Flash / Flash-Lite 级轻模型优化）：
 * - 阶段 0：本地规则预检与四桶分批（0 Token）；
 * - 阶段 1：全局人设、开场白与参数诊断（1 次请求）；
 * - 阶段 2A/2B：核心/冲突世界书全文小批精修 + 禁用百科轻量元数据审查（单批失败自动纠错重试 1 次，漏项自动兜底保原）；
 * - 阶段 3：状态栏专项提取（支持原生 StatusTemplate / 单请求 StatusBlock / 保持原样）。
 */
class CardAdaptationEngine(
    private val api: ChatApi,
) {

    /** 执行适配所需的模型端点配置。 */
    data class Endpoint(
        val baseUrl: String,
        val apiKey: String,
        val model: String,
        val reasoningEffort: String? = null,
    )

    /**
     * 对 [card] 执行多阶段自动适配，通过 [onProgress] 持续汇报步骤进度与累计 Token。
     */
    suspend fun adapt(
        card: CharacterCard,
        endpoint: Endpoint,
        options: CardAdaptationOptions = CardAdaptationOptions(),
        onProgress: (AdaptationProgress) -> Unit = {},
    ): CardAdaptationResult {
        val analysis = CardPreAnalyzer.analyze(card, options)
        val shouldRunStatusStage = options.statusMode != StatusAdaptationMode.KEEP_ORIGINAL &&
            (analysis.statusCandidates.isNotEmpty() || analysis.analyzedEntries.isNotEmpty())

        val totalSteps = 1 +
            analysis.fullReviewBatches.size +
            analysis.disabledMetaBatches.size +
            if (shouldRunStatusStage) 1 else 0

        var completedSteps = 0
        var totalPromptTokens = 0
        var totalCompletionTokens = 0
        val warnings = mutableListOf<String>()

        // 若预设开启了思考强度，适配这种纯 JSON 提取任务强制降为 none 以加快速度、减少超时与思考废话。
        val effectiveEffort = if (endpoint.reasoningEffort == null) {
            null
        } else {
            StatusBarInstructions.REASONING_EFFORT_NONE
        }

        fun report(stageTitle: String, detail: String) {
            onProgress(
                AdaptationProgress(
                    stageTitle = stageTitle,
                    detail = detail,
                    completedSteps = completedSteps,
                    totalSteps = totalSteps,
                    promptTokens = totalPromptTokens,
                    completionTokens = totalCompletionTokens,
                ),
            )
        }

        suspend fun <T> callStageWithRetry(
            messages: List<ChatMessage>,
            parser: (String) -> T?,
            stageLabel: String,
        ): T? {
            var currentMessages = messages
            for (attempt in 0..1) {
                val result = api.complete(
                    baseUrl = endpoint.baseUrl,
                    apiKey = endpoint.apiKey,
                    model = endpoint.model,
                    messages = currentMessages,
                    temperature = ADAPT_TEMPERATURE,
                    reasoningEffort = effectiveEffort,
                )
                val serverUsage = result.usage
                totalPromptTokens += serverUsage?.promptTokens
                    ?: currentMessages.sumOf { TokenEstimator.estimate(it.content) }
                totalCompletionTokens += serverUsage?.completionTokens
                    ?: TokenEstimator.estimate(result.content)

                val parsed = parser(result.content)
                if (parsed != null) return parsed

                if (attempt == 0) {
                    currentMessages = currentMessages +
                        ChatMessage(role = "assistant", content = result.content.take(2000)) +
                        CardAdapterPrompts.buildJsonRepairMessage(result.content, "$stageLabel 返回内容不是合法 JSON")
                }
            }
            return null
        }

        // ==================== 阶段 1：全局人设与开场白诊断 ====================
        report("阶段 1/3 · 全局诊断", "正在分析角色人设、开场白与世界书结构…")
        val stage1Messages = CardAdapterPrompts.buildGlobalStageMessages(card, analysis, options)
        val stage1 = callStageWithRetry(
            messages = stage1Messages,
            parser = CardAdapterParser::parseGlobalStage,
            stageLabel = "全局诊断",
        ) ?: throw IllegalStateException("全局诊断阶段未能解析出有效 JSON，请重试或更换更稳定的模型预设")
        completedSteps++

        val worldBrief = stage1.systemPrompt.ifBlank { card.description }.take(500)

        // 按原始下标收集每条世界书的适配决策，最后按原顺序组装，绝不丢项。
        val itemsByIndex = mutableMapOf<Int, AdaptedWorldbookItem>()

        // 快速通道条目：0 Token 直接保留原文与精准关键词，仅统一规范化 priority。
        analysis.cleanFastPassEntries.forEach { analyzed ->
            val kept = analyzed.entry.copy(
                keys = analyzed.normalizedKeywords,
                secondaryKeys = emptyList(),
                priority = analyzed.resolvedPriority,
            )
            itemsByIndex[analyzed.index] = AdaptedWorldbookItem(
                sourceIndex = analyzed.index,
                original = analyzed.entry,
                adapted = kept,
                changeKind = WorldbookChangeKind.UNCHANGED,
                reason = "干净百科条目，关键词与正文已适配",
            )
        }

        // ==================== 阶段 2A：核心/冲突世界书小批全文精修 ====================
        val fullBatches = analysis.fullReviewBatches
        fullBatches.forEachIndexed { batchIdx, batch ->
            report(
                "阶段 2/3 · 精修世界书",
                "正在处理核心/冲突条目（第 ${batchIdx + 1}/${fullBatches.size} 批，共 ${batch.size} 条）…",
            )
            val decisions = try {
                callStageWithRetry(
                    messages = CardAdapterPrompts.buildFullReviewBatchMessages(
                        cardName = card.name,
                        worldBrief = worldBrief,
                        batch = batch,
                        options = options,
                    ),
                    parser = CardAdapterParser::parseFullReviewBatch,
                    stageLabel = "世界书精修第 ${batchIdx + 1} 批",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                warnings += "世界书第 ${batchIdx + 1} 批请求失败（${e.message ?: "网络异常"}），已保留该批原条目"
                null
            }

            if (decisions == null) {
                if (warnings.none { it.contains("第 ${batchIdx + 1} 批") }) {
                    warnings += "世界书第 ${batchIdx + 1} 批解析失败，已保留该批原条目"
                }
                batch.forEach { analyzed ->
                    itemsByIndex[analyzed.index] = fallbackUnchangedItem(analyzed)
                }
            } else {
                val decisionMap = decisions.associateBy { it.index }
                batch.forEach { analyzed ->
                    val decision = decisionMap[analyzed.index]
                    itemsByIndex[analyzed.index] = if (decision == null) {
                        fallbackUnchangedItem(analyzed)
                    } else {
                        applyFullReviewDecision(analyzed, decision, options)
                    }
                }
            }
            completedSteps++
        }

        // ==================== 阶段 2B：禁用百科轻量元数据审查 ====================
        val metaBatches = analysis.disabledMetaBatches
        metaBatches.forEachIndexed { batchIdx, batch ->
            report(
                "阶段 2/3 · 审查隐藏百科",
                "正在评估被原卡关闭的百科条目（第 ${batchIdx + 1}/${metaBatches.size} 批，共 ${batch.size} 条）…",
            )
            val decisions = try {
                callStageWithRetry(
                    messages = CardAdapterPrompts.buildDisabledMetaBatchMessages(
                        cardName = card.name,
                        batch = batch,
                    ),
                    parser = CardAdapterParser::parseDisabledMetaBatch,
                    stageLabel = "禁用百科审查第 ${batchIdx + 1} 批",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                warnings += "禁用百科第 ${batchIdx + 1} 批请求失败，已保留原状态"
                null
            }

            if (decisions == null) {
                batch.forEach { analyzed ->
                    itemsByIndex[analyzed.index] = fallbackUnchangedItem(analyzed)
                }
            } else {
                val decisionMap = decisions.associateBy { it.index }
                batch.forEach { analyzed ->
                    val decision = decisionMap[analyzed.index]
                    itemsByIndex[analyzed.index] = if (decision == null) {
                        fallbackUnchangedItem(analyzed)
                    } else {
                        applyDisabledMetaDecision(analyzed, decision)
                    }
                }
            }
            completedSteps++
        }

        // ==================== 阶段 3：状态栏专项适配 ====================
        var extractedTemplate: StatusTemplate? = null
        var statusBarOptimization = false
        var statusBarInstruction = ""
        var stage3StripTags = ""
        val addedWorldbookItems = mutableListOf<AdaptedWorldbookItem>()

        if (shouldRunStatusStage) {
            report("阶段 3/3 · 适配状态栏", "正在提取并转换角色卡状态栏结构…")
            val fallbackRuleSources = analysis.analyzedEntries
                .filter { it.entry.constant && !it.hasHtmlOrScript }
                .ifEmpty { analysis.analyzedEntries.take(3) }
            val statusMessages = CardAdapterPrompts.buildStatusStageMessages(
                cardName = card.name,
                worldBrief = worldBrief,
                statusSources = analysis.statusCandidates,
                fallbackRuleSources = fallbackRuleSources,
                statusMode = options.statusMode,
            )

            when (options.statusMode) {
                StatusAdaptationMode.OPTIMIZED_TEMPLATE -> {
                    val statusOut = try {
                        callStageWithRetry(
                            messages = statusMessages,
                            parser = CardAdapterParser::parseStatusTemplateStage,
                            stageLabel = "状态栏模板提取",
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        warnings += "状态栏提取失败（${e.message ?: "请求异常"}），已保留原状态栏条目"
                        null
                    }

                    if (statusOut != null) {
                        extractedTemplate = statusOut.template
                        statusBarOptimization = true
                        statusBarInstruction = statusOut.statusBarInstruction
                        stage3StripTags = statusOut.statusStripTags
                        // 原状态栏世界书已转为原生 StatusTemplate，标记为移除避免与双请求模式冲突。
                        analysis.statusCandidates.forEach { analyzed ->
                            itemsByIndex[analyzed.index] = AdaptedWorldbookItem(
                                sourceIndex = analyzed.index,
                                original = analyzed.entry,
                                adapted = null,
                                changeKind = WorldbookChangeKind.DROPPED,
                                reason = "已提取为原生自定义状态栏模板，移除原冲突条目",
                            )
                        }
                    } else {
                        analysis.statusCandidates.forEach { analyzed ->
                            itemsByIndex[analyzed.index] = fallbackUnchangedItem(analyzed)
                        }
                    }
                }

                StatusAdaptationMode.SINGLE_REQUEST_BLOCK -> {
                    val blockOut = try {
                        callStageWithRetry(
                            messages = statusMessages,
                            parser = CardAdapterParser::parseSingleBlockStatusStage,
                            stageLabel = "单请求状态栏转换",
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        warnings += "状态栏规范转换失败，已保留原条目"
                        null
                    }

                    if (blockOut != null) {
                        analysis.statusCandidates.forEach { analyzed ->
                            itemsByIndex[analyzed.index] = AdaptedWorldbookItem(
                                sourceIndex = analyzed.index,
                                original = analyzed.entry,
                                adapted = null,
                                changeKind = WorldbookChangeKind.DROPPED,
                                reason = "已合并转换为标准 <StatusBlock> 常驻规则",
                            )
                        }
                        val newEntry = WorldBookEntry(
                            comment = blockOut.title,
                            keys = emptyList(),
                            content = blockOut.content,
                            priority = 500,
                            enabled = true,
                            constant = true,
                        )
                        addedWorldbookItems += AdaptedWorldbookItem(
                            sourceIndex = null,
                            original = null,
                            adapted = newEntry,
                            changeKind = WorldbookChangeKind.ADDED,
                            reason = blockOut.note.ifBlank { "新增标准 <StatusBlock><details> 状态栏规则" },
                        )
                    } else {
                        analysis.statusCandidates.forEach { analyzed ->
                            itemsByIndex[analyzed.index] = fallbackUnchangedItem(analyzed)
                        }
                    }
                }

                StatusAdaptationMode.KEEP_ORIGINAL -> Unit
            }
            completedSteps++
        }

        // 兜底：确保原卡的每一条世界书都出现在结果清单中（按原序 + 新增条目）。
        val orderedItems = analysis.analyzedEntries.map { analyzed ->
            itemsByIndex[analyzed.index] ?: fallbackUnchangedItem(analyzed)
        } + addedWorldbookItems

        // 清洗开场白与处理插件配置指南 first_mes
        val cleanedAltGreetings = card.alternateGreetings
            .map { CardPreAnalyzer.stripGreetingWrapperTags(it) }
            .filter { it.isNotBlank() }
        val cleanedOriginalFirstMes = CardPreAnalyzer.stripGreetingWrapperTags(card.firstMes)

        val finalFirstMes: String
        val finalAltGreetings: List<String>
        val firstMesReason: String
        if (stage1.dropFirstMes) {
            if (cleanedAltGreetings.isNotEmpty()) {
                finalFirstMes = cleanedAltGreetings.first()
                finalAltGreetings = cleanedAltGreetings.drop(1)
                firstMesReason = stage1.firstMesNote.ifBlank {
                    "已移除原卡插件配置提示，并将真实开场白提升为默认开场白"
                }
            } else {
                finalFirstMes = ""
                finalAltGreetings = emptyList()
                firstMesReason = stage1.firstMesNote.ifBlank { "已移除原卡无效插件配置提示" }
            }
        } else {
            finalFirstMes = cleanedOriginalFirstMes
            finalAltGreetings = cleanedAltGreetings
            firstMesReason = if (cleanedOriginalFirstMes != card.firstMes.trim() ||
                cleanedAltGreetings != card.alternateGreetings
            ) {
                "已清理开场白外层的酒馆前端占位标签"
            } else {
                ""
            }
        }

        // 合并剔除标签（去重规范化）
        val mergedStripTags = StatusBlockParser.parseTagNames(
            listOf(
                stage1.statusStripTags,
                stage3StripTags,
                analysis.detectedWrapperTags.joinToString(", "),
            ).joinToString(", "),
        ).joinToString(", ")

        val recommendedSettings = CharacterCardChatSettings(
            userName = card.chat?.settings?.userName?.ifBlank { "用户" } ?: "用户",
            scanCount = (stage1.scanCount ?: DEFAULT_RECOMMENDED_SCAN_COUNT).coerceIn(1, 200),
            recursionDepth = (stage1.recursionDepth ?: DEFAULT_RECOMMENDED_RECURSION).coerceIn(0, 5),
            statusBarOptimization = statusBarOptimization,
            statusBarInstruction = statusBarInstruction,
            statusForceNoThinking = statusBarOptimization,
            statusTemplate = extractedTemplate?.toJson().orEmpty(),
            statusStripTags = mergedStripTags,
        )

        val finalEntries = orderedItems.mapNotNull { it.adapted }
        val adaptedWorldBook = if (finalEntries.isEmpty()) {
            null
        } else {
            WorldBook(
                name = card.worldBook?.name?.ifBlank { card.name } ?: card.name,
                scanDepth = recommendedSettings.scanCount,
                recursiveScanning = recommendedSettings.recursionDepth > 0,
                entries = finalEntries,
            )
        }

        val adaptedCard = CharacterCard(
            name = card.name,
            description = "",
            personality = "",
            scenario = "",
            firstMes = finalFirstMes,
            mesExample = "",
            systemPrompt = stage1.systemPrompt.ifBlank {
                com.myagent.app.data.repository.CharacterCardImporter.buildSystemPrompt(card)
            },
            postHistoryInstructions = stage1.postHistoryPrompt,
            creator = card.creator,
            characterVersion = card.characterVersion,
            alternateGreetings = finalAltGreetings,
            worldBook = adaptedWorldBook,
            chat = CharacterCardChat(
                settings = recommendedSettings,
                messages = emptyList(),
            ),
        )

        report("适配完成", "已完成全部适配步骤")

        return CardAdaptationResult(
            originalCard = card,
            adaptedCard = adaptedCard,
            recommendedSettings = recommendedSettings,
            extractedStatusTemplate = extractedTemplate,
            diagnosisSummary = stage1.diagnosisSummary.ifBlank { "已完成角色卡结构与世界书适配。" },
            firstMesChangedReason = firstMesReason,
            worldbookItems = orderedItems,
            totalPromptTokens = totalPromptTokens,
            totalCompletionTokens = totalCompletionTokens,
            warnings = warnings,
        )
    }

    private fun fallbackUnchangedItem(analyzed: AnalyzedEntry): AdaptedWorldbookItem =
        AdaptedWorldbookItem(
            sourceIndex = analyzed.index,
            original = analyzed.entry,
            adapted = analyzed.entry.copy(
                keys = analyzed.normalizedKeywords,
                secondaryKeys = emptyList(),
                priority = analyzed.resolvedPriority,
            ),
            changeKind = WorldbookChangeKind.UNCHANGED,
            reason = "保留原条目",
        )

    private fun applyFullReviewDecision(
        analyzed: AnalyzedEntry,
        decision: FullReviewDecision,
        options: CardAdaptationOptions,
    ): AdaptedWorldbookItem {
        if (decision.action == "drop") {
            return AdaptedWorldbookItem(
                sourceIndex = analyzed.index,
                original = analyzed.entry,
                adapted = null,
                changeKind = WorldbookChangeKind.DROPPED,
                reason = decision.reason.ifBlank { "移除本应用不支持的酒馆前端/格式条目" },
            )
        }

        val allowRewrite = decision.action == "rewrite" &&
            decision.rewrittenContent.isNotBlank() &&
            (options.compressVerboseWorldbook ||
                analyzed.invalidMacros.isNotEmpty() ||
                analyzed.hasHtmlOrScript ||
                analyzed.hasFormatTags)

        val finalContent = if (allowRewrite) decision.rewrittenContent.trim() else analyzed.entry.content
        val finalTitle = decision.title.trim().ifEmpty { analyzed.entry.comment }
        val finalConstant = decision.constant
        val finalKeywords = if (finalConstant) {
            decision.keywords
        } else {
            decision.keywords.ifEmpty { analyzed.normalizedKeywords }
        }
        val finalPriority = (decision.priority ?: analyzed.resolvedPriority).coerceIn(0, 10_000)
        val finalEnabled = decision.enabled

        val updated = analyzed.entry.copy(
            comment = finalTitle,
            keys = finalKeywords,
            secondaryKeys = emptyList(),
            content = finalContent,
            priority = finalPriority,
            enabled = finalEnabled,
            constant = finalConstant,
        )

        val changeKind = when {
            allowRewrite && finalContent != analyzed.entry.content -> WorldbookChangeKind.REWRITTEN
            finalKeywords != analyzed.normalizedKeywords ||
                finalConstant != analyzed.entry.constant ||
                finalEnabled != analyzed.entry.enabled ||
                finalPriority != analyzed.resolvedPriority ||
                finalTitle != analyzed.entry.comment -> WorldbookChangeKind.META_UPDATED

            else -> WorldbookChangeKind.UNCHANGED
        }

        return AdaptedWorldbookItem(
            sourceIndex = analyzed.index,
            original = analyzed.entry,
            adapted = updated,
            changeKind = changeKind,
            reason = decision.reason.ifBlank {
                if (changeKind == WorldbookChangeKind.REWRITTEN) "清洗不兼容标记并重写正文" else "优化触发关键词与优先级"
            },
        )
    }

    private fun applyDisabledMetaDecision(
        analyzed: AnalyzedEntry,
        decision: DisabledMetaDecision,
    ): AdaptedWorldbookItem {
        val finalKeywords = decision.keywords.ifEmpty { analyzed.normalizedKeywords }
        val updated = analyzed.entry.copy(
            keys = finalKeywords,
            secondaryKeys = emptyList(),
            priority = analyzed.resolvedPriority,
            enabled = decision.enabled,
        )
        val changed = decision.enabled != analyzed.entry.enabled || finalKeywords != analyzed.normalizedKeywords
        return AdaptedWorldbookItem(
            sourceIndex = analyzed.index,
            original = analyzed.entry,
            adapted = updated,
            changeKind = if (changed) WorldbookChangeKind.META_UPDATED else WorldbookChangeKind.UNCHANGED,
            reason = decision.reason.ifBlank {
                if (decision.enabled) "开启按需关键词触发" else "保持关闭"
            },
        )
    }

    private companion object {
        const val ADAPT_TEMPERATURE = 0.2
        const val DEFAULT_RECOMMENDED_SCAN_COUNT = 12
        const val DEFAULT_RECOMMENDED_RECURSION = 2
    }
}
