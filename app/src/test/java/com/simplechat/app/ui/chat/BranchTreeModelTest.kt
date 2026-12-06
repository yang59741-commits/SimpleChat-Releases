package com.simplechat.app.ui.chat

import com.simplechat.app.db.BranchTreeRow
import com.simplechat.app.db.MessageEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BranchTreeModelTest {

    private fun row(
        id: String,
        parentId: String,
        role: String,
        variantIndex: Int = 0,
        active: Boolean = true,
        content: String = id,
        model: String? = null,
        createdAt: Long = 0L,
    ) = BranchTreeRow(
        id = id,
        parentId = parentId,
        variantIndex = variantIndex,
        active = active,
        role = role,
        content = content,
        model = model,
        createdAt = createdAt,
    )

    @Test
    fun longLinearConversationKeepsAllMessages() {
        val rows = (0 until 10_000).map { i ->
            row(i.toString(), if (i == 0) MessageEntity.ROOT_PARENT else (i - 1).toString(),
                if (i % 2 == 0) "user" else "assistant")
        }
        val result = BranchTreeModel.build(rows)
        assertEquals(rows.size, result.nodes.size)
        assertEquals(5000, result.nodes.last().turnNumber)
        assertEquals(0, result.nodes.last().branchDepth)
    }

    @Test
    fun `builds multi-fork tree with active flags custom labels and non-inflating linear depth`() {
        val rows = listOf(
            row("u1", MessageEntity.ROOT_PARENT, "user", 0, active = true, content = "开篇提问"),
            row("a1", "u1", "assistant", 0, active = false, content = "原版回答", model = "deepseek-flash"),
            row("a1b", "u1", "assistant", 1, active = true, content = "换模型重写回答", model = "claude-sonnet"),
            row("u2", "a1b", "user", 0, active = true, content = "顺着新分支追问"),
            row("a2", "u2", "assistant", 0, active = true, content = "继续展开", model = "claude-sonnet"),
        )
        val labels = mapOf("a1" to "原版", "a1b" to "反转线")

        val snap = BranchTreeModel.build(rows, labels)
        assertTrue(snap.hasBranches)
        assertEquals(1, snap.forkPointCount)
        assertEquals(5, snap.nodes.size)

        val byId = snap.nodes.associateBy { it.id }
        assertTrue(byId.getValue("u1").onActivePath)
        assertFalse(byId.getValue("a1").onActivePath)
        assertTrue(byId.getValue("a1b").onActivePath)
        assertTrue(byId.getValue("u2").onActivePath)
        assertTrue(byId.getValue("a2").onActivePath)

        assertEquals(2, byId.getValue("a1").siblingCount)
        assertEquals("原版", byId.getValue("a1").customLabel)
        assertEquals("反转线", byId.getValue("a1b").customLabel)
        assertEquals("claude-sonnet", byId.getValue("a1b").model)
        // 线性延续 u2 -> a2 不再继续累加缩进
        assertEquals(byId.getValue("u2").branchDepth, byId.getValue("a2").branchDepth)
    }
}
