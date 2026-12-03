package com.myagent.app.domain.usage

import com.myagent.app.domain.TokenEstimator

/**
 * 单次 API 请求的 token 消耗（本地估算，口径见 [TokenEstimator]）。
 *
 * 应用只做本地粗估：prompt 由实际发送的消息正文估算，completion 由模型返回文本估算；
 * 不依赖服务端返回的 `usage` 字段。三类请求（正文 / 状态栏 / 剧情总结）各自产生一份。
 *
 * @param promptTokens 发送（prompt）token 估算值。
 * @param completionTokens 生成（completion）token 估算值。
 */
data class TokenUsage(
    val promptTokens: Int,
    val completionTokens: Int,
) {
    /** 本次请求合计消耗。 */
    val totalTokens: Int
        get() = promptTokens + completionTokens
}
