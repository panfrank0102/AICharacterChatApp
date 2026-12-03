package com.myagent.app.network

import com.myagent.app.network.dto.ChatCompletionChunk
import com.myagent.app.network.dto.ChatCompletionResponse
import com.myagent.app.network.dto.ChatMessage
import com.myagent.app.network.dto.ChatRequest
import com.myagent.app.network.dto.StreamOptions
import com.myagent.app.network.dto.Usage
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSource

private val JSON_MEDIA_TYPE = "application/json".toMediaType()

/**
 * OpenAI 兼容接口的 JSON 配置（internal 便于单元测试复用）。
 *
 * - [Json.ignoreUnknownKeys]：忽略服务端新增字段；
 * - [Json.encodeDefaults]：确保 `stream=true` 等默认值写入请求体；
 * - [Json.explicitNulls] = false：null 字段（如未设置的 `reasoning_effort`）不写入请求体。
 */
internal val OPEN_AI_JSON: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

/**
 * OpenAI 兼容 `/chat/completions` 客户端。
 *
 * 支持 SSE 流式增量返回；若服务端忽略 stream 参数直接返回完整 JSON，
 * 也会解析后一次性发出全部文本。流式请求默认携带 `stream_options.include_usage=true`
 * 以获取服务端 token 用量；若服务端首个分片前就报错（常见于不认识该参数的兼容服务），
 * 会去掉该参数重试一次。
 *
 * @param client 底层 OkHttp 客户端，默认已配置流式读取不超时。
 */
class OpenAiClient(private val client: OkHttpClient = defaultClient()) : ChatApi {

    private val json = OPEN_AI_JSON

    /**
     * 发起一次聊天请求，逐段返回文本增量与服务端 token 用量（若服务端返回）。
     *
     * 调用方取消收集即可停止生成；SSE 的每个非空 delta 会立即发出。
     * 请求先尝试携带 `stream_options.include_usage=true`；若在输出任何分片前收到 HTTP 错误
     * （可能是不认识该参数），去掉该参数重试一次，仍失败则抛出。
     *
     * @param baseUrl 服务地址，末尾斜杠可有可无。
     * @param apiKey API Key，会以 Bearer 方式放入请求头。
     * @param model 模型名。
     * @param messages 本次请求的完整消息列表。
     * @param temperature 采样温度。
     * @param reasoningEffort 思考强度（`none`/`low`/`medium`/`high`），null 表示不发送该参数。
     * @return 文本增量与最终 token 用量（若有）的事件流。
     * @throws ApiException 网络、HTTP 或解析错误。
     */
    override fun chatStream(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<ChatMessage>,
        temperature: Double,
        reasoningEffort: String?,
    ): Flow<ChatStreamItem> = flow {
        var includeUsage = true
        while (true) {
            // 本轮尝试是否已向收集方发出过分片（已开始输出的错误不重试，避免内容重复）。
            var emitted = false
            try {
                coroutineScope {
                    // 阻塞读取放在 IO 协程中，通过 Channel 把增量送回 Flow 的收集上下文。
                    val chunks = Channel<ChatStreamItem>(Channel.UNLIMITED)
                    val producer = launch {
                        try {
                            streamInto(
                                baseUrl = baseUrl,
                                apiKey = apiKey,
                                model = model,
                                messages = messages,
                                temperature = temperature,
                                reasoningEffort = reasoningEffort,
                                includeUsage = includeUsage,
                                chunks = chunks,
                            )
                            chunks.close()
                        } catch (e: CancellationException) {
                            chunks.cancel(e)
                            throw e
                        } catch (e: Exception) {
                            chunks.close(e)
                        }
                    }
                    try {
                        for (chunk in chunks) {
                            emitted = true
                            emit(chunk)
                        }
                    } finally {
                        producer.cancel()
                    }
                }
                return@flow
            } catch (e: ApiException) {
                // 仅在"尚未输出任何分片 + 可能是 stream_options 不被支持"时去掉参数重试一次。
                if (includeUsage && !emitted && e.kind == Kind.HTTP) {
                    includeUsage = false
                    continue
                }
                throw e
            }
        }
    }

