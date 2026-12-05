package com.myagent.app.data.db.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.myagent.app.data.db.entity.ConversationEntity
import kotlinx.coroutines.flow.Flow

/**
 * 会话列表展示模型：会话实体 + 最新一条消息的内容与角色（无消息时为 null）。
 */
data class ConversationWithPreview(
    @Embedded val conversation: ConversationEntity,
    @ColumnInfo(name = "last_message_content") val lastMessageContent: String? = null,
    @ColumnInfo(name = "last_message_role") val lastMessageRole: String? = null,
)

/** 会话的数据访问接口。 */
@Dao
interface ConversationDao {

    @Query("SELECT * FROM conversation ORDER BY updated_at DESC")
    fun observeAll(): Flow<List<ConversationEntity>>

    @Query(
        """
        SELECT c.*,
               (SELECT m.content FROM message m WHERE m.conversation_id = c.id ORDER BY m.id DESC LIMIT 1) AS last_message_content,
               (SELECT m.role FROM message m WHERE m.conversation_id = c.id ORDER BY m.id DESC LIMIT 1) AS last_message_role
        FROM conversation c
        ORDER BY c.updated_at DESC
        """,
    )
    fun observeAllWithPreview(): Flow<List<ConversationWithPreview>>

    @Query("SELECT * FROM conversation WHERE id = :id")
    fun observeById(id: Long): Flow<ConversationEntity?>

    @Query("SELECT * FROM conversation WHERE id = :id")
    suspend fun getById(id: Long): ConversationEntity?

    @Insert
    suspend fun insert(entity: ConversationEntity): Long

    @Update
    suspend fun update(entity: ConversationEntity)

    @Delete
    suspend fun delete(entity: ConversationEntity)

    @Query("DELETE FROM conversation WHERE id = :id")
    suspend fun deleteById(id: Long)
}
