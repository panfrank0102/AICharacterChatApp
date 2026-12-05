package com.myagent.app.domain.statusbar

/**
 * 聊天消息中的一种显示块。
 *
 * 仅用于聊天界面展示层：发送给模型的请求内容和写入数据库的内容始终保持原文，
 * 本类型只描述「原文在 UI 上应该如何被拆分显示」。
 */
internal sealed interface ChatContentBlock {
    /** 普通文本块，即状态栏与思维链之外的原文内容（未识别标签也保留在文本中）。 */
    data class Text(val text: String) : ChatContentBlock

    /** 思维链块（`<thinking>…</thinking>` 或 `<think>…</think>`），UI 默认折叠展示。 */
    data class Thinking(val text: String, val inProgress: Boolean = false) : ChatContentBlock

    /** 状态栏面板块，由若干可折叠分区组成。 */
    data class StatusPanel(val sections: List<StatusSection>) : ChatContentBlock
}

/**
 * 状态栏面板中的一个分区，对应一段 `<details>…</details>` 或 `[分区标题]` 内容。
 *
 * @param title 分区标题，取自 `<summary>` 文本或 `[标题]`；缺失时为空串。
 * @param parts 分区正文，按围栏代码块拆分为普通文本与代码。
 */
internal data class StatusSection(val title: String, val parts: List<StatusPart>)

/** 状态栏分区中的一段正文内容。 */
internal sealed interface StatusPart {
    /** 围栏代码块之外的普通文本。 */
    data class Plain(val text: String) : StatusPart

    /** 围栏代码块中的内容，围栏行本身不包含在内。 */
    data class Code(val text: String) : StatusPart
}

/**
 * 解析聊天消息里的 `<StatusBlock>`（含 `<Status>[分区]` 兼容格式）与 `<thinking>` / `<think>` 标记。
 *
 * 本对象全部为纯函数，可单元测试：
 * 1. 静态与流式展示：把消息原文拆分为正文、思维链与状态栏显示块（[parse]）；
 * 2. 正文清理：从文本里剔除状态栏标记（[stripStatusBlocks]）或剔除思维链标记（[stripThinkingBlocks]）；
 * 3. 状态栏优化·流式生成与提取校验（[parseStreamingStatus]、[extractStatusBlock]、[buildPartialStatusBlock]）。
 */
internal object StatusBlockParser {

    /** 围栏代码块的分隔符。 */
    private const val FENCE = "```"

    private val statusBlockOpen = Regex("<statusblock(?:\\s[^>]*)?>", RegexOption.IGNORE_CASE)
    private val statusBlockClose = Regex("</statusblock\\s*>", RegexOption.IGNORE_CASE)

    /** 兼容部分酒馆卡（如瑟拉斯大陆）使用的 `<Status>[分区]...</Status>`（含前置可选代码围栏行）。 */
    private val bracketStatusOpen = Regex("(?:(?m)^[ \\t]*```[^\\n]*\\r?\\n\\s*)?<status(?:\\s[^>]*)?>(?!block)", RegexOption.IGNORE_CASE)
    private val bracketStatusClose = Regex("</status\\s*>", RegexOption.IGNORE_CASE)
    private val bracketSectionHeader = Regex("^\\s*\\[([^\\[\\]\\r\\n]{1,40})]\\s*$")

    private val thinkingOpen = Regex("<(thinking|think)(?:\\s[^>]*)?>", RegexOption.IGNORE_CASE)
    private val thinkingOnlyOpen = Regex("<thinking(?:\\s[^>]*)?>", RegexOption.IGNORE_CASE)
    private val thinkingOnlyClose = Regex("</thinking\\s*>", RegexOption.IGNORE_CASE)
    private val thinkShortOpen = Regex("<think(?:\\s[^>]*)?>", RegexOption.IGNORE_CASE)
    private val thinkShortClose = Regex("</think\\s*>", RegexOption.IGNORE_CASE)

    private val detailsOpen = Regex("<details(?:\\s[^>]*)?>", RegexOption.IGNORE_CASE)
    private val detailsClose = Regex("</details\\s*>", RegexOption.IGNORE_CASE)
    private val summaryOpen = Regex("<summary(?:\\s[^>]*)?>", RegexOption.IGNORE_CASE)
    private val summaryClose = Regex("</summary\\s*>", RegexOption.IGNORE_CASE)

