package com.myagent.app.data.repository

import com.myagent.app.data.db.dao.ConversationDao
import com.myagent.app.data.db.dao.ConversationWithPreview
import com.myagent.app.data.db.dao.MessageDao
import com.myagent.app.data.db.dao.PresetDao
import com.myagent.app.data.db.dao.WorldBookDao
import com.myagent.app.data.db.entity.ConversationEntity
import com.myagent.app.data.db.entity.MessageEntity
import com.myagent.app.data.db.entity.ModelPresetEntity
import com.myagent.app.data.db.entity.WorldBookEntryEntity
import com.myagent.app.data.prefs.SettingsDataStore
import com.myagent.app.domain.StatusBarInstructions
import com.myagent.app.domain.TokenEstimator
import com.myagent.app.domain.chat.WorldbookTitles
import com.myagent.app.domain.statusbar.StatusField
import com.myagent.app.domain.statusbar.StatusTemplate
import com.myagent.app.domain.statusbar.StatusTemplateSection
import com.myagent.app.domain.story.StorySummaryInstructions
import com.myagent.app.network.ApiException
import com.myagent.app.network.ChatApi
import com.myagent.app.network.ChatCompletionResult
import com.myagent.app.network.ChatStreamItem
import com.myagent.app.network.ChatUsage
import com.myagent.app.network.Kind
import com.myagent.app.network.dto.ChatMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [ChatRepository] 的纯 JVM 单元测试。
 *
 * 全部依赖（4 个 DAO、[ChatApi]、[SettingsRepository]）均使用文件内定义的内存假实现，
 * 不依赖 Room、Android SDK 或真实网络。
 */
class ChatRepositoryTest {

    private val conversationDao = FakeConversationDao()
    private val messageDao = FakeMessageDao()
    private val worldBookDao = FakeWorldBookDao()
    private val presetDao = FakePresetDao()

    // ---------------------------------------------------------------------
    // 普通路径
    // ---------------------------------------------------------------------

    @Test
    fun sendMessage_persistsMessagesAndAssemblesRequestInOrder() = runBlocking {
        seedConversation(systemPrompt = "会话人设")
        seedPreset()
        messageDao.seed(conversationId = CONVERSATION_ID, role = "user", content = "旧问题")
        messageDao.seed(conversationId = CONVERSATION_ID, role = "assistant", content = "旧回答")
        val api = FakeChatApi().apply { enqueue(chunks = listOf("你", "好")) }

        val events = repository(
            api = api,
            settings = SettingsDataStore.AppSettings(globalPrompt = "全局人设"),
        ).sendMessage(CONVERSATION_ID, "你好呀").toList()

        assertEquals(listOf("你", "好"), bodyDeltas(events))
        assertEquals(ChatStreamEvent.Completed, events.last())

        val stored = messageDao.all(CONVERSATION_ID)
        assertEquals(4, stored.size)
        assertEquals(listOf("旧问题", "旧回答", "你好呀", "你好"), stored.map { it.content })
        assertEquals("user", stored[2].role)
        assertEquals("assistant", stored[3].role)

        val request = api.requests.single()
        assertEquals(BASE_URL, request.baseUrl)
        assertEquals(STORED_API_KEY, request.apiKey)
        assertEquals(MODEL, request.model)
        assertEquals(0.7, request.temperature, 1e-6)
        assertNull("未设置思考强度时不应传给接口", request.reasoningEffort)
        assertEquals("system", request.messages[0].role)
        assertEquals("全局人设", request.messages[0].content)
        assertEquals("system", request.messages[1].role)
        assertEquals("会话人设", request.messages[1].content)
        // 历史消息按原顺序排在提示词之后、本轮输入之前。
        assertEquals("user", request.messages[2].role)
        assertEquals("旧问题", request.messages[2].content)
        assertEquals("assistant", request.messages[3].role)
        assertEquals("旧回答", request.messages[3].content)
        assertEquals("user", request.messages.last().role)
        assertEquals("你好呀", request.messages.last().content)
    }

    @Test
    fun sendMessage_injectsMatchedWorldbookEntriesInPriorityOrder() = runBlocking {
        seedConversation(systemPrompt = "会话人设")
        seedPreset()
        worldBookDao.seed(
            conversationId = CONVERSATION_ID,
            title = "高优先级",
            keywords = "剑",
            content = "高优先级条目正文",
            priority = 5,
            enabled = true,
        )
        worldBookDao.seed(
            conversationId = CONVERSATION_ID,
            title = "低优先级",
            keywords = "龙",
            content = "低优先级条目正文",
            priority = 0,
            enabled = true,
        )
        worldBookDao.seed(
            conversationId = CONVERSATION_ID,
            title = "已禁用",
            keywords = "剑",
            content = "禁用条目正文",
            priority = 99,
            enabled = false,
        )
        val api = FakeChatApi().apply { enqueue(chunks = listOf("好")) }

        repository(
            api = api,
            settings = SettingsDataStore.AppSettings(globalPrompt = "全局人设"),
        ).sendMessage(CONVERSATION_ID, "我拔出剑，看到一条龙").toList()

        val requestMessages = api.requests.single().messages
        assertEquals("user", requestMessages.last().role)
        val systemText = requestMessages.dropLast(1)
            .filter { it.role == "system" }
            .joinToString(separator = "\n") { it.content }
        val globalIndex = systemText.indexOf("全局人设")
        val sessionIndex = systemText.indexOf("会话人设")
        val highIndex = systemText.indexOf("高优先级条目正文")
        val lowIndex = systemText.indexOf("低优先级条目正文")
        assertTrue("全局提示词应被注入", globalIndex >= 0)
        assertTrue("会话提示词应排在全局提示词之后", sessionIndex > globalIndex)
        assertTrue("高优先级条目应被注入", highIndex > sessionIndex)
        assertTrue("低优先级条目应排在高优先级条目之后", lowIndex > highIndex)
        assertFalse("禁用条目不应被注入", systemText.contains("禁用条目正文"))
    }

    @Test
    fun sendMessage_withoutPreset_throwsAndKeepsUserMessage() = runBlocking {
        seedConversation(presetId = null)
        val api = FakeChatApi().apply { enqueue(chunks = listOf("不应出现")) }
        val chatRepository = repository(api = api)

        val error = assertThrowsBlocking(IllegalStateException::class.java) {
            chatRepository.sendMessage(CONVERSATION_ID, "hi").toList()
        }

        assertEquals("未配置模型预设，请先在会话设置中选择", error.message)
        val stored = messageDao.all(CONVERSATION_ID)
        assertEquals(1, stored.size)
        assertEquals("user", stored[0].role)
        assertEquals("hi", stored[0].content)
        assertTrue("预设缺失时不应发起网络请求", api.requests.isEmpty())
    }

    @Test
    fun sendMessage_whenApiFailsWithoutOutput_doesNotPersistAssistantMessage() = runBlocking {
        seedConversation()
        seedPreset()
        val api = FakeChatApi().apply {
            enqueue(failure = ApiException(Kind.NETWORK, "网络错误"))
        }

        val error = assertThrowsBlocking(ApiException::class.java) {
            repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()
        }

        assertEquals(Kind.NETWORK, error.kind)
        val stored = messageDao.all(CONVERSATION_ID)
        assertEquals(1, stored.size)
        assertEquals("user", stored[0].role)
        assertEquals("你好", stored[0].content)
    }

    @Test
    fun sendMessage_whenApiFailsAfterPartialOutput_persistsPartialAssistantMessage() = runBlocking {
        seedConversation()
        seedPreset()
        val api = FakeChatApi().apply {
            enqueue(
                chunks = listOf("部分", "内容"),
                failure = ApiException(Kind.SERVER, "服务端错误"),
            )
        }

        assertThrowsBlocking(ApiException::class.java) {
            repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()
        }

        val stored = messageDao.all(CONVERSATION_ID)
        assertEquals(2, stored.size)
        assertEquals("user", stored[0].role)
        assertEquals("assistant", stored[1].role)
        assertEquals("部分内容", stored[1].content)
    }

    // ---------------------------------------------------------------------
    // token 消耗落库（服务端 usage 优先 / 本地估算兜底）
    // ---------------------------------------------------------------------

