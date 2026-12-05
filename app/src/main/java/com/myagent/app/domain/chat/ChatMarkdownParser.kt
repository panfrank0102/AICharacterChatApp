package com.myagent.app.domain.chat

/**
 * 聊天正文轻量级 Markdown 解析结果（块级元素）。
 *
 * 仅服务于展示层排版：数据库存储与发送给模型的原文始终保持不变。
 */
internal sealed interface MarkdownBlock {
    /** 标题（level = 1..3）。 */
    data class Heading(val level: Int, val spans: List<InlineSpan>) : MarkdownBlock

    /** 引用块（相邻的 `>` 行合并为一个块，内部保留换行）。 */
    data class Quote(val lines: List<List<InlineSpan>>) : MarkdownBlock

    /** 水平分割线（`---` / `***` / `___`）。 */
    data object Divider : MarkdownBlock

    /** 围栏代码块（围栏行本身不显示）。 */
    data class CodeBlock(val language: String, val code: String) : MarkdownBlock

    /** 列表项（无序 `- ` / `* ` 或有序 `1. `）。 */
    data class ListItem(val marker: String, val spans: List<InlineSpan>) : MarkdownBlock

    /** 普通段落（保留段内单换行，以贴合中文角色扮演换行习惯）。 */
    data class Paragraph(val lines: List<List<InlineSpan>>) : MarkdownBlock
}

/** 聊天正文行内样式片段。 */
internal sealed interface InlineSpan {
    /** 普通文本。 */
    data class Text(val text: String) : InlineSpan

    /** 加粗（`**...**`）。 */
    data class Bold(val text: String) : InlineSpan

    /** 斜体/动作描写（`*...*`）。 */
    data class Italic(val text: String) : InlineSpan

    /** 粗斜体（`***...***`）。 */
    data class BoldItalic(val text: String) : InlineSpan

    /** 删除线（`~~...~~`）。 */
    data class Strikethrough(val text: String) : InlineSpan

    /** 行内代码（`` `...` ``）。 */
    data class InlineCode(val text: String) : InlineSpan
}

/**
 * 轻量级酒馆/角色扮演 Markdown 解析器（纯函数，流式安全，可单元测试）。
 *
 * 设计原则：
 * - 覆盖角色扮演高频语法：动作斜体 `*...*`、加粗 `**...**`、粗斜体 `***...***`、
 *   删除线 `~~...~~`、行内代码 `` `...` ``、标题、引用块、列表、分割线与围栏代码块；
 * - 流式输出友好：未闭合的行内标记按原文回退，不吞字不闪跳；
 * - 零重型依赖，单次解析线性扫描，适合 Compose 流式重绘。
 */
internal object ChatMarkdownParser {

    private val headingRegex = Regex("^\\s*(#{1,3})\\s+(.+)$")
    private val dividerRegex = Regex("^\\s*(?:---+\\s*|\\*\\*\\*+\\s*|___+\\s*)$")
    private val quoteRegex = Regex("^\\s*>\\s?(.*)$")
    private val unorderedListRegex = Regex("^\\s*[-*•]\\s+(.+)$")
    private val orderedListRegex = Regex("^\\s*(\\d+\\.)\\s+(.+)$")

    /** 把一段聊天正文解析为块级元素列表。 */
    fun parseBlocks(text: String): List<MarkdownBlock> {
        if (text.isEmpty()) return emptyList()

        val rawLines = text.split('\n').map { it.removeSuffix("\r") }
        val blocks = mutableListOf<MarkdownBlock>()
        val paragraphBuffer = mutableListOf<List<InlineSpan>>()
        val quoteBuffer = mutableListOf<List<InlineSpan>>()

        fun flushParagraph() {
            if (paragraphBuffer.isNotEmpty()) {
                blocks += MarkdownBlock.Paragraph(paragraphBuffer.toList())
                paragraphBuffer.clear()
            }
        }

        fun flushQuote() {
            if (quoteBuffer.isNotEmpty()) {
                blocks += MarkdownBlock.Quote(quoteBuffer.toList())
                quoteBuffer.clear()
            }
        }

        var index = 0
        while (index < rawLines.size) {
            val line = rawLines[index]
            val trimmed = line.trim()

            // 1) 围栏代码块（支持流式未闭合）
            if (trimmed.startsWith("```")) {
                flushParagraph()
                flushQuote()
                val language = trimmed.removePrefix("```").trim()
                val codeLines = mutableListOf<String>()
                index++
                while (index < rawLines.size && !rawLines[index].trim().startsWith("```")) {
                    codeLines += rawLines[index]
                    index++
                }
                if (index < rawLines.size) {
                    index++ // 跳过结束围栏行
                }
                blocks += MarkdownBlock.CodeBlock(
                    language = language,
                    code = codeLines.joinToString("\n"),
                )
                continue
            }

            // 2) 空行：分隔段落或引用
            if (trimmed.isEmpty()) {
                flushParagraph()
                flushQuote()
                index++
                continue
            }

            // 3) 引用块
            val quoteMatch = quoteRegex.matchEntire(line)
            if (quoteMatch != null) {
                flushParagraph()
                quoteBuffer += parseInline(quoteMatch.groupValues[1])
                index++
                continue
            } else {
                flushQuote()
            }

            // 4) 分割线（注意放在无序列表之前，避免 `---` 或 `***` 误判）
            if (dividerRegex.matches(line)) {
                flushParagraph()
                blocks += MarkdownBlock.Divider
                index++
                continue
            }

            // 5) 标题
            val headingMatch = headingRegex.matchEntire(line)
            if (headingMatch != null) {
                flushParagraph()
                blocks += MarkdownBlock.Heading(
                    level = headingMatch.groupValues[1].length,
                    spans = parseInline(headingMatch.groupValues[2].trim()),
                )
                index++
                continue
            }

            // 6) 无序列表（仅匹配 `- ` / `* ` / `• `，不把 `*斜体*` 误判成列表）
            val unorderedMatch = unorderedListRegex.matchEntire(line)
            if (unorderedMatch != null && !looksLikeClosedItalicLine(trimmed)) {
                flushParagraph()
                blocks += MarkdownBlock.ListItem(
                    marker = "•",
                    spans = parseInline(unorderedMatch.groupValues[1]),
                )
                index++
                continue
            }

            // 7) 有序列表
            val orderedMatch = orderedListRegex.matchEntire(line)
            if (orderedMatch != null) {
                flushParagraph()
                blocks += MarkdownBlock.ListItem(
                    marker = orderedMatch.groupValues[1],
                    spans = parseInline(orderedMatch.groupValues[2]),
                )
                index++
                continue
            }

            // 8) 普通文本行
            paragraphBuffer += parseInline(line)
            index++
        }

        flushParagraph()
        flushQuote()
        return blocks
    }

