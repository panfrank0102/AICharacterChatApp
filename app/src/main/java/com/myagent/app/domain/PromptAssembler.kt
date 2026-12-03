package com.myagent.app.domain

import com.myagent.app.network.dto.ChatMessage

/**
 * 请求消息组装器。
 *
 * 按需求文档第 4 节的顺序组装一轮请求：
 * 全局提示词（system）→ 会话提示词（system）→ 前情提要（system，剧情增强时）→
 * 命中的世界书条目（system）→ 历史消息（role/content 原样保留）→ 本轮用户输入（user，永远保留）
 * → 后置提示词（system，非空时作为整段消息的最后一条）。
 *
 * 上下文裁剪（需求文档 FR-6 / 第 10 节）按**字符数**（[String.length]，即 UTF-16 码元数）计算：
 * 1. 先从最旧的历史消息开始丢弃，直到总字符数不超过 [contextLimitChars] 或历史清空；
 * 2. 仍超限时，从世界书列表末尾（即调用方排好序后优先级最低的一条）开始丢弃；
 * 3. 全局/会话/前情提要/后置提示词与本轮用户输入永不裁剪，即使只剩它们仍超限也原样返回。
 *
 * 组装结果同时以 [Sections] 形式返回，供正文请求与状态栏请求使用不同子集：
 * 状态栏请求只需要角色状态，因此不发送前情提要与世界书条目（见 [Sections.withoutRecapAndWorldbook]）。
 */
object PromptAssembler {

    private const val ROLE_SYSTEM = "system"
    private const val ROLE_USER = "user"

    /**
     * 组装结果：按「节」保留各组成部分（已按上下文预算裁剪）。
     *
     * @param promptMessages 全局提示词与会话提示词（system，按全局在前的顺序）。
     * @param storyRecap 前情提要（system，剧情增强且存在超窗历史时非 null）。
     * @param worldbookEntries 裁剪后**实际发送**的世界书条目（按调用方给定的优先级顺序）。
     * @param historyMessages 裁剪后实际保留的历史消息。
     * @param userMessage 本轮用户输入。
     * @param postHistoryMessage 后置提示词（system；无则 null）。
     */
    data class Sections(
        val promptMessages: List<ChatMessage>,
        val storyRecap: ChatMessage?,
        val worldbookEntries: List<WorldbookMatcher.Entry>,
        val historyMessages: List<ChatMessage>,
        val userMessage: ChatMessage,
        val postHistoryMessage: ChatMessage?,
    ) {

        /**
         * 完整请求消息（正文请求用）：提示词 → 前情提要 → 世界书 → 历史 → 本轮输入 → 后置提示词。
         */
        fun allMessages(): List<ChatMessage> = buildList {
            addAll(promptMessages)
            storyRecap?.let { add(it) }
            worldbookEntries.forEach { add(ChatMessage(role = ROLE_SYSTEM, content = it.content)) }
            addAll(historyMessages)
            add(userMessage)
            postHistoryMessage?.let { add(it) }
        }

        /**
         * 精简请求消息（状态栏请求用）：去掉前情提要与世界书条目（状态栏只需角色状态，减少发送量），
         * 其余部分与 [allMessages] 相同（提示词 → 历史 → 本轮输入 → 后置提示词）。
         */
        fun withoutRecapAndWorldbook(): List<ChatMessage> = buildList {
            addAll(promptMessages)
            addAll(historyMessages)
            add(userMessage)
            postHistoryMessage?.let { add(it) }
        }
    }

