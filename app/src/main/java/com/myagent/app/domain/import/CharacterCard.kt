package com.myagent.app.domain.import

/**
 * 酒馆（SillyTavern）角色卡的领域模型。
 *
 * 该模型与具体卡片文件格式（V1 裸结构、V2/V3 的 spec + data 包装）解耦，
 * 由 [CharacterCardParser] 负责把不同来源的 JSON 统一映射到这里。
 *
 * @property name 角色名称
 * @property description 角色描述
 * @property personality 性格设定
 * @property scenario 场景设定
 * @property firstMes 第一条问候语
 * @property mesExample 对话示例
 * @property systemPrompt 系统提示词
 * @property postHistoryInstructions 历史消息之后的补充指令
 * @property creator 角色作者
 * @property characterVersion 角色版本
 * @property alternateGreetings 备选问候语列表
 * @property worldBook 角色附带的世界书，可能为空
 * @property chat 本应用导出的聊天记录扩展（导入卡片+聊天记录时非空）
 */
data class CharacterCard(
    val name: String,
    val description: String = "",
    val personality: String = "",
    val scenario: String = "",
    val firstMes: String = "",
    val mesExample: String = "",
    val systemPrompt: String = "",
    val postHistoryInstructions: String = "",
    val creator: String = "",
    val characterVersion: String = "",
    val alternateGreetings: List<String> = emptyList(),
    val worldBook: WorldBook? = null,
    val chat: CharacterCardChat? = null,
)

/**
 * 角色卡附带的世界书。
 *
 * @property name 世界书名称
 * @property scanDepth 扫描历史消息的深度
 * @property tokenBudget 世界书注入的 token 预算
 * @property recursiveScanning 是否启用递归扫描
 * @property entries 世界书条目列表
 */
data class WorldBook(
    val name: String = "",
    val scanDepth: Int? = null,
    val tokenBudget: Int? = null,
    val recursiveScanning: Boolean? = null,
    val entries: List<WorldBookEntry> = emptyList(),
)

/**
 * 世界书中的单条条目。
 *
 * @property keys 主关键词列表
 * @property secondaryKeys 次关键词列表
 * @property content 条目正文
 * @property priority 优先级
 * @property enabled 是否启用
 * @property constant 是否常驻注入
 * @property selective 是否启用选择性匹配
 * @property caseSensitive 是否区分大小写
 * @property comment 条目备注
 */
data class WorldBookEntry(
    val keys: List<String> = emptyList(),
    val secondaryKeys: List<String> = emptyList(),
    val content: String = "",
    val priority: Int? = null,
    val insertionOrder: Int? = null,
    val enabled: Boolean = true,
    val constant: Boolean = false,
    val selective: Boolean = false,
    val caseSensitive: Boolean = false,
    val comment: String = "",
)

/**
 * 角色卡数据无效（缺少卡片数据、base64 解码失败、JSON 结构不合法等）时抛出的异常。
 *
 * @param message 面向调用方的中文错误说明
 */
class CharacterCardParseException(message: String) : Exception(message)

/**
 * 本应用导出的聊天记录扩展（角色卡 `extensions.myagent_chat`）。
 *
 * 仅本应用读写；SillyTavern 等工具会忽略该扩展但原样保留，从而保证导出文件可被本应用重新导入。
 *
 * @property version 扩展版本，当前为 1
 * @property settings 导出时的会话设置（导入时恢复）
 * @property messages 聊天记录（按时间顺序）
 */
data class CharacterCardChat(
    val version: Int = 1,
    val settings: CharacterCardChatSettings = CharacterCardChatSettings(),
    val messages: List<CharacterCardChatMessage> = emptyList(),
)

/**
 * 随聊天记录一起导出的会话设置。
 *
 * 不包含任何模型预设引用（预设含本机加密的 API Key，跨设备无意义）。
 *
 * @property userName 用户称呼（替换 {{user}}）
 * @property scanCount 世界书扫描条数
 * @property recursionDepth 世界书递归深度
 * @property statusBarOptimization 状态栏优化开关
 * @property statusBodyInstruction 状态栏优化·正文指令
 * @property statusBarInstruction 状态栏优化·状态栏指令
 * @property statusForceNoThinking 状态栏请求强制不思考
 * @property storyEnhancement 剧情增强开关（创建后锁定，导入时随卡恢复）
 * @property storyBranches 剧情分支选择
 * @property storyRounds 发送对话轮次
 * @property statusTemplate 自定义状态栏定义（JSON 文本，空串=未定义）
 * @property statusStripTags 状态栏优化·正文需要额外剔除的标签名
 */
data class CharacterCardChatSettings(
    val userName: String = "用户",
    val scanCount: Int = 20,
    val recursionDepth: Int = 2,
    val statusBarOptimization: Boolean = false,
    val statusBodyInstruction: String = "",
    val statusBarInstruction: String = "",
    val statusForceNoThinking: Boolean = false,
    val storyEnhancement: Boolean = false,
    val storyBranches: Boolean = false,
    val storyRounds: Int = 2,
    val statusTemplate: String = "",
    val statusStripTags: String = "",
)

/**
 * 随角色卡导出的单条聊天记录。
 *
 * @property role 角色（user/assistant）
 * @property content 消息原文（含状态栏标记等，保持数据库原样）
 * @property summary 剧情总结（剧情增强会话）
 * @property branches 剧情分支（换行分隔）
 * @property createdAt 原始创建时间戳（导入时按导入时间重排，字段保留备查）
 */
data class CharacterCardChatMessage(
    val role: String,
    val content: String,
    val summary: String = "",
    val branches: String = "",
    val createdAt: Long = 0L,
)
