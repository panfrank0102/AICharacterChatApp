package com.myagent.app.domain.statusbar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** [StatusLineParser] 的单元测试。 */
class StatusLineParserTest {

    @Test
    fun parse_extractsKeyValueAndProgress() {
        val lines = StatusLineParser.parse(
            """
            - 地点：橡木酒馆
            体力: 75/100
            好感度：60%
            14:30 钟声敲响
            """.trimIndent(),
        )

        assertEquals(4, lines.size)

        val loc = lines[0] as StatusEntryLine.KeyValue
        assertEquals("地点", loc.label)
        assertEquals("橡木酒馆", loc.value)
        assertNull(loc.progress)

        val hp = lines[1] as StatusEntryLine.KeyValue
        assertEquals("体力", hp.label)
        assertEquals("75/100", hp.value)
        assertEquals(0.75f, hp.progress ?: -1f, 0.001f)

        val affinity = lines[2] as StatusEntryLine.KeyValue
        assertEquals("好感度", affinity.label)
        assertEquals("60%", affinity.value)
        assertEquals(0.60f, affinity.progress ?: -1f, 0.001f)

        assertEquals(StatusEntryLine.Plain("14:30 钟声敲响"), lines[3])
    }

    @Test
    fun parse_doesNotMisidentifyDateAsProgress() {
        val lines = StatusLineParser.parse("日期：2026/05/12")

        assertEquals(1, lines.size)
        val entry = lines[0] as StatusEntryLine.KeyValue
        assertEquals("日期", entry.label)
        assertEquals("2026/05/12", entry.value)
        assertNull(entry.progress)
    }

    @Test
    fun parse_extractsAsciiBlockBarProgress() {
        val lines = StatusLineParser.parse("❤生命值: 【▓▓▓▓░░░░░░】 4-10")

        val entry = lines.single() as StatusEntryLine.KeyValue
        assertEquals("❤生命值", entry.label)
        assertEquals(0.4f, entry.progress ?: -1f, 0.001f)
    }
}
