package com.myagent.app.network.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 聊天消息，role 取值通常为 system、user 或 assistant。
 */
@Serializable
data class ChatMessage(
    val role: String,
    val content: String,
)

/**
 * 流式请求选项：要求服务端在流末尾返回 token 用量。
 *
 * 对应 OpenAI 兼容接口的 `stream_options.include_usage`；部分兼容服务不认识该字段，
 * 客户端会在首个分片前报错时去掉该参数重试一次（见 `OpenAiClient.chatStream`）。
 */
@Serializable
data class StreamOptions(
    @SerialName("include_usage")
    val includeUsage: Boolean = true,
)

/**
 * OpenAI 兼容 /chat/completions 接口的请求体。
 *
 * [reasoningEffort] 对应 DeepSeek 的 `reasoning_effort` 参数：
 * `none`/`low`/`medium`/`high`，null 时不发送该字段（兼容不支持该参数的模型）。
 * [streamOptions] 仅在流式请求时携带（非流式响应本身就会返回 usage）。
 */
@Serializable
data class ChatRequest(
    val model: String,
    val messages: List<ChatMessage>,
    val stream: Boolean = true,
    val temperature: Double,
    @SerialName("reasoning_effort")
    val reasoningEffort: String? = null,
    @SerialName("stream_options")
    val streamOptions: StreamOptions? = null,
)

/**
 * 服务端返回的 token 用量。
 *
 * @property promptTokens 发送（prompt）token 数。
 * @property completionTokens 生成（completion）token 数。
 * @property totalTokens 合计 token 数（部分服务端不返回，缺省为 0）。
 */
@Serializable
data class Usage(
    @SerialName("prompt_tokens")
    val promptTokens: Int = 0,
    @SerialName("completion_tokens")
    val completionTokens: Int = 0,
    @SerialName("total_tokens")
    val totalTokens: Int = 0,
)

/**
 * 流式响应中的单个 SSE 数据块。
 *
 * 携带 `usage` 的 chunk 通常在 `[DONE]` 前最后一个到达，此时 `choices` 为空。
 */
@Serializable
data class ChatCompletionChunk(
    val choices: List<ChunkChoice> = emptyList(),
    val usage: Usage? = null,
)

/**
 * 流式响应中的候选结果。
 */
@Serializable
data class ChunkChoice(
    val delta: Delta? = null,
)

/**
 * 流式响应中的增量内容。
 */
@Serializable
data class Delta(
    val content: String? = null,
)

/**
 * 非流式完整响应。
 */
@Serializable
data class ChatCompletionResponse(
    val choices: List<ResponseChoice> = emptyList(),
    val usage: Usage? = null,
)

/**
 * 非流式响应中的候选结果。
 */
@Serializable
data class ResponseChoice(
    val message: ChatMessage? = null,
)
