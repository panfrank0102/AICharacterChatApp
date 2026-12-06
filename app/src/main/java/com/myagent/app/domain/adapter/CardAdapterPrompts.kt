package com.myagent.app.domain.adapter

import com.myagent.app.domain.import.CharacterCard
import com.myagent.app.network.dto.ChatMessage

/**
 * 面向轻量级模型（如 Gemini 2.0 Flash / 2.5 Flash-Lite）设计的角色卡适配 Prompt 构造器。
 *
 * 设计原则：
 * - 每个阶段职责单一、输入紧凑、输出扁平 JSON；
 * - 显式提供简短合法 JSON 范例并禁绝多余说明文字，降低轻模型格式漂移概率；
 * - 明确声明本 App 的真实能力边界（仅支持 `{{user}}` 宏、无酒馆前端 JS/正则/HTML 渲染、世界书按 `constant` + 关键词子串匹配 + `priority` 降序）。
 */
internal object CardAdapterPrompts {

    private const val ROLE_SYSTEM = "system"
    private const val ROLE_USER = "user"

    private const val APP_SPEC_BRIEF = """【目标 App 能力规范】
1. 仅支持 `{{user}}` 宏（发送时替换为用户称呼），`{{char}}` 已替换为角色名；不支持 `{{roll:...}}`、`{{color}}`、`{{getvar}}` 等酒馆宏。
2. 不支持酒馆前端正则脚本、Tampermonkey 数据库脚本、HTML/CSS/JS/<img> 页面渲染。
3. 提示词分为：前置提示词（systemPrompt，放核心人设与世界观基调）和后置提示词（postHistoryPrompt，插在对话历史末尾，放文风与输出硬约束）。
4. 世界书支持：constant=true（每轮必注入，无需关键词）、keywords（任一子串命中即注入，不区分大小写）、priority（整数，越大越靠前）。
5. 聊天页支持原生 Markdown、折叠 `<thinking>` 思考块，以及原生「状态栏优化（双请求 + StatusTemplate）」或 `<StatusBlock><details><summary>标题</summary>内容</details></StatusBlock>`。"""