    @Test
    fun sendMessage_recordsBodyTokenEstimatesOnAssistantMessage() = runBlocking {
        seedConversation(systemPrompt = "会话人设")
        seedPreset()
        val api = FakeChatApi().apply { enqueue(chunks = listOf("你", "好")) }

        repository(
            api = api,
            settings = SettingsDataStore.AppSettings(globalPrompt = "全局人设"),
        ).sendMessage(CONVERSATION_ID, "你好呀").toList()

        val request = api.requests.single()
        val expectedPrompt = request.messages.sumOf { TokenEstimator.estimate(it.content) }
        val stored = messageDao.all(CONVERSATION_ID).last()

        assertEquals("assistant", stored.role)
        assertEquals(expectedPrompt, stored.bodyPromptTokens)
        assertEquals(TokenEstimator.estimate("你好"), stored.bodyCompletionTokens)
        assertEquals("服务端未返回 usage，应标记为本地估算", true, stored.bodyTokensEstimated)
        assertNull("未开启状态栏优化时不应记录状态栏 token", stored.statusPromptTokens)
        assertNull(stored.statusCompletionTokens)
        assertNull(stored.statusTokensEstimated)
        assertNull("未开启剧情增强时不应记录剧情总结 token", stored.storyPromptTokens)
        assertNull(stored.storyCompletionTokens)
        assertNull(stored.storyTokensEstimated)
    }

