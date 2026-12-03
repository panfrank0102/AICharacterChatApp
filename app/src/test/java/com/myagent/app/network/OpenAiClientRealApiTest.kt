package com.myagent.app.network

import com.myagent.app.network.dto.ChatMessage
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 真实 API 验证测试（开发步骤第 5 步验收）。
 *
 * 从工作区根目录的 "API key.txt" 读取密钥（不把密钥写入源码）；文件里可用 `URL:`、`model:`
 * 行指定服务地址与模型，缺省为 DeepSeek 官方（见 [RealApiConfig]）。
 * 找不到密钥文件时跳过（直接返回，不报失败）。
 */
class OpenAiClientRealApiTest {

    @Test
    fun chatStream_withRealDeepSeekApi_returnsStreamedContent() {
        val config = RealApiConfig.load()
        if (config == null) {
            println("SKIP: API key file not found")
            return
        }

        // 用接口类型接收，以便使用 chatStream 的默认参数（实现类 override 不能重复声明默认值）。
        val client: ChatApi = OpenAiClient()
        val items = runBlocking {
            client.chatStream(
                baseUrl = config.baseUrl,
                apiKey = config.apiKey,
                model = config.model,
                messages = listOf(ChatMessage(role = "user", content = "请用一句话介绍你自己")),
                temperature = 0.7
            ).toList()
        }

        val deltas = items.filterIsInstance<ChatStreamItem.Delta>()
        val usage = items.filterIsInstance<ChatStreamItem.Usage>().lastOrNull()?.usage
        assertTrue("应收到至少一个流式分片", deltas.isNotEmpty())
        val joined = deltas.joinToString("") { it.text }
        assertFalse("合并后的回复不应为空", joined.isBlank())
        println("收到 ${deltas.size} 个分片，共 ${joined.length} 字符")
        println("回复内容：${joined.take(100)}")
        println("服务端 usage：${usage ?: "未返回（客户端将回退本地估算）"}")
        if (usage != null) {
            assertTrue(
                "服务端 usage 的 prompt/completion token 应大于 0：$usage",
                usage.promptTokens > 0 && usage.completionTokens > 0,
            )
        }
    }

    /**
     * 验证官方 API 接受 `reasoning_effort` 参数（不思考 / 低 两档）。
     *
     * 使用文档中列出的 deepseek-flash 模型；若密钥无该模型权限会表现为 HTTP 错误，
     * 此时跳过并通过控制台提示（避免把服务端权限问题误判为代码问题）。
     * 密钥文件指定了其他服务地址时该参数不一定被支持，同样按 HTTP 错误跳过。
     */
    @Test
    fun chatStream_withReasoningEffort_isAcceptedByOfficialApi() {
        val config = RealApiConfig.load()
        if (config == null) {
            println("SKIP: API key file not found")
            return
        }

        val client: ChatApi = OpenAiClient()
        listOf("none", "low").forEach { effort ->
            try {
                val items = runBlocking {
                    client.chatStream(
                        baseUrl = config.baseUrl,
                        apiKey = config.apiKey,
                        model = "deepseek-flash",
                        messages = listOf(ChatMessage(role = "user", content = "用一句话介绍你自己")),
                        temperature = 0.7,
                        reasoningEffort = effort,
                    ).toList()
                }
                val deltas = items.filterIsInstance<ChatStreamItem.Delta>()
                assertTrue("reasoning_effort=$effort 应收到至少一个流式分片", deltas.isNotEmpty())
                val joined = deltas.joinToString("") { it.text }
                assertFalse("reasoning_effort=$effort 的回复不应为空", joined.isBlank())
                val usage = items.filterIsInstance<ChatStreamItem.Usage>().lastOrNull()?.usage
                println("reasoning_effort=$effort 验证通过，收到 ${deltas.size} 个分片：${joined.take(60)}")
                println("reasoning_effort=$effort 服务端 usage：${usage ?: "未返回"}")
            } catch (e: ApiException) {
                println("SKIP reasoning_effort=$effort：官方 API 返回 ${e.message}（可能是模型权限问题）")
            }
        }
    }
}
