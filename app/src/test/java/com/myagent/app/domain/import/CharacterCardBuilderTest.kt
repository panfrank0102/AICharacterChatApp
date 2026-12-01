package com.myagent.app.domain.import

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [CharacterCardBuilder] 的单元测试：导出 JSON 应能被 [CharacterCardParser] 正确解析回来。
 */
class CharacterCardBuilderTest {

    private companion object {
        /** 自定义状态栏定义（落库 JSON）样例。 */
        const val TEMPLATE_JSON =
            "{\"sections\":[{\"title\":\"角色\",\"fields\":[{\"name\":\"好感度\",\"hint\":\"0~100\",\"initial\":\"50\"}]}]}"
    }

    private fun baseInput(): CharacterCardExportInput = CharacterCardExportInput(
        title = "测试角色",
        systemPrompt = "角色设定全文",
        postHistoryPrompt = "后置要求",
        settings = CharacterCardChatSettings(
            userName = "勇者",
            scanCount = 30,
            recursionDepth = 3,
            statusBarOptimization = true,
            statusBodyInstruction = "只输出正文",
            statusBarInstruction = "输出状态栏",
            statusForceNoThinking = true,
            storyEnhancement = true,
            storyBranches = true,
            storyRounds = 3,
            statusTemplate = TEMPLATE_JSON,
            statusStripTags = "status, 状态",
        ),
        worldBookEntries = listOf(
            WorldBookExportEntry(
                title = "帝国条目",
                keywords = listOf("布里塔尼亚帝国", "帝国"),
                content = "帝国正文",
                priority = 20,
                enabled = true,
            ),
            WorldBookExportEntry(
                title = "无关键词条目",
                keywords = emptyList(),
                content = "无关键词正文",
                priority = 10,
                enabled = false,
            ),
        ),
        messages = listOf(
            CharacterCardChatMessage(role = "user", content = "你好", createdAt = 1000L),
            CharacterCardChatMessage(
                role = "assistant",
                content = "你好呀",
                summary = "初次见面",
                branches = "继续\n离开",
                createdAt = 2000L,
            ),
        ),
    )

    @Test
    fun buildJson_cardOnly_roundTripsBaseFields() {
        val json = CharacterCardBuilder.buildJson(baseInput(), includeChat = false)
        val card = CharacterCardParser.parse(json.toByteArray(Charsets.UTF_8))

        assertEquals("测试角色", card.name)
        assertEquals("角色设定全文", card.description)
        assertEquals("你好呀", card.firstMes)
        assertEquals("后置要求", card.postHistoryInstructions)
        assertNull("不含聊天记录时不应带 myagent_chat", card.chat)
        assertNotNull(card.worldBook)
        val entries = card.worldBook?.entries.orEmpty()
        assertEquals(2, entries.size)
        assertEquals(listOf("布里塔尼亚帝国", "帝国"), entries[0].keys)
        assertEquals("帝国正文", entries[0].content)
        assertEquals(20, entries[0].priority)
        assertTrue(entries[0].enabled)
        assertEquals(emptyList<String>(), entries[1].keys)
        assertEquals(false, entries[1].enabled)
        assertEquals(30, card.worldBook?.scanDepth)
        assertEquals(true, card.worldBook?.recursiveScanning)
    }

    @Test
    fun buildJson_withChat_roundTripsSettingsAndMessages() {
        val json = CharacterCardBuilder.buildJson(baseInput(), includeChat = true)
        val card = CharacterCardParser.parse(json.toByteArray(Charsets.UTF_8))

        val chat = card.chat
        assertNotNull("含聊天记录时应解析出 myagent_chat 扩展", chat)
        assertEquals(1, chat?.version)
        val settings = chat?.settings
        assertEquals("勇者", settings?.userName)
        assertEquals(30, settings?.scanCount)
        assertEquals(3, settings?.recursionDepth)
        assertEquals(true, settings?.statusBarOptimization)
        assertEquals("只输出正文", settings?.statusBodyInstruction)
        assertEquals("输出状态栏", settings?.statusBarInstruction)
        assertEquals(true, settings?.statusForceNoThinking)
        assertEquals(true, settings?.storyEnhancement)
        assertEquals(true, settings?.storyBranches)
        assertEquals(3, settings?.storyRounds)
        assertEquals(TEMPLATE_JSON, settings?.statusTemplate)
        assertEquals("status, 状态", settings?.statusStripTags)

        val messages = chat?.messages.orEmpty()
        assertEquals(2, messages.size)
        assertEquals("user", messages[0].role)
        assertEquals("你好", messages[0].content)
        assertEquals(1000L, messages[0].createdAt)
        assertEquals("assistant", messages[1].role)
        assertEquals("你好呀", messages[1].content)
        assertEquals("初次见面", messages[1].summary)
        assertEquals("继续\n离开", messages[1].branches)
        assertEquals(2000L, messages[1].createdAt)
    }

    @Test
    fun buildJson_emptyWorldBookAndMessages_stillValid() {
        val input = baseInput().copy(worldBookEntries = emptyList(), messages = emptyList())
        val json = CharacterCardBuilder.buildJson(input, includeChat = true)
        val card = CharacterCardParser.parse(json.toByteArray(Charsets.UTF_8))

        assertEquals("测试角色", card.name)
        assertEquals("", card.firstMes)
        assertNull(card.worldBook)
        assertEquals(0, card.chat?.messages?.size)
    }
}
