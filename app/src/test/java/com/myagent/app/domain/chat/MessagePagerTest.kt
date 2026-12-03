package com.myagent.app.domain.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [MessagePager] 的单元测试：轮次切分（开场白前缀、连续用户消息）与页码/边界计算。
 */
class MessagePagerTest {

    /** 简化消息模型：仅关心 role 与文本。 */
    private data class Msg(val role: String, val text: String)

    private fun user(text: String): Msg = Msg("user", text)

    private fun ai(text: String): Msg = Msg("assistant", text)

    private val isUser: (Msg) -> Boolean = { it.role == "user" }

    /** 25 轮完整对话（用户 + AI 各一条）。 */
    private fun twentyFiveRounds(): List<Msg> =
        (1..25).flatMap { listOf(user("u$it"), ai("a$it")) }

    @Test
    fun splitRounds_greetingBeforeFirstUserBelongsToFirstRound() {
        val messages = listOf(ai("开场白"), user("u1"), ai("a1"), user("u2"), ai("a2"))

        val rounds = MessagePager.splitRounds(messages, isUser)

        assertEquals(2, rounds.size)
        assertEquals(listOf("开场白", "u1", "a1"), rounds[0].map { it.text })
        assertEquals(listOf("u2", "a2"), rounds[1].map { it.text })
    }

    @Test
    fun splitRounds_consecutiveUserMessagesStartNewRounds() {
        // 第一条用户消息没有 AI 回复（失败/被停止），仍单独占一轮。
        val messages = listOf(user("u1"), user("u2"), ai("a2"))

        val rounds = MessagePager.splitRounds(messages, isUser)

        assertEquals(2, rounds.size)
        assertEquals(listOf("u1"), rounds[0].map { it.text })
        assertEquals(listOf("u2", "a2"), rounds[1].map { it.text })
    }

    @Test
    fun splitRounds_emptyList_returnsEmptyRounds() {
        assertTrue(MessagePager.splitRounds(emptyList<Msg>(), isUser).isEmpty())
    }

    @Test
    fun page_emptyMessages_returnsSingleEmptyPage() {
        val page = MessagePager.page(emptyList<Msg>(), isUser)

        assertTrue(page.messages.isEmpty())
        assertEquals(1, page.pageNumber)
        assertEquals(1, page.totalPages)
        assertFalse(page.hasOlder)
        assertFalse(page.hasNewer)
    }

    @Test
    fun page_exactlyTenRounds_singlePageWithoutPaging() {
        val messages = (1..10).flatMap { listOf(user("u$it"), ai("a$it")) }

        val page = MessagePager.page(messages, isUser)

        assertEquals(1, page.pageNumber)
        assertEquals(1, page.totalPages)
        assertEquals(20, page.messages.size)
        assertFalse(page.hasOlder)
        assertFalse(page.hasNewer)
    }

    @Test
    fun page_latestOffset_showsOnlyNewestRounds() {
        val page = MessagePager.page(twentyFiveRounds(), isUser)

        // 25 轮 → 3 页：最新页只有第 21~25 轮。
        assertEquals(3, page.pageNumber)
        assertEquals(3, page.totalPages)
        assertEquals(10, page.messages.size)
        assertEquals("u21", page.messages.first().text)
        assertEquals("a25", page.messages.last().text)
        assertTrue(page.hasOlder)
        assertFalse(page.hasNewer)
    }

    @Test
    fun page_offsetOne_showsPreviousPageOfTenRounds() {
        val page = MessagePager.page(twentyFiveRounds(), isUser, offsetFromLatest = 1)

        assertEquals(2, page.pageNumber)
        assertEquals(3, page.totalPages)
        assertEquals(20, page.messages.size)
        assertEquals("u11", page.messages.first().text)
        assertEquals("a20", page.messages.last().text)
        assertTrue(page.hasOlder)
        assertTrue(page.hasNewer)
    }

    @Test
    fun page_oldestOffset_showsFirstPageWithoutOlder() {
        val page = MessagePager.page(twentyFiveRounds(), isUser, offsetFromLatest = 2)

        assertEquals(1, page.pageNumber)
        assertEquals(3, page.totalPages)
        assertEquals(20, page.messages.size)
        assertEquals("u1", page.messages.first().text)
        assertEquals("a10", page.messages.last().text)
        assertFalse(page.hasOlder)
        assertTrue(page.hasNewer)
    }

    @Test
    fun page_offsetBeyondOldest_clampsToFirstPage() {
        val page = MessagePager.page(twentyFiveRounds(), isUser, offsetFromLatest = 99)

        assertEquals(1, page.pageNumber)
        assertEquals(3, page.totalPages)
        assertFalse(page.hasOlder)
        assertTrue(page.hasNewer)
    }

    @Test
    fun page_negativeOffset_clampsToLatestPage() {
        val page = MessagePager.page(twentyFiveRounds(), isUser, offsetFromLatest = -3)

        assertEquals(3, page.pageNumber)
        assertFalse(page.hasNewer)
    }

    @Test
    fun page_roundsPerPageCustom_splitsAccordingly() {
        val messages = (1..5).flatMap { listOf(user("u$it"), ai("a$it")) }

        val page = MessagePager.page(messages, isUser, offsetFromLatest = 0, roundsPerPage = 2)

        // 5 轮、每页 2 轮 → 3 页，最新页为第 5 轮。
        assertEquals(3, page.pageNumber)
        assertEquals(3, page.totalPages)
        assertEquals(listOf("u5", "a5"), page.messages.map { it.text })
        assertTrue(page.hasOlder)
        assertFalse(page.hasNewer)
    }

    @Test(expected = IllegalArgumentException::class)
    fun page_zeroRoundsPerPage_throws() {
        MessagePager.page(twentyFiveRounds(), isUser, roundsPerPage = 0)
    }
}
