package com.myagent.app.domain.chat

import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 世界书标题快照的编解码。
 *
 * 每轮 AI 回复落库时，把**实际发送给 AI** 的世界书条目标题序列化为 JSON 数组存入消息，
 * 供聊天页「世界书」按钮展示；之后编辑/删除世界书条目不影响历史记录。
 *
 * 落库约定：[encode] 的结果非空（空列表为 `[]`），空串表示"未记录"（历史消息）。
 */
object WorldbookTitles {

    private val json = Json { ignoreUnknownKeys = true }

    /** 把标题列表编码为 JSON 数组（空列表编码为 `[]`）。 */
    fun encode(titles: List<String>): String = json.encodeToString(titles)

    /** 解码落库的标题快照；空串或损坏数据返回空列表（界面按"未命中"展示）。 */
    fun decode(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return try {
            json.decodeFromString<List<String>>(raw)
        } catch (e: SerializationException) {
            emptyList()
        }
    }
}
