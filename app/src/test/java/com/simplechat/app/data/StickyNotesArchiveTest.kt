package com.simplechat.app.data

import com.simplechat.app.notes.NoteProposalAction
import com.simplechat.app.notes.PendingNoteProposal
import com.simplechat.app.notes.StickyNote
import com.simplechat.app.notes.StickyNoteRules
import com.simplechat.app.notes.StickyNoteState
import com.simplechat.app.notes.StickyNoteStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StickyNotesArchiveTest {
    @Test
    fun `note capacity skips and failed restores are reported even without additions`() {
        val full = List(StickyNoteRules.MAX_LIVE_NOTES) { StickyNote(id = "local-$it", content = "本机便签 $it") }
        val incoming = BackupStickyNotes(
            notes = listOf(full.first(), StickyNote(content = "备份便签甲"), StickyNote(content = "备份便签乙")),
        )
        val merged = MemoryArchive.mergeStickyNotes(full, incoming)
        assertEquals(0, merged.added)
        assertEquals(2, merged.skippedOverLimit)
        val skipped = PersonalRestoreReport(stickyNotesOverLimit = merged.skippedOverLimit)
        assertFalse(skipped.isEmpty)
        assertTrue("2" in skipped.summary())
        val failure = PersonalRestoreReport(stickyNotesFailed = true)
        assertFalse(failure.isEmpty)
        val description = failure.summary()
        assertTrue("失败" in description || "failed" in description)
    }

    @Test
    fun `sticky notes round-trip through backup json remap sources and merge additively`() {
        val now = 2_000_000_000_000L
        val activeNote = StickyNote(
            id = "n1",
            content = "周五前提交报销单",
            status = StickyNoteStatus.ACTIVE,
            locked = true,
            dueAt = now + 86_400_000L,
            colorIndex = 2,
            createdAt = now - 10_000L,
            updatedAt = now - 5_000L,
            sourceConversationId = "conv-old",
            sourceMessageId = "msg-old",
        )
        val freshDeleted = StickyNote(
            id = "n2",
            content = "买猫砂",
            status = StickyNoteStatus.DELETED,
            deletedAt = now - 2L * 86_400_000L,
            createdAt = now - 5L * 86_400_000L,
            updatedAt = now - 2L * 86_400_000L,
        )
        val expiredDeleted = StickyNote(
            id = "n3",
            content = "半个月前删掉的便签",
            status = StickyNoteStatus.DELETED,
            deletedAt = now - StickyNoteRules.RECYCLE_BIN_RETENTION_MS - 1_000L,
            createdAt = now - 20L * 86_400_000L,
            updatedAt = now - 15L * 86_400_000L,
        )
        val state = StickyNoteState(
            notes = listOf(activeNote, freshDeleted, expiredDeleted),
            remindersEnabled = false,
            pendingProposals = mapOf(
                "conv-old" to listOf(
                    PendingNoteProposal(action = NoteProposalAction.ADD, proposedContent = "临时提案不进备份"),
                ),
            ),
        )

        val snapshot = PersonalArchive.stickyNotesOf(state, nowMs = now)
        assertEquals(listOf("n1", "n2"), snapshot.notes.map { it.id })

        val backup = BackupFile(exportedAt = now, stickyNotes = snapshot)
        val encoded = backupJson.encodeToString(backup)
        assertFalse(encoded.contains("临时提案不进备份"))
        val decoded = backupJson.decodeFromString<BackupFile>(encoded)
        assertEquals(snapshot, decoded.stickyNotes)

        // Legacy backup without stickyNotes decodes to null
        val legacy = backupJson.decodeFromString<BackupFile>(
            """{"format":"simplechat-backup","version":2,"exportedAt":1,"conversations":[],"presets":[]}""",
        )
        assertNull(legacy.stickyNotes)

        val remapped = MemoryArchive.remapStickyNoteSources(
            decoded.stickyNotes!!,
            conversationIdMap = mapOf("conv-old" to "conv-new"),
            messageIdMap = mapOf("msg-old" to "conv-new#msg-old"),
        )
        assertEquals("conv-new", remapped.notes.first().sourceConversationId)
        assertEquals("conv-new#msg-old", remapped.notes.first().sourceMessageId)

        val local = listOf(
            StickyNote(id = "local-1", content = "本机已有便签", createdAt = now - 1_000L, updatedAt = now - 1_000L),
        )
        val before = StickyNoteState(notes = local, pendingProposals = state.pendingProposals)
        val (restored, merged) = MemoryArchive.restoreStickyNotes(before, remapped, nowMs = now)
        assertFalse(restored.remindersEnabled)
        assertEquals(before.pendingProposals, restored.pendingProposals)
        assertEquals(2, merged.added)
        assertEquals(listOf("local-1", "n1", "n2"), restored.notes.map { it.id })

        assertFalse(PersonalRestoreReport(warehouseMemoriesAdded = 1).isEmpty)
        assertFalse(PersonalRestoreReport(stickyNotesAdded = 1).isEmpty)
        assertTrue(PersonalRestoreReport().isEmpty)
    }

    @Test
    fun `empty board restores either reminder setting and legacy backups preserve the local setting`() {
        val legacy = backupJson.decodeFromString<BackupStickyNotes>("""{"notes":[]}""")
        for (enabled in listOf(true, false)) {
            val local = StickyNoteState(
                notes = listOf(StickyNote(id = "local", content = "本机便签")),
                remindersEnabled = !enabled,
            )
            val snapshot = PersonalArchive.stickyNotesOf(StickyNoteState(remindersEnabled = enabled))
            val encoded = backupJson.encodeToString(BackupFile(exportedAt = 1L, stickyNotes = snapshot))
            val decoded = backupJson.decodeFromString<BackupFile>(encoded)
            assertTrue(com.simplechat.app.R.string.backup_section_notes in decoded.personalSections())
            val (restored, _) = MemoryArchive.restoreStickyNotes(local, decoded.stickyNotes!!, nowMs = 1L)
            assertEquals(local.copy(remindersEnabled = enabled), restored)
            assertEquals(local, MemoryArchive.restoreStickyNotes(local, legacy, nowMs = 1L).first)
        }
    }

    @Test
    fun `sticky note reminder fields are backward-compatible with legacy backup json`() {
        val legacyState = backupJson.decodeFromString<StickyNoteState>(
            """{"schemaVersion":1,"notes":[{"id":"legacy-1","content":"旧版本便签","dueAt":2000000000000}]}""",
        )
        assertTrue(legacyState.remindersEnabled)
        assertNull(legacyState.notes.single().remindedAt)
        assertNull(legacyState.notes.single().snoozedUntil)

        val withReminder = StickyNote(
            id = "n-rem",
            content = "带提醒状态的便签",
            dueAt = 2_000_000_000_000L,
            remindedAt = 1_999_996_400_000L,
            snoozedUntil = 2_000_001_800_000L,
        )
        val encoded = backupJson.encodeToString(BackupStickyNotes(notes = listOf(withReminder)))
        val decoded = backupJson.decodeFromString<BackupStickyNotes>(encoded)
        assertEquals(withReminder, decoded.notes.single())
    }
}
