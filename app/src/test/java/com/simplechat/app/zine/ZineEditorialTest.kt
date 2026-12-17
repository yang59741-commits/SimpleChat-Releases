package com.simplechat.app.zine

import com.simplechat.app.medication.MedicationState
import com.simplechat.app.medication.RewardState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import java.io.IOException
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ZineEditorialTest {
    @get:Rule val temporary = TemporaryFolder()

    private val draft = ZineIssue(
        "2026-W50", 1, "", "2026-12-07", "2026-12-13", "", "", "", "原题", "引言",
        letter = ZineLetter(paragraphs = listOf("原文")),
    )

    @Test fun failedEditorialSaveKeepsOriginalUntilRetry() {
        val folder = temporary.newFolder()
        val store = ZineStore(folder)
        store.saveIssue(draft)
        val blocker = store.dir.resolve("zine_state.json.tmp")
        assertTrue(blocker.mkdir())
        assertThrows(IOException::class.java) { store.updateEditorial(draft.id, "修订", "", "正文") }
        assertEquals(draft.title, store.read().issues.single().title)
        assertEquals(draft.title, ZineStore(folder).read().issues.single().title)
        assertTrue(blocker.delete())
        store.updateEditorial(draft.id, "修订", "", "正文")
        assertEquals("修订", ZineStore(folder).read().issues.single().title)
    }

    @Test fun manualEditsSurviveRestartScheduledBindingAndBackgroundRetryUntilExplicitRewrite() {
        val folder = temporary.newFolder()
        val store = ZineStore(folder)
        store.saveIssue(draft)
        store.updateEditorial(draft.id, "手改标题", "引言", "原文")
        store.updateEditorial(draft.id, "手改标题", "引言", "第一段\n第二段")

        val reopened = ZineStore(folder)
        val auto = reopened.saveIssue(draft.copy(
            title = "自动标题", epigraph = "新引言", stats = ZineStats(turns = 17),
            autoBound = true, pendingCloudRetry = true,
        ))
        assertEquals("手改标题", auto.title)
        assertEquals("新引言", auto.epigraph)
        assertEquals(listOf("第一段", "第二段"), auto.letter.paragraphs)
        assertEquals(17, auto.stats.turns)
        assertTrue(auto.pendingCloudRetry)

        val cloud = draft.copy(title = "云端标题", epigraph = "云端引言", editorialSource = ZineEditorialSource.AI)
        val polished = checkNotNull(reopened.applyPolishedEditorial(auto, cloud, scheduled = true))
        assertEquals("手改标题", polished.title)
        assertEquals("云端引言", polished.epigraph)
        assertEquals(auto.letter.paragraphs, polished.letter.paragraphs)
        assertFalse(polished.pendingCloudRetry)
        val explicit = checkNotNull(reopened.applyPolishedEditorial(polished, cloud, scheduled = false))
        assertEquals(cloud.title, explicit.title)
        assertEquals(cloud.letter, explicit.letter)
        assertTrue(explicit.editedFields.isEmpty())
    }

    @Test fun editsDuringPolishArePreservedAndManualRebindingCanReplaceThem() {
        val store = ZineStore(temporary.newFolder())
        val original = store.saveIssue(draft)
        store.updateEditorial(draft.id, draft.title, "", "原文")
        assertNull(store.applyPolishedEditorial(original, draft, scheduled = false))
        val bound = store.saveIssue(draft.copy(autoBound = true, title = "新题"))
        assertEquals("", bound.epigraph)
        assertEquals("新题", bound.title)
        assertEquals("引言", store.saveIssue(draft).epigraph)
    }

    @Test fun eachLockSurvivesRestartAndExplicitRebindAndPolishUntilUnlocked() {
        for (field in ZineEditorialField.entries) {
            val folder = temporary.newFolder()
            val store = ZineStore(folder)
            store.saveIssue(draft)
            store.setIssueLocks(draft.id, setOf(field), cover = false)
            val reopened = ZineStore(folder)
            val rewrite = draft.copy(title = "改题", epigraph = "改引言", letter = ZineLetter(paragraphs = listOf("改信")))
            val rebound = reopened.saveIssue(rewrite)
            val polish = draft.copy(title = "润色标题", epigraph = "润色引言", letter = ZineLetter(paragraphs = listOf("润色信")))
            val polished = checkNotNull(reopened.applyPolishedEditorial(rebound, polish, scheduled = false))
            for ((actual, proposed) in listOf(rebound to rewrite, polished to polish)) {
                assertEquals(setOf(field), actual.lockedFields)
                assertEquals(if (field == ZineEditorialField.TITLE) draft.title else proposed.title, actual.title)
                assertEquals(if (field == ZineEditorialField.EPIGRAPH) draft.epigraph else proposed.epigraph, actual.epigraph)
                assertEquals(if (field == ZineEditorialField.LETTER) draft.letter else proposed.letter, actual.letter)
            }
            reopened.setIssueLocks(draft.id, emptySet(), cover = false)
            val unlocked = reopened.saveIssue(rewrite)
            assertEquals(rewrite.title, unlocked.title)
            assertEquals(rewrite.epigraph, unlocked.epigraph)
            assertEquals(rewrite.letter, unlocked.letter)
        }
    }

    @Test fun directEditingWhileLockedStillProtectsUserTextAfterUnlockOnAutomaticBinding() {
        val store = ZineStore(temporary.newFolder())
        store.saveIssue(draft)
        store.setIssueLocks(draft.id, setOf(ZineEditorialField.TITLE), cover = false)
        store.updateEditorial(draft.id, "手改", draft.epigraph, "原文")
        val rebound = store.saveIssue(draft)
        assertEquals("手改", rebound.title)
        store.setIssueLocks(draft.id, emptySet(), cover = false)
        assertEquals("手改", store.saveIssue(draft.copy(autoBound = true)).title)
        assertEquals(draft.title, store.saveIssue(draft).title)
    }

    @Test fun lockedAndEditedFieldsTogetherSuppressACloudRetryWithNothingLeftToPolish() {
        val store = ZineStore(temporary.newFolder())
        store.saveIssue(draft.copy(autoBound = true, pendingCloudRetry = true))
        store.updateEditorial(draft.id, "手改", draft.epigraph, "原文")
        store.setIssueLocks(draft.id, setOf(ZineEditorialField.LETTER, ZineEditorialField.EPIGRAPH), cover = false)
        assertFalse(store.read().issues.single().pendingCloudRetry)
    }

    @Test fun updatingStampsDoesNotRewriteEditedTextMatchingFallbackTemplates() {
        val epigraph = "这周一共聊了 2 轮，盖下 3 枚印章，把零碎日常装订成册。"
        val letter = "这周也稳稳盖下了 3 枚印章，照顾好自己比什么都重要。"
        val edited = draft.editText(draft.title, epigraph, letter)
        val synced = ZineCompiler.syncIssueWithMedication(edited, MedicationState(), RewardState())
        assertEquals(epigraph, synced.epigraph)
        assertEquals(listOf(letter), synced.letter.paragraphs)
    }
}
