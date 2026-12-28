package com.simplechat.app.data

import com.simplechat.app.data.BackupSamples.sampleFile
import com.simplechat.app.data.BackupSamples.sampleMessage
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.db.MessageDigestEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupConversationStateTest {
    @Test
    fun `renamed backup retains read-only memory receipts and remaps sources inside the copy`() {
        val conversation = sampleFile().conversations.single()
        val memory = com.simplechat.app.net.LocalReference("memory", "memory-id", "topic", "preview", "c1", "m1")
        val elsewhere = memory.copy(conversationId = "other", sourceMessageId = "another")
        val chat = memory.copy(kind = "conversation", id = "m1", sourceMessageId = "")
        val action = com.simplechat.app.net.MemoryMutation("saved", "memory-id", operationId = "live-operation")
        val block = com.simplechat.app.net.ReplyBlock.Text("answer", localReferences = listOf(memory, chat, elsewhere),
            memoryMutations = listOf(action))
        val source = conversation.copy(messages = conversation.messages.map { it.copy(timeline = listOf(block)) })
        val copied = source.withFreshIds("copy").messages.first().timeline.single() as com.simplechat.app.net.ReplyBlock.Text
        assertEquals(listOf(memory.copy(conversationId = "copy", sourceMessageId = "copy#m1"),
            chat.copy(conversationId = "copy", id = "copy#m1"), elsewhere), copied.localReferences)
        assertEquals(listOf(action.copy(operationId = "")), copied.memoryMutations)
        assertTrue(action.canUndo)
        assertTrue(!copied.memoryMutations.single().canUndo)
    }

    // ── P2-6: 压缩摘要主键隔离、锚点校验、单会话覆写往返与分叉继承 ──

    @Test
    fun `contextCapOverride and compactionModeOverride round-trip in backup json, restore by mode, and survive fork`() {
        val conversationEntity = ConversationEntity(
            id = "c1",
            title = "长篇小说",
            mode = "ROLEPLAY",
            provider = "ANTHROPIC",
            model = "claude-sonnet-4-6",
            createdAt = 1_699_000_000_000,
            updatedAt = 1_700_000_000_000,
        )
        val backedUp = conversationEntity.toBackup(
            messages = listOf(sampleMessage("m1", active = true, variant = 0)),
            presetIds = emptyList(),
            compactions = emptyList(),
            contextCapOverride = 64_000,
            compactionModeOverride = "LITERARY",
            immersiveRoleplaySince = 1_699_123_456_789L,
        )
        val file = BackupFile(exportedAt = 1_700_000_000_000, conversations = listOf(backedUp))
        val encoded = backupJson.encodeToString(file)
        val decoded = backupJson.decodeFromString<BackupFile>(encoded).conversations.single()

        assertEquals(64_000, decoded.contextCapOverride)
        assertEquals("LITERARY", decoded.compactionModeOverride)
        assertEquals(1_699_123_456_789L, decoded.immersiveRoleplaySince)

        // Legacy backup without override fields decodes cleanly to nulls
        val legacy = backupJson.decodeFromString<BackupConversation>(
            """{"id":"c-old","title":"旧会话","mode":"CREATIVE","createdAt":1,"updatedAt":2}""",
        )
        assertNull(legacy.contextCapOverride)
        assertNull(legacy.compactionModeOverride)
        assertNull(legacy.immersiveRoleplaySince)

        // RENAME preserves overrides through withFreshIds
        val renamed = decoded.withFreshIds("c1-copy")
        assertEquals(64_000, renamed.contextCapOverride)
        assertEquals("LITERARY", renamed.compactionModeOverride)
        assertEquals(decoded.immersiveRoleplaySince, renamed.immersiveRoleplaySince)

        // Restore semantics across MERGE / RENAME / REPLACE_SAME
        val caps = LinkedHashMap<String, Int>()
        val modes = LinkedHashMap<String, String>()
        val immersive = mutableMapOf<String, Long>()
        val setCap: (String, Int?) -> Unit = { id, cap -> if (cap == null) caps.remove(id) else caps[id] = cap }
        val setMode: (String, String?) -> Unit = { id, mode -> if (mode == null) modes.remove(id) else modes[id] = mode }

        applyImportedConversationOverrides(
            conversationId = "c1",
            replacedConversationId = null,
            mode = ImportMode.MERGE,
            contextCapOverride = decoded.contextCapOverride,
            compactionModeOverride = decoded.compactionModeOverride,
            setContextCap = setCap,
            setCompactionMode = setMode,
            immersiveRoleplaySince = decoded.immersiveRoleplaySince,
            enableImmersiveRoleplay = { id, since -> immersive[id] = since },
        )
        assertEquals(mapOf("c1" to 1_699_123_456_789L), immersive)
        assertEquals(64_000, caps["c1"])
        assertEquals("LITERARY", modes["c1"])

        // REPLACE_SAME clears overrides when replaced by a backup with null overrides (and clears old clashing id)
        applyImportedConversationOverrides(
            conversationId = "c1-new",
            replacedConversationId = "c1",
            mode = ImportMode.REPLACE_SAME,
            contextCapOverride = null,
            compactionModeOverride = "GENERAL",
            setContextCap = setCap,
            setCompactionMode = setMode,
            immersiveRoleplaySince = legacy.immersiveRoleplaySince,
            enableImmersiveRoleplay = { id, since -> immersive[id] = since },
        )
        assertTrue("c1-new" !in immersive)
        assertNull(caps["c1"])
        assertNull(modes["c1"])
        assertNull(caps["c1-new"])
        assertEquals("GENERAL", modes["c1-new"])

        // Fork inherits origin conversation overrides without mutating origin
        caps["origin-conv"] = 128_000
        modes["origin-conv"] = "LITERARY"
        immersive["origin-conv"] = 1_699_234_567_890L
        copyConversationOverridesForFork(
            originConversationId = "origin-conv",
            forkedConversationId = "forked-conv",
            getContextCap = caps::get,
            getCompactionMode = modes::get,
            setContextCap = setCap,
            setCompactionMode = setMode,
            immersiveRoleplaySince = immersive::get,
            enableImmersiveRoleplay = { id, since -> immersive[id] = since },
        )
        assertEquals(1_699_234_567_890L, immersive["forked-conv"])
        assertEquals(immersive["origin-conv"], immersive["forked-conv"])
        assertEquals(128_000, caps["forked-conv"])
        assertEquals("LITERARY", modes["forked-conv"])
        assertEquals(128_000, caps["origin-conv"])
        assertEquals("LITERARY", modes["origin-conv"])
    }

    @Test
    fun immersiveRoleplayFollowsTheImportedIdAndCannotBeReversedByOlderBackups() {
        val legacy = backupJson.decodeFromString<BackupConversation>(
            """{"id":"c","title":"旧会话","mode":"CREATIVE","createdAt":1,"updatedAt":2}""",
        )
        val enabled = mutableMapOf<String, Long>()
        fun restore(chat: BackupConversation, mode: ImportMode) {
            applyImportedConversationOverrides(
                conversationId = chat.id,
                replacedConversationId = chat.id.takeIf { mode == ImportMode.REPLACE_SAME },
                mode = mode,
                contextCapOverride = null,
                compactionModeOverride = null,
                setContextCap = { _, _ -> },
                setCompactionMode = { _, _ -> },
                immersiveRoleplaySince = chat.immersiveRoleplaySince,
                enableImmersiveRoleplay = { id, since -> enabled[id] = since },
            )
        }
        val immersive = legacy.copy(immersiveRoleplaySince = 2L)
        restore(immersive.withFreshIds("copy"), ImportMode.RENAME)
        assertEquals(mapOf("copy" to 2L), enabled)
        restore(immersive, ImportMode.MERGE)
        restore(legacy, ImportMode.REPLACE_SAME)
        restore(legacy, ImportMode.MERGE)
        assertEquals(mapOf("copy" to 2L, "c" to 2L), enabled)
    }

    @Test
    fun `stripPrivateMemoryReceipts strips local references and mutations and drops empty carrier blocks`() {
        val ref = com.simplechat.app.net.LocalReference("memory", "m1", "隐私", "敏感内容", "c-secret", alias = "M1")
        val mutation = com.simplechat.app.net.MemoryMutation(
            action = "saved",
            memoryId = "m1",
            topic = "隐私",
            content = "敏感内容",
            operationId = "op-1",
            evidence = "用户原话",
        )
        val citation = com.simplechat.app.net.Citation("https://example.com", "Example")
        val blocks = listOf(
            com.simplechat.app.net.ReplyBlock.Thinking("先思考"),
            com.simplechat.app.net.ReplyBlock.Text("正常回答", citations = listOf(citation), localReferences = listOf(ref), memoryMutations = listOf(mutation)),
            com.simplechat.app.net.ReplyBlock.Text("", localReferences = listOf(ref), memoryMutations = listOf(mutation)),
        )

        val stripped = stripPrivateMemoryReceipts(blocks)
        assertEquals(2, stripped.size)
        assertTrue(stripped[0] is com.simplechat.app.net.ReplyBlock.Thinking)
        val textBlock = stripped[1] as com.simplechat.app.net.ReplyBlock.Text
        assertEquals("正常回答", textBlock.text)
        assertEquals(listOf(citation), textBlock.citations)
        assertTrue(textBlock.localReferences.isEmpty())
        assertTrue(textBlock.memoryMutations.isEmpty())

        // Encoded string overload returns null when only carrier blocks existed
        val carrierOnlyEncoded = com.simplechat.app.net.ReplyBlocks.encode(
            listOf(com.simplechat.app.net.ReplyBlock.Text("", localReferences = listOf(ref))),
        )
        assertNull(stripPrivateMemoryReceipts(carrierOnlyEncoded))
    }

    @Test
    fun `stripMemoryMutationsForFork clears mutations while retaining local references and drops empty mutation carriers`() {
        val ref = com.simplechat.app.net.LocalReference("memory", "m1", "偏好", "喜欢猫", alias = "M1")
        val mutation = com.simplechat.app.net.MemoryMutation("updated", "m1", "偏好", "喜欢猫", operationId = "op-2")
        val blocks = listOf(
            com.simplechat.app.net.ReplyBlock.Text("正文", localReferences = listOf(ref), memoryMutations = listOf(mutation)),
            com.simplechat.app.net.ReplyBlock.Text("", localReferences = listOf(ref), memoryMutations = listOf(mutation)),
            com.simplechat.app.net.ReplyBlock.Text("", memoryMutations = listOf(mutation)),
        )

        val forked = stripMemoryMutationsForFork(blocks)
        assertEquals(2, forked.size)
        val first = forked[0] as com.simplechat.app.net.ReplyBlock.Text
        assertEquals(listOf(ref), first.localReferences)
        assertTrue(first.memoryMutations.isEmpty())
        val second = forked[1] as com.simplechat.app.net.ReplyBlock.Text
        assertEquals(listOf(ref), second.localReferences)
        assertTrue(second.memoryMutations.isEmpty())

        val encoded = com.simplechat.app.net.ReplyBlocks.encode(blocks)
        val decodedForked = com.simplechat.app.net.ReplyBlocks.decode(stripMemoryMutationsForFork(encoded))
        assertEquals(forked, decodedForked)
    }

    @Test
    fun `messageDigests survive entity-backup-entity hop json round trip withFreshIds and fork`() {
        val digest = MessageDigestEntity(
            messageId = "m2",
            conversationId = "c1",
            contentHash = MessageDigests.contentHash("正文"),
            spokenSummary = "精简后的助手口语摘要。",
            updatedAt = 1_700_000_000_500L,
        )
        assertEquals(digest, digest.toBackup().toEntity("c1"))

        val conversationEntity = ConversationEntity(
            id = "c1",
            title = "一个会话",
            mode = "CREATIVE",
            provider = "DEEPSEEK",
            model = "deepseek-flash",
            createdAt = 1_699_000_000_000,
            updatedAt = 1_700_000_000_000,
        )
        val backedUp = conversationEntity.toBackup(
            messages = listOf(
                sampleMessage("m1", active = false, variant = 0),
                sampleMessage("m2", active = true, variant = 1),
            ),
            presetIds = emptyList(),
            messageDigests = listOf(digest),
        )
        val file = BackupFile(exportedAt = 1_700_000_000_000, conversations = listOf(backedUp))
        val decoded = backupJson.decodeFromString<BackupFile>(backupJson.encodeToString(file))
        val decodedConv = decoded.conversations.single()
        assertEquals(listOf(digest.toBackup()), decodedConv.messageDigests)

        // Legacy BackupConversation JSON without messageDigests decodes cleanly to emptyList()
        val legacy = backupJson.decodeFromString<BackupConversation>(
            """{"id":"c-old","title":"旧会话","mode":"CREATIVE","createdAt":1,"updatedAt":2}""",
        )
        assertEquals(emptyList<BackupMessageDigest>(), legacy.messageDigests)

        // RENAME via withFreshIds remaps messageDigests[].messageId to match remapped messages
        val renamed = decodedConv.withFreshIds("c-copy")
        val remappedMsgIds = renamed.messages.map { it.id }.toSet()
        val remappedDigest = renamed.messageDigests.single()
        assertEquals("c-copy#m2", remappedDigest.messageId)
        assertTrue(remappedDigest.messageId in remappedMsgIds)
        assertEquals(digest.contentHash, remappedDigest.contentHash)
        assertEquals(digest.spokenSummary, remappedDigest.spokenSummary)

        // forkMessageDigests keeps only digests inside forked path and remaps conversationId/messageId
        val outOfPath = digest.copy(messageId = "m-other")
        val forked = forkMessageDigests(
            digests = listOf(digest, outOfPath),
            newConversationId = "c-fork",
            oldToNewMessageId = mapOf("m1" to "n1", "m2" to "n2"),
        )
        assertEquals(1, forked.size)
        assertEquals(digest.copy(messageId = "n2", conversationId = "c-fork"), forked.single())
    }
}
