package com.myagent.app.data.repository

import com.myagent.app.data.db.dao.ConversationDao
import com.myagent.app.data.db.dao.MessageDao
import com.myagent.app.data.db.dao.PresetDao
import com.myagent.app.data.db.dao.WorldBookDao
import com.myagent.app.data.db.entity.ConversationEntity
import com.myagent.app.data.db.entity.MessageEntity
import com.myagent.app.data.db.entity.ModelPresetEntity
import com.myagent.app.domain.PromptAssembler
import com.myagent.app.domain.StatusBarInstructions
import com.myagent.app.domain.TokenEstimator
import com.myagent.app.domain.WorldbookMatcher
import com.myagent.app.domain.chat.WorldbookTitles
import com.myagent.app.domain.statusbar.StatusBlockParser
import com.myagent.app.domain.statusbar.StatusTemplate
import com.myagent.app.domain.story.StoryMessage
import com.myagent.app.domain.story.StoryRecapBuilder
import com.myagent.app.domain.story.StorySummaryInstructions
import com.myagent.app.domain.story.StorySummaryParser
import com.myagent.app.domain.usage.TokenUsage
import com.myagent.app.network.ApiException
import com.myagent.app.network.ChatApi
import com.myagent.app.network.ChatStreamItem
import com.myagent.app.network.ChatUsage
import com.myagent.app.network.dto.ChatMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

/**
 * 聊天仓库：编排一轮完整请求。
 *
 * 普通会话（未开启状态栏优化）：
 * 1. 读取会话、全局设置与历史消息；
 * 2. 在需要时落库用户消息，并在标题为空时用输入前 20 字自动生成标题；
 * 3. 解析会话预设（会话未选择时回落到全局默认预设），解密 API Key；
 * 4. 按「本轮输入 + 最近 scanCount 条历史」扫描世界书并递归匹配；
 * 5. 用 [PromptAssembler] 组装消息列表后调用 [ChatApi] 流式请求；
 * 6. 请求成功或中途取消/失败时，把已生成内容作为 AI 消息落库。
 *
 * 开启「状态栏优化」的会话在正文流式完成后，再发起一次请求专门流式生成状态栏：
 * - 正文请求末尾临时追加"只输出正文"指令（可自定义），正文里的状态栏标记
 *   （内置 StatusBlock 与会话配置的额外标签）会被剔除；
 * - 状态栏请求在正文后追加 assistant 正文与"只输出状态栏"指令（可自定义；会话定义了
 *   「自定义状态栏」时按其分区与字段自动生成），沿用会话预设参数（可强制关闭思考模式，见 [StatusBarInstructions]）；
 *   为减少发送量，状态栏请求**不携带前情提要与世界书条目**（其余上下文与正文请求一致）；
 * - 状态栏生成失败时只保留正文，并通过事件提示界面；
 * - 状态栏生成中被停止时，保留已收到的部分状态栏（自动补齐闭合标签）与正文一起落库。
 *
 * 每轮 AI 回复落库时同时记录本轮**实际发送**的世界书条目标题快照（[WorldbookTitles]），
 * 供聊天页「世界书」按钮查看；三路请求（正文 / 状态栏 / 剧情总结）的 token 消耗优先取服务端
 * 返回的 usage，服务端未返回时回退 [TokenEstimator] 本地估算（含"是否估算"标记）。
 *
 * @param conversationDao 会话 DAO
 * @param messageDao 消息 DAO
 * @param worldBookDao 世界书 DAO
 * @param presetDao 预设 DAO
 * @param settings 全局设置仓库
 * @param api 聊天接口（流式）
 * @param keyDecryptor API Key 解密函数，生产环境传 [com.myagent.app.data.prefs.ApiKeyCrypto]::decrypt
 * @param now 时间戳来源，测试中可固定
 */
