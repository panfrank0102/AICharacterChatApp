package com.myagent.app.domain.chat

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

/** [ConversationPreviewFormatter] 的单元测试。 */
class ConversationPreviewFormatterTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun millis(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int = 0): Long =
        LocalDateTime.of(year, month, day, hour, minute, second).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun formatRelativeTime_handlesRecentTodayYesterdayAndOlderDates() {
        val now = millis(2026, 12, 5, 14, 30, 0)

        assertEquals("刚刚", ConversationPreviewFormatter.formatRelativeTime(millis(2026, 12, 5, 14, 29, 30), now, zone))
        assertEquals("15分钟前", ConversationPreviewFormatter.formatRelativeTime(millis(2026, 12, 5, 14, 15, 0), now, zone))
        assertEquals("09:05", ConversationPreviewFormatter.formatRelativeTime(millis(2026, 12, 5, 9, 5, 0), now, zone))
        assertEquals("昨天 21:40", ConversationPreviewFormatter.formatRelativeTime(millis(2026, 12, 4, 21, 40, 0), now, zone))
        assertEquals("10-18", ConversationPreviewFormatter.formatRelativeTime(millis(2026, 10, 18, 8, 0, 0), now, zone))
        assertEquals("2025-08-01", ConversationPreviewFormatter.formatRelativeTime(millis(2025, 8, 1, 12, 0, 0), now, zone))
    }

    @Test
    fun formatLastMessagePreview_stripsStatusBlockAndMarkdown() {
        val raw = "*她端起酒杯。*\n「今晚风雪真大。」\n<StatusBlock><details><summary>状态</summary>HP: 100</details></StatusBlock>"
        assertEquals(
            "她端起酒杯。 「今晚风雪真大。」",
            ConversationPreviewFormatter.formatLastMessagePreview(raw, "assistant"),
        )
        assertEquals(
            "我：你好",
            ConversationPreviewFormatter.formatLastMessagePreview("你好", "user"),
        )
        assertEquals(
            "暂无消息，点击开始对话",
            ConversationPreviewFormatter.formatLastMessagePreview(null, null),
        )
    }
}
