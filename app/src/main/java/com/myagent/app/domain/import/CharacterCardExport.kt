package com.myagent.app.domain.import

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement

/**
 * 导出用的角色卡组装器（纯函数，可单元测试）。
 *
 * 输出 SillyTavern 角色卡 V3（`chara_card_v3`）格式的 JSON 文本：
 * - 卡字段来自会话与当前世界书；
 * - 聊天记录与会话设置放在 `extensions.myagent_chat`（仅本应用读写，其他工具忽略但保留）。
 */
data class CharacterCardExportInput(
    val title: String,
    val systemPrompt: String,
    val postHistoryPrompt: String,
    val settings: CharacterCardChatSettings,
    val worldBookEntries: List<WorldBookExportEntry> = emptyList(),
    val messages: List<CharacterCardChatMessage> = emptyList(),
)

/**
 * 导出用的世界书条目（由数据库实体映射而来）。
 *
 * @property title 条目备注（写入卡片的 comment/name）
 * @property keywords 关键词列表（无关键词条目导出为空列表）
 * @property content 条目正文
 * @property priority 优先级
 * @property enabled 是否启用
 */
data class WorldBookExportEntry(
    val title: String,
    val keywords: List<String>,
    val content: String,
    val priority: Int,
    val enabled: Boolean,
    val constant: Boolean = false,
)

/**
 * 角色卡 JSON 组装器。
 */
object CharacterCardBuilder {

    /** 导出用 JSON 配置：美化缩进、保留默认值、省略 null。 */
    internal val EXPORT_JSON = Json {
        prettyPrint = true
        prettyPrintIndent = "  "
        encodeDefaults = true
        explicitNulls = false
    }

    /** 聊天记录扩展在卡片 extensions 中的键名。 */
    const val CHAT_EXTENSION_KEY = "myagent_chat"

    /** 卡片规范的 V3 标识。 */
    private const val SPEC = "chara_card_v3"

    /** 卡片规范的 V3 版本号。 */
    private const val SPEC_VERSION = "3.0"

    /**
     * 组装角色卡 JSON。
     *
     * @param input 会话、世界书与聊天记录的快照
     * @param includeChat 是否把聊天记录与会话设置写入 extensions（false 时导出纯角色卡）
     * @return 美化缩进后的 UTF-8 JSON 文本
     */
    fun buildJson(input: CharacterCardExportInput, includeChat: Boolean): String {
        val firstMes = input.messages.firstOrNull { message -> message.role == "assistant" }?.content.orEmpty()
        val book = if (input.worldBookEntries.isEmpty()) {
            null
        } else {
            CharacterBookData(
                name = input.title,
                scanDepth = input.settings.scanCount,
                recursiveScanning = input.settings.recursionDepth > 0,
                entries = input.worldBookEntries.mapIndexed { index, entry ->
                    BookEntryData(
                        id = index + 1,
                        keys = entry.keywords,
                        comment = entry.title,
                        name = entry.title,
                        content = entry.content,
                        constant = entry.constant,
                        selective = entry.keywords.isNotEmpty(),
                        priority = entry.priority,
                        insertionOrder = entry.priority,
                        enabled = entry.enabled,
                    )
                },
            )
        }
        val extensions: JsonObject = if (includeChat) {
            JsonObject(
                mapOf(
                    CHAT_EXTENSION_KEY to EXPORT_JSON.encodeToJsonElement(
                        ChatExtensionData(
                            settings = SettingsData.from(input.settings),
                            messages = input.messages.map { message ->
                                MessageData(
                                    role = message.role,
                                    content = message.content,
                                    summary = message.summary,
                                    branches = message.branches,
                                    createdAt = message.createdAt,
                                )
                            },
                        ),
                    ),
                ),
            )
        } else {
            JsonObject(emptyMap())
        }

        val card = CardEnvelope(
            spec = SPEC,
            specVersion = SPEC_VERSION,
            data = CardData(
                name = input.title,
                description = input.systemPrompt,
                firstMes = firstMes,
                postHistoryInstructions = input.postHistoryPrompt,
                characterBook = book,
                extensions = extensions,
            ),
        )
        return EXPORT_JSON.encodeToString(CardEnvelope.serializer(), card)
    }