    /** 阶段 1：全局人设、开场白与参数诊断。 */
    fun buildGlobalStageMessages(
        card: CharacterCard,
        analysis: CardPreAnalysis,
        options: CardAdaptationOptions,
    ): List<ChatMessage> {
        val system = """你是专业 SillyTavern 角色卡适配专家。请把输入角色卡的基础设定适配为目标 App 格式。
$APP_SPEC_BRIEF

【任务要求】
1. 整理 `systemPrompt`：保留原卡核心人设、世界观与风格，剔除酒馆插件/数据库/正则依赖与无效宏。若原卡描述为空，请依据世界书目录与开场白提炼 150~350 字简洁清晰的核心设定。
2. 整理 `postHistoryPrompt`：提炼简短的后置文风/叙事约束（若原卡无特殊要求可留空串）。**严禁**在 `systemPrompt` 或 `postHistoryPrompt` 中要求 AI 用 `<gametext>`、`<content>`、`<start>`、`<div>`、`<img>` 等酒馆前端渲染标签包裹正文（本 App 直接渲染 Markdown 正文，输出这些标签会导致界面裸露乱码）。
3. 检查 `first_mes`：若它只是“酒馆插件配置指南/CheckList/向右滑动”而非真正故事开场，设 `dropFirstMes: true`；若是真正开场白或建卡引导，设 `dropFirstMes: false`。
4. 给出合理的 `scanCount`（推荐 6~16）、`recursionDepth`（推荐 1~2）以及需剔除的残留标签 `statusStripTags`（如原卡出现 `<gametext>`、`<Status>` 等可填逗号分隔标签名，没有则留空）。
5. 只输出一个合法 JSON 对象，不要输出任何额外解释或代码块以外的文字。

【输出 JSON 格式示例】
{"systemPrompt":"...","postHistoryPrompt":"...","dropFirstMes":false,"firstMesNote":"保留原开场白","scanCount":10,"recursionDepth":2,"statusStripTags":"","diagnosisSummary":"清理了无效插件提示，提炼了核心世界观。"}"""

        val coreEntriesSummary = analysis.analyzedEntries
            .filter { it.entry.constant || it.hasHtmlOrScript || it.invalidMacros.isNotEmpty() || it.hasFormatTags }
            .take(15)
            .joinToString("\n") { item ->
                val preview = item.entry.content.replace('\n', ' ').trim().take(160)
                "- [${item.index}] ${item.entry.comment} (${item.issueTags().joinToString("/")}): $preview"
            }

        val otherTitles = analysis.analyzedEntries
            .filterNot { it.entry.constant || it.hasHtmlOrScript || it.invalidMacros.isNotEmpty() || it.hasFormatTags }
            .take(25)
            .joinToString("、") { it.entry.comment.ifBlank { "条目${it.index}" } }

        val user = buildString {
            appendLine("角色卡名称：${card.name}")
            if (card.systemPrompt.isNotBlank()) appendLine("原 system_prompt：${card.systemPrompt.take(1500)}")
            if (card.description.isNotBlank()) appendLine("原 description：${card.description.take(2000)}")
            if (card.personality.isNotBlank()) appendLine("原 personality：${card.personality.take(800)}")
            if (card.scenario.isNotBlank()) appendLine("原 scenario：${card.scenario.take(800)}")
            if (card.postHistoryInstructions.isNotBlank()) {
                appendLine("原 post_history_instructions：${card.postHistoryInstructions.take(1000)}")
            }
            if (card.firstMes.isNotBlank()) {
                appendLine("原 first_mes（长度 ${card.firstMes.length}，预检疑似插件指南=${analysis.firstMesLooksLikePluginGuide}）：")
                appendLine(card.firstMes.take(600))
            }
            if (card.alternateGreetings.isNotEmpty()) {
                appendLine("备用开场白共 ${card.alternateGreetings.size} 条，首条预览：${card.alternateGreetings.first().take(240)}")
            }
            if (analysis.detectedWrapperTags.isNotEmpty()) {
                appendLine("开场白检测到包裹标签：${analysis.detectedWrapperTags.joinToString(", ")}")
            }
            appendLine("世界书共 ${analysis.analyzedEntries.size} 条。")
            if (coreEntriesSummary.isNotBlank()) {
                appendLine("重点/常驻/含问题条目摘要：\n$coreEntriesSummary")
            }
            if (otherTitles.isNotBlank()) {
                appendLine("其余普通条目示例：$otherTitles")
            }
            appendLine("状态栏适配模式：${options.statusMode.label}")
            if (options.userNote.isNotBlank()) {
                appendLine("用户额外要求：${options.userNote}")
            }
        }

        return listOf(
            ChatMessage(ROLE_SYSTEM, system),
            ChatMessage(ROLE_USER, user),
        )
    }

