package com.myagent.app.ui.chat

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.myagent.app.data.db.entity.ConversationEntity
import com.myagent.app.data.db.entity.MessageEntity
import com.myagent.app.data.repository.ChatRepository
import com.myagent.app.data.repository.ChatStreamEvent
import com.myagent.app.data.repository.ConversationRepository
import com.myagent.app.data.repository.MessageRepository
import com.myagent.app.domain.chat.MessagePager
import com.myagent.app.network.ApiException
import com.myagent.app.ui.AppGraph
import com.myagent.app.ui.navigation.Routes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 聊天页 ViewModel：持有当前会话的消息、会话信息与流式输出状态。
 *
 * 会话 id 从导航参数 [Routes.ARG_CONVERSATION_ID] 中读取；消息与会话信息直接观察仓库
 * 的 Flow，发送、重新生成、停止等操作委托给 [ChatRepository]。
 *
 * 开启「状态栏优化」的会话在两阶段流式期间共享同一个 [streaming] 状态（期间输入区
 * 显示"停止"、不可发送）：正文增量写入 [streamingText]，状态栏增量写入 [statusStreamText]，
 * 由界面按渐进规则渲染状态栏面板。
 *
 * 消息按「轮」分页展示（[MessagePager]，每页 [MessagePager.ROUNDS_PER_PAGE] 轮）：
 * [page] 给出当前页；翻到旧页后若来了新消息，自动跳回最新页（见 init 与 [send]）。
 *
 * @param savedStateHandle 导航传入的状态句柄，必须包含会话 id。
 * @param chatRepository 聊天编排仓库。
 * @param messageRepository 消息仓库。
 * @param conversationRepository 会话仓库。
 */
