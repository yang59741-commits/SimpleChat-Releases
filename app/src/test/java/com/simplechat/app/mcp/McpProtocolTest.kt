package com.simplechat.app.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpProtocolTest {

    @Test
    fun `accepts HTTPS and restricts HTTP to explicitly allowed loopback hosts`() {
        assertTrue(McpProtocol.isValidServerUrl("https://mcp.example.com/v1/mcp"))
        assertFalse(McpProtocol.isValidServerUrl("http://192.168.1.20:3001/mcp"))
        assertTrue(McpProtocol.isValidServerUrl("http://192.168.1.20:3001/mcp", allowLanHttp = true))
        assertFalse(McpProtocol.isValidServerUrl("http://public.example.com/mcp", allowLanHttp = true))
        assertTrue(McpProtocol.parseHeaders("Authorization: test") == null)
        assertEquals(mapOf("X-Test" to "fixture"), McpProtocol.parseHeaders("X-Test: fixture"))
        assertTrue(McpProtocol.isLanAddress("https://192.168.1.20/mcp"))
        assertTrue(McpProtocol.isLanAddress("https://dev.local/mcp"))
        assertFalse(McpProtocol.isLanAddress("https://10.example.test/mcp"))
        assertTrue(McpProtocol.isValidServerUrl("http://127.0.0.1:8080/mcp"))
        assertFalse(McpProtocol.isValidServerUrl("http://public.example.com/mcp"))
        assertFalse(McpProtocol.isValidServerUrl("ftp://mcp.example.com/mcp"))
    }

    @Test
    fun `parses streamable http both application json and text event-stream responses`() {
        val jsonBody = """
            {"jsonrpc":"2.0","id":2,"result":{"tools":[
              {"name":"search_notes","description":"Search personal notes","inputSchema":{"type":"object","properties":{"q":{"type":"string"}}}}
            ]}}
        """.trimIndent()
        val jsonOutcome = McpProtocol.parseStreamableResponse("application/json", jsonBody, expectedId = 2)
        assertTrue(jsonOutcome is McpProtocol.RpcOutcome.Success)
        val tools = McpProtocol.parseToolsList((jsonOutcome as McpProtocol.RpcOutcome.Success).result)
        assertEquals(1, tools.size)
        assertEquals("search_notes", tools[0].name)

        val sseBody = """
            event: message
            data: {"jsonrpc":"2.0","method":"notifications/progress","params":{"progress":50}}

            event: message
            data: {"jsonrpc":"2.0","id":7,"result":{"content":[{"type":"text","text":"Found 3 notes"}]}}

        """.trimIndent()
        val sseOutcome = McpProtocol.parseStreamableResponse("text/event-stream; charset=utf-8", sseBody, expectedId = 7)
        assertTrue(sseOutcome is McpProtocol.RpcOutcome.Success)
        val callOut = McpProtocol.parseToolCallText((sseOutcome as McpProtocol.RpcOutcome.Success).result)
        assertTrue(callOut.contains("Found 3 notes"))
        assertTrue(callOut.contains("\"status\":\"ok\""))
    }

    @Test
    fun `origins include scheme host and effective port but not paths`() {
        assertTrue(McpProtocol.sameOrigin("https://service.test:443/old", "https://service.test/new"))
        assertFalse(McpProtocol.sameOrigin("https://service.test/old", "https://other.test/old"))
        assertFalse(McpProtocol.sameOrigin("https://service.test", "https://service.test:8443"))
    }

    @Test
    fun `an unreadable token survives same-origin edits but is removed when changing origin`() {
        val locked = McpServerConfig("id", "name", "https://service.test", tokenUnavailable = true)
        assertEquals("preserved", encryptedMcpToken(locked, "preserved", "https://service.test/new", "") { null })
        assertEquals("", encryptedMcpToken(locked, "preserved", "https://different.test", "") { null })
        assertTrue(runCatching {
            encryptedMcpToken(locked, "preserved", locked.url, "replacement") { null }
        }.isFailure)
    }

    @Test
    fun `an unrelated response cannot satisfy a pending request`() {
        assertTrue(McpProtocol.parseStreamableResponse("application/json", """{"id":3,"result":{}}""", 2)
            is McpProtocol.RpcOutcome.Failure)
    }

    @Test
    fun `sanitizes namespaced tool names within 64 chars`() {
        val name = McpProtocol.namespacedToolName(1, "notion.search/pages:v2 " + "x".repeat(80))
        assertTrue(name.startsWith("mcp_s1_"))
        assertTrue(name.length <= 64)
        assertTrue(name.matches(Regex("[a-zA-Z0-9_-]+")))
    }
}
