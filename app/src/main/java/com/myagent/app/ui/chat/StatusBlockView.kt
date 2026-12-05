package com.myagent.app.ui.chat

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.myagent.app.domain.chat.ChatMarkdownParser
import com.myagent.app.domain.chat.InlineSpan
import com.myagent.app.domain.chat.MarkdownBlock
import com.myagent.app.domain.statusbar.ChatContentBlock
import com.myagent.app.domain.statusbar.StatusBlockParser
import com.myagent.app.domain.statusbar.StatusEntryLine
import com.myagent.app.domain.statusbar.StatusLineParser
import com.myagent.app.domain.statusbar.StatusPart
import com.myagent.app.domain.statusbar.StatusSection
import com.myagent.app.ui.theme.ChatPalette
import com.myagent.app.ui.theme.LocalChatFontScale
import com.myagent.app.ui.theme.LocalChatPalette

/** 状态栏正文使用的行高，比默认 bodySmall 稍大，便于阅读多行文本。 */
private val PanelBodyLineHeight = 19.sp

/**
 * 渲染一条聊天消息内容：轻量级 Markdown 正文 + HUD 风格状态栏面板。
 *
 * 消息中的 `<StatusBlock>` 标记会被解析为卡片式状态栏，其余内容按角色扮演 Markdown 渲染；
 * 未闭合或无法识别的标记会退化为普通文本，保证不丢内容。
 *
 * @param content 消息原文。
 * @param streamingStatusText 状态栏优化中尚未完成的流式状态栏原文；
 * 非空时在正文后渐进渲染状态栏面板（收到开标签即建面板、内容随流填充、结束标签不显示）。
 * @param isStreamingBody 是否正在流式输出正文（为 true 时末尾显示柔和闪烁光标）。
 * @param enableMarkdown 是否启用轻量级 Markdown 富文本排版（AI 回复开启，用户消息可选开启）。
 * @param modifier 作用于整个内容列的修饰符（例如气泡内边距）。
 */
@Composable
internal fun ChatMessageContent(
    content: String,
    modifier: Modifier = Modifier,
    streamingStatusText: String = "",
    isStreamingBody: Boolean = false,
    enableMarkdown: Boolean = true,
) {
    val blocks = remember(content, isStreamingBody) {
        StatusBlockParser.parse(content, streaming = isStreamingBody)
    }
    val fontScale = LocalChatFontScale.current
    val baseBody = MaterialTheme.typography.bodyMedium
    val scaledBody = remember(baseBody, fontScale) {
        baseBody.copy(
            fontSize = baseBody.fontSize * fontScale,
            lineHeight = baseBody.lineHeight * fontScale,
        )
    }

    val cursorAlpha = if (isStreamingBody) {
        val transition = rememberInfiniteTransition(label = "streaming_cursor")
        val alpha by transition.animateFloat(
            initialValue = 1f,
            targetValue = 0.2f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 550),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "cursor_alpha",
        )
        alpha
    } else {
        0f
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (blocks.isEmpty() && isStreamingBody && streamingStatusText.isEmpty()) {
            StreamingCursorPlaceholder(alpha = cursorAlpha, style = scaledBody)
        }

        val lastTextIndex = blocks.indexOfLast { it is ChatContentBlock.Text }
        blocks.forEachIndexed { index, block ->
            when (block) {
                is ChatContentBlock.Text -> {
                    val showCursorHere = isStreamingBody &&
                        streamingStatusText.isEmpty() &&
                        index == lastTextIndex
                    if (enableMarkdown) {
                        MarkdownTextBlock(
                            rawText = block.text,
                            bodyStyle = scaledBody,
                            showCursor = showCursorHere,
                            cursorAlpha = cursorAlpha,
                        )
                    } else {
                        Text(
                            text = block.text,
                            style = scaledBody,
                        )
                    }
                }

                is ChatContentBlock.Thinking -> ThinkingCollapseCard(block = block)

                is ChatContentBlock.StatusPanel -> StatusPanelCard(panel = block)
            }
        }

        if (streamingStatusText.isNotEmpty()) {
            StreamingStatusPanel(statusText = streamingStatusText)
        }
    }
}

/** 流式首字尚未到达时的呼吸光标占位。 */
@Composable
private fun StreamingCursorPlaceholder(alpha: Float, style: TextStyle) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "▌",
            style = style,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.alpha(alpha),
        )
        Text(
            text = "正在构思回复…",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.alpha(0.75f),
        )
    }
}

