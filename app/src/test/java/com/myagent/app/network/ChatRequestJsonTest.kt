package com.myagent.app.network

import com.myagent.app.network.dto.ChatCompletionChunk
import com.myagent.app.network.dto.ChatMessage
import com.myagent.app.network.dto.ChatRequest
import com.myagent.app.network.dto.StreamOptions
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 请求体 JSON 序列化与响应用量解析测试：确认思考强度 / stream_options 字段按约定写入或省略，
 * 以及服务端 `usage` 能被正确解析。
 *
 * 复用 [OPEN_AI_JSON]，保证测试与生产请求/响应的序列化配置一致。
 */
class ChatRequestJsonTest {

    /** 构造一次普通流式请求体 JSON。 */
    private fun payload(reasoningEffort: String?): String = OPEN_AI_JSON.encodeToString(
        ChatRequest(
            model = "deepseek-chat",
            messages = listOf(ChatMessage(role = "user", content = "你好")),
            stream = true,
            temperature = 0.7,
            reasoningEffort = reasoningEffort,
        ),
    )

    @Test
    fun nullReasoningEffort_isOmittedFromPayload() {
        val json = payload(null)
        assertFalse("不设置思考强度时不应出现 reasoning_effort 字段", json.contains("reasoning_effort"))
        // encodeDefaults = true：stream 默认值仍要显式写入。
        assertTrue("应显式携带 stream=true", json.contains("\"stream\":true"))
    }

    @Test
    fun nonNullReasoningEffort_isWrittenWithSnakeCaseKey() {
        val json = payload("medium")
        assertTrue(
            "应写入 reasoning_effort=medium（snake_case 键名），实际：$json",
            json.contains("\"reasoning_effort\":\"medium\""),
        )
    }

    @Test
    fun eachSupportedEffortValue_serializes() {
        listOf("none", "low", "medium", "high").forEach { effort ->
            val json = payload(effort)
            assertTrue(
                "reasoning_effort=$effort 应写入请求体，实际：$json",
                json.contains("\"reasoning_effort\":\"$effort\""),
            )
        }
    }

    @Test
    fun streamOptions_includeUsage_isWrittenWhenSet() {
        val json = OPEN_AI_JSON.encodeToString(
            ChatRequest(
                model = "deepseek-chat",
                messages = listOf(ChatMessage(role = "user", content = "你好")),
                stream = true,
                temperature = 0.7,
                streamOptions = StreamOptions(includeUsage = true),
            ),
        )
        assertTrue(
            "流式请求应写入 stream_options.include_usage=true，实际：$json",
            json.contains("\"stream_options\":{\"include_usage\":true}"),
        )
    }

    @Test
    fun nullStreamOptions_isOmittedFromPayload() {
        assertFalse("未设置 stream_options 时不应写入该字段", payload("medium").contains("stream_options"))
    }

    @Test
    fun chunkWithUsage_parsesPromptAndCompletionTokens() {
        val chunk = OPEN_AI_JSON.decodeFromString<ChatCompletionChunk>(
            """{"choices":[],"usage":{"prompt_tokens":10,"completion_tokens":4,"total_tokens":14}}""",
        )
        assertEquals(10, chunk.usage?.promptTokens)
        assertEquals(4, chunk.usage?.completionTokens)
        assertEquals(14, chunk.usage?.totalTokens)
    }

    @Test
    fun chunkWithoutUsage_parsesAsNullUsage() {
        val chunk = OPEN_AI_JSON.decodeFromString<ChatCompletionChunk>(
            """{"choices":[{"delta":{"content":"你"}}]}""",
        )
        assertEquals("你", chunk.choices.firstOrNull()?.delta?.content)
        assertEquals(null, chunk.usage)
    }
}
