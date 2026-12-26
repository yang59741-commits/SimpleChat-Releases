package com.simplechat.app.notes

import com.simplechat.app.net.ModelInfo
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ImmersiveStickyNoteAdaptationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val utc: ZoneOffset = ZoneOffset.UTC

    private val testModel = ModelInfo(
        id = "test-aux-model",
        displayName = "Test Aux",
        contextWindow = 32_000,
        maxOutputTokens = 4_096,
    )

    private fun epochUtc(year: Int, month: Int, day: Int, hour: Int = 9, minute: Int = 0): Long =
        LocalDateTime.of(year, month, day, hour, minute).toInstant(utc).toEpochMilli()

    private fun xorEncrypt(bytes: ByteArray): ByteArray =
        byteArrayOf(0x73, 0x6E, 0x01) + bytes.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()

    private fun xorDecrypt(bytes: ByteArray): ByteArray? {
        if (bytes.size <= 3 || bytes[0] != 0x73.toByte() || bytes[1] != 0x6E.toByte() || bytes[2] != 0x01.toByte()) {
            return null
        }
        return bytes.copyOfRange(3, bytes.size).map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
    }

    private fun newStore(clock: () -> Long = { epochUtc(2026, 12, 16, 10, 0) }): StickyNoteStore = StickyNoteStore(
        file = File(tempFolder.root, "notes/sticky_notes.enc"),
        encryptBytes = ::xorEncrypt,
        decryptBytes = ::xorDecrypt,
        clock = clock,
    )

    @Test
    fun `StickyNoteToolSession keeps tools active appends gentle caution in immersive mode and preserves POLICY invariant`() = runBlocking {
        val now = epochUtc(2026, 12, 16, 10, 0)
        val store = newStore(clock = { now })
        val proposals = mutableListOf<PendingNoteProposal>()

        // POLICY constant itself stays untouched.
        assertFalse("沉浸式角色扮演" in StickyNoteToolSession.POLICY)

        val standard = StickyNoteToolSession.createForTurn(
            conversationId = "c-std",
            messageId = "m-std",
            store = store,
            memoryPaused = false,
            roleplay = false,
            immersive = false,
            clock = { now },
            zone = utc,
        )
        assertNotNull(standard)
        assertEquals(StickyNoteToolSession.POLICY, standard!!.cacheablePolicy)
        assertEquals("", standard.dynamicPolicy)

        // Legacy roleplay still returns null.
        assertNull(
            StickyNoteToolSession.createForTurn(
                conversationId = "c-legacy-rp",
                messageId = "m-rp",
                store = store,
                memoryPaused = false,
                roleplay = true,
                immersive = false,
            ),
        )

        val immersive = StickyNoteToolSession.createForTurn(
            conversationId = "c-imm",
            messageId = "m-imm",
            store = store,
            memoryPaused = false,
            roleplay = false,
            onProposal = { proposals += it },
            clock = { now },
            zone = utc,
            immersive = true,
        )
        assertNotNull(immersive)
        assertEquals(StickyNoteToolSession.DEFINITIONS, immersive!!.definitions)
        assertEquals("", immersive.dynamicPolicy)
        assertTrue(immersive.cacheablePolicy.startsWith(StickyNoteToolSession.POLICY))
        assertTrue("沉浸式角色扮演" in immersive.cacheablePolicy)
        assertTrue("propose_add_note" in immersive.cacheablePolicy)
        assertTrue("虚构剧情" in immersive.cacheablePolicy)

        // Proposing a note still works normally (not hard-blocked).
        val resp = Json.parseToJsonElement(
            immersive.execute("propose_add_note", """{"content":"周五前交项目报告","due_at":"2026-12-18 18:00"}"""),
        ).jsonObject
        assertEquals("queued_for_confirmation", resp["status"]!!.jsonPrimitive.content)
        assertEquals(1, proposals.size)
        assertEquals("周五前交项目报告", proposals.single().proposedContent)
    }

    @Test
    fun `PostTurnStickyNoteExtractor includes mode_note only when immersiveRoleplay is true and still queues valid proposals`() = runBlocking {
        val now = epochUtc(2026, 12, 16, 10, 0)
        val store = newStore(clock = { now })

        val standardPrompt = PostTurnStickyNoteExtractor.buildPrompt(
            userText = "周五前要交项目报告",
            assistantText = "好的。",
            activeNotes = emptyList(),
            nowMs = now,
            zone = utc,
            immersiveRoleplay = false,
        )
        assertNull(Json.parseToJsonElement(standardPrompt).jsonObject["mode_note"])

        val defaultPrompt = PostTurnStickyNoteExtractor.buildPrompt(
            userText = "周五前要交项目报告",
            assistantText = "好的。",
            activeNotes = emptyList(),
            nowMs = now,
            zone = utc,
        )
        assertEquals(standardPrompt, defaultPrompt)

        val immersivePrompt = PostTurnStickyNoteExtractor.buildPrompt(
            userText = "周五前要交项目报告",
            assistantText = "好的。",
            activeNotes = emptyList(),
            nowMs = now,
            zone = utc,
            immersiveRoleplay = true,
        )
        val modeNote = Json.parseToJsonElement(immersivePrompt).jsonObject["mode_note"]?.jsonPrimitive?.content
        assertNotNull(modeNote)
        assertTrue("沉浸式角色扮演" in modeNote!!)
        assertTrue("虚构剧情" in modeNote)

        var capturedUserPrompt: String? = null
        val queued = PostTurnStickyNoteExtractor.extractAndQueueWith(
            store = store,
            model = testModel,
            conversationId = "conv-imm",
            userMessageId = "u1",
            userText = "周五前要交项目报告",
            assistantText = "好的。",
            nowMs = { now },
            zone = utc,
            immersiveRoleplay = true,
        ) { _, userPrompt ->
            capturedUserPrompt = userPrompt
            """{"proposals":[{"action":"ADD","content":"周五前交项目报告","due_at":"2026-12-18 18:00"}]}"""
        }
        assertNotNull(capturedUserPrompt)
        assertNotNull(Json.parseToJsonElement(capturedUserPrompt!!).jsonObject["mode_note"])
        assertEquals(1, queued.size)
        assertEquals("周五前交项目报告", store.read().pendingProposals["conv-imm"]!!.single().proposedContent)
    }
}