/** 渲染一段经过 [ChatMarkdownParser] 解析的富文本块。 */
@Composable
private fun MarkdownTextBlock(
    rawText: String,
    bodyStyle: TextStyle,
    showCursor: Boolean,
    cursorAlpha: Float,
) {
    val chatPalette = LocalChatPalette.current
    val cursorColor = MaterialTheme.colorScheme.primary.copy(alpha = cursorAlpha)
    val mdBlocks = remember(rawText) { ChatMarkdownParser.parseBlocks(rawText) }

    if (mdBlocks.isEmpty()) {
        if (showCursor) {
            Text(
                text = "▌",
                style = bodyStyle,
                color = cursorColor,
            )
        }
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        mdBlocks.forEachIndexed { idx, block ->
            val isLast = idx == mdBlocks.lastIndex
            val appendCursor = showCursor && isLast
            when (block) {
                is MarkdownBlock.Heading -> {
                    val headingStyle = when (block.level) {
                        1 -> bodyStyle.copy(
                            fontSize = bodyStyle.fontSize * 1.24f,
                            lineHeight = bodyStyle.lineHeight * 1.2f,
                            fontWeight = FontWeight.Bold,
                        )

                        2 -> bodyStyle.copy(
                            fontSize = bodyStyle.fontSize * 1.14f,
                            lineHeight = bodyStyle.lineHeight * 1.14f,
                            fontWeight = FontWeight.SemiBold,
                        )

                        else -> bodyStyle.copy(
                            fontSize = bodyStyle.fontSize * 1.06f,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        text = buildInlineAnnotated(
                            spans = block.spans,
                            chatPalette = chatPalette,
                            appendCursor = appendCursor,
                            cursorColor = cursorColor,
                        ),
                        style = headingStyle,
                    )
                }

                is MarkdownBlock.Quote -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .clip(RoundedCornerShape(8.dp))
                            .background(chatPalette.quoteBackground)
                            .padding(end = 10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .fillMaxHeight()
                                .background(chatPalette.quoteBar),
                        )
                        Text(
                            text = buildMultiLineAnnotated(
                                lines = block.lines,
                                chatPalette = chatPalette,
                                appendCursor = appendCursor,
                                cursorColor = cursorColor,
                            ),
                            style = bodyStyle.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                            modifier = Modifier.padding(start = 10.dp, top = 6.dp, bottom = 6.dp),
                        )
                    }
                }

                is MarkdownBlock.Divider -> {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                        thickness = 0.8.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                }

                is MarkdownBlock.CodeBlock -> {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp),
                        color = chatPalette.inlineCodeBackground,
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            if (block.language.isNotBlank()) {
                                Text(
                                    text = block.language,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(bottom = 4.dp),
                                )
                            }
                            Text(
                                text = if (appendCursor) block.code + "▌" else block.code,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    lineHeight = 19.sp,
                                ),
                            )
                        }
                    }
                }

                is MarkdownBlock.ListItem -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = block.marker,
                            style = bodyStyle.copy(
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            ),
                            modifier = Modifier.padding(start = 2.dp),
                        )
                        Text(
                            text = buildInlineAnnotated(
                                spans = block.spans,
                                chatPalette = chatPalette,
                                appendCursor = appendCursor,
                                cursorColor = cursorColor,
                            ),
                            style = bodyStyle,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is MarkdownBlock.Paragraph -> {
                    Text(
                        text = buildMultiLineAnnotated(
                            lines = block.lines,
                            chatPalette = chatPalette,
                            appendCursor = appendCursor,
                            cursorColor = cursorColor,
                        ),
                        style = bodyStyle,
                    )
                }
            }
        }
    }
}

private fun buildMultiLineAnnotated(
    lines: List<List<InlineSpan>>,
    chatPalette: ChatPalette,
    appendCursor: Boolean,
    cursorColor: Color,
): AnnotatedString = buildAnnotatedString {
    lines.forEachIndexed { lineIdx, spans ->
        if (lineIdx > 0) append('\n')
        appendInlineSpans(spans, chatPalette)
    }
    if (appendCursor) {
        withStyle(SpanStyle(color = cursorColor)) {
            append("▌")
        }
    }
}

