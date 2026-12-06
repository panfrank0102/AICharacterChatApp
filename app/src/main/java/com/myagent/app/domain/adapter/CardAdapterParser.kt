package com.myagent.app.domain.adapter

import com.myagent.app.domain.statusbar.StatusBlockParser
import com.myagent.app.domain.statusbar.StatusField
import com.myagent.app.domain.statusbar.StatusTemplate
import com.myagent.app.domain.statusbar.StatusTemplateSection
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** 阶段 1 解析产物。 */
internal data class GlobalStageOutput(
    val systemPrompt: String,
    val postHistoryPrompt: String,
    val dropFirstMes: Boolean,
    val firstMesNote: String,
    val scanCount: Int?,
    val recursionDepth: Int?,
    val statusStripTags: String,
    val diagnosisSummary: String,
)

/** 阶段 2A 单条解析产物。 */
internal data class FullReviewDecision(
    val index: Int,
    val action: String, // "keep_content" | "rewrite" | "drop"
    val title: String,
    val keywords: List<String>,
    val constant: Boolean,
    val priority: Int?,
    val enabled: Boolean,
    val rewrittenContent: String,
    val reason: String,
)

/** 阶段 2B 单条解析产物。 */
internal data class DisabledMetaDecision(
    val index: Int,
    val enabled: Boolean,
    val keywords: List<String>,
    val reason: String,
)

/** 阶段 3（StatusTemplate 模式）解析产物。 */
internal data class StatusTemplateStageOutput(
    val template: StatusTemplate,
    val statusBarInstruction: String,
    val statusStripTags: String,
    val note: String,
)

/** 阶段 3（单请求 StatusBlock 模式）解析产物。 */
internal data class SingleBlockStatusStageOutput(
    val title: String,
    val content: String,
    val note: String,
)

/**
 * 面向轻模型输出的强容错 JSON 解析器（纯函数，可单元测试）。
 *
 * 兼容：
 * - 前置 `<thinking>` / `<think>` 思维链；
 * - Markdown ```` ```json ... ``` ```` 代码围栏与前后闲聊文字；
 * - 轻模型常见的类型漂移（例如把 `keywords` 写成逗号字符串、把 `enabled` 写成 `"true"`、把 `index` 写成 `"18"`）。
 */