    /**
     * 发起一次非流式聊天请求，返回完整回复文本与服务端 token 用量（未返回时为 null）。
     *
     * @param baseUrl 服务地址，末尾斜杠可有可无。
     * @param apiKey API Key，会以 Bearer 方式放入请求头。
     * @param model 模型名。
     * @param messages 本次请求的完整消息列表。
     * @param temperature 采样温度。
     * @param reasoningEffort 思考强度（`none`/`low`/`medium`/`high` 等），null 表示不发送该参数。
     * @throws ApiException 网络、HTTP 或解析错误。
     */
    override suspend fun complete(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<ChatMessage>,
        temperature: Double,
        reasoningEffort: String?,
    ): ChatCompletionResult = withContext(Dispatchers.IO) {
        val request = buildRequest(
            baseUrl = baseUrl,
            apiKey = apiKey,
            model = model,
            messages = messages,
            temperature = temperature,
            reasoningEffort = reasoningEffort,
            stream = false,
        )
        val call = client.newCall(request)
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val errorBody = response.body.string().take(200)
                    throw mapHttpError(response.code, errorBody)
                }
                val body = response.body.string()
                val parsed = json.decodeFromString<ChatCompletionResponse>(body)
                ChatCompletionResult(
                    content = parsed.choices.firstOrNull()?.message?.content.orEmpty(),
                    usage = parsed.usage?.toChatUsage(),
                )
            }
        } catch (e: ApiException) {
            throw e
        } catch (e: SerializationException) {
            throw ApiException(Kind.PARSE, e.message ?: ApiException.userMessage(Kind.PARSE))
        } catch (e: IOException) {
            throw ApiException(Kind.NETWORK, e.message ?: ApiException.userMessage(Kind.NETWORK))
        }
    }

    private suspend fun streamInto(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<ChatMessage>,
        temperature: Double,
        reasoningEffort: String?,
        includeUsage: Boolean,
        chunks: SendChannel<ChatStreamItem>,
    ) {
        withContext(Dispatchers.IO) {
            try {
                val request = buildRequest(
                    baseUrl = baseUrl,
                    apiKey = apiKey,
                    model = model,
                    messages = messages,
                    temperature = temperature,
                    reasoningEffort = reasoningEffort,
                    includeUsage = includeUsage,
                )
                val call = client.newCall(request)
                // 取消收集时主动取消 OkHttp 调用，避免阻塞在未设置超时的读取上。
                val cancelWatcher = launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        call.cancel()
                    }
                }
                try {
                    call.execute().use { response ->
                        if (!response.isSuccessful) {
                            val errorBody = response.body.string().take(200)
                            throw mapHttpError(response.code, errorBody)
                        }
                        val contentType = response.header("Content-Type").orEmpty()
                        if (contentType.contains("text/event-stream", ignoreCase = true)) {
                            readSse(response.body.source(), chunks)
                        } else {
                            emitWholeResponse(response.body.string(), chunks)
                        }
                    }
                } finally {
                    cancelWatcher.cancel()
                }
            } catch (e: ApiException) {
                throw e
            } catch (e: SerializationException) {
                throw ApiException(Kind.PARSE, e.message ?: ApiException.userMessage(Kind.PARSE))
            } catch (e: IOException) {
                throw ApiException(Kind.NETWORK, e.message ?: ApiException.userMessage(Kind.NETWORK))
            }
        }
    }

    private suspend fun readSse(source: BufferedSource, chunks: SendChannel<ChatStreamItem>) {
        // 服务端通常只在最后一个 chunk 返回 usage（choices 为空），这里记录最后一个非空值。
        var usage: ChatUsage? = null
        while (true) {
            currentCoroutineContext().ensureActive()
            val line = source.readUtf8Line() ?: break
            if (SseParser.isDone(line)) {
                break
            }
            val data = SseParser.extractData(line) ?: continue
            val chunk = try {
                json.decodeFromString<ChatCompletionChunk>(data)
            } catch (e: SerializationException) {
                continue
            }
            chunk.usage?.let { usage = it.toChatUsage() }
            val content = chunk.choices.firstOrNull()?.delta?.content
            if (!content.isNullOrEmpty()) {
                chunks.send(ChatStreamItem.Delta(content))
            }
        }
        usage?.let { chunks.send(ChatStreamItem.Usage(it)) }
    }

    private suspend fun emitWholeResponse(body: String, chunks: SendChannel<ChatStreamItem>) {
        val response = json.decodeFromString<ChatCompletionResponse>(body)
        val content = response.choices.firstOrNull()?.message?.content
        if (!content.isNullOrEmpty()) {
            chunks.send(ChatStreamItem.Delta(content))
        }
        response.usage?.let { chunks.send(ChatStreamItem.Usage(it.toChatUsage())) }
    }

    private fun buildRequest(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<ChatMessage>,
        temperature: Double,
        reasoningEffort: String?,
        stream: Boolean = true,
        includeUsage: Boolean = true,
    ): Request {
        val url = baseUrl.trimEnd('/') + "/chat/completions"
        val payload = json.encodeToString(
            ChatRequest(
                model = model,
                messages = messages,
                stream = stream,
                temperature = temperature,
                reasoningEffort = reasoningEffort,
                // 非流式响应本身携带 usage，无需 stream_options。
                streamOptions = if (stream) StreamOptions(includeUsage) else null,
            ),
        )
        return Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
    }

    private fun mapHttpError(code: Int, body: String): ApiException {
        val kind = when {
            code == 401 -> Kind.UNAUTHORIZED
            code == 404 -> Kind.NOT_FOUND
            code == 429 -> Kind.RATE_LIMITED
            code >= 500 -> Kind.SERVER
            else -> Kind.HTTP
        }
        return ApiException(kind, "HTTP $code: $body")
    }

    /** 把 DTO 用量转换为网络层用量模型。 */
    private fun Usage.toChatUsage(): ChatUsage = ChatUsage(promptTokens, completionTokens)

    companion object {
        /**
         * 创建默认 OkHttp 客户端：连接与写入超时 20 秒，流式读取不设超时。
         */
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }
}