private fun buildInlineAnnotated(
    spans: List<InlineSpan>,
    chatPalette: ChatPalette,
    appendCursor: Boolean,
    cursorColor: Color,
): AnnotatedString = buildAnnotatedString {
    appendInlineSpans(spans, chatPalette)
    if (appendCursor) {
        withStyle(SpanStyle(color = cursorColor)) {
            append("▌")
        }
    }
}

private fun AnnotatedString.Builder.appendInlineSpans(
    spans: List<InlineSpan>,
    chatPalette: ChatPalette,
) {
    spans.forEach { span ->
        when (span) {
            is InlineSpan.Text -> append(span.text)
            is InlineSpan.Bold -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                append(span.text)
            }

            is InlineSpan.Italic -> withStyle(
                SpanStyle(
                    fontStyle = FontStyle.Italic,
                    color = chatPalette.actionItalicText,
                ),
            ) {
                append(span.text)
            }

            is InlineSpan.BoldItalic -> withStyle(
                SpanStyle(
                    fontWeight = FontWeight.SemiBold,
                    fontStyle = FontStyle.Italic,
                    color = chatPalette.actionItalicText,
                ),
            ) {
                append(span.text)
            }

            is InlineSpan.Strikethrough -> withStyle(
                SpanStyle(
                    textDecoration = TextDecoration.LineThrough,
                    color = chatPalette.actionItalicText,
                ),
            ) {
                append(span.text)
            }

            is InlineSpan.InlineCode -> withStyle(
                SpanStyle(
                    fontFamily = FontFamily.Monospace,
                    background = chatPalette.inlineCodeBackground,
                ),
            ) {
                append(" ${span.text} ")
            }
        }
    }
}

/**
 * 状态栏优化·流式阶段的状态栏面板：
 * 一旦收到 `<StatusBlock>` 开标签即渲染面板（空面板也显示"状态栏 · 更新中"），
 * 分区与内容随增量持续填充；`</StatusBlock>` 不显示。
 */
@Composable
private fun StreamingStatusPanel(statusText: String) {
    val sections = remember(statusText) { StatusBlockParser.parseStreamingStatus(statusText) }
    if (!StatusBlockParser.isStatusBlockStarted(statusText)) return
    StatusPanelCard(
        panel = ChatContentBlock.StatusPanel(sections),
        streaming = true,
    )
}

/**
 * HUD 风格状态栏卡片：带标题头、强调色竖条、平滑折叠动画，支持智能键值对与进度条识别。
 *
 * @param panel 已解析出的状态栏面板数据。
 * @param streaming 是否处于流式填充中（标题附带呼吸指示点；空面板也渲染）。
 */
@Composable
private fun StatusPanelCard(
    panel: ChatContentBlock.StatusPanel,
    streaming: Boolean = false,
) {
    if (panel.sections.isEmpty() && !streaming) return

    val chatPalette = LocalChatPalette.current
    var expanded by rememberSaveable { mutableStateOf(true) }
    val shape = RoundedCornerShape(12.dp)

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(),
        shape = shape,
        color = chatPalette.statusPanelContainer,
        border = BorderStroke(1.dp, chatPalette.statusPanelBorder),
    ) {
        Column {
            // HUD 标题头
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(chatPalette.statusPanelHeader)
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(14.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(chatPalette.statusPanelAccent),
                )
                Text(
                    text = "状态栏",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (streaming) {
                    PulsingStatusBadge(accentColor = chatPalette.statusPanelAccent)
                }
                Spacer(modifier = Modifier.weight(1f))
                if (panel.sections.isNotEmpty() && !expanded) {
                    Text(
                        text = "${panel.sections.size} 项",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    imageVector = expandIcon(expanded),
                    contentDescription = if (expanded) "折叠状态栏" else "展开状态栏",
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (expanded && panel.sections.isNotEmpty()) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    panel.sections.forEachIndexed { idx, section ->
                        if (idx > 0) {
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = chatPalette.statusPanelBorder,
                            )
                        }
                        StatusSectionView(section = section)
                    }
                }
            }
        }
    }
}

/**
 * 思维链折叠卡片（`<thinking>` / `<think>`）：默认收起为单行摘要，点击可展开查看完整推理过程；
 * 流式思考阶段显示呼吸指示点，避免大段后台算草纸直接刷屏。
 */
