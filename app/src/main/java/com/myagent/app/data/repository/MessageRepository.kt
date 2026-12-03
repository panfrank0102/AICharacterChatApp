package com.myagent.app.data.repository

import com.myagent.app.data.db.dao.MessageDao
import com.myagent.app.data.db.entity.MessageEntity
import kotlinx.coroutines.flow.Flow

/**
 * 消息仓库：负责会话内消息的读取、追加与删除。
 *
 * role 仅使用 "user" 与 "assistant" 两种取值，创建时间取当前时刻。
 */
class MessageRepository(private val dao: MessageDao) {

    /** 观察指定会话的全部消息（按 id 升序）。 */
    fun observeByConversation(id: Long): Flow<List<MessageEntity>> = dao.observeByConversation(id)

    /** 一次性读取指定会话的全部消息。 */
    suspend fun getByConversation(id: Long): List<MessageEntity> = dao.getByConversation(id)

    /** 读取指定会话的最后一条消息，不存在时返回 null。 */
    suspend fun getLastMessage(id: Long): MessageEntity? = dao.getLastMessage(id)

    /** 追加一条用户消息，返回新消息 id。 */
    suspend fun insertUser(conversationId: Long, content: String): Long = dao.insert(
        MessageEntity(
            conversationId = conversationId,
            role = ROLE_USER,
            content = content,
            createdAt = System.currentTimeMillis(),
        ),
    )

    /** 追加一条 AI 回复消息，返回新消息 id。 */
    suspend fun insertAssistant(conversationId: Long, content: String): Long = dao.insert(
        MessageEntity(
            conversationId = conversationId,
            role = ROLE_ASSISTANT,
            content = content,
            createdAt = System.currentTimeMillis(),
        ),
    )

    /** 删除指定消息及其之后（id 更大）的全部消息。 */
    suspend fun deleteFrom(conversationId: Long, messageId: Long) {
        dao.deleteByIdAndLater(conversationId, messageId)
    }

    /** 删除会话中最后一条 AI 回复（用于重新生成）。 */
    suspend fun deleteLastAssistant(conversationId: Long) {
        dao.deleteLastAssistant(conversationId)
    }

    /** 更新一条消息的剧情总结与分支选项（剧情增强功能）。 */
    suspend fun updateSummary(messageId: Long, summary: String, branches: List<String>) {
        dao.updateSummary(messageId, summary, branches.joinToString("\n"))
    }

    /** 写回一条消息的剧情总结请求 token 消耗（剧情增强功能）。 */
    suspend fun updateStoryUsage(
        messageId: Long,
        promptTokens: Int,
        completionTokens: Int,
        estimated: Boolean,
    ) {
        dao.updateStoryUsage(messageId, promptTokens, completionTokens, estimated)
    }

    /**
     * 按原样插入一条消息（导入"角色卡+聊天记录"时使用）。
     *
     * @param role user/assistant
     * @param content 消息原文
     * @param summary 剧情总结
     * @param branches 剧情分支（换行分隔，来自卡片扩展）
     * @param createdAt 创建时间（导入时按顺序重排）
     * @return 新消息 id
     */
    suspend fun insertImported(
        conversationId: Long,
        role: String,
        content: String,
        summary: String,
        branches: String,
        createdAt: Long,
    ): Long = dao.insert(
        MessageEntity(
            conversationId = conversationId,
            role = role,
            content = content,
            summary = summary,
            branches = branches,
            createdAt = createdAt,
        ),
    )

    private companion object {
        /** 用户消息的 role 取值。 */
        const val ROLE_USER = "user"

        /** AI 回复消息的 role 取值。 */
        const val ROLE_ASSISTANT = "assistant"
    }
}