    /** 阶段 2A：核心/冲突世界书小批全文精修。 */
    fun buildFullReviewBatchMessages(
        cardName: String,
        worldBrief: String,
        batch: List<AnalyzedEntry>,
        options: CardAdaptationOptions,
    ): List<ChatMessage> {
        val rewriteRule = if (options.compressVerboseWorldbook) {
            """- "rewrite"：当条目含无效宏/HTML/冲突标签，或正文冗长啰嗦（>1200字）时，清洗并精简重写为紧凑清晰的纯文本/Markdown 正文放入 `rewrittenContent`。"""
        } else {
            """- "rewrite"：仅当条目包含无效酒馆宏（如 `{{roll: d20}}`）、冲突强制标签（如 `<gametext>`）或无效前端脚本说明时，清理并重写正文放入 `rewrittenContent`；纯背景/设定条目严禁重写缩写，必须用 "keep_content"！"""
        }

        val system = """你是世界书适配专家。请逐条审阅下面这批世界书条目，使其完美适配目标 App。
$APP_SPEC_BRIEF

【每条处理规则】
1. 必须为输入中的每一个 `index` 输出且仅输出一条结果，不可遗漏，不可编造不存在的 `index`。
2. `action` 仅限三个值：
   - "drop"：仅当条目在本 App 完全无意义或有害（例如：强制输出 `<gametext>` 包裹正文、HTML `<img>` 生图协议、纯酒馆前端 UI 规则）。
   - "keep_content"：保留原正文一字不改（`rewrittenContent` 必须填空串 `""`），只优化 `title`、`keywords`、`constant`、`priority`、`enabled`。
   $rewriteRule
3. `keywords` 规范：
   - 若 `constant = false`，必须给出 3~8 个在正常中文对话中**自然会出现**的简短触发词（2~5字为佳，禁止把“政治结构与联邦间的关系”这类长章节标题当唯一关键词！）。
   - 若 `constant = true`，`keywords` 可为空数组 `[]`。
4. `constant` 规范（省 Token 核心）：
   - 只有每轮必须遵守的核心规则/文风/核心力量体系才设为 `true`；大段地理/种族/联邦/历史/公会等背景资料应尽量设为 `false` 改为精准关键词触发！
5. `priority`：整数 1~1000（数字越大注入越靠前），若原条目之间有明确的顺序包裹关系，保持相对大小。
6. 只输出合法 JSON，不要输出任何额外文字。

【输出 JSON 格式示例】
{"items":[{"index":18,"action":"drop","title":"格式","keywords":[],"constant":false,"priority":100,"enabled":false,"rewrittenContent":"","reason":"强制输出<gametext>会导致原生界面裸露标签"},{"index":4,"action":"keep_content","title":"政治结构与联邦关系","keywords":["联邦","议会","政治","外交","联盟"],"constant":false,"priority":900,"enabled":true,"rewrittenContent":"","reason":"将长标题拆分为自然触发关键词"}]}"""

        val user = buildString {
            appendLine("角色卡：$cardName")
            if (worldBrief.isNotBlank()) appendLine("世界观简介：${worldBrief.take(400)}")
            if (options.userNote.isNotBlank()) appendLine("用户额外要求：${options.userNote}")
            appendLine("\n待处理的 ${batch.size} 条世界书：")
            batch.forEach { item ->
                appendLine("---")
                appendLine("index: ${item.index}")
                appendLine("title: ${item.entry.comment.ifBlank { "条目${item.index}" }}")
                appendLine("enabled: ${item.entry.enabled}, constant: ${item.entry.constant}, priority: ${item.resolvedPriority}")
                appendLine("keywords: ${item.normalizedKeywords.joinToString(", ").ifEmpty { "(空)" }}")
                val issues = item.issueTags()
                if (issues.isNotEmpty()) appendLine("预检标记: ${issues.joinToString("；")}")
                appendLine("content:")
                // 单条极端超长保护（>5000字截断展示给模型提词，落库时 keep_content 仍保留完整原文）
                val contentForLlm = if (!options.compressVerboseWorldbook && item.entry.content.length > 5000) {
                    item.entry.content.take(4500) + "\n...(后略，共 ${item.entry.content.length} 字)"
                } else {
                    item.entry.content
                }
                appendLine(contentForLlm)
            }
        }

        return listOf(
            ChatMessage(ROLE_SYSTEM, system),
            ChatMessage(ROLE_USER, user),
        )
    }

    /** 阶段 2B：禁用百科条目轻量元数据审查（不回吐正文）。 */
    fun buildDisabledMetaBatchMessages(
        cardName: String,
        batch: List<AnalyzedEntry>,
    ): List<ChatMessage> {
        val system = """你是世界书整理助手。下面是一批原卡中处于「关闭状态」的世界书条目。
在酒馆中，很多角色/地点/势力百科之所以关闭是因为原卡用了填表插件；但在本 App 中，普通条目只有在对话命中关键词时才会注入（平时 0 Token 消耗）。

【任务】
为每个输入 `index` 判断：
- 若属于常规角色、地点、势力、设定百科：设 `enabled: true`，并确保 `keywords` 是 2~6 个简短自然的触发词（保留原有好词、补充常见简称）；
- 若明显属于“性转/选开/弃用/关了/测试/重复版本”：保持 `enabled: false`；
- 不修改正文，只输出极简 JSON 对象。

【输出 JSON 格式示例】
{"items":[{"index":1,"enabled":true,"keywords":["霍雨浩","雨浩","灵眸"],"reason":"核心角色百科，按关键词按需触发"},{"index":36,"enabled":false,"keywords":["霍雨儿"],"reason":"性转可选版本，保持关闭"}]}"""

        val user = buildString {
            appendLine("角色卡：$cardName")
            appendLine("待审查的 ${batch.size} 条关闭条目：")
            batch.forEach { item ->
                val snippet = item.entry.content.replace('\n', ' ').trim().take(140)
                appendLine(
                    "- index=${item.index} | title=${item.entry.comment} | keys=[${item.normalizedKeywords.joinToString(",")}] | snippet=$snippet",
                )
            }
        }

        return listOf(
            ChatMessage(ROLE_SYSTEM, system),
            ChatMessage(ROLE_USER, user),
        )
    }

