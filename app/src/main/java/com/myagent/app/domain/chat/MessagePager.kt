package com.myagent.app.domain.chat

/**
 * 聊天页分页器：把消息列表按「轮」切分成每页固定轮数的若干页。
 *
 * 一轮 = 一条用户消息 + 紧随其后、直到下一条用户消息之前的全部消息；
 * 首条用户消息之前的前缀消息（如角色卡开场白）并入第一轮。
 * AI 回复失败/被停止时该用户消息单独占一轮，因此分页边界始终稳定。
 */
object MessagePager {

    /** 每页展示的对话轮数。 */
    const val ROUNDS_PER_PAGE = 10

    /**
     * 一页消息与页码信息。
     *
     * @param messages 本页消息（按时间升序）。
     * @param pageNumber 当前页码（1 起，按时间顺序）。
     * @param totalPages 总页数（空会话也视为 1 页）。
     * @param hasOlder 是否存在更早的页（可「上一页」）。
     * @param hasNewer 是否存在更新的页（可「下一页」）。
     */
    data class Page<T>(
        val messages: List<T>,
        val pageNumber: Int,
        val totalPages: Int,
        val hasOlder: Boolean,
        val hasNewer: Boolean,
    )

    /**
     * 取指定偏移的一页。
     *
     * @param messages 会话全部消息（按时间升序）。
     * @param isUser 判断一条消息是否为本轮用户输入（决定轮次边界）。
     * @param offsetFromLatest 相对最新页的偏移：0=最新页，1=往前一页，依此类推；越界时收敛到边界页。
     * @param roundsPerPage 每页轮数。
     */
    fun <T> page(
        messages: List<T>,
        isUser: (T) -> Boolean,
        offsetFromLatest: Int = 0,
        roundsPerPage: Int = ROUNDS_PER_PAGE,
    ): Page<T> {
        require(roundsPerPage > 0) { "每页轮数必须为正数" }
        val rounds = splitRounds(messages, isUser)
        val totalPages = maxOf(1, (rounds.size + roundsPerPage - 1) / roundsPerPage)
        val offset = offsetFromLatest.coerceIn(0, totalPages - 1)
        val pageIndex = totalPages - 1 - offset
        val pageRounds = rounds.drop(pageIndex * roundsPerPage).take(roundsPerPage)
        return Page(
            messages = pageRounds.flatten(),
            pageNumber = pageIndex + 1,
            totalPages = totalPages,
            hasOlder = offset < totalPages - 1,
            hasNewer = offset > 0,
        )
    }

    /**
     * 把消息列表切成「轮」：遇到用户消息且当前轮已有内容时开启新的一轮。
     *
     * 例：`[开场白(assistant), user1, ai1, user2, ai2]` → `[[开场白, user1, ai1], [user2, ai2]]`；
     * `[user1, user2, ai2]`（user1 无回复）→ `[[user1], [user2, ai2]]`。
     */
    fun <T> splitRounds(messages: List<T>, isUser: (T) -> Boolean): List<List<T>> {
        val rounds = mutableListOf<MutableList<T>>()
        var current = mutableListOf<T>()
        var currentHasUser = false
        for (message in messages) {
            val user = isUser(message)
            if (user && current.isNotEmpty() && currentHasUser) {
                rounds.add(current)
                current = mutableListOf()
                currentHasUser = false
            }
            current.add(message)
            currentHasUser = currentHasUser || user
        }
        if (current.isNotEmpty()) rounds.add(current)
        return rounds
    }
}
