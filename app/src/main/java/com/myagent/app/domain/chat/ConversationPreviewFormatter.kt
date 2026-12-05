package com.myagent.app.domain.chat

import com.myagent.app.domain.statusbar.StatusBlockParser
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 会话列表页的相对时间与最后一条消息摘要格式化工具（纯函数，可单元测试）。
 */
internal object ConversationPreviewFormatter {

    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    private val monthDayFormatter = DateTimeFormatter.ofPattern("MM-dd")
    private val fullDateFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val markdownNoiseRegex = Regex("[*_`~>#]+")
    private val whitespaceRegex = Regex("\\s+")

    /**
     * 把时间戳格式化为更易读的相对时间（刚刚 / X 分钟前 / HH:mm / 昨天 HH:mm / MM-dd / yyyy-MM-dd）。
     */
    fun formatRelativeTime(
        timestampMillis: Long,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String {
        val diffMillis = nowMillis - timestampMillis
        if (diffMillis in 0 until 60_000L) return "刚刚"
        if (diffMillis in 60_000L until 3_600_000L) {
            val minutes = (diffMillis / 60_000L).coerceAtLeast(1L)
            return "${minutes}分钟前"
        }

        val target = Instant.ofEpochMilli(timestampMillis).atZone(zoneId)
        val now = Instant.ofEpochMilli(nowMillis).atZone(zoneId)
        val targetDate = target.toLocalDate()
        val nowDate = now.toLocalDate()

        return when {
            targetDate == nowDate -> target.format(timeFormatter)
            targetDate == nowDate.minusDays(1) -> "昨天 ${target.format(timeFormatter)}"
            targetDate.year == nowDate.year -> target.format(monthDayFormatter)
            else -> target.format(fullDateFormatter)
        }
    }

    /**
     * 生成会话卡片上的单行消息摘要：剔除 `<StatusBlock>` 与 Markdown 符号，折叠空白。
     */
    fun formatLastMessagePreview(content: String?, role: String?): String {
        if (content.isNullOrBlank()) return "暂无消息，点击开始对话"
        val withoutAuxBlocks = StatusBlockParser.stripThinkingBlocks(
            StatusBlockParser.stripStatusBlocks(content, listOf("Status")),
        )
        val cleaned = markdownNoiseRegex.replace(withoutAuxBlocks, "")
            .let { whitespaceRegex.replace(it, " ") }
            .trim()
        if (cleaned.isEmpty()) return "暂无消息，点击开始对话"
        return if (role == "user") "我：$cleaned" else cleaned
    }
}
