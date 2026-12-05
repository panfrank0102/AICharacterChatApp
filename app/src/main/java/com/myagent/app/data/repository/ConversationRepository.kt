package com.myagent.app.data.repository

import com.myagent.app.data.db.dao.ConversationDao
import com.myagent.app.data.db.dao.ConversationWithPreview
import com.myagent.app.data.db.entity.ConversationEntity
import com.myagent.app.domain.statusbar.StatusBlockParser
import com.myagent.app.domain.statusbar.StatusTemplate
import kotlinx.coroutines.flow.Flow

/**
 * 会话仓库：负责会话的新建、重命名、设置更新、排序时间戳维护与删除。
 *
 * 会话标题的自动生成依赖消息内容，因此不在此处实现，由 ChatRepository 在发送流程中完成。
 */
class ConversationRepository(
    private val dao: ConversationDao,
    private val onDeleteAvatar: (String) -> Unit = {},
) {

    /** 观察全部会话（按更新时间倒序）。 */
    fun observeAll(): Flow<List<ConversationEntity>> = dao.observeAll()

    /** 观察全部会话及各自最新一条消息预览（按更新时间倒序）。 */
    fun observeAllWithPreview(): Flow<List<ConversationWithPreview>> = dao.observeAllWithPreview()

    /** 观察指定会话。 */
    fun observeById(id: Long): Flow<ConversationEntity?> = dao.observeById(id)

    /** 按 id 读取会话，不存在时返回 null。 */
    suspend fun getById(id: Long): ConversationEntity? = dao.getById(id)

    /**
     * 新建会话，创建时间与更新时间均取当前时刻。
     *
     * @param postHistoryPrompt 后置提示词，每轮请求中插在对话历史之后（最后一条 system）。
     * @param userName 发送消息时替换 `{{user}}` 宏所用的用户称呼。
     * @param statusBarOptimization 是否开启状态栏优化（正文与状态栏分两次请求）。
     * @param statusBodyInstruction 状态栏优化·正文请求的附加指令；空串表示使用内置默认指令。
     * @param statusBarInstruction 状态栏优化·状态栏请求的附加指令；空串表示使用内置默认指令。
     * @param statusForceNoThinking 状态栏优化·是否强制状态栏请求关闭思考模式。
     * @param storyEnhancement 剧情增强：是否开启（创建时决定，创建后不可更改）。
     * @param storyBranches 剧情分支选择（导入"角色卡+聊天记录"时随卡恢复）。
     * @param storyRounds 发送对话轮次（导入"角色卡+聊天记录"时随卡恢复）。
     * @param statusPresetId 状态栏请求使用的模型预设（null=跟随主预设）。
     * @param storyPresetId 剧情总结请求使用的模型预设（null=跟随主预设）。
     * @param statusTemplate 自定义状态栏定义（JSON，空串=未定义）。
     * @param statusStripTags 状态栏优化·正文需要额外剔除的标签名（逗号/换行分隔）。
     * @return 新会话 id。
     */
    suspend fun create(
        title: String,
        presetId: Long? = null,
        systemPrompt: String = "",
        postHistoryPrompt: String = "",
        scanCount: Int = 20,
        recursionDepth: Int = 2,
        userName: String = "用户",
        statusBarOptimization: Boolean = false,
        statusBodyInstruction: String = "",
        statusBarInstruction: String = "",
        statusForceNoThinking: Boolean = false,
        storyEnhancement: Boolean = false,
        storyBranches: Boolean = false,
        storyRounds: Int = 2,
        statusPresetId: Long? = null,
        storyPresetId: Long? = null,
        statusTemplate: String = "",
        statusStripTags: String = "",
        avatarPath: String = "",
    ): Long {
        val now = System.currentTimeMillis()
        return dao.insert(
            ConversationEntity(
                title = title,
                presetId = presetId,
                systemPrompt = systemPrompt,
                postHistoryPrompt = postHistoryPrompt,
                scanCount = scanCount,
                recursionDepth = recursionDepth,
                userName = userName,
                statusBarOptimization = statusBarOptimization,
                statusBodyInstruction = statusBodyInstruction,
                statusBarInstruction = statusBarInstruction,
                statusForceNoThinking = statusForceNoThinking,
                storyEnhancement = storyEnhancement,
                storyBranches = storyBranches,
                storyRounds = storyRounds.coerceIn(1, 10),
                statusPresetId = statusPresetId,
                storyPresetId = storyPresetId,
                statusTemplate = statusTemplate,
                statusStripTags = statusStripTags,
                avatarPath = avatarPath,
                createdAt = now,
                updatedAt = now,
            ),
        )
    }

    /** 重命名会话。 */
    suspend fun rename(id: Long, title: String) {
        val existing = dao.getById(id) ?: return
        dao.update(existing.copy(title = title))
    }

    /**
     * 保存会话的自定义状态栏定义。
     *
     * @param template 新的定义；清洗后无有效字段时按"未定义"存为空串。
     */
    suspend fun updateStatusTemplate(id: Long, template: StatusTemplate) {
        val existing = dao.getById(id) ?: return
        dao.update(existing.copy(statusTemplate = template.toJson()))
    }

    /**
     * 保存状态栏优化·正文剔除标签。
     *
     * @param rawTags 用户输入的标签名原文；规范化后以逗号连接存储（全部非法时存空串）。
     */
    suspend fun updateStatusStripTags(id: Long, rawTags: String) {
        val existing = dao.getById(id) ?: return
        val normalized = StatusBlockParser.parseTagNames(rawTags).joinToString(", ")
        dao.update(existing.copy(statusStripTags = normalized))
    }

    /**
     * 更新会话级设置（预设、提示词、扫描条数、递归深度、用户称呼、状态栏优化、
     * 剧情分支选择、发送轮次，以及状态栏/剧情总结的独立模型预设；
     * 剧情增强开关不在其中——创建后不可更改；自定义状态栏定义与正文剔除标签有各自的更新方法，
     * 本方法不会改动它们）。
     */
    suspend fun updateSettings(
        id: Long,
        presetId: Long?,
        systemPrompt: String,
        postHistoryPrompt: String,
        scanCount: Int,
        recursionDepth: Int,
        userName: String,
        statusBarOptimization: Boolean,
        statusBodyInstruction: String,
        statusBarInstruction: String,
        statusForceNoThinking: Boolean,
        storyBranches: Boolean,
        storyRounds: Int,
        statusPresetId: Long? = null,
        storyPresetId: Long? = null,
    ) {
        val existing = dao.getById(id) ?: return
        dao.update(
            existing.copy(
                presetId = presetId,
                systemPrompt = systemPrompt,
                postHistoryPrompt = postHistoryPrompt,
                scanCount = scanCount,
                recursionDepth = recursionDepth,
                userName = userName,
                statusBarOptimization = statusBarOptimization,
                statusBodyInstruction = statusBodyInstruction,
                statusBarInstruction = statusBarInstruction,
                statusForceNoThinking = statusForceNoThinking,
                storyBranches = storyBranches,
                storyRounds = storyRounds.coerceIn(1, 10),
                statusPresetId = statusPresetId,
                storyPresetId = storyPresetId,
            ),
        )
    }

    /** 仅刷新会话的更新时间（用于消息变化后把会话顶到列表前列）。 */
    suspend fun touch(id: Long) {
        val existing = dao.getById(id) ?: return
        dao.update(existing.copy(updatedAt = System.currentTimeMillis()))
    }

    /** 删除会话；消息与世界书条目依赖数据库外键级联删除，并顺手清理本地头像文件。 */
    suspend fun delete(id: Long) {
        val avatarPath = dao.getById(id)?.avatarPath.orEmpty()
        dao.deleteById(id)
        if (avatarPath.isNotBlank()) {
            onDeleteAvatar(avatarPath)
        }
    }
}