    /** 代码围栏行（含语言标记），用于提取时剥离。 */
    private val fenceLine = Regex("(?m)^\\s*```[^\\n]*$")

    /** 末尾不完整标签片段（如流式中途收到 "<Stat"）。 */
    private val trailingPartialTag = Regex("<[^>]*$")

    private enum class SpecialKind { STATUS_BLOCK, BRACKET_STATUS, THINKING }

    private data class EarliestMatch(val kind: SpecialKind, val match: MatchResult)

    /**
     * 把消息原文解析为显示块列表。
     *
     * @param content 消息原文。
     * @param streaming 是否处于流式输出中；为 true 时未闭合的 `<thinking>` / `<think>` 也会实时折叠为思考中卡片。
     * @return 按出现顺序排列的显示块；空字符串返回空列表。
     */
    fun parse(content: String, streaming: Boolean = false): List<ChatContentBlock> {
        if (content.isEmpty()) return emptyList()

        val blocks = mutableListOf<ChatContentBlock>()
        var cursor = 0
        while (cursor < content.length) {
            val candidates = buildList {
                statusBlockOpen.find(content, cursor)?.let { add(EarliestMatch(SpecialKind.STATUS_BLOCK, it)) }
                bracketStatusOpen.find(content, cursor)?.let { add(EarliestMatch(SpecialKind.BRACKET_STATUS, it)) }
                thinkingOpen.find(content, cursor)?.let { add(EarliestMatch(SpecialKind.THINKING, it)) }
            }
            val earliest = candidates.minByOrNull { it.match.range.first } ?: break
            val open = earliest.match

            when (earliest.kind) {
                SpecialKind.STATUS_BLOCK -> {
                    appendText(blocks, content.substring(cursor, open.range.first))
                    val close = statusBlockClose.find(content, open.range.last + 1)
                    if (close == null) {
                        appendText(blocks, content.substring(open.range.first))
                        return blocks
                    }
                    val inner = content.substring(open.range.last + 1, close.range.first)
                    val sections = parseSections(inner)
                    if (sections.isEmpty()) {
                        appendText(blocks, content.substring(open.range.first, close.range.last + 1))
                    } else {
                        blocks += ChatContentBlock.StatusPanel(sections)
                    }
                    cursor = close.range.last + 1
                }

                SpecialKind.BRACKET_STATUS -> {
                    val close = bracketStatusClose.find(content, open.range.last + 1)
                    if (close == null) {
                        appendText(blocks, content.substring(cursor))
                        return blocks
                    }
                    val inner = content.substring(open.range.last + 1, close.range.first)
                    val sections = parseBracketSections(inner)
                    if (sections.isEmpty()) {
                        // 内部没有 `[分区标题]` 结构时按普通文本保留，继续向后扫描。
                        appendText(blocks, content.substring(cursor, close.range.last + 1))
                    } else {
                        appendText(blocks, content.substring(cursor, open.range.first))
                        blocks += ChatContentBlock.StatusPanel(sections)
                    }
                    cursor = close.range.last + 1
                }

                SpecialKind.THINKING -> {
                    appendText(blocks, content.substring(cursor, open.range.first))
                    val tagName = open.groupValues[1].lowercase()
                    val closeRegex = if (tagName == "thinking") thinkingOnlyClose else thinkShortClose
                    val close = closeRegex.find(content, open.range.last + 1)
                    if (close == null) {
                        if (streaming) {
                            val partial = content.substring(open.range.last + 1).trim()
                            blocks += ChatContentBlock.Thinking(text = partial, inProgress = true)
                        } else {
                            appendText(blocks, content.substring(open.range.first))
                        }
                        return blocks
                    }
                    val inner = content.substring(open.range.last + 1, close.range.first).trim()
                    if (inner.isNotEmpty()) {
                        blocks += ChatContentBlock.Thinking(text = inner, inProgress = false)
                    }
                    cursor = close.range.last + 1
                }
            }
        }

        appendText(blocks, content.substring(cursor))
        return blocks
    }