class ChatRepository(
    private val conversationDao: ConversationDao,
    private val messageDao: MessageDao,
    private val worldBookDao: WorldBookDao,
    private val presetDao: PresetDao,
    private val settings: SettingsRepository,
    private val api: ChatApi,
    private val keyDecryptor: (String) -> String? = { _ -> null },
    private val now: () -> Long = System::currentTimeMillis,
) {

    /** 发送一条用户消息，返回本轮请求的流式事件。 */
    fun sendMessage(conversationId: Long, userText: String): Flow<ChatStreamEvent> =
        startRequest(conversationId, userText, persistUserMessage = true)

    /**
     * 重新生成：丢弃最后一条 AI 回复后，用最后一条用户消息重新请求（同样支持两阶段）。
     *
     * @throws IllegalStateException 会话最后一条消息不是用户消息（无可重新生成的内容）时抛出。
     */
    fun regenerate(conversationId: Long): Flow<ChatStreamEvent> = flow {
        val last = messageDao.getLastMessage(conversationId)
        if (last?.role == ROLE_ASSISTANT) {
            messageDao.deleteLastAssistant(conversationId)
        }
        val lastUser = messageDao.getLastMessage(conversationId)
        if (lastUser == null || lastUser.role != ROLE_USER) {
            throw IllegalStateException("无可重新生成的消息")
        }
        emitAll(startRequest(conversationId, lastUser.content, persistUserMessage = false))
    }

    /**
     * 一轮请求的核心实现。
     *
     * @param persistUserMessage 是否落库用户消息；重新生成时为 false，避免重复插入。
     */
    private fun startRequest(
        conversationId: Long,
        userText: String,
        persistUserMessage: Boolean,
    ): Flow<ChatStreamEvent> = flow {
        val conversation = conversationDao.getById(conversationId)
            ?: throw IllegalStateException("会话不存在")
        val snapshot = settings.current()

        // 世界书扫描窗口使用「本轮输入 + 最近 scanCount 条历史正文」，因此需在插入用户消息前取历史。
        val historyBefore = messageDao.getByConversation(conversationId)

        var insertedMessageId: Long? = null
        if (persistUserMessage) {
            insertedMessageId = messageDao.insert(
                MessageEntity(
                    conversationId = conversationId,
                    role = ROLE_USER,
                    content = userText,
                    createdAt = now(),
                ),
            )
            // 标题为空时自动取用户输入前 20 字；与更新时间合并为一次更新，避免互相覆盖。
            val titled = if (conversation.title.isBlank()) {
                conversation.copy(title = userText.take(20))
            } else {
                conversation
            }
            conversationDao.update(titled.copy(updatedAt = now()))
        }

        // 解析模型预设：会话选择的优先，其次全局默认预设。
        val presetId = conversation.presetId ?: snapshot.defaultPresetId
        val preset = presetId?.let { presetDao.getById(it) }
            ?: throw IllegalStateException("未配置模型预设，请先在会话设置中选择")
        val apiKey = keyDecryptor(preset.apiKeyEncrypted)
            ?: throw IllegalStateException("API Key 解密失败，请重新保存预设")

        // 状态栏请求与剧情总结请求可分别使用独立预设；未指定则跟随主预设。
        // 指定了但预设不存在或 Key 解密失败时直接报错（按需求不静默回退）。
        val statusOverride = if (conversation.statusBarOptimization) {
            resolveAuxPreset(conversation.statusPresetId, preset, label = "状态栏")
        } else {
            null
        }
        val storyOverride = if (conversation.storyEnhancement) {
            resolveAuxPreset(conversation.storyPresetId, preset, label = "剧情总结")
        } else {
            null
        }
        val statusRequestPreset = statusOverride?.preset ?: preset
        val statusRequestApiKey = statusOverride?.apiKey ?: apiKey
        val statusEffortSource = if (statusOverride != null) {
            statusOverride.preset.reasoningEffort
        } else {
            preset.reasoningEffort
        }
        val summaryRequestPreset = storyOverride?.preset ?: preset
        val summaryRequestApiKey = storyOverride?.apiKey ?: apiKey

        // 历史消息排除刚插入的用户消息（本轮输入会作为最后一条 user 追加）；
        // 重新生成（persistUserMessage=false）时，最后一条消息就是本轮输入对应的用户消息，
        // 同样排除，避免请求中出现两条相同的用户消息。
        val excludedId = insertedMessageId
        val historyForPrompt = if (excludedId == null) {
            historyBefore.dropLast(1)
        } else {
            historyBefore.filter { it.id != excludedId }
        }

        // 剧情增强：按发送轮次切分窗口，超窗部分用剧情总结拼成前情提要。
        val storyContext = StoryRecapBuilder.build(
            messages = historyForPrompt.map { StoryMessage(it.role, it.content, it.summary) },
            rounds = conversation.storyRounds.coerceIn(1, 10),
            enhancementEnabled = conversation.storyEnhancement,
        )

        // 世界书扫描文本：剧情增强时 = 窗口内最近原文（不扫描前情提要与超窗历史）；否则 = 最近 scanCount 条原文。
        // 扫描前剔除状态栏标记（含 Status 与额外配置标签）及 <thinking>/<think> 思维链，避免常驻词与推理草稿反复触发世界书。
        val stripTags = StatusBlockParser.parseTagNames(conversation.statusStripTags)
        val scanStripTags = (stripTags + "Status").distinctBy { it.lowercase() }
        val cleanForScan: (String) -> String = { raw ->
            StatusBlockParser.stripThinkingBlocks(
                StatusBlockParser.stripStatusBlocks(raw, scanStripTags),
            )
        }
        val scanTexts = if (conversation.storyEnhancement) {
            storyContext.window.map { cleanForScan(it.content) }
        } else {
            historyBefore.takeLast(conversation.scanCount).map { cleanForScan(it.content) }
        }

        // 世界书匹配：启用条目 → 领域匹配（含递归与优先级排序）。
        val worldbookEntities = worldBookDao.getEnabledByConversation(conversationId)
        val worldbookTitleById = worldbookEntities.associate { it.id to it.title }
        val entries = worldbookEntities.map { entry ->
            WorldbookMatcher.Entry(
                id = entry.id,
                keywords = splitKeywords(entry.keywords),
                content = entry.content,
                priority = entry.priority,
                constant = entry.constant,
            )
        }
        val matched = WorldbookMatcher.match(
            userText,
            scanTexts,
            entries,
            conversation.scanCount,
            conversation.recursionDepth,
        )

        val sections = PromptAssembler.assembleSections(
            globalPrompt = snapshot.globalPrompt,
            sessionPrompt = conversation.systemPrompt,
            postHistoryPrompt = conversation.postHistoryPrompt,
            storyRecap = storyContext.recap,
            worldbookEntries = matched,
            history = storyContext.window.map { ChatMessage(it.role, it.content) },
            userInput = userText,
            contextLimitChars = snapshot.contextLimitChars,
        )

        // 发送前把 {{user}} 宏替换为会话设置中的用户称呼（角色卡导入的提示词/世界书/开场白保留原样宏）。
        val userName = conversation.userName
        val finalMessages = sections.allMessages().map { message ->
            message.copy(content = message.content.replace("{{user}}", userName))
        }
        // 状态栏请求的精简上下文：去掉前情提要与世界书条目，其余与正文请求一致。
        val statusBaseMessages = sections.withoutRecapAndWorldbook().map { message ->
            message.copy(content = message.content.replace("{{user}}", userName))
        }
        // 本轮实际发送给 AI 的世界书标题（上下文裁剪后仍保留的条目），随 AI 消息落库。
        val worldbookTitlesJson = WorldbookTitles.encode(
            sections.worldbookEntries.mapNotNull { entry ->
                worldbookTitleById[entry.id]?.takeIf { it.isNotBlank() }
            },
        )

        val temperature = snapshot.temperature.toDouble()

        if (!conversation.statusBarOptimization) {
            // 普通路径：行为与历史版本一致，仅事件包装不同。
            val bodyPromptTokens = estimatePromptTokens(finalMessages)
            val full = StringBuilder()
            var bodyServerUsage: ChatUsage? = null
            try {
                api.chatStream(
                    preset.baseUrl,
                    apiKey,
                    preset.model,
                    finalMessages,
                    temperature,
                    preset.reasoningEffort,
                ).collect { item ->
                    when (item) {
                        is ChatStreamItem.Delta -> {
                            full.append(item.text)
                            emit(ChatStreamEvent.BodyDelta(item.text))
                        }

                        is ChatStreamItem.Usage -> bodyServerUsage = item.usage
                    }
                }
            } catch (e: CancellationException) {
                persistPartial(
                    conversationId,
                    full.toString(),
                    usageOf(bodyPromptTokens, full.toString(), bodyServerUsage),
                    worldbookTitlesJson,
                )
                throw e
            } catch (e: Exception) {
                persistPartial(
                    conversationId,
                    full.toString(),
                    usageOf(bodyPromptTokens, full.toString(), bodyServerUsage),
                    worldbookTitlesJson,
                )
                throw e
            }
            val messageId = saveAssistant(
                conversationId = conversationId,
                content = full.toString(),
                bodyUsage = usageOf(bodyPromptTokens, full.toString(), bodyServerUsage),
                worldbookTitles = worldbookTitlesJson,
            )
            generateStorySummary(
                conversationId = conversationId,
                messageId = messageId,
                content = full.toString(),
                conversation = conversation,
                preset = summaryRequestPreset,
                apiKey = summaryRequestApiKey,
                temperature = temperature,
            )?.let { emit(ChatStreamEvent.SummaryFailed(it)) }
            emit(ChatStreamEvent.Completed)
            return@flow
        }

        // 状态栏优化：第一阶段——正文流式（剔除状态栏标记，含用户配置的额外标签）。
        val statusTemplate = StatusTemplate.parse(conversation.statusTemplate)
        val bodyInstruction = StatusBarInstructions
            .resolveBodyInstruction(conversation.statusBodyInstruction, stripTags)
            .replace("{{user}}", userName)
        val statusInstruction = StatusBarInstructions
            .resolveStatusInstruction(conversation.statusBarInstruction, statusTemplate)
            .replace("{{user}}", userName)
        val bodyMessages = finalMessages + ChatMessage(role = ROLE_SYSTEM, content = bodyInstruction)

        val bodyPromptTokens = estimatePromptTokens(bodyMessages)
        val rawBody = StringBuilder()
        var visibleBody = ""
        var bodyServerUsage: ChatUsage? = null
        try {
            api.chatStream(
                preset.baseUrl,
                apiKey,
                preset.model,
                bodyMessages,
                temperature,
                preset.reasoningEffort,
            ).collect { item ->
                when (item) {
                    is ChatStreamItem.Delta -> {
                        rawBody.append(item.text)
                        val stripped = StatusBlockParser.stripStatusBlocks(rawBody.toString(), stripTags)
                        if (stripped.length > visibleBody.length) {
                            emit(ChatStreamEvent.BodyDelta(stripped.substring(visibleBody.length)))
                            visibleBody = stripped
                        }
                    }

                    is ChatStreamItem.Usage -> bodyServerUsage = item.usage
                }
            }
        } catch (e: CancellationException) {
            persistPartial(
                conversationId,
                visibleBody,
                usageOf(bodyPromptTokens, rawBody.toString(), bodyServerUsage),
                worldbookTitlesJson,
            )
            throw e
        } catch (e: Exception) {
            persistPartial(
                conversationId,
                visibleBody,
                usageOf(bodyPromptTokens, rawBody.toString(), bodyServerUsage),
                worldbookTitlesJson,
            )
            throw e
        }

        val bodyUsage = usageOf(bodyPromptTokens, rawBody.toString(), bodyServerUsage)

        if (visibleBody.isBlank()) {
            emit(ChatStreamEvent.StatusFailed("正文为空，已跳过状态栏生成"))
            emit(ChatStreamEvent.Completed)
            return@flow
        }

        // 第二阶段——状态栏流式（精简上下文：不含前情提要与世界书条目）。
        emit(ChatStreamEvent.StatusStarted)
        val statusMessages = statusBaseMessages +
            ChatMessage(role = ROLE_ASSISTANT, content = visibleBody) +
            ChatMessage(role = ROLE_SYSTEM, content = statusInstruction)
        val statusEffort = StatusBarInstructions.resolveStatusReasoningEffort(
            statusEffortSource,
            conversation.statusForceNoThinking,
        )
        val statusPromptTokens = estimatePromptTokens(statusMessages)

        val rawStatus = StringBuilder()
        var statusFailure: String? = null
        var savedContent = visibleBody
        var statusUsage: TokenUsage? = null
        var statusServerUsage: ChatUsage? = null
        try {
            api.chatStream(
                statusRequestPreset.baseUrl,
                statusRequestApiKey,
                statusRequestPreset.model,
                statusMessages,
                temperature,
                statusEffort,
            ).collect { item ->
                when (item) {
                    is ChatStreamItem.Delta -> {
                        rawStatus.append(item.text)
                        emit(ChatStreamEvent.StatusDelta(item.text))
                    }

                    is ChatStreamItem.Usage -> statusServerUsage = item.usage
                }
            }
            statusUsage = usageOf(statusPromptTokens, rawStatus.toString(), statusServerUsage)
            val block = StatusBlockParser.extractStatusBlock(rawStatus.toString())
            if (block == null) {
                statusFailure = "状态栏更新失败：未能识别状态栏内容"
            } else {
                savedContent = visibleBody + "\n\n" + block
            }
        } catch (e: CancellationException) {
            // 停止生成：保留已收到的部分状态栏（自动补齐闭合标签）与正文。
            val partial = StatusBlockParser.buildPartialStatusBlock(rawStatus.toString())
            withContext(NonCancellable) {
                saveAssistant(
                    conversationId = conversationId,
                    content = visibleBody + if (partial == null) "" else "\n\n" + partial,
                    bodyUsage = bodyUsage,
                    statusUsage = usageOf(statusPromptTokens, rawStatus.toString(), statusServerUsage),
                    worldbookTitles = worldbookTitlesJson,
                )
            }
            throw e
        } catch (e: Exception) {
            // 状态栏请求失败：只保留正文，丢弃已收到的部分状态栏（已发生的 token 消耗仍记录）。
            statusFailure = toUserMessage(e)
            statusUsage = usageOf(statusPromptTokens, rawStatus.toString(), statusServerUsage)
        }

        val messageId = saveAssistant(
            conversationId = conversationId,
            content = savedContent,
            bodyUsage = bodyUsage,
            statusUsage = statusUsage,
            worldbookTitles = worldbookTitlesJson,
        )
        statusFailure?.let { emit(ChatStreamEvent.StatusFailed(it)) }
        generateStorySummary(
            conversationId = conversationId,
            messageId = messageId,
            content = savedContent,
            conversation = conversation,
            preset = summaryRequestPreset,
            apiKey = summaryRequestApiKey,
            temperature = temperature,
        )?.let { emit(ChatStreamEvent.SummaryFailed(it)) }
        emit(ChatStreamEvent.Completed)
    }

    /** 把已生成的部分正文落库为一条 AI 消息（空白则跳过；可在已取消的协程中调用）。 */
    private suspend fun persistPartial(
        conversationId: Long,
        content: String,
        bodyUsage: TokenUsage? = null,
        worldbookTitles: String = "",
    ) {
        if (content.isBlank()) return
        withContext(NonCancellable) {
            saveAssistant(conversationId, content, bodyUsage, worldbookTitles = worldbookTitles)
        }
    }

    /** 保存一条 AI 回复并刷新会话更新时间；返回新消息 id（内容空白时返回 0）。 */
    private suspend fun saveAssistant(
        conversationId: Long,
        content: String,
        bodyUsage: TokenUsage? = null,
        statusUsage: TokenUsage? = null,
        worldbookTitles: String = "",
    ): Long {
        if (content.isBlank()) return 0L
        val id = messageDao.insert(
            MessageEntity(
                conversationId = conversationId,
                role = ROLE_ASSISTANT,
                content = content,
                worldbookTitles = worldbookTitles,
                bodyPromptTokens = bodyUsage?.promptTokens,
                bodyCompletionTokens = bodyUsage?.completionTokens,
                bodyTokensEstimated = bodyUsage?.estimated,
                statusPromptTokens = statusUsage?.promptTokens,
                statusCompletionTokens = statusUsage?.completionTokens,
                statusTokensEstimated = statusUsage?.estimated,
                createdAt = now(),
            ),
        )
        val latest = conversationDao.getById(conversationId) ?: return id
        conversationDao.update(latest.copy(updatedAt = now()))
        return id
    }

    /** 本地估算一次请求的 prompt token：各条消息正文分别估算后求和。 */
    private fun estimatePromptTokens(messages: List<ChatMessage>): Int =
        messages.sumOf { TokenEstimator.estimate(it.content) }

    /**
     * 估算一次请求的 token 消耗：优先服务端返回的 usage，缺失时回退本地估算。
     *
     * @param promptTokens 发送前按实际请求消息估算的 prompt token（服务端未返回时使用）。
     * @param generated 模型本次返回的文本（可为部分内容）。
     * @param serverUsage 服务端返回的 token 用量；null 表示未返回（提前停止/兼容服务不支持）。
     */
    private fun usageOf(
        promptTokens: Int,
        generated: String,
        serverUsage: ChatUsage? = null,
    ): TokenUsage = if (serverUsage != null) {
        TokenUsage(
            promptTokens = serverUsage.promptTokens,
            completionTokens = serverUsage.completionTokens,
            estimated = false,
        )
    } else {
        TokenUsage(
            promptTokens = promptTokens,
            completionTokens = TokenEstimator.estimate(generated),
            estimated = true,
        )
    }

    /** 辅助请求（状态栏/剧情总结）解析出的预设与明文 Key。 */
    private class ResolvedPreset(val preset: ModelPresetEntity, val apiKey: String)

    /**
     * 解析状态栏/剧情总结请求使用的独立预设。
     *
     * @param presetId 会话中保存的辅助预设 id（null=跟随主预设）。
     * @param mainPreset 本轮的提供者主预设（用于判断"与主预设相同"）。
     * @param label 错误提示里的用途名称（"状态栏"/"剧情总结"）。
     * @return 与主预设不同且有效的预设；未指定或与主预设相同时返回 null（跟随主预设）。
     * @throws IllegalStateException 指定了预设但已被删除或 API Key 解密失败（按需求直接报错，不静默回退）。
     */
    private suspend fun resolveAuxPreset(
        presetId: Long?,
        mainPreset: ModelPresetEntity,
        label: String,
    ): ResolvedPreset? {
        if (presetId == null || presetId == mainPreset.id) return null
        val preset = presetDao.getById(presetId)
            ?: throw IllegalStateException(
                "所选$label 模型预设已被删除，请到会话设置重新选择或改为跟随主预设",
            )
        val apiKey = keyDecryptor(preset.apiKeyEncrypted)
            ?: throw IllegalStateException("所选$label 模型预设的 API Key 解密失败，请重新保存该预设")
        return ResolvedPreset(preset, apiKey)
    }

    /**
     * 剧情增强：为刚保存的 AI 回复生成剧情总结（非流式）。
     *
     * 总结对象为回复正文（剔除状态栏标记）；分支选择开启时同时解析四个备选选项并落库。
     * 思考强度规则：预设未设置思考强度 → 总结请求也不设置；预设已设置 → 强制"不思考"（更快更省 Token）。
     * 失败时返回提示文案（界面轻提示），消息保持无总结状态。
     */
    private suspend fun generateStorySummary(
        conversationId: Long,
        messageId: Long,
        content: String,
        conversation: ConversationEntity,
        preset: ModelPresetEntity,
        apiKey: String,
        temperature: Double,
    ): String? {
        if (messageId == 0L || !conversation.storyEnhancement) return null
        val stripTags = StatusBlockParser.parseTagNames(conversation.statusStripTags)
        val summaryStripTags = (stripTags + "Status").distinctBy { it.lowercase() }
        val bodyOnly = StatusBlockParser.stripThinkingBlocks(
            StatusBlockParser.stripStatusBlocks(content, summaryStripTags),
        )
        if (bodyOnly.isBlank()) return null
        val instruction = StorySummaryInstructions.summaryInstruction(conversation.storyBranches)
        val summaryMessages = listOf(
            ChatMessage(role = ROLE_SYSTEM, content = instruction),
            ChatMessage(role = ROLE_USER, content = bodyOnly),
        )
        val effort = if (preset.reasoningEffort == null) {
            null
        } else {
            StatusBarInstructions.REASONING_EFFORT_NONE
        }
        return try {
            val result = api.complete(preset.baseUrl, apiKey, preset.model, summaryMessages, temperature, effort)
            val storyUsage = usageOf(
                promptTokens = estimatePromptTokens(summaryMessages),
                generated = result.content,
                serverUsage = result.usage,
            )
            val summary = StorySummaryParser.parse(result.content, conversation.storyBranches)
            // 解析失败时总结不入库，但请求已发生，token 消耗仍记录下来供界面展示。
            messageDao.updateStoryUsage(
                messageId,
                storyUsage.promptTokens,
                storyUsage.completionTokens,
                storyUsage.estimated,
            )
            if (summary == null) {
                "剧情总结生成失败"
            } else {
                messageDao.updateSummary(messageId, summary.summary, summary.branches.joinToString("\n"))
                null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            "剧情总结生成失败"
        }
    }

    /** 把落库的关键词串按换行/逗号拆分为非空关键词列表。 */
    private fun splitKeywords(raw: String): List<String> =
        raw.split('\n', ',').map { it.trim() }.filter { it.isNotEmpty() }

    /** 把异常转换成面向用户的中文提示。 */
    private fun toUserMessage(e: Throwable): String = when (e) {
        is ApiException -> ApiException.userMessage(e.kind)
        is IllegalStateException -> e.message ?: "操作失败"
        else -> "发生未知错误"
    }

    private companion object {
        /** 用户消息的 role 取值。 */
        const val ROLE_USER = "user"

        /** AI 回复消息的 role 取值。 */
        const val ROLE_ASSISTANT = "assistant"

        /** 系统消息的 role 取值。 */
        const val ROLE_SYSTEM = "system"
    }
}
