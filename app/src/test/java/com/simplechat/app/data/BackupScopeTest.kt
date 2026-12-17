package com.simplechat.app.data

import com.simplechat.app.R
import com.simplechat.app.zine.ZineExcerpt
import com.simplechat.app.zine.ZineExcerptSource
import com.simplechat.app.zine.ZineIssue
import com.simplechat.app.zine.ZineState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupScopeTest {
    private val source = ZineExcerptSource("a", "b", 2, "assistant", 100L)
    private val excerpt = ZineExcerpt("id", "2026-W51", "quote", "", 0, 123L, source)
    private val issue = ZineIssue(
        id = excerpt.weekId, vol = 1, monthGroup = "2026-12", weekStartIso = "2026-12-14",
        weekEndIso = "2026-12-20", dateRange = "", postmarkPlace = "", postmarkDate = "",
        title = "Week", epigraph = "", excerpts = listOf(excerpt),
    )

    @Test fun previewIdentifiesOnlySectionsPresentAndCountsRecordsSeparatelyFromPreferences() {
        val legacy = BackupFile(exportedAt = 1)
        assertTrue(legacy.personalSections().isEmpty())
        val file = legacy.copy(
            zine = BackupZine(issues = listOf(issue), pendingExcerpts = listOf(excerpt.copy(id = "pending"))),
            personalAssets = BackupPersonalAssets(balances = mapOf("account" to "snapshot")),
        )
        assertEquals(
            listOf(R.string.backup_section_zine, R.string.backup_section_excerpts, R.string.backup_section_usage),
            file.personalSections(),
        )
        assertEquals(3, file.personalRecordCount())
        val before = ZineState(pendingExcerpts = listOf(excerpt))
        val bound = ZineState(issues = listOf(issue))
        assertEquals(before.excerptIds(), bound.excerptIds())
    }

    @Test fun copiedConversationRemapsPendingAndBoundExcerptsWithoutChangingTheirVersions() {
        val file = BackupFile(exportedAt = 1, zine = BackupZine(
            issues = listOf(issue),
            pendingExcerpts = listOf(excerpt.copy(id = "pending"), excerpt.copy(id = "old", source = null)),
        ))
        val restored = backupJson.decodeFromString<BackupFile>(backupJson.encodeToString(file))
        val mapped = PersonalArchive.remapExcerptSources(
            restored.zine!!, mapOf("a" to "copy"), mapOf("b" to "new"), setOf("copy"),
        )
        val expected = source.copy(conversationId = "copy", messageId = "new")
        assertEquals(expected, mapped.issues.single().excerpts.single().source)
        assertEquals(expected, mapped.pendingExcerpts.first().source)
        assertNull(mapped.pendingExcerpts.last().source)
    }

    @Test fun skippedChatAndIncompleteIdMapRetainExcerptMetadataWithoutEnablingWrongLink() {
        val file = BackupZine(pendingExcerpts = listOf(excerpt))
        val skipped = PersonalArchive.remapExcerptSources(file, emptyMap(), emptyMap(), emptySet())
        val missingMessage = PersonalArchive.remapExcerptSources(file, mapOf("a" to "copy"), emptyMap(), setOf("copy"))
        assertEquals(excerpt.copy(source = source.copy(canLocate = false)), skipped.pendingExcerpts.single())
        assertEquals(skipped, missingMessage)
        assertEquals(skipped, PersonalArchive.remapExcerptSources(skipped, emptyMap(), emptyMap(), setOf("a")))
        assertEquals(file, PersonalArchive.remapExcerptSources(file, emptyMap(), emptyMap(), setOf("a")))
    }

    @Test fun duplicatesAreNotErrorsButMissingFilesAndFailedPersonalRestoresAreVisible() {
        val records = PersonalRestoreReport(expectedRecords = 3, excerpts = 1, issues = 1, assetsRestored = 4)
        val merged = ImportReport(0, 0, 1, 1, expected = 1, personal = records)
        assertEquals(2, records.addedRecords)
        assertFalse(merged.hasLoss)
        assertTrue(merged.copy(personal = records.copy(missingMediaFiles = 1)).hasLoss)
        assertTrue(merged.copy(personal = records.copy(zineFailed = true)).hasLoss)
        assertTrue(merged.copy(personal = records.copy(memoriesOverLimit = 1)).hasLoss)
        assertTrue(merged.copy(personal = records.copy(stickyNotesFailed = true)).hasLoss)
        assertTrue(merged.copy(expected = 2).hasLoss)
    }
}