    @Test
    fun sendMessage_serverUsage_takesPrecedenceOverLocalEstimate() = runBlocking {
        seedConversation()
        seedPreset()
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("你好"), usage = ChatUsage(promptTokens = 1234, completionTokens = 56))
        }

        repository(api = api).sendMessage(CONVERSATION_ID, "你好呀").toList()

        val stored = messageDao.all(CONVERSATION_ID).last()
        assertEquals(1234, stored.bodyPromptTokens)
        assertEquals(56, stored.bodyCompletionTokens)
        assertEquals("服务端返回用量时不应标记为估算", false, stored.bodyTokensEstimated)
    }

    @Test
    fun sendMessage_partialFailure_stillRecordsBodyTokenEstimates() = runBlocking {
        seedConversation()
        seedPreset()
        val api = FakeChatApi().apply {
            enqueue(
                chunks = listOf("部分", "内容"),
                failure = ApiException(Kind.SERVER, "服务端错误"),
            )
        }

        assertThrowsBlocking(ApiException::class.java) {
            repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()
        }

        val stored = messageDao.all(CONVERSATION_ID).last()
        assertNotNull("部分内容已落库，应记录发送 token", stored.bodyPromptTokens)
        assertEquals(TokenEstimator.estimate("部分内容"), stored.bodyCompletionTokens)
        assertEquals("无服务端 usage 时标记为本地估算", true, stored.bodyTokensEstimated)
    }

    @Test
    fun sendMessage_statusOptimization_recordsBodyAndStatusTokenEstimates() = runBlocking {
        seedConversation(statusBarOptimization = true)
        seedPreset()
        val statusText = "<StatusBlock><details><summary>s</summary>```天空：晴朗```</details></StatusBlock>"
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("你", "好"))
            enqueue(
                chunks = listOf(
                    "<StatusBlock>",
                    "<details><summary>s</summary>```",
                    "天空：晴朗```</details>",
                    "</StatusBlock>",
                ),
            )
        }

        repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        val bodyRequest = api.requests[0]
        val statusRequest = api.requests[1]
        val stored = messageDao.all(CONVERSATION_ID).last()

        assertEquals(
            bodyRequest.messages.sumOf { TokenEstimator.estimate(it.content) },
            stored.bodyPromptTokens,
        )
        assertEquals(TokenEstimator.estimate("你好"), stored.bodyCompletionTokens)
        assertEquals(true, stored.bodyTokensEstimated)
        assertEquals(
            statusRequest.messages.sumOf { TokenEstimator.estimate(it.content) },
            stored.statusPromptTokens,
        )
        assertEquals(TokenEstimator.estimate(statusText), stored.statusCompletionTokens)
        assertEquals(true, stored.statusTokensEstimated)
        assertNull(stored.storyPromptTokens)
    }

    @Test
    fun sendMessage_statusOptimization_prefersServerUsageForBothRequests() = runBlocking {
        seedConversation(statusBarOptimization = true)
        seedPreset()
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("你", "好"), usage = ChatUsage(900, 100))
            enqueue(
                chunks = listOf("<StatusBlock><details><summary>s</summary>```天空：晴朗```</details></StatusBlock>"),
                usage = ChatUsage(500, 50),
            )
        }

        repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        val stored = messageDao.all(CONVERSATION_ID).last()
        assertEquals(900, stored.bodyPromptTokens)
        assertEquals(100, stored.bodyCompletionTokens)
        assertEquals(false, stored.bodyTokensEstimated)
        assertEquals(500, stored.statusPromptTokens)
        assertEquals(50, stored.statusCompletionTokens)
        assertEquals(false, stored.statusTokensEstimated)
    }

    @Test
    fun sendMessage_mixesServerUsageAndEstimatePerRequest() = runBlocking {
        seedConversation(statusBarOptimization = true)
        seedPreset()
        val api = FakeChatApi().apply {
            // 正文未返回 usage（如服务端不支持）→ 估算；状态栏返回 usage → 真实值。
            enqueue(chunks = listOf("正文"))
            enqueue(
                chunks = listOf("<StatusBlock><details><summary>s</summary>```天空：晴朗```</details></StatusBlock>"),
                usage = ChatUsage(500, 50),
            )
        }

        repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        val stored = messageDao.all(CONVERSATION_ID).last()
        assertEquals(true, stored.bodyTokensEstimated)
        assertEquals(false, stored.statusTokensEstimated)
        assertEquals(500, stored.statusPromptTokens)
    }

    @Test
    fun sendMessage_statusRequestFailure_stillRecordsStatusTokenEstimates() = runBlocking {
        seedConversation(statusBarOptimization = true)
        seedPreset()
        val partialStatus = "<StatusBlock><details><summary>s</summary>"
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("正文"))
            enqueue(chunks = listOf(partialStatus), failure = ApiException(Kind.SERVER, "挂了"))
        }

        repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        val stored = messageDao.all(CONVERSATION_ID).last()
        assertEquals("正文", stored.content)
        assertNotNull("状态栏请求已发送，应记录发送 token", stored.statusPromptTokens)
        assertEquals(TokenEstimator.estimate(partialStatus), stored.statusCompletionTokens)
        assertEquals("失败时无服务端 usage，标记为本地估算", true, stored.statusTokensEstimated)
    }

    @Test
    fun sendMessage_storyEnhancement_recordsStoryTokenEstimates() = runBlocking {
        seedConversation(storyEnhancement = true, storyBranches = true)
        seedPreset()
        val reply = "总结：测试总结\n选项1：甲\n选项2：乙\n选项3：丙\n选项4：丁"
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("回复正文"))
            enqueueComplete(reply)
        }

        repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        val completeRequest = api.completeRequests.single()
        val stored = messageDao.all(CONVERSATION_ID).last()

        assertEquals(
            completeRequest.messages.sumOf { TokenEstimator.estimate(it.content) },
            stored.storyPromptTokens,
        )
        assertEquals(TokenEstimator.estimate(reply), stored.storyCompletionTokens)
        assertEquals(true, stored.storyTokensEstimated)
    }

    @Test
    fun sendMessage_storyEnhancement_prefersServerUsage() = runBlocking {
        seedConversation(storyEnhancement = true)
        seedPreset()
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("回复正文"))
            enqueueComplete("总结：测试总结", usage = ChatUsage(300, 40))
        }

        repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        val stored = messageDao.all(CONVERSATION_ID).last()
        assertEquals(300, stored.storyPromptTokens)
        assertEquals(40, stored.storyCompletionTokens)
        assertEquals(false, stored.storyTokensEstimated)
    }

    @Test
    fun sendMessage_storySummaryParseFailure_stillRecordsStoryTokenEstimates() = runBlocking {
        seedConversation(storyEnhancement = true)
        seedPreset()
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("正文"))
            enqueueComplete("") // 空回复 → 解析失败，但请求已发生。
        }

        val events = repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        assertTrue(events.filterIsInstance<ChatStreamEvent.SummaryFailed>().isNotEmpty())
        val stored = messageDao.all(CONVERSATION_ID).last()
        assertNotNull("总结请求已发送，应记录发送 token", stored.storyPromptTokens)
        assertEquals(0, stored.storyCompletionTokens)
        assertEquals(true, stored.storyTokensEstimated)
    }

    // ---------------------------------------------------------------------
    // 世界书快照与状态栏精简请求
    // ---------------------------------------------------------------------

    @Test
    fun sendMessage_statusRequest_excludesStoryRecapAndWorldbook() = runBlocking {
        seedConversation(statusBarOptimization = true, storyEnhancement = true, storyRounds = 1)
        seedPreset()
        messageDao.seed(conversationId = CONVERSATION_ID, role = "user", content = "旧问1")
        messageDao.seed(
            conversationId = CONVERSATION_ID,
            role = "assistant",
            content = "旧答1",
            summary = "总结1",
        )
        messageDao.seed(conversationId = CONVERSATION_ID, role = "user", content = "旧问2")
        messageDao.seed(
            conversationId = CONVERSATION_ID,
            role = "assistant",
            content = "旧答2",
            summary = "总结2",
        )
        worldBookDao.seed(
            conversationId = CONVERSATION_ID,
            title = "龙条目",
            keywords = "龙",
            content = "世界书正文XYZ",
            priority = 10,
            enabled = true,
        )
        val statusText = "<StatusBlock><details><summary>s</summary>```天空：晴朗```</details></StatusBlock>"
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("正文"))
            enqueue(chunks = listOf(statusText))
        }

        repository(api = api).sendMessage(CONVERSATION_ID, "我打龙").toList()

        val bodyContents = api.requests[0].messages.map { it.content }
        val statusContents = api.requests[1].messages.map { it.content }
        assertTrue("正文请求应包含前情提要", bodyContents.contains("总结1"))
        assertTrue("正文请求应包含世界书正文", bodyContents.contains("世界书正文XYZ"))
        assertFalse("状态栏请求不应包含前情提要", statusContents.contains("总结1"))
        assertFalse("状态栏请求不应包含世界书条目", statusContents.contains("世界书正文XYZ"))
        assertTrue("状态栏请求仍应保留窗口内历史", statusContents.contains("旧答2"))
        assertTrue("状态栏请求仍应保留本轮输入", statusContents.contains("我打龙"))
        assertTrue("状态栏请求仍应包含 assistant 正文", statusContents.contains("正文"))
        assertEquals(StatusBarInstructions.DEFAULT_STATUS_INSTRUCTION, statusContents.last())
    }

    @Test
    fun sendMessage_recordsInjectedWorldbookTitlesOnAssistantMessage() = runBlocking {
        seedConversation()
        seedPreset()
        worldBookDao.seed(
            conversationId = CONVERSATION_ID,
            title = "高优先级",
            keywords = "剑",
            content = "世界书一正文",
            priority = 10,
            enabled = true,
        )
        worldBookDao.seed(
            conversationId = CONVERSATION_ID,
            title = "低优先级",
            keywords = "剑",
            content = "世界书二正文",
            priority = 0,
            enabled = true,
        )
        val api = FakeChatApi().apply { enqueue(chunks = listOf("好")) }

        repository(api = api).sendMessage(CONVERSATION_ID, "我拔出剑").toList()

        val stored = messageDao.all(CONVERSATION_ID).last()
        assertEquals(
            "世界书标题应按优先级顺序记录",
            WorldbookTitles.encode(listOf("高优先级", "低优先级")),
            stored.worldbookTitles,
        )
    }

    @Test
    fun sendMessage_noWorldbookMatch_recordsEmptyTitleList() = runBlocking {
        seedConversation()
        seedPreset()
        val api = FakeChatApi().apply { enqueue(chunks = listOf("好")) }

        repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        val stored = messageDao.all(CONVERSATION_ID).last()
        assertEquals("未命中世界书时应记录空数组（区分历史无记录）", "[]", stored.worldbookTitles)
    }

    @Test
    fun sendMessage_worldbookTitles_onlyIncludeEntriesActuallySent() = runBlocking {
        seedConversation()
        seedPreset()
        worldBookDao.seed(
            conversationId = CONVERSATION_ID,
            title = "世界书一",
            keywords = "剑",
            content = "aaaa",
            priority = 10,
            enabled = true,
        )
        worldBookDao.seed(
            conversationId = CONVERSATION_ID,
            title = "世界书二",
            keywords = "剑",
            content = "bbbb",
            priority = 0,
            enabled = true,
        )
        val api = FakeChatApi().apply { enqueue(chunks = listOf("好")) }

        repository(
            api = api,
            settings = SettingsDataStore.AppSettings(contextLimitChars = 5),
        ).sendMessage(CONVERSATION_ID, "剑").toList()

        assertEquals(
            "第二条世界书被上下文预算裁掉，不应出现在实际请求中",
            listOf("aaaa", "剑"),
            api.requests.single().messages.map { it.content },
        )
        val stored = messageDao.all(CONVERSATION_ID).last()
        assertEquals(
            "只记录实际发送的世界书标题",
            WorldbookTitles.encode(listOf("世界书一")),
            stored.worldbookTitles,
        )
    }

    @Test
    fun regenerate_deletesLastAssistantAndDoesNotInsertDuplicateUserMessage() = runBlocking {
        seedConversation(title = "已有标题")
        seedPreset()
        messageDao.seed(conversationId = CONVERSATION_ID, role = "user", content = "第一次提问")
        messageDao.seed(conversationId = CONVERSATION_ID, role = "assistant", content = "旧回复")
        val api = FakeChatApi().apply { enqueue(chunks = listOf("新回复")) }

        repository(api = api).regenerate(CONVERSATION_ID).toList()

        val stored = messageDao.all(CONVERSATION_ID)
        assertEquals(2, stored.size)
        assertEquals(listOf("第一次提问", "新回复"), stored.map { it.content })
        assertEquals(1, stored.count { it.role == "user" })
        assertEquals(1, stored.count { it.role == "assistant" })

        val request = api.requests.single()
        assertEquals("user", request.messages.last().role)
        assertEquals("第一次提问", request.messages.last().content)
    }

    @Test
    fun sendMessage_whenTitleBlank_generatesTitleFromUserTextTake20() = runBlocking {
        seedConversation(title = "")
        seedPreset()
        val userText = "这是一个超过二十个字符的非常长的用户消息内容用于测试标题自动生成"
        val api = FakeChatApi().apply { enqueue(chunks = listOf("回复")) }

        repository(api = api).sendMessage(CONVERSATION_ID, userText).toList()

        val conversation = conversationDao.find(CONVERSATION_ID)
        assertNotNull(conversation)
        assertEquals(userText.take(20), conversation?.title)
    }

    @Test
    fun sendMessage_passesReasoningEffortFromPreset() = runBlocking {
        seedConversation()
        seedPreset(reasoningEffort = "medium")
        val api = FakeChatApi().apply { enqueue(chunks = listOf("好")) }

        repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        assertEquals("medium", api.requests.single().reasoningEffort)
    }

    @Test
    fun sendMessage_withoutReasoningEffort_passesNull() = runBlocking {
        seedConversation()
        seedPreset(reasoningEffort = null)
        val api = FakeChatApi().apply { enqueue(chunks = listOf("好")) }

        repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        assertNull(api.requests.single().reasoningEffort)
    }

    @Test
    fun regenerate_keepsReasoningEffortFromPreset() = runBlocking {
        seedConversation(title = "已有标题")
        seedPreset(reasoningEffort = "none")
        messageDao.seed(conversationId = CONVERSATION_ID, role = "user", content = "第一次提问")
        messageDao.seed(conversationId = CONVERSATION_ID, role = "assistant", content = "旧回复")
        val api = FakeChatApi().apply { enqueue(chunks = listOf("新回复")) }

        repository(api = api).regenerate(CONVERSATION_ID).toList()

        assertEquals("none", api.requests.single().reasoningEffort)
    }

    @Test
    fun sendMessage_includesSessionPostHistoryPromptAsLastSystemMessage() = runBlocking {
        seedConversation(systemPrompt = "会话人设", postHistoryPrompt = "把{{user}}称作队长，并输出状态栏")
        seedPreset()
        val api = FakeChatApi().apply { enqueue(chunks = listOf("好")) }

        repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        val request = api.requests.single()
        // 后置提示词是整段消息的最后一条 system，且位于本轮用户输入之后
        assertEquals("system", request.messages.last().role)
        assertEquals("把用户称作队长，并输出状态栏", request.messages.last().content)
        val beforePost = request.messages[request.messages.size - 2]
        assertEquals("user", beforePost.role)
        assertEquals("你好", beforePost.content)
    }

    // ---------------------------------------------------------------------
    // 状态栏优化
    // ---------------------------------------------------------------------

    @Test
    fun sendMessage_statusOptimization_twoRequestsAndMergedMessage() = runBlocking {
        seedConversation(statusBarOptimization = true)
        seedPreset()
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("你", "好"))
            enqueue(
                chunks = listOf(
                    "<StatusBlock>",
                    "<details><summary>世界信息</summary>```",
                    "☁️天空：晴朗```</details>",
                    "</StatusBlock>",
                ),
            )
        }

        val events = repository(api = api).sendMessage(CONVERSATION_ID, "你好呀").toList()

        assertEquals(listOf("你", "好"), bodyDeltas(events))
        assertEquals(ChatStreamEvent.StatusStarted, events[2])
        assertEquals(
            listOf(
                "<StatusBlock>",
                "<details><summary>世界信息</summary>```",
                "☁️天空：晴朗```</details>",
                "</StatusBlock>",
            ),
            events.filterIsInstance<ChatStreamEvent.StatusDelta>().map { it.text },
        )
        assertEquals(ChatStreamEvent.Completed, events.last())

        // 两次请求：正文请求末尾附"只输出正文"指令；状态栏请求末尾附正文与"只输出状态栏"指令。
        assertEquals(2, api.requests.size)
        val bodyRequest = api.requests[0]
        val statusRequest = api.requests[1]
        assertEquals("system", bodyRequest.messages.last().role)
        assertEquals(StatusBarInstructions.DEFAULT_BODY_INSTRUCTION, bodyRequest.messages.last().content)
        assertEquals("assistant", statusRequest.messages[statusRequest.messages.size - 2].role)
        assertEquals("你好", statusRequest.messages[statusRequest.messages.size - 2].content)
        assertEquals("system", statusRequest.messages.last().role)
        assertEquals(StatusBarInstructions.DEFAULT_STATUS_INSTRUCTION, statusRequest.messages.last().content)

        // 正文与状态栏合并为一条消息。
        val stored = messageDao.all(CONVERSATION_ID)
        assertEquals(2, stored.size)
        assertEquals(
            "你好\n\n<StatusBlock><details><summary>世界信息</summary>```☁️天空：晴朗```</details></StatusBlock>",
            stored[1].content,
        )
    }

    @Test
    fun sendMessage_statusOptimization_stripsStatusFromBody() = runBlocking {
        seedConversation(statusBarOptimization = true)
        seedPreset()
        val api = FakeChatApi().apply {
            // 正文违反指令带出了状态栏：应被剔除，且仍照常发起状态栏请求。
            enqueue(
                chunks = listOf(
                    "正文你好",
                    "<StatusBlock><details><summary>违规</summary>```BODY_STATUS_XYZ```</details></StatusBlock>",
                ),
            )
            enqueue(
                chunks = listOf(
                    "<StatusBlock><details><summary>s</summary>```APPENDED_STATUS_XYZ```</details></StatusBlock>",
                ),
            )
        }

        val events = repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        assertEquals(listOf("正文你好"), bodyDeltas(events))
        assertEquals(2, api.requests.size)
        assertEquals("正文你好", api.requests[1].messages[api.requests[1].messages.size - 2].content)

        val stored = messageDao.all(CONVERSATION_ID)
        assertEquals(2, stored.size)
        assertFalse("正文中的状态栏应被剔除", stored[1].content.contains("BODY_STATUS_XYZ"))
        assertTrue("追加的状态栏应保留", stored[1].content.contains("APPENDED_STATUS_XYZ"))
        assertTrue(stored[1].content.startsWith("正文你好"))
    }

    @Test
    fun sendMessage_statusRequestFailure_keepsBodyAndEmitsStatusFailed() = runBlocking {
        seedConversation(statusBarOptimization = true)
        seedPreset()
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("正文"))
            enqueue(chunks = listOf("<StatusBlock><details><summary>s</summary>"), failure = ApiException(Kind.SERVER, "挂了"))
        }

        val events = repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        assertEquals("正文", bodyDeltas(events).joinToString(""))
        assertTrue(events.filterIsInstance<ChatStreamEvent.StatusFailed>().isNotEmpty())
        assertEquals(ChatStreamEvent.Completed, events.last())

        val stored = messageDao.all(CONVERSATION_ID)
        assertEquals(2, stored.size)
        assertEquals("正文", stored[1].content)
    }

    @Test
    fun sendMessage_statusInvalidContent_keepsBodyAndEmitsStatusFailed() = runBlocking {
        seedConversation(statusBarOptimization = true)
        seedPreset()
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("正文"))
            enqueue(chunks = listOf("抱歉，我无法生成状态栏"))
        }

        val events = repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        val failure = events.filterIsInstance<ChatStreamEvent.StatusFailed>().single()
        assertTrue(failure.userMessage.contains("状态栏更新失败"))
        val stored = messageDao.all(CONVERSATION_ID)
        assertEquals("正文", stored[1].content)
    }

    @Test
    fun sendMessage_statusCancelled_keepsPartialStatusAndBody() {
        seedConversation(statusBarOptimization = true)
        seedPreset()
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("正文"))
            enqueue(
                chunks = listOf("<StatusBlock><details><summary>世界"),
                failure = CancellationException("cancelled"),
            )
        }

        assertThrows(CancellationException::class.java) {
            runBlocking { repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList() }
        }

        val stored = messageDao.all(CONVERSATION_ID)
        assertEquals(2, stored.size)
        assertTrue("正文应保留", stored[1].content.startsWith("正文"))
        assertTrue("部分状态栏应被保留并自动闭合", stored[1].content.contains("<StatusBlock>"))
        assertTrue(stored[1].content.endsWith("</StatusBlock>"))
    }

    @Test
    fun sendMessage_statusCancelledWithNoContent_keepsBodyOnly() {
        seedConversation(statusBarOptimization = true)
        seedPreset()
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("正文"))
            enqueue(chunks = emptyList(), failure = CancellationException("cancelled"))
        }

        assertThrows(CancellationException::class.java) {
            runBlocking { repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList() }
        }

        val stored = messageDao.all(CONVERSATION_ID)
        assertEquals(2, stored.size)
        assertEquals("正文", stored[1].content)
    }

    @Test
    fun sendMessage_forceNoThinking_usesNoneWhenPresetHasEffort() = runBlocking {
        seedConversation(statusBarOptimization = true, statusForceNoThinking = true)
        seedPreset(reasoningEffort = "high")
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("正文"))
            enqueue(chunks = listOf("<StatusBlock><details><summary>s</summary>```v```</details></StatusBlock>"))
        }

        repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        assertEquals("high", api.requests[0].reasoningEffort)
        assertEquals("none", api.requests[1].reasoningEffort)
    }

    @Test
    fun sendMessage_forceNoThinking_keepsNullWhenPresetUnset() = runBlocking {
        seedConversation(statusBarOptimization = true, statusForceNoThinking = true)
        seedPreset(reasoningEffort = null)
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("正文"))
            enqueue(chunks = listOf("<StatusBlock><details><summary>s</summary>```v```</details></StatusBlock>"))
        }

        repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        // 预设未设置思考强度时，强制不思考也不发送该参数（兼容不支持该参数的模型）。
        assertNull(api.requests[1].reasoningEffort)
    }

    @Test
    fun sendMessage_forceNoThinkingOff_followsPreset() = runBlocking {
        seedConversation(statusBarOptimization = true, statusForceNoThinking = false)
        seedPreset(reasoningEffort = "high")
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("正文"))
            enqueue(chunks = listOf("<StatusBlock><details><summary>s</summary>```v```</details></StatusBlock>"))
        }

        repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        assertEquals("high", api.requests[1].reasoningEffort)
    }

    @Test
    fun sendMessage_customInstructions_usedInRequests() = runBlocking {
        seedConversation(
            statusBarOptimization = true,
            statusBodyInstruction = "自定义正文指令",
            statusBarInstruction = "自定义状态栏指令",
        )
        seedPreset()
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("正文"))
            enqueue(chunks = listOf("<StatusBlock><details><summary>s</summary>```v```</details></StatusBlock>"))
        }

        repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        assertEquals("自定义正文指令", api.requests[0].messages.last().content)
        assertEquals("自定义状态栏指令", api.requests[1].messages.last().content)
    }

    @Test
    fun sendMessage_statusTemplate_generatesStatusInstructionFromStructure() = runBlocking {
        val template = StatusTemplate(
            listOf(StatusTemplateSection("角色状态", listOf(StatusField("好感度", "0~100", "50")))),
        )
        seedConversation(statusBarOptimization = true, statusTemplate = template.toJson())
        seedPreset()
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("正文"))
            enqueue(chunks = listOf("<StatusBlock><details><summary>角色状态</summary>好感度：55</details></StatusBlock>"))
        }

        val events = repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        // 状态栏请求的指令由结构生成，且包含字段名/说明/初始值；正文请求仍是默认正文指令。
        val statusInstruction = api.requests[1].messages.last().content
        assertEquals(StatusBarInstructions.buildTemplateInstruction(template), statusInstruction)
        assertTrue(statusInstruction.contains("- 好感度：0~100（初始值：50）"))
        assertEquals(StatusBarInstructions.DEFAULT_BODY_INSTRUCTION, api.requests[0].messages.last().content)
        // 状态栏照常解析并与正文一起落库。
        assertTrue(events.none { it is ChatStreamEvent.StatusFailed })
        val stored = messageDao.all(CONVERSATION_ID)
        assertTrue(stored[1].content.contains("好感度：55"))
    }

    @Test
    fun sendMessage_statusTemplate_customTextInstructionBecomesSupplement() = runBlocking {
        val template = StatusTemplate(listOf(StatusTemplateSection("甲", listOf(StatusField("乙")))))
        seedConversation(
            statusBarOptimization = true,
            statusBarInstruction = "乙的值不要超过 10",
            statusTemplate = template.toJson(),
        )
        seedPreset()
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("正文"))
            enqueue(chunks = listOf("<StatusBlock><details><summary>甲</summary>乙：1</details></StatusBlock>"))
        }

        repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        val statusInstruction = api.requests[1].messages.last().content
        assertTrue(statusInstruction.startsWith(StatusBarInstructions.buildTemplateInstruction(template)))
        assertTrue(statusInstruction.endsWith("补充要求：乙的值不要超过 10"))
    }

    @Test
    fun sendMessage_brokenStatusTemplate_fallsBackToTextInstruction() = runBlocking {
        seedConversation(statusBarOptimization = true, statusTemplate = "{broken json")
        seedPreset()
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("正文"))
            enqueue(chunks = listOf("<StatusBlock><details><summary>s</summary>```v```</details></StatusBlock>"))
        }

        repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        assertEquals(
            StatusBarInstructions.DEFAULT_STATUS_INSTRUCTION,
            api.requests[1].messages.last().content,
        )
    }

    @Test
    fun sendMessage_stripTags_removedFromBodyStreamAndMentionedInBodyInstruction() = runBlocking {
        seedConversation(statusBarOptimization = true, statusStripTags = "status")
        seedPreset()
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("正文一", "<stat", "us>好感度：50</sta", "tus>", "正文二"))
            enqueue(chunks = listOf("<StatusBlock><details><summary>s</summary>```v```</details></StatusBlock>"))
        }

        val events = repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        // 正文里的 <status> 块不应出现在流式正文增量与落库内容中。
        assertEquals("正文一正文二", bodyDeltas(events).joinToString(""))
        val stored = messageDao.all(CONVERSATION_ID)
        assertTrue(stored[1].content.startsWith("正文一正文二"))
        assertFalse(stored[1].content.contains("好感度：50"))
        // 状态栏请求以剔除后的正文作为 assistant 消息。
        assertTrue(api.requests[1].messages.any { it.role == "assistant" && it.content == "正文一正文二" })
        // 默认正文指令里点名了需要避免输出的标签。
        assertTrue(api.requests[0].messages.last().content.contains("<status>"))
    }

    @Test
    fun sendMessage_optimizationOff_ignoresStatusTemplateAndStripTags() = runBlocking {
        seedConversation(
            statusBarOptimization = false,
            statusTemplate = StatusTemplate(
                listOf(StatusTemplateSection("甲", listOf(StatusField("乙")))),
            ).toJson(),
            statusStripTags = "status",
        )
        seedPreset()
        val api = FakeChatApi().apply { enqueue(chunks = listOf("正文<status>x</status>")) }

        repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        assertEquals(1, api.requests.size)
        assertEquals("正文<status>x</status>", messageDao.all(CONVERSATION_ID)[1].content)
    }

    @Test
    fun sendMessage_optimizationOff_singleRequestWithoutStatusEvents() = runBlocking {
        seedConversation(statusBarOptimization = false)
        seedPreset()
        val api = FakeChatApi().apply { enqueue(chunks = listOf("正文")) }

        val events = repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        assertEquals(1, api.requests.size)
        assertTrue(events.none { it is ChatStreamEvent.StatusStarted })
        assertTrue(events.none { it is ChatStreamEvent.StatusDelta })
        assertEquals("正文", bodyDeltas(events).joinToString(""))
        // 未开启优化时正文请求末尾不附加指令。
        assertEquals("user", api.requests[0].messages.last().role)
    }

    // ---------------------------------------------------------------------
    // 剧情增强
    // ---------------------------------------------------------------------

    @Test
    fun sendMessage_storyEnhancement_generatesSummaryAndUpdatesMessage() = runBlocking {
        seedConversation(storyEnhancement = true)
        seedPreset()
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("正文回复"))
            enqueueComplete("主角抵达了城镇。")
        }

        val events = repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        assertEquals(ChatStreamEvent.Completed, events.last())
        assertTrue(events.none { it is ChatStreamEvent.SummaryFailed })
        val stored = messageDao.all(CONVERSATION_ID)
        assertEquals(2, stored.size)
        assertEquals("主角抵达了城镇。", stored[1].summary)
        assertEquals("", stored[1].branches)

        // 总结请求：指令 + 正文；预设未设置思考强度 → 总结请求也不设置。
        val complete = api.completeRequests.single()
        assertEquals(listOf("system", "user"), complete.messages.map { it.role })
        assertEquals("正文回复", complete.messages[1].content)
        assertEquals(StorySummaryInstructions.SUMMARY, complete.messages[0].content)
        assertNull(complete.reasoningEffort)
    }

    @Test
    fun sendMessage_storyBranches_parsesAndStoresBranches() = runBlocking {
        seedConversation(storyEnhancement = true, storyBranches = true)
        seedPreset()
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("正文回复"))
            enqueueComplete("总结：主角进入城堡\n选项1：敲门\n选项2：翻墙\n选项3：离开\n选项4：大喊")
        }

        repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        val stored = messageDao.all(CONVERSATION_ID)
        assertEquals("主角进入城堡", stored[1].summary)
        assertEquals("敲门\n翻墙\n离开\n大喊", stored[1].branches)
        assertEquals(StorySummaryInstructions.SUMMARY_WITH_BRANCHES, api.completeRequests.single().messages[0].content)
    }

    @Test
    fun sendMessage_storySummaryFailure_keepsMessageAndEmitsSummaryFailed() = runBlocking {
        seedConversation(storyEnhancement = true)
        seedPreset()
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("正文回复"))
            enqueueComplete("", failure = ApiException(Kind.SERVER, "总结服务挂了"))
        }

        val events = repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        assertTrue(events.filterIsInstance<ChatStreamEvent.SummaryFailed>().isNotEmpty())
        assertEquals(ChatStreamEvent.Completed, events.last())
        val stored = messageDao.all(CONVERSATION_ID)
        assertEquals(2, stored.size)
        assertEquals("", stored[1].summary)
    }

    @Test
    fun sendMessage_storyRounds_compressesOldHistoryIntoRecap() = runBlocking {
        seedConversation(storyEnhancement = true, storyRounds = 1)
        seedPreset()
        messageDao.seed(conversationId = CONVERSATION_ID, role = "user", content = "第一问")
        messageDao.seed(conversationId = CONVERSATION_ID, role = "assistant", content = "第一答", summary = "第一答总结")
        messageDao.seed(conversationId = CONVERSATION_ID, role = "user", content = "第二问")
        messageDao.seed(conversationId = CONVERSATION_ID, role = "assistant", content = "第二答", summary = "第二答总结")
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("第三答"))
            enqueueComplete("第三答总结")
        }

        repository(api = api).sendMessage(CONVERSATION_ID, "第三问").toList()

        val request = api.requests.single()
        val contents = request.messages.map { it.content }
        assertTrue("前情提要应包含超窗总结", contents.contains("第一答总结"))
        assertTrue("窗口内原话应保留", contents.contains("第二答"))
        assertFalse("超窗的 AI 原话不应发送", contents.contains("第一答"))
        assertFalse("超窗的用户原话不应发送", contents.contains("第一问"))
        assertFalse("窗口外的用户原话不应发送", contents.contains("第二问"))
    }

    @Test
    fun sendMessage_storyEnhancement_scansOnlyWindowAndExcludesOutOfWindowHistory() = runBlocking {
        seedConversation(storyEnhancement = true, storyRounds = 1)
        seedPreset()
        // 超窗消息（第 0 轮）：原文与总结分别含"古剑"和"钥匙"关键词，均不应触发世界书。
        messageDao.seed(conversationId = CONVERSATION_ID, role = "user", content = "第零问提到古剑")
        messageDao.seed(
            conversationId = CONVERSATION_ID,
            role = "assistant",
            content = "第零答",
            summary = "主角在桥下捡到一把钥匙",
        )
        // 窗口内消息（第 1 轮）：含"灯塔"关键词，应触发世界书。
        messageDao.seed(conversationId = CONVERSATION_ID, role = "user", content = "第一问")
        messageDao.seed(conversationId = CONVERSATION_ID, role = "assistant", content = "第一答看到灯塔", summary = "第一答总结")
        worldBookDao.seed(
            conversationId = CONVERSATION_ID,
            title = "钥匙条目",
            keywords = "钥匙",
            content = "钥匙条目正文",
            priority = 5,
            enabled = true,
        )
        worldBookDao.seed(
            conversationId = CONVERSATION_ID,
            title = "古剑条目",
            keywords = "古剑",
            content = "古剑条目正文",
            priority = 5,
            enabled = true,
        )
        worldBookDao.seed(
            conversationId = CONVERSATION_ID,
            title = "灯塔条目",
            keywords = "灯塔",
            content = "灯塔条目正文",
            priority = 5,
            enabled = true,
        )
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("新答"))
            enqueueComplete("新答总结")
        }

        repository(api = api).sendMessage(CONVERSATION_ID, "继续").toList()

        val request = api.requests.single()
        assertTrue(
            "前情提要应包含超窗总结",
            request.messages.any { it.content == "主角在桥下捡到一把钥匙" },
        )
        assertFalse(
            "前情提要中的关键词不应命中世界书",
            request.messages.any { it.content == "钥匙条目正文" },
        )
        assertFalse(
            "超窗原文中的关键词不应命中世界书",
            request.messages.any { it.content == "古剑条目正文" },
        )
        assertTrue(
            "窗口内原文中的关键词应命中世界书",
            request.messages.any { it.content == "灯塔条目正文" },
        )
    }

    @Test
    fun sendMessage_worldbookScan_ignoresStatusBlocksAndExtraStripTags() = runBlocking {
        seedConversation(
            storyEnhancement = true,
            storyRounds = 2,
            statusStripTags = "status",
        )
        seedPreset()
        messageDao.seed(conversationId = CONVERSATION_ID, role = "user", content = "进入房间")
        messageDao.seed(
            conversationId = CONVERSATION_ID,
            role = "assistant",
            content = "桌上放着一盏油灯。\n" +
                "<StatusBlock><details><summary>背包</summary>装备：圣剑</details></StatusBlock>\n" +
                "<status>地点：王都</status>",
            summary = "看到油灯",
        )
        worldBookDao.seed(
            conversationId = CONVERSATION_ID,
            title = "油灯条目",
            keywords = "油灯",
            content = "油灯条目正文",
            priority = 5,
            enabled = true,
        )
        worldBookDao.seed(
            conversationId = CONVERSATION_ID,
            title = "圣剑条目",
            keywords = "圣剑",
            content = "圣剑条目正文",
            priority = 5,
            enabled = true,
        )
        worldBookDao.seed(
            conversationId = CONVERSATION_ID,
            title = "王都条目",
            keywords = "王都",
            content = "王都条目正文",
            priority = 5,
            enabled = true,
        )
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("新答"))
            enqueueComplete("新答总结")
        }

        repository(api = api).sendMessage(CONVERSATION_ID, "环顾四周").toList()

        val request = api.requests.single()
        assertTrue(
            "正文中的关键词应命中世界书",
            request.messages.any { it.content == "油灯条目正文" },
        )
        assertFalse(
            "StatusBlock 中的关键词不应触发世界书",
            request.messages.any { it.content == "圣剑条目正文" },
        )
        assertFalse(
            "额外剔除标签中的关键词不应触发世界书",
            request.messages.any { it.content == "王都条目正文" },
        )
    }

    @Test
    fun sendMessage_constantWorldbookInjectsAndThinkingStrippedFromScanAndSummary() = runBlocking {
        seedConversation(storyEnhancement = true, storyRounds = 2)
        seedPreset()
        messageDao.seed(conversationId = CONVERSATION_ID, role = "user", content = "出发")
        messageDao.seed(
            conversationId = CONVERSATION_ID,
            role = "assistant",
            content = "<thinking>推理中提到了禁咒</thinking>\n普通的正文叙述。\n```<Status>\n[位置]\n地点: 迷雾森林\n```</Status>",
            summary = "出发叙述",
        )
        // 常驻无关键词条目（如艾诺迪亚的系统规则）：应每轮自动注入
        worldBookDao.seed(
            conversationId = CONVERSATION_ID,
            title = "常驻系统规则",
            keywords = "",
            content = "常驻系统规则正文",
            priority = 50,
            enabled = true,
            constant = true,
        )
        // 仅在 <thinking> 或 <Status> 中出现的词：不应触发世界书
        worldBookDao.seed(
            conversationId = CONVERSATION_ID,
            title = "禁咒条目",
            keywords = "禁咒",
            content = "禁咒条目正文",
            priority = 10,
            enabled = true,
        )
        worldBookDao.seed(
            conversationId = CONVERSATION_ID,
            title = "森林条目",
            keywords = "迷雾森林",
            content = "迷雾森林条目正文",
            priority = 10,
            enabled = true,
        )
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("<thinking>本轮思考</thinking>\n本轮实际故事正文"))
            enqueueComplete("本轮总结")
        }

        repository(api = api).sendMessage(CONVERSATION_ID, "继续前进").toList()

        val chatRequest = api.requests.single()
        assertTrue(
            "常驻世界书无需关键词也应自动注入",
            chatRequest.messages.any { it.content == "常驻系统规则正文" },
        )
        assertFalse(
            "<thinking> 中的关键词不应触发世界书",
            chatRequest.messages.any { it.content == "禁咒条目正文" },
        )
        assertFalse(
            "<Status> 中的关键词不应触发世界书",
            chatRequest.messages.any { it.content == "迷雾森林条目正文" },
        )

        val summaryRequest = api.completeRequests.single()
        val summaryUserMsg = summaryRequest.messages.last().content
        assertEquals("送去生成剧情总结的文本应剔除 <thinking> 块", "本轮实际故事正文", summaryUserMsg)
    }

    @Test
    fun sendMessage_storySummaryEffort_usesNoneWhenPresetHasEffort() = runBlocking {
        seedConversation(storyEnhancement = true)
        seedPreset(reasoningEffort = "high")
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("正文回复"))
            enqueueComplete("总结内容")
        }

        repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        // 预设已设置思考强度 → 总结请求强制"不思考"；正文请求保持预设。
        assertEquals("high", api.requests.single().reasoningEffort)
        assertEquals("none", api.completeRequests.single().reasoningEffort)
    }

    @Test
    fun sendMessage_enhancementOff_noSummaryRequest() = runBlocking {
        seedConversation(storyEnhancement = false)
        seedPreset()
        val api = FakeChatApi().apply { enqueue(chunks = listOf("正文回复")) }

        repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        assertTrue(api.completeRequests.isEmpty())
        assertEquals("", messageDao.all(CONVERSATION_ID)[1].summary)
    }

    // ---------------------------------------------------------------------
    // 状态栏/剧情总结使用独立模型预设
    // ---------------------------------------------------------------------

    @Test
    fun sendMessage_statusRequest_usesIndependentPreset() = runBlocking {
        seedConversation(statusBarOptimization = true, statusPresetId = AUX_PRESET_ID)
        seedPreset(reasoningEffort = "high")
        seedPreset(
            id = AUX_PRESET_ID,
            name = "辅助预设",
            baseUrl = AUX_BASE_URL,
            model = AUX_MODEL,
            reasoningEffort = "medium",
            apiKeyEncrypted = AUX_STORED_API_KEY,
        )
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("正文", "。"))
            enqueue(chunks = listOf("<StatusBlock><details><summary>状态</summary>ok</details></StatusBlock>"))
        }

        repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        assertEquals(2, api.requests.size)
        // 正文请求使用主预设。
        assertEquals(BASE_URL, api.requests[0].baseUrl)
        assertEquals(MODEL, api.requests[0].model)
        assertEquals("high", api.requests[0].reasoningEffort)
        // 状态栏请求使用独立预设（API/模型/思考强度均来自该预设）。
        assertEquals(AUX_BASE_URL, api.requests[1].baseUrl)
        assertEquals(AUX_MODEL, api.requests[1].model)
        assertEquals(AUX_STORED_API_KEY, api.requests[1].apiKey)
        assertEquals("medium", api.requests[1].reasoningEffort)
    }

    @Test
    fun sendMessage_statusRequest_independentPresetRespectsForceNoThinking() = runBlocking {
        seedConversation(
            statusBarOptimization = true,
            statusPresetId = AUX_PRESET_ID,
            statusForceNoThinking = true,
        )
        seedPreset()
        seedPreset(
            id = AUX_PRESET_ID,
            name = "辅助预设",
            baseUrl = AUX_BASE_URL,
            model = AUX_MODEL,
            reasoningEffort = "high",
        )
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("正文"))
            enqueue(chunks = listOf("<StatusBlock><details><summary>状态</summary>ok</details></StatusBlock>"))
        }

        repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        assertEquals("none", api.requests[1].reasoningEffort)
    }

    @Test
    fun sendMessage_storySummary_usesIndependentPreset() = runBlocking {
        seedConversation(storyEnhancement = true, storyPresetId = AUX_PRESET_ID)
        seedPreset(reasoningEffort = "high")
        seedPreset(
            id = AUX_PRESET_ID,
            name = "辅助预设",
            baseUrl = AUX_BASE_URL,
            model = AUX_MODEL,
            reasoningEffort = null,
            apiKeyEncrypted = AUX_STORED_API_KEY,
        )
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("正文回复"))
            enqueueComplete("总结内容")
        }

        repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        val complete = api.completeRequests.single()
        assertEquals(AUX_BASE_URL, complete.baseUrl)
        assertEquals(AUX_MODEL, complete.model)
        assertEquals(AUX_STORED_API_KEY, complete.apiKey)
        // 辅助预设未设置思考强度 → 总结请求也不设置（规则来源为辅助预设）。
        assertNull(complete.reasoningEffort)
        assertEquals("high", api.requests.single().reasoningEffort)
    }

    @Test
    fun sendMessage_storySummary_auxPresetWithEffort_forcedToNone() = runBlocking {
        seedConversation(storyEnhancement = true, storyPresetId = AUX_PRESET_ID)
        seedPreset()
        seedPreset(
            id = AUX_PRESET_ID,
            name = "辅助预设",
            baseUrl = AUX_BASE_URL,
            model = AUX_MODEL,
            reasoningEffort = "high",
        )
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("正文回复"))
            enqueueComplete("总结内容")
        }

        repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        assertEquals("none", api.completeRequests.single().reasoningEffort)
    }

    @Test
    fun sendMessage_auxPresetDeleted_throwsVisibleError() = runBlocking {
        seedConversation(storyEnhancement = true, storyPresetId = 999L)
        seedPreset()
        val api = FakeChatApi().apply { enqueue(chunks = listOf("正文回复")) }

        val error = assertThrowsBlocking(IllegalStateException::class.java) {
            repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()
        }

        assertTrue(error.message.orEmpty().contains("已被删除"))
        // 主请求未发出；用户消息已落库（修复设置后可重试）。
        assertTrue(api.requests.isEmpty())
        assertEquals(1, messageDao.all(CONVERSATION_ID).count { it.role == "user" })
    }

    @Test
    fun sendMessage_auxPresetSameAsMain_followsMain() = runBlocking {
        seedConversation(statusBarOptimization = true, statusPresetId = PRESET_ID)
        seedPreset(reasoningEffort = "high")
        val api = FakeChatApi().apply {
            enqueue(chunks = listOf("正文"))
            enqueue(chunks = listOf("<StatusBlock><details><summary>状态</summary>ok</details></StatusBlock>"))
        }

        repository(api = api).sendMessage(CONVERSATION_ID, "你好").toList()

        assertEquals(2, api.requests.size)
        assertEquals(BASE_URL, api.requests[1].baseUrl)
        assertEquals(MODEL, api.requests[1].model)
        assertEquals("high", api.requests[1].reasoningEffort)
    }

    // ---------------------------------------------------------------------
    // 测试辅助
    // ---------------------------------------------------------------------

    private fun bodyDeltas(events: List<ChatStreamEvent>): List<String> =
        events.filterIsInstance<ChatStreamEvent.BodyDelta>().map { it.text }

    private fun repository(
        api: ChatApi,
        settings: SettingsDataStore.AppSettings = SettingsDataStore.AppSettings(),
    ): ChatRepository = ChatRepository(
        conversationDao = conversationDao,
        messageDao = messageDao,
        worldBookDao = worldBookDao,
        presetDao = presetDao,
        settings = FakeSettingsRepository(settings),
        api = api,
        keyDecryptor = { stored -> stored },
        now = { FIXED_NOW },
    )

    private fun seedConversation(
        title: String = "",
        presetId: Long? = PRESET_ID,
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
    ) {
        conversationDao.seed(
            ConversationEntity(
                id = CONVERSATION_ID,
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
                storyRounds = storyRounds,
                statusPresetId = statusPresetId,
                storyPresetId = storyPresetId,
                statusTemplate = statusTemplate,
                statusStripTags = statusStripTags,
                createdAt = 0L,
                updatedAt = 0L,
            ),
        )
    }

    private fun seedPreset(
        id: Long = PRESET_ID,
        name: String = "测试预设",
        baseUrl: String = BASE_URL,
        model: String = MODEL,
        reasoningEffort: String? = null,
        apiKeyEncrypted: String = STORED_API_KEY,
    ) {
        presetDao.seed(
            ModelPresetEntity(
                id = id,
                name = name,
                baseUrl = baseUrl,
                apiKeyEncrypted = apiKeyEncrypted,
                model = model,
                reasoningEffort = reasoningEffort,
            ),
        )
    }

    private fun <T : Throwable> assertThrowsBlocking(
        expected: Class<T>,
        block: suspend () -> Unit,
    ): T = assertThrows(expected) {
        runBlocking { block() }
    }

    private companion object {
        /** 测试会话 id。 */
        const val CONVERSATION_ID = 1L

        /** 测试预设 id。 */
        const val PRESET_ID = 10L

        /** 状态栏/剧情总结独立预设 id。 */
        const val AUX_PRESET_ID = 11L

        /** 独立预设的 BaseURL。 */
        const val AUX_BASE_URL = "https://aux.example.test/v1"

        /** 独立预设的模型名。 */
        const val AUX_MODEL = "aux-model"

        /** 独立预设的 API Key 密文（假解密器原样返回）。 */
        const val AUX_STORED_API_KEY = "aux-encrypted-api-key"

        /** 测试 BaseURL。 */
        const val BASE_URL = "https://api.example.test/v1"

        /** 测试模型名。 */
        const val MODEL = "test-model"

        /** 测试用 API Key 密文（假解密器原样返回）。 */
        const val STORED_API_KEY = "encrypted-api-key"

        /** 测试中固定的时间戳，保证落库时间可预期。 */
        const val FIXED_NOW = 1_000L
    }
}

