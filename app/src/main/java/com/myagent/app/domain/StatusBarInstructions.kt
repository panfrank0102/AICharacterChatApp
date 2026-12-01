package com.myagent.app.domain

import com.myagent.app.domain.statusbar.StatusTemplate

/**
 * 状态栏优化功能的内置指令文本与解析工具。
 *
 * 会话里可以自定义这两条临时指令；自定义内容为空白时使用这里的默认文本。
 * 会话还可以定义「自定义状态栏」（[StatusTemplate]），此时状态栏请求的指令由结构自动生成。
 * 这两条指令只作为对应请求的临时 system 消息追加，不写入数据库、不进入历史消息。
 */
object StatusBarInstructions {

    /** 正文请求的默认附加指令：要求模型只输出正文。 */
    const val DEFAULT_BODY_INSTRUCTION =
        "【本次回复要求】只输出正文剧情，不要输出 <StatusBlock> 状态栏或任何状态栏标记；" +
            "状态栏会由另一次请求单独生成。"

    /** 状态栏请求的默认附加指令：要求模型只输出更新后的状态栏。 */
    const val DEFAULT_STATUS_INSTRUCTION =
        "根据以上对话，输出本回合结束后的最新 <StatusBlock> 状态栏。" +
            "只输出 <StatusBlock>…</StatusBlock> 标记，不要输出任何其他内容；" +
            "保留原有全部分区（如世界信息、各角色状态等）并按本回合发生的变化更新。"

    /** 解析正文请求实际使用的指令：自定义内容空白时回落到默认文本。 */
    fun resolveBodyInstruction(custom: String): String =
        custom.ifBlank { DEFAULT_BODY_INSTRUCTION }

    /**
     * 解析正文请求实际使用的指令（含正文剔除标签）。
     *
     * 自定义内容空白且配置了剔除标签时，在默认指令后补一句"同样不要输出这些标签"，
     * 让模型尽量不要写出角色卡自带的状态栏标签；自定义内容原样使用。
     *
     * @param custom 会话里保存的自定义正文指令。
     * @param stripTags 已规范化的正文剔除标签名。
     */
    fun resolveBodyInstruction(custom: String, stripTags: List<String>): String {
        if (custom.isNotBlank() || stripTags.isEmpty()) return resolveBodyInstruction(custom)
        val tags = stripTags.joinToString("、") { tag -> "<$tag>" }
        return DEFAULT_BODY_INSTRUCTION + "同样不要输出 $tags 标签及其内容。"
    }

    /** 解析状态栏请求实际使用的指令：自定义内容空白时回落到默认文本。 */
    fun resolveStatusInstruction(custom: String): String =
        custom.ifBlank { DEFAULT_STATUS_INSTRUCTION }

    /**
     * 解析状态栏请求实际使用的指令（含自定义状态栏）。
     *
     * - 未定义自定义状态栏（[template] 为 null 或无有效字段）：同 [resolveStatusInstruction]；
     * - 已定义：使用 [buildTemplateInstruction] 按结构生成；会话里另存的文本指令若不是空白、
     *   也不等于内置默认指令，则作为"补充要求"追加在末尾。
     *
     * @param custom 会话里保存的自定义状态栏指令。
     * @param template 会话的自定义状态栏定义。
     */
    fun resolveStatusInstruction(custom: String, template: StatusTemplate?): String {
        if (template == null || !template.isActive) return resolveStatusInstruction(custom)
        val generated = buildTemplateInstruction(template)
        val extra = custom.trim()
        return if (extra.isEmpty() || extra == DEFAULT_STATUS_INSTRUCTION) {
            generated
        } else {
            generated + "\n\n补充要求：" + extra
        }
    }

    /**
     * 按自定义状态栏结构生成状态栏请求的指令。
     *
     * 指令包含：输出格式（固定的 `<StatusBlock><details><summary>…` 骨架与逐行"字段名：值"）、
     * 每个字段的填写说明与初始值、取值规则（以上一条状态栏为基础更新；首次生成按初始值/推断）。
     * 字段与分区被要求固定，不得增删改名。
     *
     * @param template 自定义状态栏定义（应已 [StatusTemplate.normalized]）。
     */
    fun buildTemplateInstruction(template: StatusTemplate): String {
        val text = StringBuilder()
        text.append("根据以上对话，输出本回合结束后的最新状态栏。")
        text.append("只输出 <StatusBlock>…</StatusBlock> 标记，不要输出任何其他内容；")
        text.append("必须严格按下面的结构输出，不得增加、删除、改名或调换分区与字段。\n\n")

        text.append("输出格式：\n<StatusBlock>\n")
        template.sections.forEach { section ->
            text.append("<details><summary>").append(section.title).append("</summary>\n")
            section.fields.forEach { field -> text.append(field.name).append("：…\n") }
            text.append("</details>\n")
        }
        text.append("</StatusBlock>\n\n")

        text.append("格式说明：每个分区对应一个 <details> 块，<summary> 内是分区标题；")
        text.append("分区内每个字段独占一行，写成“字段名：值”（把“…”换成实际的值），值尽量简短、一行写完；")
        text.append("不要使用代码围栏。\n\n")

        text.append("字段说明：\n")
        template.sections.forEach { section ->
            text.append("【").append(section.title).append("】\n")
            section.fields.forEach { field ->
                text.append("- ").append(field.name)
                if (field.hint.isNotBlank()) text.append("：").append(field.hint)
                if (field.initial.isNotBlank()) text.append("（初始值：").append(field.initial).append("）")
                text.append('\n')
            }
        }

        text.append("\n取值规则：以上一条状态栏中的值为基础，按本回合剧情发生的变化更新；")
        text.append("对话中还没有任何状态栏（首次生成）时，有初始值的字段以初始值为起点，")
        text.append("再按本回合剧情的变化调整（没有变化就保持初始值），")
        text.append("其余字段根据角色设定、开场白与已发生的剧情推断合理的值。")
        return text.toString()
    }

    /**
     * 计算状态栏请求使用的思考强度。
     *
     * - 会话未开启「强制不思考」：完全沿用预设的思考强度（含 null = 不设置）；
     * - 开启「强制不思考」：仅当预设本身已设置思考强度时才使用 "none"；
     *   若预设为「不设置」（null），保持不发送该参数，以兼容不支持思考强度的模型。
     */
    fun resolveStatusReasoningEffort(presetEffort: String?, forceNoThinking: Boolean): String? {
        if (!forceNoThinking) return presetEffort
        return if (presetEffort == null) null else REASONING_EFFORT_NONE
    }

    /** 关闭思考模式的 reasoning_effort 取值。 */
    const val REASONING_EFFORT_NONE = "none"
}
