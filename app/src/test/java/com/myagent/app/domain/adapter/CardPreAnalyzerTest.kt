package com.myagent.app.domain.adapter

import com.myagent.app.domain.import.CharacterCardParser
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [CardPreAnalyzer] 的单元测试（含对工作区真实大卡的分桶验证）。 */
class CardPreAnalyzerTest {

    @Test
    fun findInvalidMacros_ignoresUserAndCharOnly() {
        val macros = CardPreAnalyzer.findInvalidMacros(
            "{{user}} 对 {{char}} 掷骰 {{roll: d20}}，颜色 {{color}}，重复 {{roll: d20}}",
        )
        assertEquals(listOf("{{roll: d20}}", "{{color}}"), macros)
    }

    @Test
    fun stripGreetingWrapperTags_removesStartAndGametext() {
        assertEquals(
            "故事即将开始。",
            CardPreAnalyzer.stripGreetingWrapperTags("<start>\n故事即将开始。\n</start>"),
        )
        assertEquals(
            "普通开场白",
            CardPreAnalyzer.stripGreetingWrapperTags("普通开场白"),
        )
    }

    @Test
    fun analyze_jstmCardIfPresent_identifiesPluginGuideScriptsAndDisabledEncyclopedias() {
        val file = listOf(
            File("绝世唐门V3.0.png"),
            File("../绝世唐门V3.0.png"),
        ).firstOrNull { it.isFile } ?: return

        val card = CharacterCardParser.parse(file.readBytes())
        val analysis = CardPreAnalyzer.analyze(card, CardAdaptationOptions())

        assertTrue("应识别出绝世唐门的 first_mes 为酒馆插件配置 CheckList", analysis.firstMesLooksLikePluginGuide)
        assertTrue("应识别出开场白的 <start> 包裹标签", "start" in analysis.detectedWrapperTags)

        // 验证 76 条世界书全部分入 4 个桶，且干净百科和禁用百科无需全部走重型全文批次。
        val total = analysis.statusCandidates.size +
            analysis.fullReviewBatches.sumOf { it.size } +
            analysis.disabledMetaBatches.sumOf { it.size } +
            analysis.cleanFastPassEntries.size
        assertEquals(76, total)

        // entry[18] '格式' 含 <gametext>，entry[20] 'DND5e骰子系统' 含 {{roll: d20}}，entry[48] '武魂生成' 含 <img>
        val fullReviewIndices = analysis.fullReviewBatches.flatten().map { it.index }.toSet()
        assertTrue("格式条目应进入全文审查", 18 in fullReviewIndices)
        assertTrue("骰子系统条目应进入全文审查", 20 in fullReviewIndices)
        assertTrue("武魂生成条目应进入全文审查", 48 in fullReviewIndices)

        // 应识别出大量被原卡填表插件关闭的人物/地点百科，交给轻量元数据批次
        assertTrue(
            "应将大量禁用百科归入轻量元数据审查批次",
            analysis.disabledMetaBatches.sumOf { it.size } >= 30,
        )
        // 每批全文审查条数应严格受控（≤4 条）
        assertTrue(analysis.fullReviewBatches.all { it.size <= 4 })
        assertFalse(analysis.cleanFastPassEntries.isEmpty())
    }
}
