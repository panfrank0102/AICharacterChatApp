package com.myagent.app.domain.statusbar

/** 状态栏分区内单行文本的展示模型（仅用于 HUD 美化渲染）。 */
internal sealed interface StatusEntryLine {
    /** 识别出的键值对行；若值中包含 `当前/上限` 或百分比，则附带 `0f..1f` 进度值。 */
    data class KeyValue(
        val label: String,
        val value: String,
        val progress: Float? = null,
    ) : StatusEntryLine

    /** 普通文本行。 */
    data class Plain(val text: String) : StatusEntryLine
}

/**
 * 状态栏普通文本行的轻量模式识别器（纯函数，可单元测试）。
 *
 * 识别 `键：值` / `键: 值` 以及其中的 `80/100`、`75%` 进度数值，
 * 不符合格式或疑似时间/日期/URL 的文本回退为普通行，保证兼容任意自定义状态栏模板。
 */
internal object StatusLineParser {

    private val leadingBulletRegex = Regex("^\\s*[-*•·]\\s+")
    private val keyValueRegex = Regex("^([^:：\\n]{1,20}?)\\s*[:：]\\s*(.+)$")
    private val pureDigitsRegex = Regex("^\\d+$")

    /** 匹配 `当前/上限`，排除前后再紧跟 `/数字` 的日期写法（如 2026/05/12）。 */
    private val fractionRegex = Regex("(?<!/\\d{0,4})(?<!\\d/)(\\d+(?:\\.\\d+)?)\\s*/\\s*(\\d+(?:\\.\\d+)?)(?!\\s*/\\s*\\d)")
    private val percentRegex = Regex("(\\d+(?:\\.\\d+)?)\\s*%")
    /** 兼容酒馆卡（如瑟拉斯大陆）的字符进度条，例如 `【▓▓▓▓░░░░░】`。 */
    private val blockBarRegex = Regex("([▓█■]+)([░▒□]+)")

    /** 把一段状态栏纯文本按行解析为 [StatusEntryLine] 列表。 */
    fun parse(text: String): List<StatusEntryLine> {
        if (text.isBlank()) return emptyList()
        return text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { parseLine(it) }
            .toList()
    }

    private fun parseLine(rawLine: String): StatusEntryLine {
        val cleaned = leadingBulletRegex.replaceFirst(rawLine, "")
        val match = keyValueRegex.matchEntire(cleaned) ?: return StatusEntryLine.Plain(rawLine)
        val label = match.groupValues[1].trim()
        val value = match.groupValues[2].trim()

        // 排除时间（如 "14:30"）和 URL（如 "https://..."）
        if (label.isEmpty() || pureDigitsRegex.matches(label) || value.startsWith("//")) {
            return StatusEntryLine.Plain(rawLine)
        }

        val progress = extractProgress(value)
        return StatusEntryLine.KeyValue(
            label = label,
            value = value,
            progress = progress,
        )
    }

    private fun extractProgress(value: String): Float? {
        // 先排除明显的日期格式（如 2026/05/12 或 05/12/2026）
        val fractionMatch = fractionRegex.find(value)
        if (fractionMatch != null) {
            val current = fractionMatch.groupValues[1].toFloatOrNull()
            val max = fractionMatch.groupValues[2].toFloatOrNull()
            if (current != null && max != null && max > 0f && max <= 100_000f && current <= max * 1.25f) {
                return (current / max).coerceIn(0f, 1f)
            }
        }

        val percentMatch = percentRegex.find(value)
        if (percentMatch != null) {
            val pct = percentMatch.groupValues[1].toFloatOrNull()
            if (pct != null && pct in 0f..100f) {
                return (pct / 100f).coerceIn(0f, 1f)
            }
        }

        val blockMatch = blockBarRegex.find(value)
        if (blockMatch != null) {
            val filled = blockMatch.groupValues[1].length
            val empty = blockMatch.groupValues[2].length
            val total = filled + empty
            if (total >= 4) {
                return (filled.toFloat() / total.toFloat()).coerceIn(0f, 1f)
            }
        }

        return null
    }
}
