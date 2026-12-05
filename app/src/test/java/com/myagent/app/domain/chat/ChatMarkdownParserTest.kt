package com.myagent.app.domain.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** [ChatMarkdownParser] 的单元测试。 */
class ChatMarkdownParserTest {

    @Test
    fun parseInline_parsesActionItalicBoldAndCode() {
        val spans = ChatMarkdownParser.parseInline(
            "*她推开门*，说：**欢迎回来**，密钥是 `abc`，~~旧密码~~。",
        )

        assertEquals(
            listOf(
                InlineSpan.Italic("她推开门"),
                InlineSpan.Text("，说："),
                InlineSpan.Bold("欢迎回来"),
                InlineSpan.Text("，密钥是 "),
                InlineSpan.InlineCode("abc"),
                InlineSpan.Text("，"),
                InlineSpan.Strikethrough("旧密码"),
                InlineSpan.Text("。"),
            ),
            spans,
        )
    }

    @Test
    fun parseInline_preservesUnclosedMarkersForStreaming() {
        val spans = ChatMarkdownParser.parseInline("*正在流式输出的动作描写")

        assertEquals(
            listOf(InlineSpan.Text("*正在流式输出的动作描写")),
            spans,
        )
    }

    @Test
    fun parseInline_ignoresStandaloneMultiplySigns() {
        val spans = ChatMarkdownParser.parseInline("计算 2 * 3 * 4 的结果")

        assertEquals(
            listOf(InlineSpan.Text("计算 2 * 3 * 4 的结果")),
            spans,
        )
    }

    @Test
    fun parseInline_parsesBoldItalic() {
        val spans = ChatMarkdownParser.parseInline("***关键提示***")

        assertEquals(
            listOf(InlineSpan.BoldItalic("关键提示")),
            spans,
        )
    }

    @Test
    fun parseBlocks_parsesMixedRoleplayContent() {
        val input = """
            ## 第一幕

            > 外面风雪交加
            > 炉火微微跳动

            *她端起酒杯。*
            「你终于来了。」

            ---

            - 线索一
            - 线索二

            ```json
            {"hp": 80}
            ```
        """.trimIndent()

        val blocks = ChatMarkdownParser.parseBlocks(input)

        assertEquals(7, blocks.size)
        assertTrue(blocks[0] is MarkdownBlock.Heading)
        assertEquals(2, (blocks[0] as MarkdownBlock.Heading).level)

        val quote = blocks[1] as MarkdownBlock.Quote
        assertEquals(2, quote.lines.size)

        val paragraph = blocks[2] as MarkdownBlock.Paragraph
        assertEquals(2, paragraph.lines.size)
        assertEquals(listOf(InlineSpan.Italic("她端起酒杯。")), paragraph.lines[0])

        assertEquals(MarkdownBlock.Divider, blocks[3])

        val listItem1 = blocks[4] as MarkdownBlock.ListItem
        assertEquals("•", listItem1.marker)
        assertEquals(listOf(InlineSpan.Text("线索一")), listItem1.spans)

        val listItem2 = blocks[5] as MarkdownBlock.ListItem
        assertEquals(listOf(InlineSpan.Text("线索二")), listItem2.spans)

        val code = blocks[6] as MarkdownBlock.CodeBlock
        assertEquals("json", code.language)
        assertEquals("""{"hp": 80}""", code.code)
    }

    @Test
    fun parseBlocks_doesNotTreatClosedItalicWithSpacesAsBulletList() {
        val blocks = ChatMarkdownParser.parseBlocks("* 她轻轻点了点头 *")

        assertEquals(1, blocks.size)
        val paragraph = blocks[0] as MarkdownBlock.Paragraph
        assertEquals(listOf(InlineSpan.Italic(" 她轻轻点了点头 ")), paragraph.lines.single())
    }

    @Test
    fun parseBlocks_keepsUnclosedCodeBlockDuringStreaming() {
        val blocks = ChatMarkdownParser.parseBlocks("前言\n```kotlin\nval x = 1")

        assertEquals(2, blocks.size)
        assertTrue(blocks[0] is MarkdownBlock.Paragraph)
        val code = blocks[1] as MarkdownBlock.CodeBlock
        assertEquals("kotlin", code.language)
        assertEquals("val x = 1", code.code)
    }
}