@Composable
private fun ThinkingCollapseCard(block: ChatContentBlock.Thinking) {
    val chatPalette = LocalChatPalette.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    val singleLinePreview = remember(block.text) {
        block.text.replace('\n', ' ').trim()
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize()
            .clip(RoundedCornerShape(10.dp))
            .clickable { expanded = !expanded },
        shape = RoundedCornerShape(10.dp),
        color = chatPalette.quoteBackground,
        border = BorderStroke(0.6.dp, chatPalette.statusPanelBorder),
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "思考过程",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (block.inProgress) {
                    PulsingStatusBadge(
                        accentColor = MaterialTheme.colorScheme.primary,
                        label = "思考中",
                    )
                    Spacer(modifier = Modifier.weight(1f))
                } else if (!expanded && singleLinePreview.isNotEmpty()) {
                    Text(
                        text = singleLinePreview,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
                Icon(
                    imageVector = expandIcon(expanded),
                    contentDescription = if (expanded) "收起思考过程" else "展开思考过程",
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (expanded && block.text.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = block.text,
                    style = MaterialTheme.typography.bodySmall.copy(
                        lineHeight = PanelBodyLineHeight,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 流式更新状态栏或思维链时的呼吸圆点与轻提示。 */
@Composable
private fun PulsingStatusBadge(
    accentColor: Color,
    label: String = "更新中",
) {
    val transition = rememberInfiniteTransition(label = "status_pulse")
    val pulseAlpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 700),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse_alpha",
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .alpha(pulseAlpha)
                .clip(CircleShape)
                .background(accentColor),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = accentColor,
        )
    }
}

/**
 * 状态栏中的单个分区：标题行点击可折叠，默认展开；
 * 展开时对普通文本智能识别键值对与迷你进度条，代码块保持等宽样式。
 */
@Composable
private fun StatusSectionView(section: StatusSection) {
    val chatPalette = LocalChatPalette.current
    var expanded by rememberSaveable { mutableStateOf(true) }

    Column(modifier = Modifier.animateContentSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(chatPalette.statusPanelAccent.copy(alpha = 0.75f)),
            )
            Text(
                text = section.title.ifBlank { "详情" },
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Icon(
                imageVector = expandIcon(expanded),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (expanded) {
            Column(
                modifier = Modifier.padding(top = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                section.parts.forEach { part ->
                    when (part) {
                        is StatusPart.Plain -> StatusPlainPart(text = part.text)

                        is StatusPart.Code -> {
                            // 许多酒馆卡（如艾诺迪亚）把状态栏键值列表包在 ``` 围栏里，若识别到键值行则同样启用 HUD 排版。
                            val parsedLines = remember(part.text) { StatusLineParser.parse(part.text) }
                            val hasKeyValue = parsedLines.any { it is StatusEntryLine.KeyValue }
                            if (hasKeyValue) {
                                StatusPlainPart(text = part.text)
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(chatPalette.inlineCodeBackground)
                                        .padding(8.dp),
                                ) {
                                    Text(
                                        text = part.text,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            lineHeight = PanelBodyLineHeight,
                                        ),
                                        fontFamily = FontFamily.Monospace,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 将状态栏普通文本按行识别为键值项（可选迷你进度条）或普通段落。 */
@Composable
private fun StatusPlainPart(text: String) {
    val lines = remember(text) { StatusLineParser.parse(text) }
    val chatPalette = LocalChatPalette.current

    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        lines.forEach { entry ->
            when (entry) {
                is StatusEntryLine.KeyValue -> {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = entry.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 1.dp),
                            )
                            Text(
                                text = entry.value,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    lineHeight = PanelBodyLineHeight,
                                    fontWeight = FontWeight.Medium,
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        val progress = entry.progress
                        if (progress != null) {
                            val barColor = when {
                                progress >= 0.65f -> chatPalette.progressHigh
                                progress >= 0.35f -> chatPalette.progressMid
                                else -> chatPalette.progressLow
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(chatPalette.progressTrack),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(progress.coerceIn(0f, 1f))
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(barColor),
                                )
                            }
                        }
                    }
                }

                is StatusEntryLine.Plain -> Text(
                    text = entry.text,
                    style = MaterialTheme.typography.bodySmall.copy(
                        lineHeight = PanelBodyLineHeight,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/** 根据折叠状态返回标题箭头图标。 */
private fun expandIcon(expanded: Boolean): ImageVector =
    if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown
