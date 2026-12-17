package com.simplechat.app.media

import com.simplechat.app.data.Attachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioTurnGroupsTest {
    private fun record(
        id: String,
        sourceConversationId: String = "conv-1",
        sourceMessageId: String = "",
        resultMessageId: String = "",
        status: ImageGenerationStatus = ImageGenerationStatus.SUCCEEDED,
        createdAt: Long = 1L,
    ) = ImageGeneration(
        id = id,
        prompt = "draw $id",
        sourceConversationId = sourceConversationId,
        sourceMessageId = sourceMessageId,
        resultMessageId = resultMessageId,
        status = status,
        createdAt = createdAt,
    )

    @Test
    fun groupsSiblingVariantsBySourceMessageInOriginalSlotOrder() {
        val turn1v1 = record("r1", sourceMessageId = "u1", resultMessageId = "a1", createdAt = 10)
        val turn2v1 = record("r2", sourceMessageId = "u2", resultMessageId = "a2", createdAt = 20)
        val turn1v2 = record("r3", sourceMessageId = "u1", resultMessageId = "a3", status = ImageGenerationStatus.RUNNING, createdAt = 30)

        val groups = groupStudioTurns(listOf(turn1v1, turn2v1, turn1v2))

        assertEquals(2, groups.size)
        assertEquals("msg:u1", groups[0].key)
        assertEquals(listOf("r1", "r3"), groups[0].variants.map { it.id })
        assertTrue(groups[0].hasRunning())
        assertEquals("msg:u2", groups[1].key)
        assertEquals(listOf("r2"), groups[1].variants.map { it.id })
    }

    @Test
    fun keepsBlankSourceMessageRecordsUngroupedForLegacyAndSyntheticHistory() {
        val legacy = (1..4).map { n ->
            record("synthetic-$n", sourceMessageId = "", resultMessageId = "", createdAt = n.toLong())
        }

        val groups = groupStudioTurns(legacy)

        assertEquals(4, groups.size)
        assertEquals(listOf("req:synthetic-1", "req:synthetic-2", "req:synthetic-3", "req:synthetic-4"), groups.map { it.key })
    }

    @Test
    fun resolveVariantHonorsPinUntilNewVariantArrivesThenSnapsToLatest() {
        val v1 = record("v1", sourceMessageId = "u1", resultMessageId = "a1", createdAt = 1)
        val v2 = record("v2", sourceMessageId = "u1", resultMessageId = "a2", createdAt = 2)
        val group2 = groupStudioTurns(listOf(v1, v2)).single()

        // Default points to latest (v2)
        assertEquals("v2", group2.resolveVariant(null).id)

        // User pins back to v1 while latest is v2
        val pinnedToV1 = v1.id to group2.latest.id
        assertEquals("v1", group2.resolveVariant(pinnedToV1).id)
        assertEquals(0, group2.variantIndex(v1))

        // User triggers redraw -> v3 arrives; stale pin automatically snaps to v3 on frame 0
        val v3 = record("v3", sourceMessageId = "u1", resultMessageId = "a3", status = ImageGenerationStatus.RUNNING, createdAt = 3)
        val group3 = groupStudioTurns(listOf(v1, v2, v3)).single()
        assertEquals("v3", group3.resolveVariant(pinnedToV1).id)
        assertEquals(2, group3.variantIndex(v3))
    }

    @Test
    fun deletingTheFirstVersionDoesNotMoveThatPromptAfterLaterTurns() {
        val second = record("b", sourceMessageId = "B", createdAt = 20)
        val redraw = record("a2", sourceMessageId = "A", createdAt = 30)
        val groups = groupStudioTurns(listOf(second, redraw), mapOf("A" to 8L, "B" to 19L))
        assertEquals(listOf("A", "B"), groups.map { it.sourceMessageId })
    }

    @Test
    fun redrawKeepsTheSelectedArtworkUntilSuccessAndRespectsBrowsingDuringGeneration() {
        fun art(id: String) = record(id, sourceMessageId = "A").copy(
            image = Attachment(Attachment.Kind.IMAGE, "$id.jpg", "image/jpeg", id),
        )
        val v1 = art("a1")
        val v2 = art("a2")
        val previousChoice = v1.id to v2.id
        val requested = record("a3", sourceMessageId = "A", status = ImageGenerationStatus.RUNNING)
        for (status in listOf(ImageGenerationStatus.RUNNING, ImageGenerationStatus.FAILED,
            ImageGenerationStatus.STOPPED, ImageGenerationStatus.INTERRUPTED)) {
            val group = groupStudioTurns(listOf(v1, v2, requested.copy(status = status))).single()
            assertEquals(v1, group.displayVariant(previousChoice))
            assertEquals(v2, group.displayVariant(null))
            assertEquals(status, group.displayVariant(requested.id to requested.id).status)
        }
        val finished = groupStudioTurns(listOf(v1, v2, art("a3"))).single()
        assertEquals("a3", finished.displayVariant(previousChoice).id)
        assertEquals("a1", finished.displayVariant("a1" to "a3").id)
        val redrawingAgain = groupStudioTurns(finished.variants + requested.copy(id = "a4")).single()
        assertEquals("a3", redrawingAgain.displayVariant(previousChoice).id)
        assertEquals("a1", redrawingAgain.displayVariant("a1" to "a3").id)
    }

    @Test
    fun canRedrawInPlaceOnlyForCurrentConversationBoundRecords() {
        val bound = record("r1", sourceConversationId = "conv-1", sourceMessageId = "u1", resultMessageId = "a1")
        val otherConv = record("r2", sourceConversationId = "conv-2", sourceMessageId = "u2", resultMessageId = "a2")
        val legacy = record("r3", sourceConversationId = "conv-1", sourceMessageId = "", resultMessageId = "")
        val missingReply = record("r4", sourceConversationId = "conv-1", sourceMessageId = "u4", resultMessageId = "")

        assertTrue(canRedrawInPlace(bound, "conv-1"))
        assertFalse(canRedrawInPlace(bound, null))
        assertFalse(canRedrawInPlace(otherConv, "conv-1"))
        assertFalse(canRedrawInPlace(legacy, "conv-1"))
        assertFalse(canRedrawInPlace(missingReply, "conv-1"))
    }
}
