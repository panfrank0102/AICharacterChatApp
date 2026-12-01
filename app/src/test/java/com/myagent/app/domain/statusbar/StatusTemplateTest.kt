package com.myagent.app.domain.statusbar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [StatusTemplate] 的单元测试：清洗、序列化往返与容错。
 */
class StatusTemplateTest {

    private fun sample() = StatusTemplate(
        listOf(
            StatusTemplateSection(
                "角色状态",
                listOf(
                    StatusField("好感度", "0~100 的整数", "50"),
                    StatusField("心情"),
                ),
            ),
            StatusTemplateSection("世界", listOf(StatusField("时间", initial = "清晨"))),
        ),
    )

    @Test
    fun toJson_parse_roundTrips() {
        val parsed = StatusTemplate.parse(sample().toJson())

        assertEquals(sample(), parsed)
        assertEquals(2, parsed?.sections?.size)
        assertEquals(3, parsed?.fieldCount)
    }

    @Test
    fun normalized_dropsBlankFieldsAndEmptySections() {
        val template = StatusTemplate(
            listOf(
                StatusTemplateSection("  空分区  ", listOf(StatusField("   "))),
                StatusTemplateSection("有效", listOf(StatusField(" 好感度 ", " 说明 ", " 5 "), StatusField(""))),
            ),
        )

        val cleaned = template.normalized()

        assertEquals(1, cleaned.sections.size)
        assertEquals("有效", cleaned.sections[0].title)
        assertEquals(listOf(StatusField("好感度", "说明", "5")), cleaned.sections[0].fields)
    }

    @Test
    fun normalized_blankTitleUsesDefaultAndStripsMarkupChars() {
        val template = StatusTemplate(
            listOf(StatusTemplateSection("  ", listOf(StatusField("a<b>\nc", "x\ny", "<i>")))),
        )

        val cleaned = template.normalized()

        assertEquals(StatusTemplate.DEFAULT_SECTION_TITLE, cleaned.sections[0].title)
        assertEquals(StatusField("ab c", "x y", "i"), cleaned.sections[0].fields[0])
    }

    @Test
    fun emptyOrInvalidTemplate_isInactiveAndSerializesToBlank() {
        assertFalse(StatusTemplate().isActive)
        assertEquals("", StatusTemplate().toJson())
        assertEquals("", StatusTemplate(listOf(StatusTemplateSection("x", listOf(StatusField(" "))))).toJson())
    }

    @Test
    fun parse_blankOrBrokenOrEmpty_returnsNull() {
        assertNull(StatusTemplate.parse(""))
        assertNull(StatusTemplate.parse("   "))
        assertNull(StatusTemplate.parse("{not json"))
        assertNull(StatusTemplate.parse("""{"sections":[]}"""))
        assertNull(StatusTemplate.parse("""{"sections":[{"title":"x","fields":[]}]}"""))
    }

    @Test
    fun parse_ignoresUnknownKeys() {
        val parsed = StatusTemplate.parse(
            """{"sections":[{"title":"x","extra":1,"fields":[{"name":"a","future":true}]}],"v":2}""",
        )

        assertTrue(parsed?.isActive == true)
        assertEquals("a", parsed?.sections?.single()?.fields?.single()?.name)
    }
}