    /**
     * 判断以 `* ` 开头的行是否更像角色扮演里带空格的闭合斜体（如 `* 她轻轻点头 *`），
     * 避免把动作描写误识别成无序列表。
     */
    private fun looksLikeClosedItalicLine(trimmed: String): Boolean =
        trimmed.startsWith("*") && !trimmed.startsWith("**") && trimmed.endsWith("*") && trimmed.length >= 3

    /** 解析单行文本中的行内样式片段；未闭合的标记原样保留为 [InlineSpan.Text]。 */
    fun parseInline(line: String): List<InlineSpan> {
        if (line.isEmpty()) return emptyList()

        val result = mutableListOf<InlineSpan>()
        val plain = StringBuilder()

        fun flushPlain() {
            if (plain.isNotEmpty()) {
                result += InlineSpan.Text(plain.toString())
                plain.clear()
            }
        }

        var i = 0
        val n = line.length
        while (i < n) {
            // 1) 行内代码 `...`
            if (line[i] == '`') {
                val close = line.indexOf('`', i + 1)
                if (close > i + 1) {
                    flushPlain()
                    result += InlineSpan.InlineCode(line.substring(i + 1, close))
                    i = close + 1
                    continue
                }
            }

            // 2) 删除线 ~~...~~
            if (i + 1 < n && line[i] == '~' && line[i + 1] == '~') {
                val close = line.indexOf("~~", i + 2)
                if (close > i + 2 && line.substring(i + 2, close).isNotBlank()) {
                    flushPlain()
                    result += InlineSpan.Strikethrough(line.substring(i + 2, close))
                    i = close + 2
                    continue
                }
            }

            // 3) 粗斜体 ***...***
            if (i + 2 < n && line[i] == '*' && line[i + 1] == '*' && line[i + 2] == '*') {
                val close = line.indexOf("***", i + 3)
                if (close > i + 3 && line.substring(i + 3, close).isNotBlank()) {
                    flushPlain()
                    result += InlineSpan.BoldItalic(line.substring(i + 3, close))
                    i = close + 3
                    continue
                }
            }

            // 4) 加粗 **...**
            if (i + 1 < n && line[i] == '*' && line[i + 1] == '*') {
                val close = line.indexOf("**", i + 2)
                if (close > i + 2 && line.substring(i + 2, close).isNotBlank()) {
                    flushPlain()
                    result += InlineSpan.Bold(line.substring(i + 2, close))
                    i = close + 2
                    continue
                }
            }

            // 5) 斜体/动作描写 *...*（跳过两侧皆为空白的孤立乘号如 "2 * 3 * 4"）
            if (line[i] == '*' && !isStandaloneMultiplySign(line, i)) {
                val close = findSingleAsteriskClose(line, i + 1)
                if (close > i + 1 && line.substring(i + 1, close).isNotBlank()) {
                    flushPlain()
                    result += InlineSpan.Italic(line.substring(i + 1, close))
                    i = close + 1
                    continue
                }
            }

            plain.append(line[i])
            i++
        }

        flushPlain()
        return result
    }

    /** 跳过 `a * b` 这类两侧均有空白的独立星号，减少把算式误判为斜体。 */
    private fun isStandaloneMultiplySign(line: String, index: Int): Boolean {
        val prevIsSpace = index > 0 && line[index - 1].isWhitespace()
        val nextIsSpace = index + 1 < line.length && line[index + 1].isWhitespace()
        return prevIsSpace && nextIsSpace
    }

    /** 查找单个 `*` 的闭合位置（跳过 `**` 成对星号与孤立乘号）。 */
    private fun findSingleAsteriskClose(line: String, start: Int): Int {
        var idx = start
        while (idx < line.length) {
            if (line[idx] == '*') {
                // 若遇到 `**`，说明内嵌了加粗或非法序列，跳过这两个星号继续找
                if (idx + 1 < line.length && line[idx + 1] == '*') {
                    idx += 2
                    continue
                }
                if (!isStandaloneMultiplySign(line, idx)) {
                    return idx
                }
            }
            idx++
        }
        return -1
    }
}
