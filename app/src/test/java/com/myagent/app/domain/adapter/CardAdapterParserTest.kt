package com.myagent.app.domain.adapter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [CardAdapterParser] 的单元测试，验证对轻模型不规范输出的容错能力。 */
class CardAdapterParserTest {

    @Test
    fun parseGlobalStage_handlesThinkingAndMarkdownFence() {
        val raw = """
            <thinking>先分析一下角色卡</thinking>
            好的，这是结果：
            ```json
            {
              "systemPrompt": "你是奇幻世界叙事者",
              "postHistoryPrompt": "保持沉浸描写",
              "dropFirstMes": "true",
              "firstMesNote": "原开场白是插件指南",
              "scanCount": "12",
              "recursionDepth": 2,
              "statusStripTags": "gametext, Status",
              "diagnosisSummary": "移除了插件提示"
            }
            ```
            希望能帮到你！
        """.trimIndent()

        val parsed = CardAdapterParser.parseGlobalStage(raw)
        assertNotNull(parsed)
        assertEquals("你是奇幻世界叙事者", parsed?.systemPrompt)
        assertEquals(true, parsed?.dropFirstMes)
        assertEquals(12, parsed?.scanCount)
        assertEquals(2, parsed?.recursionDepth)
        assertEquals("gametext, Status", parsed?.statusStripTags)
    }

    @Test
    fun parseFullReviewBatch_acceptsCommaSeparatedKeywordsAndStringIndex() {
        val raw = """
            {
              "items": [
                {
                  "index": "4",
                  "action": "keep_content",
                  "title": "联邦关系",
                  "keywords": "联邦, 议会、外交",
                  "constant": false,
                  "priority": "880",
                  "enabled": true,
                  "rewrittenContent": "",
                  "reason": "拆分为自然关键词"
                },
                {
                  "index": 18,
                  "action": "remove",
                  "title": "格式",
                  "keywords": [],
                  "constant": false,
                  "enabled": false,
                  "reason": "移除强制标签"
                }
              ]
            }
        """.trimIndent()

        val items = CardAdapterParser.parseFullReviewBatch(raw)
        assertNotNull(items)
        assertEquals(2, items?.size)
        assertEquals(4, items?.get(0)?.index)
        assertEquals(listOf("联邦", "议会", "外交"), items?.get(0)?.keywords)
        assertEquals(880, items?.get(0)?.priority)
        assertEquals("drop", items?.get(1)?.action)
    }

    @Test
    fun parseStatusTemplateStage_cleansEmptyFields() {
        val raw = """
            {
              "sections": [
                {
                  "title": "角色状态",
                  "fields": [
                    {"name": "生命值", "initial": "100/100"},
                    {"name": "  ", "initial": "无效字段"}
                  ]
                }
              ],
              "statusBarInstruction": "随战斗变化",
              "statusStripTags": "Status",
              "note": "已提取"
            }
        """.trimIndent()

        val parsed = CardAdapterParser.parseStatusTemplateStage(raw)
        assertNotNull(parsed)
        assertEquals(1, parsed?.template?.sections?.size)
        assertEquals(1, parsed?.template?.fieldCount)
        assertTrue(parsed?.template?.toJson()?.contains("生命值") == true)
    }
}
