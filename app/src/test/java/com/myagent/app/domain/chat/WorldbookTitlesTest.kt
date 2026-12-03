package com.myagent.app.domain.chat

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [WorldbookTitles] 的单元测试：标题快照的编码/解码与损坏数据容错。
 */
class WorldbookTitlesTest {

    @Test
    fun encodeDecode_roundTrip() {
        val titles = listOf("艾诺迪亚大陆的传说", "哥布林森林")
        val raw = WorldbookTitles.encode(titles)
        assertEquals(titles, WorldbookTitles.decode(raw))
    }

    @Test
    fun encode_emptyList_producesEmptyJsonArray() {
        assertEquals("[]", WorldbookTitles.encode(emptyList()))
        assertEquals(emptyList<String>(), WorldbookTitles.decode("[]"))
    }

    @Test
    fun decode_blank_returnsEmptyList() {
        assertEquals(emptyList<String>(), WorldbookTitles.decode(""))
        assertEquals(emptyList<String>(), WorldbookTitles.decode("   "))
    }

    @Test
    fun decode_invalidJson_returnsEmptyList() {
        assertEquals(emptyList<String>(), WorldbookTitles.decode("not-json"))
    }
}
