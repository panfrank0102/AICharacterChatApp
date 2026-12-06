package com.myagent.app.data.repository

import com.myagent.app.domain.import.CharacterCard
import com.myagent.app.domain.statusbar.StatusBlockParser
import com.myagent.app.domain.statusbar.StatusTemplate

/**
 * 角色卡导入器：把一张已解析完成的角色卡一次性落库为完整会话。
 *
 * 导入过程按固定顺序执行：
 * 1. 新建会话，标题取角色名，会话提示词由卡片的文字设定拼接而成；
 * 2. 把卡片附带世界书的条目逐条写入新会话的世界书：没有关键词的条目也会导入
 *    （关键词留空，用户可后续在世界书中自行补充；未补充前不会触发）；
 * 3. 若卡片带有本应用导出的聊天记录扩展（`extensions.myagent_chat`）：恢复会话设置
 *    并逐条插入聊天记录（开场白/自定义开场选项被忽略）；否则按用户勾选插入备用开场白
 *    （AI 首条消息），最后按需插入自定义开场（用户消息）。
 *
 * 会话的扫描条数与递归深度默认继承角色书声明，未声明时使用需求文档中的默认值；
 * 带聊天记录时以扩展中保存的会话设置为准。
 *
 * @param conversationRepository 会话仓库
 * @param worldbookRepository 世界书仓库
 * @param messageRepository 消息仓库
 */