// -------------------------------------------------------------------------
// 内存假 DAO / 假服务实现（仅用于纯 JVM 单元测试）
// -------------------------------------------------------------------------

/** 内存版 [ConversationDao]。 */
private class FakeConversationDao : ConversationDao {

    private val items = mutableListOf<ConversationEntity>()
    private var nextId = 1L

    fun seed(entity: ConversationEntity): ConversationEntity {
        val stored = if (entity.id == 0L) entity.copy(id = nextId++) else entity
        items.removeAll { it.id == stored.id }
        items.add(stored)
        if (stored.id >= nextId) nextId = stored.id + 1
        return stored
    }

    fun find(id: Long): ConversationEntity? = items.firstOrNull { it.id == id }

    override fun observeAll(): Flow<List<ConversationEntity>> = flowOf(items.toList())

    override fun observeAllWithPreview(): Flow<List<ConversationWithPreview>> =
        flowOf(items.map { ConversationWithPreview(it) })

    override fun observeById(id: Long): Flow<ConversationEntity?> = flowOf(find(id))

    override suspend fun getById(id: Long): ConversationEntity? = find(id)

    override suspend fun insert(entity: ConversationEntity): Long {
        val stored = if (entity.id == 0L) entity.copy(id = nextId++) else entity
        items.add(stored)
        if (stored.id >= nextId) nextId = stored.id + 1
        return stored.id
    }

    override suspend fun update(entity: ConversationEntity) {
        val index = items.indexOfFirst { it.id == entity.id }
        if (index >= 0) items[index] = entity else items.add(entity)
    }

    override suspend fun delete(entity: ConversationEntity) {
        items.removeAll { it.id == entity.id }
    }

    override suspend fun deleteById(id: Long) {
        items.removeAll { it.id == id }
    }
}

/** 内存版 [PresetDao]。 */
private class FakePresetDao : PresetDao {

    private val items = mutableListOf<ModelPresetEntity>()
    private var nextId = 1L

    fun seed(entity: ModelPresetEntity) {
        val stored = if (entity.id == 0L) entity.copy(id = nextId++) else entity
        items.add(stored)
        if (stored.id >= nextId) nextId = stored.id + 1
    }

    override suspend fun upsert(entity: ModelPresetEntity) {
        if (entity.id == 0L) {
            items.add(entity.copy(id = nextId++))
        } else {
            val index = items.indexOfFirst { it.id == entity.id }
            if (index >= 0) {
                items[index] = entity
            } else {
                items.add(entity)
                if (entity.id >= nextId) nextId = entity.id + 1
            }
        }
    }

    override fun observeAll(): Flow<List<ModelPresetEntity>> = flowOf(items.toList())

