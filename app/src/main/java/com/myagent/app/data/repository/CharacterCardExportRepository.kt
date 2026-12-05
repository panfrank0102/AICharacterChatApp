package com.myagent.app.data.repository

import com.myagent.app.domain.import.CharacterCardBuilder
import com.myagent.app.domain.import.CharacterCardChatMessage
import com.myagent.app.domain.import.CharacterCardChatSettings
import com.myagent.app.domain.import.CharacterCardExportInput
import com.myagent.app.domain.import.WorldBookExportEntry

/**
 * 角色卡导出仓库：把会话、世界书与聊天记录组装成可保存的 JSON 文本。
 *
 * @param conversationRepository 会话仓库
 * @param worldbookRepository 世界书仓库
 * @param messageRepository 消息仓库
 */
class CharacterCardExportRepository(
    private val conversationRepository: ConversationRepository,
    private val worldbookRepository: WorldbookRepository,
    private val messageRepository: MessageRepository,
) {

    /**
     * 一次导出请求的产物。
     *
     * @property fileName 建议的保存文件名（已做非法字符替换）
     * @property json 角色卡 JSON 文本（已美化缩进）
     */
    data class ExportFile(val fileName: String, val json: String)

    /**
     * 导出指定会话的角色卡。
     *
     * @param conversationId 会话 id
     * @param includeChat 是否附带聊天记录与会话设置
     * @return 文件名与 JSON 文本
     * @throws IllegalStateException 会话不存在时抛出
     */
    suspend fun export(conversationId: Long, includeChat: Boolean): ExportFile {
        val conversation = conversationRepository.getById(conversationId)
            ?: throw IllegalStateException("会话不存在，无法导出")
        val entries = worldbookRepository.getAllByConversation(conversationId)
        val messages = messageRepository.getByConversation(conversationId)

        val settings = CharacterCardChatSettings(
            userName = conversation.userName,
            scanCount = conversation.scanCount,
            recursionDepth = conversation.recursionDepth,
            statusBarOptimization = conversation.statusBarOptimization,
            statusBodyInstruction = conversation.statusBodyInstruction,
            statusBarInstruction = conversation.statusBarInstruction,
            statusForceNoThinking = conversation.statusForceNoThinking,
            storyEnhancement = conversation.storyEnhancement,
            storyBranches = conversation.storyBranches,
            storyRounds = conversation.storyRounds,
            statusTemplate = conversation.statusTemplate,
            statusStripTags = conversation.statusStripTags,
        )

        val input = CharacterCardExportInput(
            title = conversation.title.trim().ifBlank { FALLBACK_TITLE },
            systemPrompt = conversation.systemPrompt,
            postHistoryPrompt = conversation.postHistoryPrompt,
            settings = settings,
            worldBookEntries = entries.map { entry ->
                WorldBookExportEntry(
                    title = entry.title,
                    keywords = entry.keywords.split('\n', ',')
                        .map { keyword -> keyword.trim() }
                        .filter { keyword -> keyword.isNotEmpty() },
                    content = entry.content,
                    priority = entry.priority,
                    enabled = entry.enabled,
                    constant = entry.constant,
                )
            },
            messages = if (includeChat) {
                messages.filter { message -> message.role == ROLE_USER || message.role == ROLE_ASSISTANT }
                    .map { message ->
                        CharacterCardChatMessage(
                            role = message.role,
                            content = message.content,
                            summary = message.summary,
                            branches = message.branches,
                            createdAt = message.createdAt,
                        )
                    }
            } else {
                emptyList()
            },
        )

        val baseName = sanitizeFileName(conversation.title.trim().ifBlank { FALLBACK_TITLE })
        val fileName = if (includeChat) "${baseName}_chat.json" else "$baseName.json"
        return ExportFile(
            fileName = fileName,
            json = CharacterCardBuilder.buildJson(input, includeChat),
        )
    }

    /**
     * 把标题清洗成可用于文件名的字符串：替换 Windows/Android 非法字符并限制长度。
     */
    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw.map { char ->
            if (char in INVALID_FILE_NAME_CHARS || char.isISOControl()) '_' else char
        }.joinToString("").trim().trim('.').ifBlank { FALLBACK_TITLE }
        return cleaned.take(MAX_FILE_NAME_LENGTH)
    }

    private companion object {
        /** 用户消息的 role 取值。 */
        const val ROLE_USER = "user"

        /** AI 回复消息的 role 取值。 */
        const val ROLE_ASSISTANT = "assistant"

        /** 会话标题为空时使用的默认名称。 */
        const val FALLBACK_TITLE = "未命名角色"

        /** 文件名中需要替换的非法字符。 */
        val INVALID_FILE_NAME_CHARS = charArrayOf('\\', '/', ':', '*', '?', '"', '<', '>', '|')

        /** 文件名主体最大长度（避免 SAF 截断）。 */
        const val MAX_FILE_NAME_LENGTH = 60
    }
}
