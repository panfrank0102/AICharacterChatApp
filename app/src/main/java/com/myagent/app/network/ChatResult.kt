package com.myagent.app.network

/**
 * 服务端返回的 token 用量（OpenAI 兼容响应的 `usage` 字段）。
 *
 * 流式响应通常在 `[DONE]` 前最后一个 chunk 返回；非流式响应在响应体顶层返回。
 * 服务端未返回时（提前停止、部分兼容服务不返回等）由调用方回退本地估算。
 *
 * @param promptTokens 发送（prompt）token 数。
 * @param completionTokens 生成（completion）token 数。
 */
data class ChatUsage(
    val promptTokens: Int,
    val completionTokens: Int,
)

/**
 * 流式响应的单条事件：文本增量或服务端返回的 token 用量。
 *
 * 一次流式请求通常先收到若干 [Delta]，最后收到一条 [Usage]（若服务端支持并返回）；
 * 提前停止或服务端未返回 usage 时不会出现 [Usage]。
 */
sealed interface ChatStreamItem {

    /** 文本增量。 */
    data class Delta(val text: String) : ChatStreamItem

    /** 服务端返回的 token 用量。 */
    data class Usage(val usage: ChatUsage) : ChatStreamItem
}

/**
 * 非流式请求的结果。
 *
 * @param content 完整回复文本（模型未输出内容时为空串）。
 * @param usage 服务端返回的 token 用量；未返回时为 null。
 */
data class ChatCompletionResult(
    val content: String,
    val usage: ChatUsage?,
)
