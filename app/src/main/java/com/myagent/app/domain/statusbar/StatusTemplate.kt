package com.myagent.app.domain.statusbar

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 自定义状态栏中的一个字段。
 *
 * 状态栏最终显示为 "名称：值" 的文本行；字段本身只描述「叫什么、怎么填、初始是什么」。
 *
 * @property name 字段名称，如"好感度"。
 * @property hint 填写说明，发给模型作为取值规则，如"0~100 的整数，随互动增减"；可空。
 * @property initial 初始值；非空时首次生成状态栏直接使用，空则由模型根据角色设定与开场白推断。
 */
@Serializable
data class StatusField(
    val name: String,
    val hint: String = "",
    val initial: String = "",
)

/**
 * 自定义状态栏中的一个分区，对应显示时的一个可折叠分区。
 *
 * @property title 分区标题，如"角色状态"。
 * @property fields 分区内的字段，按顺序显示。
 */
@Serializable
data class StatusTemplateSection(
    val title: String,
    val fields: List<StatusField> = emptyList(),
)

/**
 * 用户在会话设置里定义的状态栏结构（分区 + 固定字段）。
 *
 * 以 JSON 文本存放在会话里；为空（[isActive] 为 false）时状态栏优化沿用内置/自定义文本指令。
 * 状态栏请求由 [com.myagent.app.domain.StatusBarInstructions.buildTemplateInstruction]
 * 按本结构生成指令，模型输出的仍是 `<StatusBlock><details><summary>…` 格式，
 * 因此解析与显示逻辑无需区分来源。
 *
 * @property sections 分区列表，按顺序显示。
 */
@Serializable
data class StatusTemplate(
    val sections: List<StatusTemplateSection> = emptyList(),
) {

    /** 是否有效：至少存在一个含字段的分区。无效模板视为"未定义"。 */
    val isActive: Boolean
        get() = sections.any { section -> section.fields.isNotEmpty() }

    /** 字段总数。 */
    val fieldCount: Int
        get() = sections.sumOf { section -> section.fields.size }

    /**
     * 清洗后的模板：去除首尾空白与会破坏标记格式的字符（换行、尖括号）、
     * 丢弃名称为空的字段与没有字段的分区；分区标题为空时使用"状态"。
     */
    fun normalized(): StatusTemplate {
        val cleaned = sections.mapNotNull { section ->
            val fields = section.fields.mapNotNull { field ->
                val name = cleanInline(field.name)
                if (name.isEmpty()) {
                    null
                } else {
                    StatusField(
                        name = name,
                        hint = cleanInline(field.hint),
                        initial = cleanInline(field.initial),
                    )
                }
            }
            if (fields.isEmpty()) {
                null
            } else {
                StatusTemplateSection(
                    title = cleanInline(section.title).ifEmpty { DEFAULT_SECTION_TITLE },
                    fields = fields,
                )
            }
        }
        return StatusTemplate(cleaned)
    }

    /** 序列化为落库用的 JSON 文本；无效模板返回空串（表示未定义）。 */
    fun toJson(): String {
        val cleaned = normalized()
        return if (cleaned.isActive) JSON.encodeToString(serializer(), cleaned) else ""
    }

    companion object {

        /** 分区标题为空时使用的默认标题。 */
        const val DEFAULT_SECTION_TITLE = "状态"

        private val JSON = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        /**
         * 解析落库的 JSON 文本。
         *
         * @return 清洗后的模板；文本为空、格式损坏或没有有效字段时返回 null（视为未定义）。
         */
        fun parse(json: String): StatusTemplate? {
            if (json.isBlank()) return null
            return try {
                JSON.decodeFromString(serializer(), json).normalized().takeIf { it.isActive }
            } catch (error: Exception) {
                null
            }
        }

        /** 去掉换行与尖括号并裁剪空白，保证内容可安全放进单行标记。 */
        private fun cleanInline(text: String): String =
            text.replace('\r', ' ')
                .replace('\n', ' ')
                .replace("<", "")
                .replace(">", "")
                .trim()
    }
}