    /**
     * 从文本中剔除 `<thinking>…</thinking>` 与 `<think>…</think>` 思维链块（用于世界书扫描、剧情总结与列表预览）。
     *
     * 未闭合的思维链标签同样从开标签起丢弃其后内容，结果做首尾空白裁剪。
     */
    fun stripThinkingBlocks(text: String): String {
        if (text.isEmpty()) return ""
        var current = removeTagBlocks(text, thinkingOnlyOpen, thinkingOnlyClose)
        current = removeTagBlocks(current, thinkShortOpen, thinkShortClose)
        return current.trim()
    }

    /**
     * 从正文中剔除状态栏标记（状态栏优化与世界书扫描使用）。
     *
     * 完整 `<StatusBlock>…</StatusBlock>` 块整体删除；未闭合的状态栏从开标签起、
     * 其后的内容全部丢弃；同时去掉流式中途残留的末尾不完整标签片段。结果做首尾空白裁剪。
     */
    fun stripStatusBlocks(text: String, extraTags: List<String> = emptyList()): String {
        if (text.isEmpty()) return ""
        var current = removeTagBlocks(text, statusBlockOpen, statusBlockClose)
        for (tag in extraTags) {
            val (open, close) = tagRegexes(tag)
            current = removeTagBlocks(current, open, close)
        }
        return trailingPartialTag.replace(current, "").trim()
    }

    /**
     * 把用户输入的标签名列表规范化（状态栏优化·正文剔除标签使用）。
     */
    fun parseTagNames(raw: String): List<String> {
        val seen = mutableSetOf(BUILTIN_TAG.lowercase())
        return raw.split(Regex("[,，、;；\\s]+"))
            .map { token -> token.trim().removePrefix("<").removePrefix("/").removeSuffix(">").trim() }
            .filter { name -> name.isNotEmpty() && name.length <= MAX_TAG_NAME_LENGTH }
            .filter { name -> name.none { char -> char in ILLEGAL_TAG_CHARS } }
            .filter { name -> seen.add(name.lowercase()) }
    }

    private const val BUILTIN_TAG = "StatusBlock"
    private const val MAX_TAG_NAME_LENGTH = 40
    private val ILLEGAL_TAG_CHARS = charArrayOf('<', '>', '/', '=', '"', '\'', '`', '&')

    private val tagRegexCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Regex, Regex>>()

    private fun tagRegexes(tag: String): Pair<Regex, Regex> = tagRegexCache.getOrPut(tag.lowercase()) {
        val escaped = Regex.escape(tag)
        Regex("<$escaped(?:\\s[^>]*)?>", RegexOption.IGNORE_CASE) to
            Regex("</$escaped\\s*>", RegexOption.IGNORE_CASE)
    }

    private fun removeTagBlocks(text: String, open: Regex, close: Regex): String {
        val kept = StringBuilder()
        var cursor = 0
        while (cursor < text.length) {
            val start = open.find(text, cursor) ?: break
            kept.append(text, cursor, start.range.first)
            val end = close.find(text, start.range.last + 1)
            if (end == null) {
                return kept.toString()
            }
            cursor = end.range.last + 1
        }
        kept.append(text, cursor, text.length)
        return kept.toString()
    }

    /** 判断流式文本中是否已经出现状态栏开标签。 */
    fun isStatusBlockStarted(text: String): Boolean = statusBlockOpen.containsMatchIn(text)

    /** 解析「流式生成中」的状态栏内容，供渐进渲染使用。 */
    fun parseStreamingStatus(raw: String): List<StatusSection> {
        val open = statusBlockOpen.find(raw) ?: return emptyList()
        val innerStart = open.range.last + 1
        val close = statusBlockClose.find(raw, innerStart)
        val body = if (close == null) {
            raw.substring(innerStart)
        } else {
            raw.substring(innerStart, close.range.first)
        }
        return parseSections(body)
    }

    /** 从一次完整的状态栏请求回复中提取并校验 `<StatusBlock>…</StatusBlock>` 标记。 */
    fun extractStatusBlock(reply: String): String? {
        val cleaned = fenceLine.replace(reply, "").trim()
        val open = statusBlockOpen.find(cleaned) ?: return null
        val close = statusBlockClose.findAll(cleaned)
            .lastOrNull { match -> match.range.first > open.range.last }
            ?: return null
        val inner = cleaned.substring(open.range.last + 1, close.range.first)
        if (parseSections(inner).isEmpty()) return null
        return "<StatusBlock>" + inner + "</StatusBlock>"
    }