class CharacterCardImporter(
    private val conversationRepository: ConversationRepository,
    private val worldbookRepository: WorldbookRepository,
    private val messageRepository: MessageRepository,
) {

    /**
     * 导入选项。
     *
     * @property card 待导入的角色卡
     * @property selectedGreetingIndexes 选中的备用开场白下标（从 0 开始；卡片带聊天记录时忽略）
     * @property customOpening 自定义开场白，将作为第一条用户消息插入（卡片带聊天记录时忽略）
     * @property storyEnhancement 是否为新会话开启剧情增强（创建后不可更改；卡片带聊天记录时以记录中的设置为准）
     */
    data class Options(
        val card: CharacterCard,
        val includeFirstMes: Boolean = false,
        val selectedGreetingIndexes: Set<Int> = emptySet(),
        val customOpening: String = "",
        val storyEnhancement: Boolean = false,
        val avatarPath: String = "",
    )

    /**
     * 导入结果。
     *
     * @property conversationId 新建的会话 id
     * @property importedWorldbookCount 写入的世界书条目数（含无关键词条目）
     * @property keywordlessWorldbookCount 其中没有关键词的条目数（导入后需补充关键词才会触发）
     * @property importedChatMessageCount 从卡片扩展恢复的聊天记录条数（无记录时为 0）
     */
    data class Result(
        val conversationId: Long,
        val importedWorldbookCount: Int,
        val keywordlessWorldbookCount: Int,
        val constantWorldbookCount: Int = 0,
        val importedChatMessageCount: Int = 0,
    )

    /**
     * 执行导入。
     *
     * @param options 导入选项
     * @return 导入结果，含新会话 id、世界书条目数量与聊天记录条数
     */
    suspend fun import(options: Options): Result {
        val card = options.card
        val title = card.name.trim().ifBlank { FALLBACK_TITLE }
        val book = card.worldBook
        val savedSettings = card.chat?.settings
        val chat = card.chat?.takeIf { messages -> messages.messages.isNotEmpty() }

        // 卡片带本应用扩展设置（无论是聊天记录导出卡还是 AI 自动适配卡）时，优先采用其中的推荐设置；
        // storyEnhancement 仅在恢复聊天记录时强锁定，纯适配卡仍遵循用户导入页勾选。
        val settings = savedSettings
        val scanCount = if (settings != null) {
            settings.scanCount.coerceIn(MIN_SCAN_COUNT, MAX_SCAN_COUNT)
        } else {
            (book?.scanDepth ?: DEFAULT_SCAN_COUNT).coerceIn(MIN_SCAN_COUNT, MAX_SCAN_COUNT)
        }
        val recursionDepth = if (settings != null) {
            settings.recursionDepth.coerceIn(MIN_RECURSION_DEPTH, MAX_RECURSION_DEPTH)
        } else if (book?.recursiveScanning == false) {
            0
        } else {
            DEFAULT_RECURSION_DEPTH
        }

        val conversationId = conversationRepository.create(
            title = title,
            presetId = null,
            systemPrompt = buildSystemPrompt(card),
            postHistoryPrompt = buildPostHistoryPrompt(card),
            scanCount = scanCount,
            recursionDepth = recursionDepth,
            userName = settings?.userName?.trim().orEmpty().ifBlank { DEFAULT_USER_NAME },
            statusBarOptimization = settings?.statusBarOptimization ?: false,
            statusBodyInstruction = settings?.statusBodyInstruction ?: "",
            statusBarInstruction = settings?.statusBarInstruction ?: "",
            statusForceNoThinking = settings?.statusForceNoThinking ?: false,
            storyEnhancement = if (chat != null) settings?.storyEnhancement ?: false else options.storyEnhancement,
            storyBranches = settings?.storyBranches ?: false,
            storyRounds = (settings?.storyRounds ?: DEFAULT_STORY_ROUNDS)
                .coerceIn(MIN_STORY_ROUNDS, MAX_STORY_ROUNDS),
            // 自定义状态栏定义经清洗后落库（格式损坏或无有效字段时视为未定义）。
            statusTemplate = StatusTemplate.parse(settings?.statusTemplate.orEmpty())?.toJson().orEmpty(),
            statusStripTags = StatusBlockParser.parseTagNames(settings?.statusStripTags.orEmpty())
                .joinToString(", "),
            avatarPath = options.avatarPath,
        )

        var importedCount = 0
        var keywordlessCount = 0
        var constantCount = 0
        // 酒馆 V3 的 insertion_order 为升序（数值越小越靠前注入），而本应用 priority 为降序（数值越大越靠前）：
        // 当卡片条目未显式声明 priority 而提供了 insertion_order 时，以基准值做反转映射，保持作者编排的块顺序。
        val insertionOrderBase = book?.entries
            ?.mapNotNull { it.insertionOrder }
            ?.maxOrNull()
            ?.coerceAtLeast(INSERTION_ORDER_BASE)
            ?: INSERTION_ORDER_BASE
        book?.entries?.forEach { entry ->
            val keywords = splitKeywords(entry.keys, entry.secondaryKeys)
            if (entry.constant) {
                constantCount++
            } else if (keywords.isEmpty()) {
                // 非越过关键词扫描的普通条目且没有关键词：导入后需补充关键词或开启常驻才会触发。
                keywordlessCount++
            }
            val resolvedPriority = entry.priority
                ?: entry.insertionOrder?.let { order -> insertionOrderBase - order }
                ?: DEFAULT_ENTRY_PRIORITY
            worldbookRepository.save(
                conversationId = conversationId,
                title = entry.comment.trim().ifBlank { "条目 ${importedCount + 1}" },
                keywords = keywords,
                content = entry.content.replace("{{char}}", card.name),
                priority = resolvedPriority,
                enabled = entry.enabled,
                constant = entry.constant,
            )
            importedCount++
        }

        var importedChatMessageCount = 0
        if (chat != null) {
            // 卡片带聊天记录：原样恢复消息（开场白/自定义开场会被忽略，避免重复）。
            val baseTime = System.currentTimeMillis()
            chat.messages.forEachIndexed { index, message ->
                messageRepository.insertImported(
                    conversationId = conversationId,
                    role = message.role,
                    content = message.content,
                    summary = message.summary,
                    branches = message.branches,
                    createdAt = baseTime + index,
                )
                importedChatMessageCount++
            }
        } else {
            if (options.includeFirstMes && card.firstMes.isNotBlank()) {
                messageRepository.insertAssistant(conversationId, card.firstMes.replace("{{char}}", card.name))
            }
            card.alternateGreetings.forEachIndexed { index, greeting ->
                if (index in options.selectedGreetingIndexes) {
                    messageRepository.insertAssistant(conversationId, greeting.replace("{{char}}", card.name))
                }
            }

            val customOpening = options.customOpening.trim()
            if (customOpening.isNotEmpty()) {
                messageRepository.insertUser(conversationId, customOpening)
            }
        }

        return Result(
            conversationId = conversationId,
            importedWorldbookCount = importedCount,
            keywordlessWorldbookCount = keywordlessCount,
            constantWorldbookCount = constantCount,
            importedChatMessageCount = importedChatMessageCount,
        )
    }

    companion object {

        /** 角色书未声明扫描深度时使用的扫描条数。 */
        private const val DEFAULT_SCAN_COUNT = 20

        /** 扫描条数下限，0 表示关闭世界书扫描。 */
        private const val MIN_SCAN_COUNT = 0

        /** 扫描条数上限。 */
        private const val MAX_SCAN_COUNT = 200

        /** 角色书未声明递归扫描时使用的递归深度。 */
        private const val DEFAULT_RECURSION_DEPTH = 2

        /** 递归深度下限（0 表示不递归）。 */
        private const val MIN_RECURSION_DEPTH = 0

        /** 递归深度上限。 */
        private const val MAX_RECURSION_DEPTH = 5

        /** 发送对话轮次未声明时的默认值。 */
        private const val DEFAULT_STORY_ROUNDS = 2

        /** 发送对话轮次下限。 */
        private const val MIN_STORY_ROUNDS = 1

        /** 发送对话轮次上限。 */
        private const val MAX_STORY_ROUNDS = 10

        /** 世界书条目的默认优先级。 */
        private const val DEFAULT_ENTRY_PRIORITY = 10

        /** 酒馆 V3 insertion_order（升序）映射为本应用 priority（降序）时的最小反转基准值。 */
        private const val INSERTION_ORDER_BASE = 1000

        /** 新会话默认的用户称呼。 */
        private const val DEFAULT_USER_NAME = "用户"

        /** 角色卡没有名称时使用的会话标题。 */
        private const val FALLBACK_TITLE = "新会话"

        /**
         * 拼接会话提示词。
         *
         * 按 systemPrompt → description → personality → scenario → mesExample 的顺序拼接，
         * 空字段跳过（各段之间以空行分隔），并把其中的 `{{char}}` 替换为角色卡名。
         * 开场白 `firstMes` 不进入提示词。
         */
        fun buildSystemPrompt(card: CharacterCard): String {
            return listOf(
                card.systemPrompt,
                card.description,
                card.personality,
                card.scenario,
                card.mesExample,
            ).filter { section -> section.isNotBlank() }
                .joinToString("\n\n")
                .replace("{{char}}", card.name)
        }

        /**
         * 构造后置提示词：取卡片 `post_history_instructions` 并替换其中的 `{{char}}`；
         * 卡片未声明时返回空串（不写后置提示词）。
         */
        fun buildPostHistoryPrompt(card: CharacterCard): String =
            card.postHistoryInstructions.replace("{{char}}", card.name)

        /**
         * 合并多组关键词并拆分。
         *
         * 每一项先按 `|` 再拆分一次，随后去除首尾空白、丢弃空白项；
         * 结果去重并保持原有顺序。
         */
        fun splitKeywords(vararg keyLists: List<String>): List<String> {
            val merged = LinkedHashSet<String>()
            keyLists.forEach { keys ->
                keys.forEach { raw ->
                    raw.split('|').forEach { part ->
                        val keyword = part.trim()
                        if (keyword.isNotEmpty()) {
                            merged.add(keyword)
                        }
                    }
                }
            }
            return merged.toList()
        }
    }
}
