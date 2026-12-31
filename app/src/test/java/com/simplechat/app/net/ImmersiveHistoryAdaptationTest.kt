package com.simplechat.app.net

import java.time.ZoneOffset
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImmersiveHistoryAdaptationTest {

    private fun names(tools: List<ToolDto>): List<String> =
        tools.map { it.function["name"]!!.jsonPrimitive.content }

    @Test
    fun `HistoryToolRunner immersive mode keeps tools and LATENT_RULE active while suppressing session citation tags`() {
        val standard = HistoryToolRunner(
            search = { """{"candidates":[]}""" },
            read = { "{}" },
            zone = ZoneOffset.UTC,
            immersive = false,
        )
        assertTrue("引用请优先标注【会话：ref_id】" in standard.policy())
        assertTrue(HistoryToolRunner.LATENT_RULE in standard.policy())

        val immersive = HistoryToolRunner(
            search = { """{"candidates":[]}""" },
            read = { "{}" },
            zone = ZoneOffset.UTC,
            immersive = true,
        )
        val policy = immersive.policy()
        assertTrue(immersive.enabled)
        assertEquals(
            listOf(HistoryToolRunner.SEARCH_NAME, HistoryToolRunner.READ_NAME),
            names(immersive.definitions(alwaysRead = true)),
        )
        assertTrue(HistoryToolRunner.LATENT_RULE in policy)
        assertTrue("当近期会话目录里的摘要或关键词与当前讨论存在真实想法、方案或问题关联" in policy)
        assertTrue("沉浸式角色扮演" in policy)
        assertTrue("共同经历" in policy)
        assertTrue("网页编号引用仍保持正常" in policy)
        assertFalse("引用请优先标注【会话：ref_id】" in policy)
        assertFalse("【会话：标题；消息：message_id】" in policy)

        // Anthropic client tools adapter inherits immersive policy and keeps both tools declared.
        val clientTools = immersive.asClientTools {}
        assertNotNull(clientTools)
        assertEquals(policy, clientTools!!.policy)
        assertEquals(
            listOf(HistoryToolRunner.SEARCH_NAME, HistoryToolRunner.READ_NAME),
            names(clientTools.definitions),
        )

        // Denied history still denies tools even when immersive = true.
        val denied = HistoryToolRunner(search = null, read = { "" }, immersive = true)
        assertEquals(HistoryToolRunner.DENIED_POLICY, denied.policy())
        assertTrue(denied.definitions(alwaysRead = true).isEmpty())
        assertNull(denied.asClientTools {})
    }

    @Test fun `immersive client tools can choose one directory entry and keep its digest view`() = runBlocking {
        val reads = mutableListOf<HistoryReadQuery>()
        val stages = mutableListOf<String>()
        val tools = HistoryToolRunner(
            search = { throw AssertionError("Directory reads should not search") },
            read = { reads += it; """{"conversation_id":"chosen"}""" },
            immersive = true,
            directory = { mapOf("D1" to "other", "D2" to "chosen") },
        ).asClientTools { stages += it }!!
        assertTrue("不必有共同关键词" in tools.policy)
        tools.execute("read_conversation", """{"conversation_id":"D2","view":"digest"}""")
        assertEquals(listOf(HistoryReadQuery("chosen", view = "digest")), reads)
        assertEquals(listOf("reading", "done"), stages)
    }

    @Test
    fun `SearchChatStream wires immersiveHistory into HistoryToolRunner while keeping WebSearchSession untouched`() = runBlocking {
        val request = ChatRequestDto("deepseek", listOf(OutMessageDto("user", MessageContent.text("你还记得上次聊过的事吗"))), true)
        var capturedSystemPrompt: String? = null
        var capturedToolNames: List<String> = emptyList()

        SearchChatStream(
            search = { emptyList() },
            complete = { req ->
                capturedSystemPrompt = req.messages.first().content.jsonPrimitive.content
                capturedToolNames = names(req.tools.orEmpty())
                flowOf(StreamEvent.Content("当然记得。"), StreamEvent.Done)
            },
            historySearch = { """{"candidates":[]}""" },
            historyRead = { "{}" },
            immersiveHistory = true,
        ).stream(request).toList()

        assertNotNull(capturedSystemPrompt)
        val system = capturedSystemPrompt!!
        // Web search policy stays intact (web citations still visible!).
        assertTrue(WebSearchSession.SEARCH_POLICY in system)
        // Immersive history policy suppresses 【会话：ref_id】 while preserving LATENT_RULE and tools.
        assertTrue(HistoryToolRunner.LATENT_RULE in system)
        assertTrue("沉浸式角色扮演" in system)
        assertFalse("引用请优先标注【会话：ref_id】" in system)
        assertTrue(HistoryToolRunner.SEARCH_NAME in capturedToolNames)
        assertTrue(HistoryToolRunner.READ_NAME in capturedToolNames)
        assertTrue("web_search" in capturedToolNames)
    }
}