    /**
     * 组装「AI 自动适配后的角色卡」V3 JSON：
     * - 完整保留角色卡名称、创作者、版本、前后置提示词、开场白（firstMes + alternateGreetings）与世界书；
     * - 将推荐的会话配置（含状态栏优化、自定义 StatusTemplate、剔除标签、扫描参数）写入 `extensions.myagent_chat.settings`
     *   （`messages` 为空），重新导入本应用时可零配置自动恢复状态栏与扫描参数；
     * - 自动丢弃原卡中本应用不支持的酒馆前端扩展脚本（`tavern_helper`、`regex_scripts` 等）。
     */
    fun buildAdaptedCardJson(
        card: CharacterCard,
        settings: CharacterCardChatSettings,
    ): String {
        val wbEntries = card.worldBook?.entries.orEmpty()
        val book = if (wbEntries.isEmpty()) {
            null
        } else {
            CharacterBookData(
                name = card.worldBook?.name?.ifBlank { card.name } ?: card.name,
                scanDepth = settings.scanCount,
                recursiveScanning = settings.recursionDepth > 0,
                entries = wbEntries.mapIndexed { index, entry ->
                    val prio = entry.priority ?: 10
                    BookEntryData(
                        id = index + 1,
                        keys = entry.keys,
                        secondaryKeys = entry.secondaryKeys,
                        comment = entry.comment,
                        name = entry.comment,
                        content = entry.content,
                        constant = entry.constant,
                        selective = entry.keys.isNotEmpty(),
                        priority = prio,
                        insertionOrder = entry.insertionOrder ?: prio,
                        enabled = entry.enabled,
                        caseSensitive = entry.caseSensitive,
                    )
                },
            )
        }

        val extensions = JsonObject(
            mapOf(
                CHAT_EXTENSION_KEY to EXPORT_JSON.encodeToJsonElement(
                    ChatExtensionData(
                        settings = SettingsData.from(settings),
                        messages = emptyList(),
                    ),
                ),
            ),
        )

        val envelope = CardEnvelope(
            spec = SPEC,
            specVersion = SPEC_VERSION,
            data = CardData(
                name = card.name,
                description = card.description,
                personality = card.personality,
                scenario = card.scenario,
                firstMes = card.firstMes,
                mesExample = card.mesExample,
                systemPrompt = card.systemPrompt,
                postHistoryInstructions = card.postHistoryInstructions,
                creator = card.creator,
                characterVersion = card.characterVersion,
                alternateGreetings = card.alternateGreetings,
                characterBook = book,
                extensions = extensions,
            ),
        )
        return EXPORT_JSON.encodeToString(CardEnvelope.serializer(), envelope)
    }

    /** V3 外层包装。 */
    @Serializable
    private data class CardEnvelope(
        val spec: String,
        @SerialName("spec_version") val specVersion: String,
        val data: CardData,
    )

    /** 卡字段。 */
    @Serializable
    private data class CardData(
        val name: String = "",
        val description: String = "",
        val personality: String = "",
        val scenario: String = "",
        @SerialName("first_mes") val firstMes: String = "",
        @SerialName("mes_example") val mesExample: String = "",
        @SerialName("system_prompt") val systemPrompt: String = "",
        @SerialName("post_history_instructions") val postHistoryInstructions: String = "",
        val creator: String = "",
        @SerialName("character_version") val characterVersion: String = "",
        @SerialName("alternate_greetings") val alternateGreetings: List<String> = emptyList(),
        @SerialName("character_book") val characterBook: CharacterBookData? = null,
        val extensions: JsonObject = JsonObject(emptyMap()),
    )

    /** 角色书。 */
    @Serializable
    private data class CharacterBookData(
        val name: String = "",
        @SerialName("scan_depth") val scanDepth: Int? = null,
        @SerialName("recursive_scanning") val recursiveScanning: Boolean? = null,
        val entries: List<BookEntryData> = emptyList(),
    )

    /** 角色书条目。 */
    @Serializable
    private data class BookEntryData(
        val id: Int? = null,
        val keys: List<String> = emptyList(),
        @SerialName("secondary_keys") val secondaryKeys: List<String> = emptyList(),
        val comment: String = "",
        val name: String = "",
        val content: String = "",
        val constant: Boolean = false,
        val selective: Boolean = false,
        @SerialName("insertion_order") val insertionOrder: Int? = null,
        val priority: Int? = null,
        val enabled: Boolean = true,
        @SerialName("case_sensitive") val caseSensitive: Boolean = false,
    )

    /** `extensions.myagent_chat` 的内容。 */
    @Serializable
    private data class ChatExtensionData(
        val version: Int = 1,
        val settings: SettingsData,
        val messages: List<MessageData> = emptyList(),
    )

    /** 导出时的会话设置。 */
    @Serializable
    private data class SettingsData(
        @SerialName("user_name") val userName: String = "用户",
        @SerialName("scan_count") val scanCount: Int = 20,
        @SerialName("recursion_depth") val recursionDepth: Int = 2,
        @SerialName("status_bar_optimization") val statusBarOptimization: Boolean = false,
        @SerialName("status_body_instruction") val statusBodyInstruction: String = "",
        @SerialName("status_bar_instruction") val statusBarInstruction: String = "",
        @SerialName("status_force_no_thinking") val statusForceNoThinking: Boolean = false,
        @SerialName("story_enhancement") val storyEnhancement: Boolean = false,
        @SerialName("story_branches") val storyBranches: Boolean = false,
        @SerialName("story_rounds") val storyRounds: Int = 2,
        @SerialName("status_template") val statusTemplate: String = "",
        @SerialName("status_strip_tags") val statusStripTags: String = "",
    ) {
        companion object {
            fun from(settings: CharacterCardChatSettings) = SettingsData(
                userName = settings.userName,
                scanCount = settings.scanCount,
                recursionDepth = settings.recursionDepth,
                statusBarOptimization = settings.statusBarOptimization,
                statusBodyInstruction = settings.statusBodyInstruction,
                statusBarInstruction = settings.statusBarInstruction,
                statusForceNoThinking = settings.statusForceNoThinking,
                storyEnhancement = settings.storyEnhancement,
                storyBranches = settings.storyBranches,
                storyRounds = settings.storyRounds,
                statusTemplate = settings.statusTemplate,
                statusStripTags = settings.statusStripTags,
            )
        }
    }

    /** 导出时的单条聊天记录。 */
    @Serializable
    private data class MessageData(
        val role: String,
        val content: String,
        val summary: String = "",
        val branches: String = "",
        @SerialName("created_at") val createdAt: Long = 0L,
    )
}
