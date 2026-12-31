package com.simplechat.app.net

import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryToolRunnerTest {
    private val day = 86_400_000L
    private val today = LocalDate.of(2026, 11, 17)

    private fun runner(
        queries: MutableList<HistoryQuery> = mutableListOf(),
        reads: MutableList<String> = mutableListOf(),
        readRequests: MutableList<HistoryReadQuery> = mutableListOf(),
        extra: Collection<String> = emptyList(),
        candidates: String = """{"candidates":[{"conversation_id":"found"}]}""",
    ) = HistoryToolRunner(
        search = { queries += it; candidates },
        read = { req -> reads += req.conversationId; readRequests += req; """{"conversation_id":"${req.conversationId}"}""" },
        extraReadable = { extra },
        zone = ZoneOffset.UTC,
    )

    private fun HistoryToolRunner.run(name: String, args: String) = runBlocking { execute(name, args) {} }

    private fun names(tools: List<ToolDto>) = tools.map { it.function["name"]!!.jsonPrimitive.content }

    @Test fun `date-only range covers whole days in the configured zone`() {
        val range = runner().parseRange("2026-11-10", "2026/11/12") as HistoryToolRunner.Range.Valid
        val start = LocalDate.of(2026, 11, 10).toEpochDay() * day
        assertEquals(start, range.since)
        assertEquals(start + 3 * day - 1, range.until)
    }

    @Test fun `date-time values and open ends are accepted`() {
        val range = runner().parseRange("2026-11-10 08:30", null) as HistoryToolRunner.Range.Valid
        assertEquals(LocalDate.of(2026, 11, 10).toEpochDay() * day + (8 * 60 + 30) * 60_000L, range.since)
        assertNull(range.until)
    }

    @Test fun `unreadable or reversed ranges are rejected`() {
        assertTrue(runner().parseRange("上周", null) is HistoryToolRunner.Range.Invalid)
        assertTrue(runner().parseRange("2026-11-12", "2026-11-10") is HistoryToolRunner.Range.Invalid)
    }

    @Test fun `search passes the parsed range and an invalid range costs no budget`() {
        val queries = mutableListOf<HistoryQuery>()
        val history = runner(queries)
        val invalid = history.run(HistoryToolRunner.SEARCH_NAME, """{"query":"发布","since":"去年"}""")
        assertTrue("无法识别" in invalid)
        assertTrue(queries.isEmpty())

        repeat(3) { history.run(HistoryToolRunner.SEARCH_NAME, """{"query":"发布","since":"2026-11-01"}""") }
        assertEquals(3, queries.size)
        assertEquals(HistoryQuery("发布", LocalDate.of(2026, 11, 1).toEpochDay() * day, null), queries.first())

        val over = history.run(HistoryToolRunner.SEARCH_NAME, """{"query":"发布"}""")
        assertTrue("检索次数已用尽" in over)
        assertEquals(3, queries.size)
    }

    @Test fun `reads are limited to candidates and memory sources and capped per turn`() {
        val reads = mutableListOf<String>()
        val history = runner(reads = reads, extra = listOf("memory-source"))
        assertTrue("未取得可用历史会话证据" in history.run(HistoryToolRunner.READ_NAME, """{"conversation_id":"found"}"""))
        // The memory source is readable without any search.
        history.run(HistoryToolRunner.READ_NAME, """{"conversation_id":"memory-source"}""")
        history.run(HistoryToolRunner.SEARCH_NAME, "{}")
        repeat(3) { history.run(HistoryToolRunner.READ_NAME, """{"conversation_id":"found"}""") }
        assertEquals(listOf("memory-source", "found", "found", "found"), reads)
        assertTrue("阅读次数已用尽" in history.run(HistoryToolRunner.READ_NAME, """{"conversation_id":"found"}"""))
        assertEquals(4, reads.size)
    }

    @Test fun `read tool is declared once something is readable`() {
        val plain = runner()
        assertEquals(listOf(HistoryToolRunner.SEARCH_NAME), names(plain.definitions(alwaysRead = false)))
        assertEquals(listOf(HistoryToolRunner.SEARCH_NAME, HistoryToolRunner.READ_NAME), names(plain.definitions(alwaysRead = true)))
        assertEquals(
            listOf(HistoryToolRunner.SEARCH_NAME, HistoryToolRunner.READ_NAME),
            names(runner(extra = listOf("memory-source")).definitions(alwaysRead = false)),
        )
        plain.run(HistoryToolRunner.SEARCH_NAME, "{}")
        assertEquals(listOf(HistoryToolRunner.SEARCH_NAME, HistoryToolRunner.READ_NAME), names(plain.definitions(alwaysRead = false)))
    }

    @Test fun `directory grants only displayed handles and successful reads can page until revoked`() {
        var directory = mapOf("D1" to "first", "D2" to "second")
        val reads = mutableListOf<HistoryReadQuery>()
        val history = HistoryToolRunner(
            search = { "{}" },
            read = {
                reads += it
                if (it.conversationId == "first") """{"error":"deleted"}""" else """{"conversation_id":"second"}"""
            },
            directory = { directory },
        )
        fun read(id: String) = history.run(HistoryToolRunner.READ_NAME, """{"conversation_id":"$id"}""")
        assertTrue(HistoryToolRunner.READ_NAME in names(history.definitions(alwaysRead = false)))
        assertEquals(HistoryToolRunner.HISTORY_UNAVAILABLE, read("D3"))
        assertEquals(HistoryToolRunner.HISTORY_UNAVAILABLE, read("second"))
        read("D1")
        assertEquals(HistoryToolRunner.HISTORY_UNAVAILABLE, read("first"))
        read("D2")
        history.run(HistoryToolRunner.READ_NAME, """{"conversation_id":"second","before_message_id":"m1"}""")
        directory = emptyMap()
        assertEquals(HistoryToolRunner.HISTORY_UNAVAILABLE, read("D2"))
        assertEquals(HistoryToolRunner.HISTORY_UNAVAILABLE, read("second"))
        assertEquals(listOf(
            HistoryReadQuery("first"), HistoryReadQuery("second"), HistoryReadQuery("second", beforeMessageId = "m1"),
        ), reads)
    }

    @Test fun `directory uses the same four reads as other sources and cannot override a refusal`() {
        val directory = { mapOf("D1" to "first") }
        val read: suspend (HistoryReadQuery) -> String = { """{"conversation_id":"first"}""" }
        val denied = HistoryToolRunner(search = null, read = read, directory = directory)
        val args = """{"conversation_id":"D1"}"""
        assertEquals(HistoryToolRunner.HISTORY_UNAVAILABLE, denied.run(HistoryToolRunner.READ_NAME, args))
        val history = HistoryToolRunner(search = { "{}" }, read = read, directory = directory, extraReadable = { listOf("memory") })
        repeat(4) { assertTrue("first" in history.run(HistoryToolRunner.READ_NAME, args)) }
        assertTrue("阅读次数已用尽" in history.run(HistoryToolRunner.READ_NAME, """{"conversation_id":"memory"}"""))
    }

    @Test fun `relative dates belong to the turn reminder and denial removes both tools`() {
        val policy = runner().policy()
        assertTrue("今天是" !in policy)
        assertTrue("今天是 2026-11-17（星期二）" in HistoryToolRunner.datePolicy(today))
        assertTrue("不要要求用户补充例子" in policy)
        val denied = HistoryToolRunner(search = null, read = { "" })
        assertTrue(denied.definitions(alwaysRead = true).isEmpty())
        assertNull(denied.asClientTools {})
        assertEquals(HistoryToolRunner.DENIED_POLICY, denied.policy())
    }

    @Test fun `policy asks for proactive lookup when the task needs the user's own information without a time cue`() {
        val policy = runner().policy()
        assertTrue(HistoryToolRunner.LATENT_RULE in policy)
        assertTrue("不要只在用户说“上次/之前”时才查其他会话" in policy)
        assertTrue("通用知识类问题无需查询" in policy)
        assertTrue(HistoryToolRunner.LATENT_RULE !in HistoryToolRunner(search = null, read = { "" }).policy())
    }

    @Test fun `client tool adapter declares both tools and reports status around execution`() = runBlocking {
        val stages = mutableListOf<String>()
        val tools = runner().asClientTools { stages += it }!!
        assertEquals(listOf(HistoryToolRunner.SEARCH_NAME, HistoryToolRunner.READ_NAME), names(tools.definitions))
        tools.execute(HistoryToolRunner.SEARCH_NAME, "{}")
        assertEquals(listOf("searching", "done"), stages)
    }

    @Test fun `read forwards around_message_id and before_message_id for anchored pagination`() {
        val reqs = mutableListOf<HistoryReadQuery>()
        val history = runner(readRequests = reqs, extra = listOf("conv-1"))
        history.run(HistoryToolRunner.READ_NAME, """{"conversation_id":"conv-1","around_message_id":"m42"}""")
        history.run(HistoryToolRunner.READ_NAME, """{"conversation_id":"conv-1","before_message_id":"m38"}""")
        assertEquals(
            listOf(
                HistoryReadQuery("conv-1", "", aroundMessageId = "m42", beforeMessageId = null),
                HistoryReadQuery("conv-1", "", aroundMessageId = null, beforeMessageId = "m38"),
            ),
            reqs,
        )
    }
}