    /**
     * 组装本轮请求消息列表（完整版，等价于 [assembleSections] 后调用 [Sections.allMessages]）。
     *
     * @param globalPrompt 全局提示词，空白时跳过
     * @param sessionPrompt 会话提示词，空白时跳过
     * @param postHistoryPrompt 后置提示词，空白时跳过；非空时插入在整段消息的最后
     * @param storyRecap 前情提要（剧情增强），空白时跳过；非空时作为一条 system 插入在会话提示词之后
     * @param worldbookEntries 已由调用方排好序（优先级降序）的世界书条目
     * @param history 历史消息，按时间升序排列
     * @param userInput 本轮用户输入，永远保留、不裁剪
     * @param contextLimitChars 上下文长度预算（字符数）
     * @return 组装并裁剪后的消息列表
     */
    fun assemble(
        globalPrompt: String,
        sessionPrompt: String,
        postHistoryPrompt: String = "",
        storyRecap: String = "",
        worldbookEntries: List<WorldbookMatcher.Entry>,
        history: List<ChatMessage>,
        userInput: String,
        contextLimitChars: Int,
    ): List<ChatMessage> = assembleSections(
        globalPrompt = globalPrompt,
        sessionPrompt = sessionPrompt,
        postHistoryPrompt = postHistoryPrompt,
        storyRecap = storyRecap,
        worldbookEntries = worldbookEntries,
        history = history,
        userInput = userInput,
        contextLimitChars = contextLimitChars,
    ).allMessages()

    /**
     * 组装本轮请求并保留各组成部分（见 [Sections]）；裁剪规则与 [assemble] 一致。
     *
     * @param globalPrompt 全局提示词，空白时跳过
     * @param sessionPrompt 会话提示词，空白时跳过
     * @param postHistoryPrompt 后置提示词，空白时跳过；非空时插入在整段消息的最后
     * @param storyRecap 前情提要（剧情增强），空白时跳过
     * @param worldbookEntries 已由调用方排好序（优先级降序）的世界书条目
     * @param history 历史消息，按时间升序排列
     * @param userInput 本轮用户输入，永远保留、不裁剪
     * @param contextLimitChars 上下文长度预算（字符数）
     */
    fun assembleSections(
        globalPrompt: String,
        sessionPrompt: String,
        postHistoryPrompt: String = "",
        storyRecap: String = "",
        worldbookEntries: List<WorldbookMatcher.Entry>,
        history: List<ChatMessage>,
        userInput: String,
        contextLimitChars: Int,
    ): Sections {
        val promptMessages = ArrayList<ChatMessage>(2)
        if (globalPrompt.isNotBlank()) {
            promptMessages.add(ChatMessage(role = ROLE_SYSTEM, content = globalPrompt))
        }
        if (sessionPrompt.isNotBlank()) {
            promptMessages.add(ChatMessage(role = ROLE_SYSTEM, content = sessionPrompt))
        }
        val recapMessage = if (storyRecap.isNotBlank()) {
            ChatMessage(role = ROLE_SYSTEM, content = storyRecap)
        } else {
            null
        }
        val userMessage = ChatMessage(role = ROLE_USER, content = userInput)
        val postHistoryMessage = if (postHistoryPrompt.isNotBlank()) {
            ChatMessage(role = ROLE_SYSTEM, content = postHistoryPrompt)
        } else {
            null
        }

        var totalChars = promptMessages.sumOf { it.content.length } +
            (recapMessage?.content?.length ?: 0) +
            worldbookEntries.sumOf { it.content.length } +
            history.sumOf { it.content.length } +
            userMessage.content.length +
            (postHistoryMessage?.content?.length ?: 0)

        // 先裁历史：history 按时间升序，丢弃前部即从最旧消息开始。
        var historyStart = 0
        while (totalChars > contextLimitChars && historyStart < history.size) {
            totalChars -= history[historyStart].content.length
            historyStart++
        }

        // 再从世界书末尾（优先级最低）开始丢弃。
        var worldbookCount = worldbookEntries.size
        while (totalChars > contextLimitChars && worldbookCount > 0) {
            worldbookCount--
            totalChars -= worldbookEntries[worldbookCount].content.length
        }

        return Sections(
            promptMessages = promptMessages,
            storyRecap = recapMessage,
            worldbookEntries = worldbookEntries.subList(0, worldbookCount).toList(),
            historyMessages = history.subList(historyStart, history.size).toList(),
            userMessage = userMessage,
            postHistoryMessage = postHistoryMessage,
        )
    }
}
