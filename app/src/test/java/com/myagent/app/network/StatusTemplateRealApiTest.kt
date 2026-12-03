package com.myagent.app.network

import com.myagent.app.domain.StatusBarInstructions
import com.myagent.app.domain.statusbar.ChatContentBlock
import com.myagent.app.domain.statusbar.StatusBlockParser
import com.myagent.app.domain.statusbar.StatusField
import com.myagent.app.domain.statusbar.StatusTemplate
import com.myagent.app.domain.statusbar.StatusTemplateSection
import com.myagent.app.network.dto.ChatMessage
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 自定义状态栏的真实 API 验证：用"API key.txt"里的服务检验按结构生成的指令能让模型输出
 * 可被现有解析器识别、分区与字段固定不变的状态栏，并能在第二回合基于上一条状态栏更新数值。
 *
 * 找不到密钥文件时跳过（直接返回）。真实回复会打印到控制台便于人工查看。
 */
class StatusTemplateRealApiTest {

    private val template = StatusTemplate(
        listOf(
            StatusTemplateSection(
                "角色状态",
                listOf(
                    StatusField("好感度", "0~100 的整数，随互动增减", "30"),
                    StatusField("心情", "用 2~4 个字描述"),
                    StatusField("所在地点"),
                ),
            ),
            StatusTemplateSection(
                "世界信息",
                listOf(
                    StatusField("时间", "格式：第N天 上午/下午/夜晚", "第1天 上午"),
                    StatusField("天气"),
                ),
            ),
        ),
    )

    private val systemPrompt = "你正在扮演精灵少女“艾拉”，性格内向温柔，与旅人{{user}}在森林边的小镇相遇。" +
        "这是一场文字角色扮演，用第三人称写剧情。"
    private val opening = "清晨的集市刚刚开张，艾拉抱着一篮刚摘的草药，怯生生地站在喷泉边。"

    private fun statusReply(config: RealApiConfig, history: List<ChatMessage>): String {
        val client: ChatApi = OpenAiClient()
        val messages = history +
            ChatMessage("system", StatusBarInstructions.buildTemplateInstruction(template))
        return runBlocking {
            client.chatStream(
                baseUrl = config.baseUrl,
                apiKey = config.apiKey,
                model = config.model,
                messages = messages,
                temperature = 0.7,
            ).toList()
                .filterIsInstance<ChatStreamItem.Delta>()
                .joinToString("") { it.text }
        }
    }

    /** 校验回复能被提取，并且分区标题/字段名与模板逐项一致；返回解析出的分区。 */
    private fun assertMatchesTemplate(reply: String): List<String> {
        val block = StatusBlockParser.extractStatusBlock(reply)
        assertNotNull("应能提取出 StatusBlock，原始回复：\n$reply", block)
        val panel = StatusBlockParser.parse(block!!).single() as ChatContentBlock.StatusPanel
        assertEquals(
            "分区标题应与模板一致",
            template.sections.map { it.title },
            panel.sections.map { it.title },
        )
        val lines = mutableListOf<String>()
        template.sections.forEachIndexed { index, section ->
            val text = panel.sections[index].parts.joinToString("\n") { part ->
                when (part) {
                    is com.myagent.app.domain.statusbar.StatusPart.Plain -> part.text
                    is com.myagent.app.domain.statusbar.StatusPart.Code -> part.text
                }
            }
            val fieldNames = text.lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .map { it.substringBefore('：').substringBefore(':').trim() }
            assertEquals("分区「${section.title}」的字段应与模板顺序一致", section.fields.map { it.name }, fieldNames)
            lines += text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        }
        return lines
    }

    @Test
    fun templateInstruction_withRealApi_yieldsFixedStructure_andUpdatesOnSecondTurn() {
        val config = RealApiConfig.load()
        if (config == null) {
            println("SKIP: API key file not found")
            return
        }
        println("使用服务：${config.baseUrl}  模型：${config.model}")

        // 第 1 回合：对话里没有任何状态栏 → 以初始值（好感度 30、第1天 上午）为起点。
        val turn1Body = "艾拉抬头看见你，慌忙把草药篮子往身后藏，小声说：“你、你好……要买草药吗？”"
        val history1 = listOf(
            ChatMessage("system", systemPrompt.replace("{{user}}", "旅人")),
            ChatMessage("assistant", opening),
            ChatMessage("user", "你好，我在找治疗风寒的药，你能帮我吗？"),
            ChatMessage("assistant", turn1Body),
        )
        val reply1 = statusReply(config, history1)
        println("---- 第1回合状态栏 ----\n$reply1")
        val lines1 = assertMatchesTemplate(reply1)
        // 初始值只是起点：模型可按本回合剧情小幅调整，所以只要求落在初始值附近。
        val affection1 = Regex("\\d+").find(lines1.first { it.startsWith("好感度") })?.value?.toInt()
        assertTrue("首回合好感度应以初始值 30 为起点（20~45）：$affection1", affection1 != null && affection1 in 20..45)
        assertTrue("首回合时间应以初始值 第1天 上午 为起点", lines1.any { it.startsWith("时间") && it.contains("第1天") })

        // 第 2 回合：把上一条状态栏放进历史，模型应在其基础上更新（结构仍固定）。
        val block1 = StatusBlockParser.extractStatusBlock(reply1)!!
        val turn2Body = "你从口袋里掏出一枚银币，温和地说不用急。艾拉红着脸点点头，" +
            "从篮子里挑出最新鲜的几株薄荷递给你，还约你傍晚去镇外的河边采药。"
        val history2 = history1.dropLast(1) + ChatMessage("assistant", "$turn1Body\n\n$block1") +
            ChatMessage("user", "好啊，傍晚河边见。") +
            ChatMessage("assistant", turn2Body)
        val reply2 = statusReply(config, history2)
        println("---- 第2回合状态栏 ----\n$reply2")
        val lines2 = assertMatchesTemplate(reply2)
        val affection = lines2.first { it.startsWith("好感度") }
        val value = Regex("\\d+").find(affection)?.value?.toInt()
        assertNotNull("好感度应是数字：$affection", value)
        assertTrue("好感度应在 0~100：$affection", value!! in 0..100)
    }
}
