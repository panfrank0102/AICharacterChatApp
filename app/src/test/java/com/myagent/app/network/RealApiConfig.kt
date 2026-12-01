package com.myagent.app.network

import java.io.File

/**
 * 真实 API 测试共用的配置读取：从工作区根目录的 "API key.txt" 读取，不把密钥写入源码。
 *
 * 文件格式（行顺序不限）：
 * - 一行以 `sk-` 开头的密钥（必需）；
 * - 可选 `URL:https://…` 指定服务地址；
 * - 可选 `model:xxx` 指定模型名。
 * 缺省时使用 DeepSeek 官方地址与 `deepseek-chat`。找不到文件或密钥时返回 null（测试应跳过）。
 */
internal data class RealApiConfig(val apiKey: String, val baseUrl: String, val model: String) {

    companion object {
        private const val DEFAULT_BASE_URL = "https://api.deepseek.com"
        private const val DEFAULT_MODEL = "deepseek-chat"

        /** 读取配置；找不到密钥文件或其中没有密钥时返回 null。 */
        fun load(): RealApiConfig? {
            val candidates = listOf(
                File("API key.txt"),
                File("../API key.txt"),
                File("app/API key.txt"),
            )
            val file = candidates.firstOrNull { it.exists() } ?: return null
            val lines = file.readLines().map { it.trim() }
            val key = lines.firstOrNull { it.startsWith("sk-") } ?: return null
            val url = lines.firstOrNull { it.startsWith("URL:", ignoreCase = true) }
                ?.substringAfter(':')?.trim()?.takeIf { it.isNotEmpty() }
            val model = lines.firstOrNull { it.startsWith("model:", ignoreCase = true) }
                ?.substringAfter(':')?.trim()?.takeIf { it.isNotEmpty() }
            return RealApiConfig(key, url ?: DEFAULT_BASE_URL, model ?: DEFAULT_MODEL)
        }
    }
}
