package com.myagent.app.network

import com.myagent.app.domain.adapter.CardAdaptationEngine
import com.myagent.app.domain.adapter.CardAdaptationOptions
import com.myagent.app.domain.adapter.StatusAdaptationMode
import com.myagent.app.domain.adapter.WorldbookChangeKind
import com.myagent.app.domain.import.CharacterCardBuilder
import com.myagent.app.domain.import.CharacterCardParser
import com.myagent.app.domain.import.PngCardWriter
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 角色卡自动适配引擎的真实 API 测试（读取根目录 `API key.txt`；缺文件或卡片不存在时自动跳过）。
 *
 * 专门以工作区 76 条世界书、1.48MB JSON 的超大卡《绝世唐门V3.0.png》检验轻量级模型下的
 * 分阶段适配稳定性、JSON 解析成功率、状态栏提取、旧脚本清理以及 PNG 写回完整性。
 */
class CardAdaptationRealApiTest {

    @Test
    fun adapt_realJstmLargeCard_succeedsAndRoundTripsPng() = runBlocking {
        val config = RealApiConfig.load()
        if (config == null) {
            println("SKIP: API key.txt not found")
            return@runBlocking
        }
        val file = listOf(
            File("绝世唐门V3.0.png"),
            File("../绝世唐门V3.0.png"),
        ).firstOrNull { it.isFile }
        if (file == null) {
            println("SKIP: 绝世唐门V3.0.png not found")
            return@runBlocking
        }

        val originalBytes = file.readBytes()
        val card = CharacterCardParser.parse(originalBytes)
        val engine = CardAdaptationEngine(OpenAiClient())

        val startMs = System.currentTimeMillis()
        val result = engine.adapt(
            card = card,
            endpoint = CardAdaptationEngine.Endpoint(
                baseUrl = config.baseUrl,
                apiKey = config.apiKey,
                model = config.model,
            ),
            options = CardAdaptationOptions(
                statusMode = StatusAdaptationMode.OPTIMIZED_TEMPLATE,
                compressVerboseWorldbook = false,
            ),
            onProgress = { progress ->
                println("[${progress.completedSteps}/${progress.totalSteps}] ${progress.stageTitle}: ${progress.detail}")
            },
        )
        val elapsedSec = (System.currentTimeMillis() - startMs) / 1000.0

        println("================ 适配结果报告（耗时 %.1fs） ================".format(elapsedSec))
        println("诊断说明：${result.diagnosisSummary}")
        println("开场白变化：${result.firstMesChangedReason}")
        println("新 first_mes（前120字）：${result.adaptedCard.firstMes.replace('\n', ' ').take(120)}")
        println("新 systemPrompt（前200字）：${result.adaptedCard.systemPrompt.replace('\n', ' ').take(200)}")
        println("新 postHistoryPrompt：${result.adaptedCard.postHistoryInstructions.replace('\n', ' ').take(150)}")
        println("推荐设置：scanCount=${result.recommendedSettings.scanCount}, recursion=${result.recommendedSettings.recursionDepth}, statusOpt=${result.recommendedSettings.statusBarOptimization}, stripTags=${result.recommendedSettings.statusStripTags}")
        println("提取的状态栏模板：分区数=${result.extractedStatusTemplate?.sections?.size ?: 0}，字段数=${result.extractedStatusTemplate?.fieldCount ?: 0}")
        result.extractedStatusTemplate?.sections?.forEach { sec ->
            println("  - [${sec.title}]: ${sec.fields.joinToString(" / ") { "${it.name}(${it.initial})" }}")
        }
        println(
            "世界书统计：总=${result.worldbookItems.size} | 保留原样=${result.countByKind(WorldbookChangeKind.UNCHANGED)} | " +
                "优化触发/状态=${result.countByKind(WorldbookChangeKind.META_UPDATED)} | " +
                "清洗重写=${result.countByKind(WorldbookChangeKind.REWRITTEN)} | " +
                "移除=${result.countByKind(WorldbookChangeKind.DROPPED)} | " +
                "新增=${result.countByKind(WorldbookChangeKind.ADDED)}",
        )
        result.worldbookItems
            .filter { it.changeKind == WorldbookChangeKind.DROPPED || it.changeKind == WorldbookChangeKind.REWRITTEN }
            .forEach { item ->
                println("  * [${item.changeKind.badge}] #${item.sourceIndex} ${item.original?.comment}: ${item.reason}")
            }
        println("累计 Token：prompt=${result.totalPromptTokens}, completion=${result.totalCompletionTokens}")
        if (result.warnings.isNotEmpty()) {
            println("警告：${result.warnings.joinToString("; ")}")
        }

        // 核心断言
        assertTrue("应生成非空前置提示词", result.adaptedCard.systemPrompt.isNotBlank())
        assertTrue("应保留 76 条世界书完整对照记录", result.worldbookItems.size >= 76)
        assertNotNull("应成功提取原生状态栏模板", result.extractedStatusTemplate)
        assertTrue("状态栏字段数应 >= 4", (result.extractedStatusTemplate?.fieldCount ?: 0) >= 4)

        // 验证写回 PNG 后可无损重新解析且体积大幅缩小
        val adaptedJson = CharacterCardBuilder.buildAdaptedCardJson(
            card = result.adaptedCard,
            settings = result.recommendedSettings,
        )
        val newPngBytes = PngCardWriter.embedCardJson(originalBytes, adaptedJson)
        println("PNG 体积变化：${originalBytes.size / 1024} KB -> ${newPngBytes.size / 1024} KB")
        assertTrue("新 PNG 应显著缩小", newPngBytes.size < originalBytes.size / 2)
        val reparsed = CharacterCardParser.parse(newPngBytes)
        assertTrue("写回 PNG 重新解析后应保留状态栏优化设置", reparsed.chat?.settings?.statusBarOptimization == true)
    }
}