    override suspend fun getAll(): List<ModelPresetEntity> = items.toList()

    override suspend fun getById(id: Long): ModelPresetEntity? = items.firstOrNull { it.id == id }

    override suspend fun delete(entity: ModelPresetEntity) {
        items.removeAll { it.id == entity.id }
    }
}

/** 内存版 [MessageDao]。 */
private class FakeMessageDao : MessageDao {

    private val items = mutableListOf<MessageEntity>()
    private var nextId = 1L

    fun seed(conversationId: Long, role: String, content: String, summary: String = ""): MessageEntity {
        val stored = MessageEntity(
            id = nextId++,
            conversationId = conversationId,
            role = role,
            content = content,
            summary = summary,
            createdAt = 0L,
        )
        items.add(stored)
        return stored
    }

    fun all(conversationId: Long): List<MessageEntity> =
        items.filter { it.conversationId == conversationId }.sortedBy { it.id }

    override fun observeByConversation(conversationId: Long): Flow<List<MessageEntity>> =
        flowOf(all(conversationId))

    override suspend fun getByConversation(conversationId: Long): List<MessageEntity> = all(conversationId)

    override suspend fun insert(entity: MessageEntity): Long {
        val id = if (entity.id == 0L) nextId++ else entity.id
        items.add(entity.copy(id = id))
        if (id >= nextId) nextId = id + 1
        return id
    }

