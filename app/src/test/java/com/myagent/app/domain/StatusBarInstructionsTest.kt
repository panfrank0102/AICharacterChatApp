package com.myagent.app.domain

import com.myagent.app.domain.statusbar.ChatContentBlock
import com.myagent.app.domain.statusbar.StatusBlockParser
import com.myagent.app.domain.statusbar.StatusField
import com.myagent.app.domain.statusbar.StatusTemplate
import com.myagent.app.domain.statusbar.StatusTemplateSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [StatusBarInstructions] 中与「自定义状态栏」「正文剔除标签」相关的单元测试。
 */
class StatusBarInstructionsTest {

    private val template = StatusTemplate(
        listOf(
            StatusTemplateSection(
                "角色状态",
                listOf(StatusField("好感度", "0~100 的整数", "50"), StatusField("心情")),
            ),
            StatusTemplateSection("世界", listOf(StatusField("时间"))),
        ),
    )

    @Test
    fun buildTemplateInstruction_containsSkeletonFieldsHintsAndInitialValues() {
        val text = StatusBarInstructions.buildTemplateInstruction(template)

        assertTrue(text.contains("<StatusBlock>"))
        assertTrue(text.contains("<details><summary>角色状态</summary>"))
        assertTrue(text.contains("<details><summary>世界</summary>"))
        assertTrue(text.contains("好感度：…"))
        assertTrue(text.contains("- 好感度：0~100 的整数（初始值：50）"))
        assertTrue(text.contains("- 心情\n"))
        assertTrue(text.contains("不得增加、删除、改名或调换分区与字段"))
        assertTrue(text.contains("首次生成"))
        assertTrue(text.contains("以初始值为起点"))
    }

    @Test
    fun buildTemplateInstruction_skeletonKeepsSectionAndFieldOrder() {
        val text = StatusBarInstructions.buildTemplateInstruction(template)

        val order = listOf("角色状态</summary>", "好感度：…", "心情：…", "世界</summary>", "时间：…")
            .map { marker -> text.indexOf(marker) }
        assertTrue(order.all { it >= 0 })
        assertEquals(order.sorted(), order)
    }

    @Test
    fun skeletonShapedReply_isRecognizedByExistingParser() {
        // 模型按指令骨架输出（把"…"换成值）应能被现有解析器识别为状态栏。
        val reply = "<StatusBlock>\n<details><summary>角色状态</summary>\n好感度：50\n心情：平静\n</details>\n" +
            "<details><summary>世界</summary>\n时间：清晨\n</details>\n</StatusBlock>"

        val block = StatusBlockParser.extractStatusBlock(reply)

        assertNotNull(block)
        val panel = StatusBlockParser.parse(block!!).single() as ChatContentBlock.StatusPanel
        assertEquals(listOf("角色状态", "世界"), panel.sections.map { it.title })
    }

    @Test
    fun resolveStatusInstruction_withoutTemplate_fallsBackToTextInstruction() {
        assertEquals(
            StatusBarInstructions.DEFAULT_STATUS_INSTRUCTION,
            StatusBarInstructions.resolveStatusInstruction("", null),
        )
        assertEquals("自定义", StatusBarInstructions.resolveStatusInstruction("自定义", null))
        // 无有效字段的模板同样视为未定义。
        assertEquals(
            "自定义",
            StatusBarInstructions.resolveStatusInstruction("自定义", StatusTemplate()),
        )
    }

    @Test
    fun resolveStatusInstruction_withTemplate_usesGeneratedAndAppendsCustomAsSupplement() {
        val generated = StatusBarInstructions.buildTemplateInstruction(template)

        assertEquals(generated, StatusBarInstructions.resolveStatusInstruction("", template))
        // 与内置默认指令完全相同的"自定义"不算补充（避免与生成指令冲突）。
        assertEquals(
            generated,
            StatusBarInstructions.resolveStatusInstruction(
                StatusBarInstructions.DEFAULT_STATUS_INSTRUCTION,
                template,
            ),
        )
        val withExtra = StatusBarInstructions.resolveStatusInstruction("好感度单次变化不超过 5", template)
        assertTrue(withExtra.startsWith(generated))
        assertTrue(withExtra.endsWith("补充要求：好感度单次变化不超过 5"))
    }

    @Test
    fun resolveBodyInstruction_stripTagsMentionedOnlyInDefaultInstruction() {
        assertEquals(
            StatusBarInstructions.DEFAULT_BODY_INSTRUCTION,
            StatusBarInstructions.resolveBodyInstruction("", emptyList()),
        )
        val withTags = StatusBarInstructions.resolveBodyInstruction("", listOf("status", "状态"))
        assertTrue(withTags.startsWith(StatusBarInstructions.DEFAULT_BODY_INSTRUCTION))
        assertTrue(withTags.contains("<status>、<状态>"))
        // 自定义正文指令原样使用，不追加。
        assertEquals("我的指令", StatusBarInstructions.resolveBodyInstruction("我的指令", listOf("status")))
        assertFalse(StatusBarInstructions.resolveBodyInstruction("我的指令", listOf("status")).contains("status"))
    }
}