    /** 阶段 3：状态栏专项提取。 */
    fun buildStatusStageMessages(
        cardName: String,
        worldBrief: String,
        statusSources: List<AnalyzedEntry>,
        fallbackRuleSources: List<AnalyzedEntry>,
        statusMode: StatusAdaptationMode,
    ): List<ChatMessage> {
        val sources = if (statusSources.isNotEmpty()) statusSources else fallbackRuleSources.take(4)

        val system = when (statusMode) {
            StatusAdaptationMode.OPTIMIZED_TEMPLATE -> """你是角色扮演状态栏设计专家。请根据原卡状态栏或世界观规则，提取出一份适配目标 App「状态栏优化（双请求）」的清晰 `StatusTemplate`。

【严格规范】
1. `sections` 包含 2~5 个分区，每个分区包含 2~7 个字段（`name` 简短清晰，`hint` 写简短填写规则，`initial` 给出合理初始值，例如 `"100/100"`、`"待觉醒"`；涉及血量/体力/魂力/好感等数值建议用 `当前/上限` 形式以自动渲染进度条）。
   - 注意：若是世界观/RPG 沙盒卡（由玩家自定义主角），主角姓名/武魂/种族/职业等字段的 `initial` 必须填 `"待定"` 或通用初始值，严禁写死某位原著/NPC 名字！
2. `statusBarInstruction` 可填 1~2 句简短的数值变化/更新补充要求（无特殊要求留空串）。
3. `statusStripTags` 填写原卡正文里可能残留的旧状态标签名（逗号分隔，如 `"Status, gametext"`，没有则留空）。
4. 只输出一个合法 JSON 对象，不要输出多余说明。

【输出 JSON 格式示例】
{"sections":[{"title":"世界信息","fields":[{"name":"时间与天气","hint":"当前时段与天气","initial":"清晨 · 晴"},{"name":"当前位置","hint":"所在城市与具体场景","initial":"未知"}]},{"title":"角色状态","fields":[{"name":"身份/境界","hint":"当前修为或职业","initial":"初入江湖"},{"name":"生命值","hint":"0~100，随战斗增减","initial":"100/100"},{"name":"当前装备","hint":"主武器与护甲","initial":"布衣"}]}],"statusBarInstruction":"生命值随战斗增减，范围为0/100~100/100。","statusStripTags":"Status","note":"已提取2个状态栏分区共5个字段"}"""

            StatusAdaptationMode.SINGLE_REQUEST_BLOCK -> """你是角色扮演状态栏设计专家。请把原卡状态栏或核心属性转换为目标 App 单请求模式原生支持的 `<StatusBlock>` 规则条目。

【严格规范】
1. 必须使用标准标签：`<StatusBlock>` 包裹若干 `<details><summary>分区标题</summary>...</details>`。
2. 分区内部用简洁的 `键：值` 列表（不要使用无效酒馆宏 `{{color}}` 等，数值建议 `当前/上限`），不要使用 `<Status>` 或 HTML `<div>`。
3. 输出合法 JSON 对象：`{"title":"状态栏规范","content":"...","note":"..."}`，只输出 JSON。"""

            StatusAdaptationMode.KEEP_ORIGINAL -> ""
        }

        val user = buildString {
            appendLine("角色卡：$cardName")
            if (worldBrief.isNotBlank()) appendLine("世界观简介：${worldBrief.take(500)}")
            if (statusSources.isNotEmpty()) {
                appendLine("原卡状态栏/属性相关条目：")
            } else {
                appendLine("原卡未包含纯文本状态栏（原卡可能使用前端填表插件），请根据以下核心规则设计最契合本世界观的原生状态栏：")
            }
            sources.forEach { item ->
                appendLine("---")
                appendLine("标题：${item.entry.comment}")
                appendLine(item.entry.content.take(3200))
            }
        }

        return listOf(
            ChatMessage(ROLE_SYSTEM, system),
            ChatMessage(ROLE_USER, user),
        )
    }

    /** 单批 JSON 解析失败时的轻量纠错重试提示。 */
    fun buildJsonRepairMessage(rawOutput: String, errorHint: String): ChatMessage = ChatMessage(
        role = ROLE_USER,
        content = "你刚才的回复无法解析为合法 JSON（原因：$errorHint）。请不要解释，严格按前面要求的 JSON 结构重新输出完整且闭合的纯 JSON 对象。",
    )
}
