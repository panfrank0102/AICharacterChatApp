package com.myagent.app.domain.import

import com.myagent.app.domain.statusbar.StatusField
import com.myagent.app.domain.statusbar.StatusTemplate
import com.myagent.app.domain.statusbar.StatusTemplateSection
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [PngCardWriter] 与 [CharacterCardBuilder.buildAdaptedCardJson] 的单元测试。 */
class PngCardWriterTest {

    @Test
    fun embedCardJson_roundTripsOnRealPngAndShrinksBloatedExtensions() {
        val sourceFile = listOf(
            File("绝世唐门V3.0.png"),
            File("../绝世唐门V3.0.png"),
            File("瑟拉斯大陆.png"),
            File("../瑟拉斯大陆.png"),
        ).firstOrNull { it.isFile } ?: return

        val originalBytes = sourceFile.readBytes()
        val template = StatusTemplate(
            sections = listOf(
                StatusTemplateSection(
                    title = "角色信息",
                    fields = listOf(
                        StatusField(name = "武魂", initial = "待觉醒"),
                        StatusField(name = "魂力", initial = "10级"),
                    ),
                ),
            ),
        )
        val adaptedCard = CharacterCard(
            name = "测试适配卡",
            systemPrompt = "你是一个 RPG 叙事者",
            postHistoryInstructions = "保持沉浸文风",
            firstMes = "故事开始。",
            alternateGreetings = listOf("备用开场"),
            worldBook = WorldBook(
                name = "测试世界书",
                entries = listOf(
                    WorldBookEntry(
                        comment = "核心规则",
                        keys = emptyList(),
                        content = "核心常驻设定",
                        priority = 900,
                        constant = true,
                        enabled = true,
                    ),
                ),
            ),
        )
        val settings = CharacterCardChatSettings(
            scanCount = 12,
            recursionDepth = 1,
            statusBarOptimization = true,
            statusTemplate = template.toJson(),
            statusStripTags = "Status, gametext",
        )

        val json = CharacterCardBuilder.buildAdaptedCardJson(adaptedCard, settings)
        val writtenPng = PngCardWriter.embedCardJson(originalBytes, json)

        // 清理掉旧大脚本后，如果原卡是绝世唐门(6.4MB)，新 PNG 应显著变小且能无损重新解析。
        if (sourceFile.name.contains("绝世唐门")) {
            assertTrue("新 PNG 应显著小于含 1.4MB 脚本的原 PNG", writtenPng.size < originalBytes.size / 2)
        }

        val reparsed = CharacterCardParser.parse(writtenPng)
        assertEquals("测试适配卡", reparsed.name)
        assertEquals("你是一个 RPG 叙事者", reparsed.systemPrompt)
        assertEquals("保持沉浸文风", reparsed.postHistoryInstructions)
        assertEquals("故事开始。", reparsed.firstMes)
        assertEquals(listOf("备用开场"), reparsed.alternateGreetings)
        assertEquals(1, reparsed.worldBook?.entries?.size)
        assertEquals(true, reparsed.worldBook?.entries?.single()?.constant)
        assertNotNull(reparsed.chat)
        assertTrue(reparsed.chat?.messages.orEmpty().isEmpty())
        assertEquals(true, reparsed.chat?.settings?.statusBarOptimization)
        assertEquals(12, reparsed.chat?.settings?.scanCount)
        assertEquals("Status, gametext", reparsed.chat?.settings?.statusStripTags)
        val reparsedTemplate = StatusTemplate.parse(reparsed.chat?.settings?.statusTemplate.orEmpty())
        assertEquals(2, reparsedTemplate?.fieldCount)
    }
}
