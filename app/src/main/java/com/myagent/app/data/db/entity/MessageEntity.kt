package com.myagent.app.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 消息实体：会话中的一条聊天记录。
 *
 * [role] 仅取 "user" 或 "assistant"；所属会话被删除时级联删除。
 *
 * AI 消息额外记录本轮三路请求的 token 消耗（正文 / 状态栏 / 剧情总结）：
 * 每路各有「发送（prompt）」「生成（completion）」与「是否本地估算」三列；
 * 该请求未发生或未产生数据时对应列为 null（历史消息、导入消息、正文为空被跳过的状态栏请求等），
 * 界面据此不显示该行；「是否本地估算」为 true 时界面数值前加「约」。
 */
@Entity(
    tableName = "message",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversation_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("conversation_id")],
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "conversation_id")
    val conversationId: Long,
    val role: String,
    val content: String,
    /** 剧情总结（剧情增强功能，仅 AI 消息使用）；空串表示未生成。 */
    @ColumnInfo(name = "summary")
    val summary: String = "",
    /** 剧情分支备选选项（剧情增强功能，仅 AI 消息使用）；多个选项按换行符分隔。 */
    @ColumnInfo(name = "branches")
    val branches: String = "",
    /**
     * 本轮实际发送给 AI 的世界书条目标题快照（JSON 数组，仅 AI 消息使用）：
     * 空串=未记录（历史消息），`[]`=本轮未命中世界书。
     */
    @ColumnInfo(name = "worldbook_titles")
    val worldbookTitles: String = "",
    /** 正文请求：本次发送（prompt）token 数；null=未记录（历史/导入消息）。 */
    @ColumnInfo(name = "body_prompt_tokens")
    val bodyPromptTokens: Int? = null,
    /** 正文请求：本次生成（completion）token 数。 */
    @ColumnInfo(name = "body_completion_tokens")
    val bodyCompletionTokens: Int? = null,
    /** 正文请求 token 是否来自本地估算（true=估算，false/null=服务端真实用量或未记录）。 */
    @ColumnInfo(name = "body_tokens_estimated")
    val bodyTokensEstimated: Boolean? = null,
    /** 状态栏请求（状态栏优化开启时）：发送 token 数；null=未发起该请求。 */
    @ColumnInfo(name = "status_prompt_tokens")
    val statusPromptTokens: Int? = null,
    /** 状态栏请求：生成 token 数。 */
    @ColumnInfo(name = "status_completion_tokens")
    val statusCompletionTokens: Int? = null,
    /** 状态栏请求 token 是否来自本地估算。 */
    @ColumnInfo(name = "status_tokens_estimated")
    val statusTokensEstimated: Boolean? = null,
    /** 剧情总结请求（剧情增强开启时）：发送 token 数；null=未发起该请求。 */
    @ColumnInfo(name = "story_prompt_tokens")
    val storyPromptTokens: Int? = null,
    /** 剧情总结请求：生成 token 数。 */
    @ColumnInfo(name = "story_completion_tokens")
    val storyCompletionTokens: Int? = null,
    /** 剧情总结请求 token 是否来自本地估算。 */
    @ColumnInfo(name = "story_tokens_estimated")
    val storyTokensEstimated: Boolean? = null,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
)