class ChatViewModel(
    savedStateHandle: SavedStateHandle,
    private val chatRepository: ChatRepository = AppGraph.chatRepository,
    private val messageRepository: MessageRepository = AppGraph.messageRepository,
    private val conversationRepository: ConversationRepository = AppGraph.conversationRepository,
) : ViewModel() {

    /** 当前会话 id。 */
    private val conversationId: Long =
        savedStateHandle.get<Long>(Routes.ARG_CONVERSATION_ID) ?: error("缺少会话 id")

    /** 当前会话的全部消息（按 id 升序）。 */
    val messages: StateFlow<List<MessageEntity>> =
        messageRepository.observeByConversation(conversationId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 当前页相对最新页的偏移：0=最新页，1=往前一页，依此类推。 */
    private val pageOffset = MutableStateFlow(0)

    /** 当前页（每页 10 轮）及其页码信息。 */
    val page: StateFlow<MessagePager.Page<MessageEntity>> =
        combine(messages, pageOffset) { list, offset ->
            MessagePager.page(list, isUser = { it.role == ROLE_USER }, offsetFromLatest = offset)
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            MessagePager.Page(
                messages = emptyList(),
                pageNumber = 1,
                totalPages = 1,
                hasOlder = false,
                hasNewer = false,
            ),
        )

    /** 当前会话信息；尚未加载完成时为 null。 */
    val conversation: StateFlow<ConversationEntity?> =
        conversationRepository.observeById(conversationId)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** 输入框内容。 */
    val inputText = MutableStateFlow("")

    /** 是否正在流式接收 AI 回复（正文或状态栏阶段均为 true）。 */
    val streaming = MutableStateFlow(false)

    /** 本轮流式正文已接收的增量文本（状态栏优化会话中已剔除状态栏标记）。 */
    val streamingText = MutableStateFlow("")

    /** 本轮流式状态栏已接收的原始增量文本（可能尚未闭合）。 */
    val statusStreamText = MutableStateFlow("")

    /** 待展示的错误提示；界面展示后调用 [clearError] 清除。 */
    val error = MutableStateFlow<String?>(null)

    /** 轻提示（不可重试，如剧情总结生成失败）；界面展示后调用 [clearNotice] 清除。 */
    val notice = MutableStateFlow<String?>(null)

    /** 当前流式请求任务，用于「停止」时取消。 */
    private var streamJob: Job? = null

    init {
        // 新消息到达（发送/回复落库）时自动跳回最新页，避免停留在旧页错过新内容。
        viewModelScope.launch {
            var previousCount = -1
            messages.collect { list ->
                if (previousCount >= 0 && list.size > previousCount) {
                    pageOffset.value = 0
                }
                previousCount = list.size
            }
        }
    }

    /** 发送输入框内容；正在流式输出或输入内容为空白时忽略。 */
    fun send() {
        if (streaming.value) return
        val text = inputText.value.trim()
        if (text.isEmpty()) return
        inputText.value = ""
        pageOffset.value = 0
        launchRequest { chatRepository.sendMessage(conversationId, text) }
    }

    /** 重新生成最后一条 AI 回复；正在流式输出时忽略。 */
    fun regenerate() {
        if (streaming.value) return
        pageOffset.value = 0
        launchRequest { chatRepository.regenerate(conversationId) }
    }

    /** 重试：重新生成即重试（失败时最后一条是用户消息，重新生成会再次请求）。 */
    fun retry() = regenerate()

    /** 向前翻一页（查看更早的对话）；已在最早一页时忽略。 */
    fun goOlderPage() {
        val current = page.value
        if (!current.hasOlder) return
        // 用页码反推偏移，避免删除消息导致保存的偏移越界后翻页迟钝。
        pageOffset.value = current.totalPages - current.pageNumber + 1
    }

    /** 向后翻一页（回到更新的对话）；已在最新一页时忽略。 */
    fun goNewerPage() {
        val current = page.value
        if (!current.hasNewer) return
        pageOffset.value = (current.totalPages - current.pageNumber - 1).coerceAtLeast(0)
    }

    /** 停止当前生成；已生成的部分内容由聊天仓库负责落库（含部分状态栏）。 */
    fun stop() {
        streamJob?.cancel()
        streamJob = null
    }

    /** 删除指定消息及其之后的所有消息。 */
    fun deleteFrom(messageId: Long) {
        viewModelScope.launch {
            messageRepository.deleteFrom(conversationId, messageId)
        }
    }

    /** 清除错误提示（snackbar 展示结束后调用）。 */
    fun clearError() {
        error.value = null
    }

    /** 清除轻提示（snackbar 展示结束后调用）。 */
    fun clearNotice() {
        notice.value = null
    }

    /**
     * 启动一次流式请求：消费仓库的流式事件，正文增量写入 [streamingText]、
     * 状态栏增量写入 [statusStreamText]；失败提示写入 [error]。
     *
     * 请求取消（用户点击「停止」）会被重新抛出，以便协程正常结束；其余异常统一转成中文提示。
     *
     * @param block 返回流式事件的挂起函数。
     */
    private fun launchRequest(block: suspend () -> Flow<ChatStreamEvent>) {
        streamJob?.cancel()
        streamJob = viewModelScope.launch {
            streaming.value = true
            streamingText.value = ""
            statusStreamText.value = ""
            error.value = null
            notice.value = null
            try {
                block().collect { event ->
                    when (event) {
                        is ChatStreamEvent.BodyDelta -> {
                            streamingText.update { it + event.text }
                        }

                        ChatStreamEvent.StatusStarted -> {
                            statusStreamText.value = ""
                        }

                        is ChatStreamEvent.StatusDelta -> {
                            statusStreamText.update { it + event.text }
                        }

                        is ChatStreamEvent.StatusFailed -> {
                            error.value = event.userMessage
                        }

                        is ChatStreamEvent.SummaryFailed -> {
                            notice.value = event.userMessage
                        }

                        ChatStreamEvent.Completed -> Unit
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error.value = toUserMessage(e)
            } finally {
                streaming.value = false
                streamingText.value = ""
                statusStreamText.value = ""
            }
        }
    }

    /** 把异常转换成面向用户的中文提示。 */
    private fun toUserMessage(e: Throwable): String = when (e) {
        is ApiException -> ApiException.userMessage(e.kind)
        is IllegalStateException -> e.message ?: "操作失败"
        else -> "发生未知错误"
    }

    private companion object {
        /** 用户消息的 role 取值（分页按用户消息切分轮次）。 */
        const val ROLE_USER = "user"
    }
}
