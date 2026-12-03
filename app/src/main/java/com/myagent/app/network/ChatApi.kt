package com.myagent.app.network

import com.myagent.app.network.dto.ChatMessage
import kotlinx.coroutines.flow.Flow

/**
 * 聊天接口抽象，便于在 Repository/ViewModel 中替换实现（如单元测试假实现）。
 */
interface ChatApi {

    /**
     * 发起一次聊天请求，逐段返回文本增量与服务端 token 用量（若有）。
     *
     * 收集取消即停止生成。请求默认携带 `stream_options.include_usage=true` 以获取服务端用量；
     * 若服务端不认识该参数并在输出任何分片前报错，实现方会去掉该参数重试一次
     * （见 [OpenAiClient.chatStream]）。
     *
     * @param reasoningEffort 思考强度（DeepSeek `reasoning_effort`）：`none`/`low`/`medium`/`high`；
     * 传 null 表示不发送该参数，兼容不支持思考强度的模型。
     * @throws ApiException 网络、HTTP 或解析错误。
     */
    fun chatStream(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<ChatMessage>,
        temperature: Double = 0.7,
        reasoningEffort: String? = null,
    ): Flow<ChatStreamItem>

    /**
     * 发起一次非流式聊天请求，返回完整回复文本与服务端 token 用量（剧情总结等场景使用）。
     *
     * @param reasoningEffort 思考强度（`none`/`low`/`medium`/`high` 等），null 表示不发送该参数。
     * @throws ApiException 网络、HTTP 或解析错误。
     */
    suspend fun complete(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<ChatMessage>,
        temperature: Double = 0.7,
        reasoningEffort: String? = null,
    ): ChatCompletionResult
}