    override suspend fun deleteByIdAndLater(conversationId: Long, messageId: Long) {
        items.removeAll { it.conversationId == conversationId && it.id >= messageId }
    }

    override suspend fun deleteLastAssistant(conversationId: Long) {
        val lastAssistant = items
            .filter { it.conversationId == conversationId && it.role == "assistant" }
            .maxByOrNull { it.id }
            ?: return
        items.removeAll { it.id == lastAssistant.id }
    }

    override suspend fun getLastMessage(conversationId: Long): MessageEntity? =
        items.filter { it.conversationId == conversationId }.maxByOrNull { it.id }

    override suspend fun updateSummary(id: Long, summary: String, branches: String) {
        val index = items.indexOfFirst { it.id == id }
        if (index >= 0) {
            items[index] = items[index].copy(summary = summary, branches = branches)
        }
    }

    override suspend fun updateStoryUsage(
        id: Long,
        promptTokens: Int?,
        completionTokens: Int?,
        estimated: Boolean?,
    ) {
        val index = items.indexOfFirst { it.id == id }
        if (index >= 0) {
            items[index] = items[index].copy(
                storyPromptTokens = promptTokens,
                storyCompletionTokens = completionTokens,
                storyTokensEstimated = estimated,
            )
        }
    }
}

/** 内存版 [WorldBookDao]。 */
private class FakeWorldBookDao : WorldBookDao {

