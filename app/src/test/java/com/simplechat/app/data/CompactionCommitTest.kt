package com.simplechat.app.data

import com.simplechat.app.db.CompactionEntity
import com.simplechat.app.db.MessagePathRow
import com.simplechat.app.db.RecapSegment
import com.simplechat.app.db.RecapSegments
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class CompactionCommitTest {
    private val path = listOf("u","a","u2","a2")
    private val rows = path.mapIndexed { index, id -> MessagePathRow(id, path.getOrNull(index - 1).orEmpty(), true) }
    private val prior = CompactionEntity("rec", "conv", "a", "原回顾", 10, 20, "u")
    private val piece = RecapSegment("u", "a", "原回顾")
    private val next = prior.copy(throughMessageId = "a2", summary = "总览", updatedAt = 32,
        segments = listOf(piece, RecapSegment("u2", "a2", "重点")))

    @Test fun olderSnapshotsCannotOverwriteEditsAnotherBranchOrANewerCommit() {
        fun accepts(nodes: List<MessagePathRow> = rows, stored: CompactionEntity? = prior) =
            canCommitCompaction(nodes, listOfNotNull(stored), path, prior, next)
        assertTrue(accepts())
        assertTrue(accepts(rows + MessagePathRow("u3","a2",true)))
        assertFalse(accepts(stored = prior.copy(summary = "已手动更正")))
        assertFalse(accepts(stored = null))
        assertFalse(accepts(stored = next))
        assertFalse(accepts(rows.dropLast(1)))
        val changed = rows.map { if (it.id == "a") it.copy(active = false) else it } + MessagePathRow("b","u",true)
        assertFalse(accepts(changed))
        assertFalse(canCommitCompaction(rows, listOf(next), path.take(2), null, prior.copy(id = "different")))
    }

    @Test fun oldJsonAndNewSectionsRoundTripAndFollowFreshBranchIds() {
        val v18 = """{"id":"rec","throughMessageId":"a","summary":"完整的旧回顾","createdAt":10,"updatedAt":20}"""
        val old = Json.decodeFromString<BackupCompaction>(v18).toEntity("conv")
        assertEquals("完整的旧回顾", old.summary)
        assertTrue(old.segments.isEmpty())
        assertEquals(next, Json.decodeFromString<BackupCompaction>(Json.encodeToString(next.toBackup())).toEntity("conv"))
        val codec = RecapSegments()
        assertEquals(next.segments,codec.decode(codec.encode(next.segments)))
        val copy = BackupConversation("conv", "chat", "CREATIVE", createdAt = 10, updatedAt = 22,
            compactions = listOf(next.toBackup())).withFreshIds("copy")
        assertEquals("copy#a2", copy.compactions.single().segments.last().endId)
        val fork = forkCompactions(listOf(next),"fork",path.associateWith { "new-$it" }) { "fork-rec" }.single()
        assertEquals("new-u",fork.segments.first().startId)
        assertEquals("new-a2",fork.segments.last().endId)
    }

    @Test fun importedStaleOrOversizedSectionsDoNotBreakLegacyOverview() = runBlocking {
        suspend fun imported(s: List<RecapSegment>) = prepareImportedCompactions(
            "conv", listOf(next.toBackup().copy(segments = s)), path.toSet(), { null },
        ).single()
        val orphaned = imported(listOf(piece.copy(startId = "missing", endId = "a2")))
        assertTrue(orphaned.segments.isEmpty())
        assertEquals(next.summary,orphaned.summary)
        assertTrue(imported(listOf(piece)).segments.isEmpty())
        assertTrue(imported(listOf(piece.copy(endId = "a2", text = "x".repeat(200_000)))).segments.isEmpty())
        assertEquals(next, imported(next.segments))
    }
}
