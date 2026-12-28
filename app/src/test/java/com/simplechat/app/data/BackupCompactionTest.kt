package com.simplechat.app.data

import com.simplechat.app.data.BackupSamples.sampleFile
import com.simplechat.app.data.BackupSamples.sampleMessage
import com.simplechat.app.db.CompactionEntity
import com.simplechat.app.db.ConversationEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupCompactionTest {
    @Test
    fun `compactions survive entity-backup-entity hop and json round trip`() {
        val compaction = CompactionEntity(
            id = "cmp-1",
            conversationId = "c1",
            throughMessageId = "m2",
            summary = "已确认架构方案与关键人名。",
            createdAt = 1_700_000_000_100,
            updatedAt = 1_700_000_000_200,
        )
        assertEquals(compaction, compaction.toBackup().toEntity("c1"))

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
            messages = listOf(sampleMessage("m1", active = true, variant = 0)),
            presetIds = listOf("p1"),
            compactions = listOf(compaction),
        )
        val file = BackupFile(exportedAt = 1_700_000_000_000, conversations = listOf(backedUp))
        val decoded = backupJson.decodeFromString<BackupFile>(backupJson.encodeToString(file))
        assertEquals(listOf(compaction.toBackup()), decoded.conversations.single().compactions)
    }

    @Test
    fun `legacy backup json without compactions field decodes to empty list`() {
        val legacyJson = """{"id":"c-old","title":"旧会话","mode":"CREATIVE","createdAt":1,"updatedAt":2}"""
        val decoded = backupJson.decodeFromString<BackupConversation>(legacyJson)
        assertEquals(emptyList<BackupCompaction>(), decoded.compactions)
    }

    @Test
    fun `withFreshIds remaps compaction ids and throughMessageId to match remapped messages`() {
        val conv = sampleFile().conversations.single().copy(
            compactions = listOf(
                BackupCompaction(
                    id = "cmp-1",
                    throughMessageId = "m2",
                    summary = "前情摘要",
                    createdAt = 10L,
                    updatedAt = 20L,
                ),
            ),
        )
        val remapped = conv.withFreshIds("c-copy")
        val remappedMsgIds = remapped.messages.map { it.id }.toSet()
        val remappedCompaction = remapped.compactions.single()
        assertEquals("c-copy#cmp-1", remappedCompaction.id)
        assertEquals("c-copy#m2", remappedCompaction.throughMessageId)
        assertTrue(remappedCompaction.throughMessageId in remappedMsgIds)
    }

    @Test
    fun `forkCompactions remaps compactions inside forked path and skips out-of-path compactions`() {
        val originCompactions = listOf(
            CompactionEntity("cmp-in", "origin", "m2", "前两轮摘要", 10L, 20L),
            CompactionEntity("cmp-after", "origin", "m5", "分叉点之后摘要", 30L, 40L),
            CompactionEntity("cmp-other-branch", "origin", "m-alt", "另一分支摘要", 50L, 60L),
        )
        val oldToNew = mapOf("m1" to "n1", "m2" to "n2", "m3" to "n3")
        var seq = 0
        val forked = forkCompactions(
            compactions = originCompactions,
            newConversationId = "forked-conv",
            oldToNewMessageId = oldToNew,
        ) { "new-cmp-${++seq}" }

        assertEquals(1, forked.size)
        val kept = forked.single()
        assertEquals("new-cmp-1", kept.id)
        assertEquals("forked-conv", kept.conversationId)
        assertEquals("n2", kept.throughMessageId)
        assertEquals("前两轮摘要", kept.summary)
        assertEquals(10L, kept.createdAt)
        assertEquals(20L, kept.updatedAt)
    }

    @Test
    fun `prepareImportedCompactions isolates duplicate compaction ids across conversations under MERGE and RENAME`() = runBlocking {
        // Simulate DB compactions table keyed by primary key `id`
        val dbCompactions = LinkedHashMap<String, CompactionEntity>()
        var seq = 0

        // First conversation c1 imports compaction with id = "shared-cmp-id"
        val c1Incoming = listOf(
            BackupCompaction(
                id = "shared-cmp-id",
                throughMessageId = "c1-m2",
                summary = "会话 1 的摘要",
                createdAt = 10L,
                updatedAt = 20L,
            ),
        )
        val c1Prepared = prepareImportedCompactions(
            conversationId = "c1",
            compactions = c1Incoming,
            validMessageIds = setOf("c1-m1", "c1-m2"),
            findOwnerConversationId = { dbCompactions[it]?.conversationId },
            newId = { "fresh-${++seq}" },
        )
        c1Prepared.forEach { dbCompactions[it.id] = it }
        assertEquals(1, c1Prepared.size)
        assertEquals("shared-cmp-id", c1Prepared.single().id)

        // Second conversation c2 (MERGE mode) carries the SAME compaction id "shared-cmp-id" plus an in-batch duplicate
        val c2Incoming = listOf(
            BackupCompaction(
                id = "shared-cmp-id",
                throughMessageId = "c2-m2",
                summary = "会话 2 的摘要 A",
                createdAt = 30L,
                updatedAt = 40L,
            ),
            BackupCompaction(
                id = "shared-cmp-id",
                throughMessageId = "c2-m3",
                summary = "会话 2 的摘要 B",
                createdAt = 31L,
                updatedAt = 41L,
            ),
        )
        val c2Prepared = prepareImportedCompactions(
            conversationId = "c2",
            compactions = c2Incoming,
            validMessageIds = setOf("c2-m1", "c2-m2", "c2-m3"),
            findOwnerConversationId = { dbCompactions[it]?.conversationId },
            newId = { "fresh-${++seq}" },
        )
        c2Prepared.forEach { dbCompactions[it.id] = it }

        // c1's original compaction MUST NOT be overwritten!
        assertEquals("c1", dbCompactions["shared-cmp-id"]?.conversationId)
        assertEquals("会话 1 的摘要", dbCompactions["shared-cmp-id"]?.summary)

        // Both of c2's compactions received distinct fresh ids and are preserved alongside c1
        assertEquals(2, c2Prepared.size)
        assertTrue(c2Prepared.all { it.id != "shared-cmp-id" && it.conversationId == "c2" })
        assertNotEquals(c2Prepared[0].id, c2Prepared[1].id)
        assertEquals(3, dbCompactions.size)

        // RENAME mode: remapped conversation also preserves original and creates isolated compaction
        val renamedConv = sampleFile().conversations.single().copy(
            id = "c1",
            compactions = c1Incoming.map { it.copy(throughMessageId = "m2") },
        ).withFreshIds("c1~rename")
        val renamedPrepared = prepareImportedCompactions(
            conversationId = renamedConv.id,
            compactions = renamedConv.compactions,
            validMessageIds = renamedConv.messages.map { it.id }.toSet(),
            findOwnerConversationId = { dbCompactions[it]?.conversationId },
            newId = { "fresh-${++seq}" },
        )
        renamedPrepared.forEach { dbCompactions[it.id] = it }
        assertEquals("c1", dbCompactions["shared-cmp-id"]?.conversationId)
        assertEquals(1, renamedPrepared.size)
        assertEquals("c1~rename", renamedPrepared.single().conversationId)
        assertNotEquals("shared-cmp-id", renamedPrepared.single().id)
    }

    @Test
    fun `prepareImportedCompactions rejects dangling or foreign throughMessageId and blank summaries`() = runBlocking {
        val incoming = listOf(
            BackupCompaction("cmp-valid", "m2", "有效摘要", 10L, 20L),
            BackupCompaction("cmp-foreign", "other-conv-msg", "跨会话伪造锚点", 10L, 20L),
            BackupCompaction("cmp-dangling", "deleted-msg", "已删除悬空锚点", 10L, 20L),
            BackupCompaction("cmp-blank-anchor", "", "空锚点", 10L, 20L),
            BackupCompaction("cmp-blank-summary", "m2", "   ", 10L, 20L),
        )
        val prepared = prepareImportedCompactions(
            conversationId = "c1",
            compactions = incoming,
            validMessageIds = setOf("m1", "m2"),
            findOwnerConversationId = { null },
        )

        assertEquals(1, prepared.size)
        assertEquals("cmp-valid", prepared.single().id)
        assertEquals("m2", prepared.single().throughMessageId)
    }

    @Test
    fun `scoped summaries and branch clears keep their scope through rename restore and fork`() = runBlocking {
        val edit = CompactionEntity("edit", "origin", "m1", "local edit", 1L, 2L, scopeMessageId = "m2")
        val clear = edit.copy(id = "clear", summary = "", throughMessageId = "m2")
        val other = edit.copy(id = "other", scopeMessageId = "other-branch")
        val conversation = sampleFile().conversations.single().copy(
            compactions = listOf(edit, clear, other).map { it.toBackup() },
        )
        val decoded = backupJson.decodeFromString<BackupConversation>(backupJson.encodeToString(conversation))
        val renamed = decoded.withFreshIds("copy")
        val restored = prepareImportedCompactions(
            conversationId = renamed.id,
            compactions = renamed.compactions,
            validMessageIds = setOf("copy#m1", "copy#m2"),
            findOwnerConversationId = { null },
        )
        assertEquals(listOf("copy#edit", "copy#clear"), restored.map { it.id })
        assertEquals(listOf("copy#m2", "copy#m2"), restored.map { it.scopeMessageId })
        assertEquals("", restored.last().summary)

        var forkSequence = 0
        val forked = forkCompactions(listOf(edit, clear, other), "fork", mapOf("m1" to "x", "m2" to "y")) {
            "fork-record-${++forkSequence}"
        }
        assertEquals(listOf("y", "y"), forked.map { it.scopeMessageId })
        assertEquals(listOf("local edit", ""), forked.map { it.summary })
        assertTrue(forkCompactions(listOf(edit), "fork", mapOf("m1" to "x")) { "id" }.isEmpty())
    }
}
