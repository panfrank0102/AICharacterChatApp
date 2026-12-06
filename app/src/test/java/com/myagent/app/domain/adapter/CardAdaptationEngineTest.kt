package com.myagent.app.domain.adapter

import com.myagent.app.domain.import.CharacterCard
import com.myagent.app.domain.import.WorldBook
import com.myagent.app.domain.import.WorldBookEntry
import com.myagent.app.network.ChatApi
import com.myagent.app.network.ChatCompletionResult
import com.myagent.app.network.ChatStreamItem
import com.myagent.app.network.ChatUsage
import com.myagent.app.network.dto.ChatMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [CardAdaptationEngine] 的纯 JVM 单元测试（模拟轻模型分阶段响应与 JSON 纠错重试）。 */
class CardAdaptationEngineTest {

    @Test
    fun adapt_runsThreeStagesProtectsVerbatimContentAndRetriesBadJson() = runBlocking {
        val card = CharacterCard(
            name = "测试大陆",
            description = "奇幻世界",
            firstMes = "请先在左下角扩展开启数据库并配置填表API，完成后向右滑动。",
            alternateGreetings = listOf("<start>\n冒险正式开始！\n</start>"),
            worldBook = WorldBook(
                name = "测试世界书",
                entries = listOf(
                    // [0] 纯净百科，已有短关键词 → 应走快速通道（0 请求）
                    WorldBookEntry(
                        comment = "角色：林恩",
                        keys = listOf("林恩", "剑士"),
                        content = "林恩是一位流浪剑士。",
                        insertionOrder = 100,
                        enabled = true,
                        constant = false,
                    ),
                    // [1] 含强制 <gametext> 的问题常驻条目 → 全文精修并移除
                    WorldBookEntry(
                        comment = "格式规则",
                        keys = emptyList(),
                        content = "所有正文必须用 <gametext>...</gametext> 包裹。",
                        insertionOrder = 100,
                        enabled = true,
                        constant = true,
                    ),
                    // [2] 粗糙长标题关键词纯背景 → 全文精修且保原文不缩水
                    WorldBookEntry(
                        comment = "联邦政治结构与历史",
                        keys = listOf("联邦政治结构与历史"),
                        content = "这是一段非常珍贵的原始设定正文，不能被模型缩写。",
                        insertionOrder = 105,
                        enabled = true,
                        constant = false,
                    ),
                    // [3] 状态栏条目 → 阶段 3 提取为原生 StatusTemplate 并移除旧条目
                    WorldBookEntry(
                        comment = "状态栏",
                        keys = listOf("状态栏"),
                        content = "<Status>\n[角色]\n生命值：100/100\n</Status>",
                        insertionOrder = 120,
                        enabled = true,
                        constant = true,
                    ),
                    // [4] 被填表插件关闭的百科 → 阶段 2B 轻量审查后开启
                    WorldBookEntry(
                        comment = "地点：星落城",
                        keys = listOf("星落城", "星落"),
                        content = "北方重镇星落城。",
                        insertionOrder = 100,
                        enabled = false,
                        constant = false,
                    ),
                ),
            ),
        )

        val api = QueuedFakeChatApi(
            responses = listOf(
                // 阶段 1
                """{"systemPrompt":"奇幻大陆 RPG 叙事者","postHistoryPrompt":"保持沉浸描写","dropFirstMes":true,"firstMesNote":"移除酒馆插件指南","scanCount":10,"recursionDepth":2,"statusStripTags":"gametext","diagnosisSummary":"已清理插件提示并重构世界书"}""",
                // 阶段 2A 故意先返回一次坏 JSON，测试自动纠错重试
                "抱歉，我忘记输出 JSON 了",
                // 阶段 2A 重试返回合法 JSON（即使模型对纯背景条目误填 rewrittenContent，引擎在保原文模式下也应保护原正文！）
                """{"items":[{"index":1,"action":"drop","title":"格式规则","keywords":[],"constant":false,"priority":900,"enabled":false,"rewrittenContent":"","reason":"移除<gametext>强制要求"},{"index":2,"action":"rewrite","title":"联邦政治与历史","keywords":["联邦","议会","政治","历史"],"constant":false,"priority":895,"enabled":true,"rewrittenContent":"缩写版","reason":"拆分为自然关键词"}]}""",
                // 阶段 2B
                """{"items":[{"index":4,"enabled":true,"keywords":["星落城","星落"],"reason":"开启按需地点百科"}]}""",
                // 阶段 3 状态栏模板
                """{"sections":[{"title":"角色状态","fields":[{"name":"生命值","initial":"100/100"}]}],"statusBarInstruction":"战斗扣血","statusStripTags":"Status","note":"提取完成"}""",
            ),
        )

        val progressLog = mutableListOf<AdaptationProgress>()
        val result = CardAdaptationEngine(api).adapt(
            card = card,
            endpoint = CardAdaptationEngine.Endpoint(
                baseUrl = "https://example.com",
                apiKey = "sk-test",
                model = "flash-lite",
            ),
            options = CardAdaptationOptions(
                statusMode = StatusAdaptationMode.OPTIMIZED_TEMPLATE,
                compressVerboseWorldbook = false,
            ),
            onProgress = { progressLog += it },
        )

        // 验证阶段 1 + 2A(含重试) + 2B + 3 共 5 次调用
        assertEquals(5, api.callCount)
        assertTrue(progressLog.size >= 4)

        // first_mes 应丢弃插件 CheckList 并提升清理过 <start> 的真实开场白
        assertEquals("冒险正式开始！", result.adaptedCard.firstMes)
        assertTrue(result.adaptedCard.alternateGreetings.isEmpty())

        // 原 5 条世界书一一对应检查：
        assertEquals(5, result.worldbookItems.size)
        // [0] 快速通道原样保留
        assertEquals(WorldbookChangeKind.UNCHANGED, result.worldbookItems[0].changeKind)
        // [1] <gametext> 已移除
        assertEquals(WorldbookChangeKind.DROPPED, result.worldbookItems[1].changeKind)
        assertNull(result.worldbookItems[1].adapted)
        // [2] 纯背景在保原文模式下保护原始正文不被缩写，只更新自然关键词！
        assertEquals(
            "这是一段非常珍贵的原始设定正文，不能被模型缩写。",
            result.worldbookItems[2].adapted?.content,
        )
        assertEquals(listOf("联邦", "议会", "政治", "历史"), result.worldbookItems[2].adapted?.keys)
        // [3] 旧状态栏条目已转成原生 StatusTemplate 并移除
        assertEquals(WorldbookChangeKind.DROPPED, result.worldbookItems[3].changeKind)
        assertNotNull(result.extractedStatusTemplate)
        assertEquals(true, result.recommendedSettings.statusBarOptimization)
        // [4] 禁用百科已被开启
        assertEquals(true, result.worldbookItems[4].adapted?.enabled)

        // 合并剔除标签包含 gametext, Status, start
        val stripTags = result.recommendedSettings.statusStripTags
        assertTrue(stripTags.contains("gametext"))
        assertTrue(stripTags.contains("Status"))

        // 验证撤销恢复能力（例如用户想撤销移除第 1 条）
        val revertedCard = result.buildFinalCard(revertedItemIndexes = setOf(1))
        assertTrue(revertedCard.worldBook?.entries.orEmpty().any { it.comment == "格式规则" })
    }

    private class QueuedFakeChatApi(responses: List<String>) : ChatApi {
        private val queue = ArrayDeque(responses)
        var callCount = 0

        override fun chatStream(
            baseUrl: String,
            apiKey: String,
            model: String,
            messages: List<ChatMessage>,
            temperature: Double,
            reasoningEffort: String?,
        ): Flow<ChatStreamItem> = emptyFlow()

        override suspend fun complete(
            baseUrl: String,
            apiKey: String,
            model: String,
            messages: List<ChatMessage>,
            temperature: Double,
            reasoningEffort: String?,
        ): ChatCompletionResult {
            callCount++
            val reply = queue.removeFirst()
            return ChatCompletionResult(
                content = reply,
                usage = ChatUsage(promptTokens = 100, completionTokens = 50),
            )
        }
    }
}
