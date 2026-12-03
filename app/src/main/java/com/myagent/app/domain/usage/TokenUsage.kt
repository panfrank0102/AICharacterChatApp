package com.myagent.app.domain.usage

import com.myagent.app.domain.TokenEstimator

/**
 * 单次 API 请求的 token 消耗。
 *
 * 优先使用服务端返回的 `usage`（[estimated] = false）；服务端未返回时（提前停止、
 * 部分兼容服务不返回等）回退本地估算（[estimated] = true，口径见 [TokenEstimator]）。
 * 三类请求（正文 / 状态栏 / 剧情总结）各自产生一份。
 *
 * @param promptTokens 发送（prompt）token 数。
 * @param completionTokens 生成（completion）token 数。
 * @param estimated 是否为本地估算值：true=估算，false=服务端返回的真实用量。
 */
data class TokenUsage(
    val promptTokens: Int,
    val completionTokens: Int,
    val estimated: Boolean = false,
) {
    /** 本次请求合计消耗。 */
    val totalTokens: Int
        get() = promptTokens + completionTokens
}