internal object CardAdapterParser {

    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val codeFenceRegex = Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)

    /** 从模型原始回复中提取并解析最外层 JSON 对象；失败返回 null。 */
    fun extractJsonObject(raw: String): JsonObject? {
        val noThink = StatusBlockParser.stripThinkingBlocks(raw).trim()
        if (noThink.isEmpty()) return null

        // 优先尝试代码块内文本，其次直接取最外层 `{ ... }`。
        val candidates = buildList {
            codeFenceRegex.findAll(noThink).forEach { match ->
                add(match.groupValues[1].trim())
            }
            extractBalancedBraces(noThink)?.let { add(it) }
            add(noThink)
        }

        for (candidate in candidates) {
            val parsed = runCatching { lenientJson.parseToJsonElement(candidate) }.getOrNull()
            if (parsed is JsonObject) return parsed
        }
        return null
    }

    fun parseGlobalStage(raw: String): GlobalStageOutput? {
        val obj = extractJsonObject(raw) ?: return null
        val systemPrompt = obj.str("systemPrompt")
        val postHistoryPrompt = obj.str("postHistoryPrompt")
        val diagnosisSummary = obj.str("diagnosisSummary")
        // 至少要有提示词或诊断摘要才视为有效响应
        if (systemPrompt.isBlank() && postHistoryPrompt.isBlank() && diagnosisSummary.isBlank()) {
            return null
        }
        return GlobalStageOutput(
            systemPrompt = systemPrompt,
            postHistoryPrompt = postHistoryPrompt,
            dropFirstMes = obj.bool("dropFirstMes", default = false),
            firstMesNote = obj.str("firstMesNote"),
            scanCount = obj.int("scanCount"),
            recursionDepth = obj.int("recursionDepth"),
            statusStripTags = obj.str("statusStripTags"),
            diagnosisSummary = diagnosisSummary,
        )
    }

    fun parseFullReviewBatch(raw: String): List<FullReviewDecision>? {
        val obj = extractJsonObject(raw) ?: return null
        val itemsArr = obj["items"] as? JsonArray ?: return null
        val list = itemsArr.mapNotNull { elem ->
            val item = elem as? JsonObject ?: return@mapNotNull null
            val index = item.int("index") ?: return@mapNotNull null
            val rawAction = item.str("action").lowercase().trim()
            val action = when (rawAction) {
                "drop", "remove", "delete" -> "drop"
                "rewrite", "modify", "update_content" -> "rewrite"
                else -> "keep_content"
            }
            FullReviewDecision(
                index = index,
                action = action,
                title = item.str("title"),
                keywords = item.stringList("keywords"),
                constant = item.bool("constant", default = false),
                priority = item.int("priority"),
                enabled = item.bool("enabled", default = action != "drop"),
                rewrittenContent = item.str("rewrittenContent"),
                reason = item.str("reason"),
            )
        }
        return list.takeIf { it.isNotEmpty() }
    }

    fun parseDisabledMetaBatch(raw: String): List<DisabledMetaDecision>? {
        val obj = extractJsonObject(raw) ?: return null
        val itemsArr = obj["items"] as? JsonArray ?: return null
        val list = itemsArr.mapNotNull { elem ->
            val item = elem as? JsonObject ?: return@mapNotNull null
            val index = item.int("index") ?: return@mapNotNull null
            DisabledMetaDecision(
                index = index,
                enabled = item.bool("enabled", default = false),
                keywords = item.stringList("keywords"),
                reason = item.str("reason"),
            )
        }
        return list.takeIf { it.isNotEmpty() }
    }

    fun parseStatusTemplateStage(raw: String): StatusTemplateStageOutput? {
        val obj = extractJsonObject(raw) ?: return null
        val sectionsArr = obj["sections"] as? JsonArray ?: return null
        val sections = sectionsArr.mapNotNull { elem ->
            val secObj = elem as? JsonObject ?: return@mapNotNull null
            val title = secObj.str("title").trim()
            val fieldsArr = secObj["fields"] as? JsonArray ?: return@mapNotNull null
            val fields = fieldsArr.mapNotNull { fieldElem ->
                val fObj = fieldElem as? JsonObject ?: return@mapNotNull null
                val name = fObj.str("name").trim()
                if (name.isEmpty()) return@mapNotNull null
                StatusField(
                    name = name,
                    hint = fObj.str("hint").trim(),
                    initial = fObj.str("initial").trim(),
                )
            }
            if (fields.isEmpty()) return@mapNotNull null
            StatusTemplateSection(title = title.ifEmpty { "状态" }, fields = fields)
        }
        val cleaned = StatusTemplate(sections).normalized().takeIf { it.isActive } ?: return null
        return StatusTemplateStageOutput(
            template = cleaned,
            statusBarInstruction = obj.str("statusBarInstruction").trim(),
            statusStripTags = obj.str("statusStripTags").trim(),
            note = obj.str("note").trim(),
        )
    }

    fun parseSingleBlockStatusStage(raw: String): SingleBlockStatusStageOutput? {
        val obj = extractJsonObject(raw) ?: return null
        val content = obj.str("content").trim()
        if (content.isEmpty()) return null
        return SingleBlockStatusStageOutput(
            title = obj.str("title").trim().ifEmpty { "状态栏规范" },
            content = content,
            note = obj.str("note").trim(),
        )
    }

    /** 定位文本中第一对完整闭合的大括号 `{ ... }`（跳过字符串字面量内的括号）。 */
    private fun extractBalancedBraces(text: String): String? {
        val start = text.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until text.length) {
            val ch = text[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            return text.substring(start, i + 1)
                        }
                    }
                }
            }
        }
        return null
    }

    private fun JsonObject.str(key: String): String {
        val elem = this[key] ?: return ""
        return (elem as? JsonPrimitive)?.contentOrNull ?: ""
    }

    private fun JsonObject.int(key: String): Int? {
        val prim = this[key] as? JsonPrimitive ?: return null
        return prim.intOrNull ?: prim.contentOrNull?.trim()?.toIntOrNull()
    }

    private fun JsonObject.bool(key: String, default: Boolean): Boolean {
        val prim = this[key] as? JsonPrimitive ?: return default
        return prim.booleanOrNull
            ?: when (prim.contentOrNull?.trim()?.lowercase()) {
                "true", "1", "yes" -> true
                "false", "0", "no" -> false
                else -> default
            }
    }

    private fun JsonObject.stringList(key: String): List<String> {
        val elem: JsonElement = this[key] ?: return emptyList()
        return when (elem) {
            is JsonArray -> elem.mapNotNull { item ->
                (item as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            }.distinct()

            is JsonPrimitive -> {
                val raw = elem.contentOrNull.orEmpty()
                raw.split(Regex("[,，、|\\n]+"))
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
            }

            else -> emptyList()
        }
    }
}