    private val items = mutableListOf<WorldBookEntryEntity>()
    private var nextId = 1L

    fun seed(
        conversationId: Long,
        title: String,
        keywords: String,
        content: String,
        priority: Int,
        enabled: Boolean,
        constant: Boolean = false,
    ) {
        items.add(
            WorldBookEntryEntity(
                id = nextId++,
                conversationId = conversationId,
                title = title,
                keywords = keywords,
                content = content,
                priority = priority,
                enabled = enabled,
                constant = constant,
            ),
        )
    }

    private fun enabledOf(conversationId: Long): List<WorldBookEntryEntity> =
        items.filter { it.conversationId == conversationId && it.enabled }
            .sortedWith(compareByDescending<WorldBookEntryEntity> { it.priority }.thenBy { it.id })

    override fun observeByConversation(conversationId: Long): Flow<List<WorldBookEntryEntity>> =
        flowOf(
            items.filter { it.conversationId == conversationId }
                .sortedWith(compareByDescending<WorldBookEntryEntity> { it.priority }.thenBy { it.id }),
        )

    override suspend fun getById(id: Long): WorldBookEntryEntity? = items.firstOrNull { it.id == id }

    override suspend fun getByConversation(conversationId: Long): List<WorldBookEntryEntity> =
        items.filter { it.conversationId == conversationId }

    override suspend fun getEnabledByConversation(conversationId: Long): List<WorldBookEntryEntity> =
        enabledOf(conversationId)

    override suspend fun insert(entity: WorldBookEntryEntity): Long {
        val id = if (entity.id == 0L) nextId++ else entity.id
        items.add(entity.copy(id = id))
        if (id >= nextId) nextId = id + 1
        return id
    }

    override suspend fun update(entity: WorldBookEntryEntity) {
        val index = items.indexOfFirst { it.id == entity.id }
        if (index >= 0) items[index] = entity else items.add(entity)
    }

    override suspend fun delete(entity: WorldBookEntryEntity) {
        items.removeAll { it.id == entity.id }
    }
}

/** 固定返回指定快照的内存版 [SettingsRepository]。 */
private class FakeSettingsRepository(
    private val fixed: SettingsDataStore.AppSettings,
) : SettingsRepository {

    override val settingsFlow: Flow<SettingsDataStore.AppSettings> = MutableStateFlow(fixed)

    override suspend fun current(): SettingsDataStore.AppSettings = fixed

    override suspend fun setGlobalPrompt(v: String) = Unit

    override suspend fun setContextLimitChars(v: Int) = Unit

    override suspend fun setTemperature(v: Float) = Unit

    override suspend fun setDefaultPresetId(v: Long?) = Unit

    override suspend fun setThemeMode(v: SettingsDataStore.ThemeMode) = Unit

    override suspend fun setDynamicColor(v: Boolean) = Unit

    override suspend fun setChatFontScale(v: Float) = Unit
}

/** 按队列依次响应、记录请求参数的假 [ChatApi]。 */
private class FakeChatApi : ChatApi {

    val requests = mutableListOf<RecordedRequest>()
    private val responses = ArrayDeque<StreamResponse>()

    /** 非流式请求记录。 */
    val completeRequests = mutableListOf<CompleteRequest>()
    private val completeResponses = ArrayDeque<CompleteResponse>()

    /**
     * 追加一次流式响应：先发完 [chunks]，再发服务端 [usage]（若有），最后抛出 [failure]（若有）。
     *
     * @param usage 模拟服务端返回的 token 用量；null 表示服务端未返回（走本地估算）。
     */
    fun enqueue(
        chunks: List<String> = emptyList(),
        failure: Exception? = null,
        usage: ChatUsage? = null,
    ) {
        responses.addLast(StreamResponse(chunks, failure, usage))
    }

    /**
     * 追加一次非流式响应：返回 [reply] 与 [usage]，或抛出 [failure]（可为 null）。
     */
    fun enqueueComplete(
        reply: String,
        failure: Exception? = null,
        usage: ChatUsage? = null,
    ) {
        completeResponses.addLast(CompleteResponse(reply, failure, usage))
    }

    override fun chatStream(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<ChatMessage>,
        temperature: Double,
        reasoningEffort: String?,
    ): Flow<ChatStreamItem> = flow {
        requests.add(RecordedRequest(baseUrl, apiKey, model, messages, temperature, reasoningEffort))
        val response = if (responses.isEmpty()) {
            StreamResponse(emptyList(), null, null)
        } else {
            responses.removeFirst()
        }
        for (chunk in response.chunks) {
            emit(ChatStreamItem.Delta(chunk))
        }
        response.usage?.let { emit(ChatStreamItem.Usage(it)) }
        response.failure?.let { throw it }
    }

    override suspend fun complete(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<ChatMessage>,
        temperature: Double,
        reasoningEffort: String?,
    ): ChatCompletionResult {
        completeRequests.add(CompleteRequest(baseUrl, apiKey, model, messages, temperature, reasoningEffort))
        val response = if (completeResponses.isEmpty()) {
            CompleteResponse("", null, null)
        } else {
            completeResponses.removeFirst()
        }
        response.failure?.let { throw it }
        return ChatCompletionResult(response.reply, response.usage)
    }
}

/** 假流式响应：分片 + 可选失败 + 可选服务端用量。 */
private data class StreamResponse(
    val chunks: List<String>,
    val failure: Exception?,
    val usage: ChatUsage?,
)

/** 假非流式响应：回复 + 可选失败 + 可选服务端用量。 */
private data class CompleteResponse(
    val reply: String,
    val failure: Exception?,
    val usage: ChatUsage?,
)

/** 假 [ChatApi] 记录下来的单次流式请求参数。 */
private data class RecordedRequest(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val messages: List<ChatMessage>,
    val temperature: Double,
    val reasoningEffort: String?,
)

/** 假 [ChatApi] 记录下来的单次非流式请求参数。 */
private data class CompleteRequest(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val messages: List<ChatMessage>,
    val temperature: Double,
    val reasoningEffort: String?,
)