    /** 把「流式生成中被取消」的部分状态栏内容补齐为可落库的完整标记。 */
    fun buildPartialStatusBlock(raw: String): String? {
        val open = statusBlockOpen.find(raw) ?: return null
        val innerStart = open.range.last + 1
        val lastClose = statusBlockClose.findAll(raw).lastOrNull { match -> match.range.first >= innerStart }
        val inner = if (lastClose == null) {
            raw.substring(innerStart)
        } else {
            raw.substring(innerStart, lastClose.range.first)
        }
        if (parseSections(inner).isEmpty()) return null
        return "<StatusBlock>" + inner + "</StatusBlock>"
    }

    private fun appendText(blocks: MutableList<ChatContentBlock>, text: String) {
        if (text.isBlank()) return
        val last = blocks.lastOrNull()
        if (last is ChatContentBlock.Text) {
            blocks[blocks.lastIndex] = ChatContentBlock.Text(last.text + text)
        } else {
            blocks += ChatContentBlock.Text(text)
        }
    }

    private fun parseSections(inner: String): List<StatusSection> {
        val sections = mutableListOf<StatusSection>()
        var cursor = 0
        while (cursor < inner.length) {
            val open = detailsOpen.find(inner, cursor) ?: break
            val close = detailsClose.find(inner, open.range.last + 1)
            if (close == null) {
                sections += parseSection(inner.substring(open.range.last + 1))
                break
            }
            sections += parseSection(inner.substring(open.range.last + 1, close.range.first))
            cursor = close.range.last + 1
        }
        return sections
    }

    /** 解析 `<Status>[分区标题]...</Status>` 方括号格式的状态栏。 */
    private fun parseBracketSections(inner: String): List<StatusSection> {
        val withoutFences = fenceLine.replace(inner, "")
        val sections = mutableListOf<StatusSection>()
        var currentTitle: String? = null
        val currentLines = mutableListOf<String>()

        fun flushSection() {
            val title = currentTitle ?: return
            val body = currentLines.joinToString("\n").trim()
            if (body.isNotEmpty()) {
                sections += StatusSection(title = title, parts = listOf(StatusPart.Plain(body)))
            }
            currentLines.clear()
        }

        withoutFences.lineSequence().forEach { rawLine ->
            val line = rawLine.removeSuffix("\r")
            val headerMatch = bracketSectionHeader.matchEntire(line)
            if (headerMatch != null) {
                flushSection()
                currentTitle = headerMatch.groupValues[1].trim()
            } else if (currentTitle != null) {
                currentLines += line
            }
        }
        flushSection()
        return sections
    }

    private fun parseSection(content: String): StatusSection {
        val summaryStart = summaryOpen.find(content)
        if (summaryStart == null) {
            return StatusSection(title = "", parts = parseParts(content))
        }
        val summaryEnd = summaryClose.find(content, summaryStart.range.last + 1)
        if (summaryEnd == null) {
            val body = content.substring(0, summaryStart.range.first) +
                content.substring(summaryStart.range.last + 1)
            return StatusSection(title = "", parts = parseParts(body))
        }
        val title = content.substring(summaryStart.range.last + 1, summaryEnd.range.first).trim()
        val body = content.substring(0, summaryStart.range.first) +
            content.substring(summaryEnd.range.last + 1)
        return StatusSection(title = title, parts = parseParts(body))
    }

    private fun parseParts(content: String): List<StatusPart> {
        val parts = mutableListOf<StatusPart>()
        val plainLines = mutableListOf<String>()
        val codeLines = mutableListOf<String>()
        var inCode = false

        fun flushPlain() {
            val text = plainLines.joinToString("\n").trim()
            if (text.isNotEmpty()) parts += StatusPart.Plain(text)
            plainLines.clear()
        }

        fun flushCode() {
            val text = codeLines.joinToString("\n").trim()
            if (text.isNotEmpty()) parts += StatusPart.Code(text)
            codeLines.clear()
        }

        content.split('\n').forEach { rawLine ->
            val line = rawLine.removeSuffix("\r")
            if (line.trim().startsWith(FENCE)) {
                if (inCode) flushCode() else flushPlain()
                inCode = !inCode
            } else if (inCode) {
                codeLines += line
            } else {
                plainLines += line
            }
        }

        if (inCode) {
            flushCode()
        } else {
            flushPlain()
        }
        return parts
    }
}
