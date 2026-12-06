package com.simplechat.app.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 树的行走逻辑 —— 一旦错就是"顺序全乱 / 分支切错"，从现象上极难定位。
 *
 * 这里的用例同时是**规格说明**：把"编辑重发 = 挂个新兄弟，旧子树原样留着"
 * 这件事写成可执行的断言。
 */
class MessageTreeTest {

    private fun node(
        id: String,
        parentId: String = MessageEntity.ROOT_PARENT,
        variantIndex: Int = 0,
        active: Boolean = false,
        content: String = id,
    ) = MessageEntity(
        id = id,
        conversationId = "c1",
        parentId = parentId,
        variantIndex = variantIndex,
        active = active,
        role = if (variantIndex % 2 == 0) "user" else "assistant",
        content = content,
        createdAt = 0,
    )

    private fun List<MessageEntity>.ids() = map { it.id }

    @Test
    fun `search opens the matching versions through inactive ancestors`() {
        val rows = listOf(
            MessagePathRow("root", "", true),
            MessagePathRow("current", "root", true),
            MessagePathRow("older", "root", false),
            MessagePathRow("next", "older", true),
            MessagePathRow("other", "next", true),
            MessagePathRow("hit", "next", false),
        )
        assertEquals(listOf("older", "hit"), MessageTree.branchesToActivate(rows, "hit").map { it.id })
        assertTrue(MessageTree.branchesToActivate(rows, "current").isEmpty())
    }

    @Test
    fun `a missing or disconnected search result cannot partially switch branches`() {
        val rows = listOf(
            MessagePathRow("orphan", "missing", false),
            MessagePathRow("one", "two", false),
            MessagePathRow("two", "one", false),
        )
        for (id in listOf("deleted", "orphan", "one")) {
            assertTrue(MessageTree.branchesToActivate(rows, id).isEmpty())
        }
    }

    @Test
    fun `walks the active chain from root to leaf`() {
        val tree = listOf(
            node("u1", active = true),
            node("a1", parentId = "u1", active = true),
            node("u2", parentId = "a1", active = true),
            node("a2", parentId = "u2", active = true),
        )

        assertEquals(listOf("u1", "a1", "u2", "a2"), MessageTree.activePath(tree).ids())
    }

    @Test
    fun `inactive siblings are not on the path`() {
        val tree = listOf(
            node("u1", active = true),
            node("a1", parentId = "u1", variantIndex = 0, active = false),
            node("a2", parentId = "u1", variantIndex = 1, active = true),
        )

        assertEquals(listOf("u1", "a2"), MessageTree.activePath(tree).ids())
    }

    @Test
    fun `tail follows the first active sibling in input order`() {
        val rows = listOf(
            MessagePathRow("orphan", "missing", active = true),
            MessagePathRow("inactive", MessageEntity.ROOT_PARENT, active = false),
            MessagePathRow("first", MessageEntity.ROOT_PARENT, active = true),
            MessagePathRow("second", MessageEntity.ROOT_PARENT, active = true),
            MessagePathRow("leaf", "first", active = true),
        )

        assertEquals("leaf", MessageTree.activeTailId(rows))
        assertEquals(MessageEntity.ROOT_PARENT, MessageTree.activeTailId(rows.take(2)))
    }

    @Test
    fun `editing a message keeps the old subtree reachable`() {
        // 在 u2 上「编辑并重发」：u2' 是新兄弟，旧 u2 的子树（a2、u3）原样留着
        val tree = listOf(
            node("u1", active = true),
            node("a1", parentId = "u1", active = true),
            node("u2", parentId = "a1", variantIndex = 0, active = false),
            node("a2", parentId = "u2", active = true),
            node("u3", parentId = "a2", active = true),
            node("u2b", parentId = "a1", variantIndex = 1, active = true),
            node("a2b", parentId = "u2b", active = true),
        )

        // 当前走的是新分支
        assertEquals(
            listOf("u1", "a1", "u2b", "a2b"),
            MessageTree.activePath(tree).ids(),
        )

        // 旧分支一条没少，切回 u2 就能看到整条
        val switched = tree.map { it.copy(active = it.id == "u1" || it.id == "a1" || it.id == "u2" || it.id == "a2" || it.id == "u3") }
        assertEquals(
            listOf("u1", "a1", "u2", "a2", "u3"),
            MessageTree.activePath(switched).ids(),
        )
    }

    @Test
    fun `switching a variant swaps the whole downstream`() {
        // i1 下有两个版本：v0 引出 [a1]，v1 引出 [b1]
        val tree = listOf(
            node("root", active = true),
            node("x1", parentId = "root", variantIndex = 1, active = true),
            node("y1", parentId = "x1", active = true),
        )

        assertEquals(
            listOf("root", "x1", "y1"),
            MessageTree.activePath(tree).ids(),
        )
    }

    @Test
    fun `sibling counts are keyed by parent`() {
        val tree = listOf(
            node("u1"),
            node("a1", parentId = "u1", variantIndex = 0),
            node("a2", parentId = "u1", variantIndex = 1),
            node("a3", parentId = "u1", variantIndex = 2),
            node("u2", parentId = "a1"),
        )

        val counts = MessageTree.siblingCounts(tree)

        assertEquals(3, counts["u1"])
        assertEquals(1, counts["a1"])
        assertEquals(1, counts[MessageEntity.ROOT_PARENT])
    }

    @Test
    fun `subtree includes all descendants across branches`() {
        val tree = listOf(
            node("u1", active = true),
            node("a1", parentId = "u1"),
            node("a1b", parentId = "u1"),          // 兄弟，也是 u1 的子树
            node("u2", parentId = "a1"),
            node("u3", parentId = "a1b"),
        )

        val doomed = MessageTree.subtreeIds(tree, "u1").toSet()

        assertEquals(setOf("u1", "a1", "a1b", "u2", "u3"), doomed)
    }

    @Test
    fun `subtree of a leaf is just itself`() {
        val tree = listOf(
            node("u1", active = true),
            node("a1", parentId = "u1", active = true),
        )

        assertEquals(listOf("a1"), MessageTree.subtreeIds(tree, "a1"))
    }

    @Test
    fun `empty conversation yields an empty path`() {
        assertTrue(MessageTree.activePath(emptyList()).isEmpty())
    }

    @Test
    fun `a broken cycle does not hang the walker`() {
        // 数据损坏时也必须能返回，不能用死循环把 UI 线程挂住
        val tree = listOf(
            node("a", parentId = "b", active = true),
            node("b", parentId = "a", active = true),
        )

        val path = MessageTree.activePath(tree)

        assertTrue("应当及时停下，实际走了 ${path.size} 步", path.size <= 2)
    }

    @Test
    fun `tail stops before revisiting an id on the active path`() {
        val rows = listOf(
            MessagePathRow("a", MessageEntity.ROOT_PARENT, active = true),
            MessagePathRow("b", "a", active = true),
            MessagePathRow("a", "b", active = true),
        )

        assertEquals("b", MessageTree.activeTailId(rows))
    }

    // ── 「从这里新建对话」（§21）────────────────────────────

    @Test
    fun `pathTo cuts the active path at the given message`() {
        val tree = listOf(
            node("u1", active = true),
            node("a1", parentId = "u1", active = true),
            node("u2", parentId = "a1", active = true),
            node("a2", parentId = "u2", active = true),
        )

        assertEquals(
            listOf("u1", "a1", "u2"),
            MessageTree.pathTo(tree, "u2").ids(),
        )
    }

    @Test
    fun `pathTo of the first message is just that message`() {
        val tree = listOf(
            node("u1", active = true),
            node("a1", parentId = "u1", active = true),
        )

        assertEquals(listOf("u1"), MessageTree.pathTo(tree, "u1").ids())
    }

    @Test
    fun `pathTo ignores messages that are not on the active path`() {
        // u2 是旧分支上的，当前 active 走的是 u2b —— 不该复制到它
        val tree = listOf(
            node("u1", active = true),
            node("a1", parentId = "u1", active = true),
            node("u2", parentId = "a1", variantIndex = 0, active = false),
            node("u2b", parentId = "a1", variantIndex = 1, active = true),
        )

        assertTrue(MessageTree.pathTo(tree, "u2").isEmpty())
    }

    @Test
    fun `fork rewires the parent chain onto fresh ids`() {
        val path = listOf(
            node("u1", active = true),
            node("a1", parentId = "u1", active = true),
            node("u2", parentId = "a1", active = true),
        )
        var n = 0

        val forked = MessageTree.forkMessages(path, conversationId = "new") { "n${n++}" }

        // id 全新，parentId 指向前一条的**新** id，首条指根
        assertEquals(listOf("n0", "n1", "n2"), forked.ids())
        assertEquals(
            listOf(MessageEntity.ROOT_PARENT, "n0", "n1"),
            forked.map { it.parentId },
        )
        assertTrue("全部应指向新会话", forked.all { it.conversationId == "new" })
    }

    @Test
    fun `fork flattens variants and keeps content`() {
        // u2 是 1/2 里的第 2 版；复制过去应该变成单版本
        val path = listOf(
            node("u1", active = true, content = "第一句"),
            node("u2", parentId = "u1", variantIndex = 1, active = true, content = "第二句"),
        )

        val forked = MessageTree.forkMessages(path, "new") { "x" + java.util.UUID.randomUUID() }

        assertTrue(forked.all { it.variantIndex == 0 && it.active })
        assertEquals(listOf("第一句", "第二句"), forked.map { it.content })
    }

    @Test
    fun `forked path is itself a valid active path`() {
        // 复制出来的东西必须能被 activePath 走通 —— 否则新会话打开是空白的
        val path = listOf(
            node("u1", active = true),
            node("a1", parentId = "u1", active = true),
            node("u2", parentId = "a1", active = true),
        )
        var n = 0

        val forked = MessageTree.forkMessages(path, "new") { "n${n++}" }

        assertEquals(forked.ids(), MessageTree.activePath(forked).ids())
    }

    @Test
    fun `forking an empty path yields nothing`() {
        assertTrue(MessageTree.forkMessages(emptyList(), "new") { "x" }.isEmpty())
    }

    // ── P1-2: 分支共享检测与最深摘要选择 ──────────────────

    @Test
    fun `isAnchorSharedWithOtherBranch returns true when branches diverge after anchor and false on linear path`() {
        // Common prefix: m1 -> m2 -> m3, then Branch A (m4A -> m5A) and Branch B (m4B -> m5B)
        val branched = listOf(
            MessagePathRow("m1", MessageEntity.ROOT_PARENT, active = true),
            MessagePathRow("m2", "m1", active = true),
            MessagePathRow("m3", "m2", active = true),
            MessagePathRow("m4A", "m3", active = true),
            MessagePathRow("m5A", "m4A", active = true),
            MessagePathRow("m4B", "m3", active = false),
            MessagePathRow("m5B", "m4B", active = true),
        )
        val branchAActive = setOf("m1", "m2", "m3", "m4A", "m5A")

        // m3 (and ancestors m1, m2) are shared with Branch B
        assertTrue(MessageTree.isAnchorSharedWithOtherBranch(branched, "m3", branchAActive))
        assertTrue(MessageTree.isAnchorSharedWithOtherBranch(branched, "m1", branchAActive))
        // m4A is exclusive to Branch A (no descendants outside active path)
        assertFalse(MessageTree.isAnchorSharedWithOtherBranch(branched, "m4A", branchAActive))

        // Linear path has no other branch
        val linear = listOf(
            MessagePathRow("m1", MessageEntity.ROOT_PARENT, active = true),
            MessagePathRow("m2", "m1", active = true),
            MessagePathRow("m3", "m2", active = true),
            MessagePathRow("m4", "m3", active = true),
        )
        val linearActive = setOf("m1", "m2", "m3", "m4")
        assertFalse(MessageTree.isAnchorSharedWithOtherBranch(linear, "m3", linearActive))
        assertFalse(MessageTree.isAnchorSharedWithOtherBranch(linear, "m1", linearActive))

        // Corrupted cycle under anchor does not loop forever
        val cyclic = listOf(
            MessagePathRow("m1", MessageEntity.ROOT_PARENT, active = true),
            MessagePathRow("m2", "m1", active = true),
            MessagePathRow("m1", "m2", active = true),
        )
        assertFalse(MessageTree.isAnchorSharedWithOtherBranch(cyclic, "m1", setOf("m1", "m2")))
    }

    @Test
    fun `selectActiveCompaction picks deepest throughMessageId on active path even when earlier common summary is newer`() {
        val pathA = listOf("m1", "m2", "m3", "m4A", "m5A", "m6A", "m7A")
        val pathB = listOf("m1", "m2", "m3", "m4B", "m5B")

        val commonCompaction = CompactionEntity(
            id = "cmp-common",
            conversationId = "c1",
            throughMessageId = "m3",
            summary = "公共前缀摘要（较晚更新）",
            createdAt = 100L,
            updatedAt = 9_999L,
        )
        val branchACompaction = CompactionEntity(
            id = "cmp-branch-a",
            conversationId = "c1",
            throughMessageId = "m7A",
            summary = "分支 A 更深层摘要",
            createdAt = 200L,
            updatedAt = 2_000L,
        )
        val blankCompaction = CompactionEntity(
            id = "cmp-blank",
            conversationId = "c1",
            throughMessageId = "m7A",
            summary = "   ",
            createdAt = 300L,
            updatedAt = 99_999L,
        )
        val foreignCompaction = CompactionEntity(
            id = "cmp-other-conv",
            conversationId = "c2",
            throughMessageId = "m7A",
            summary = "别的会话摘要",
            createdAt = 300L,
            updatedAt = 99_999L,
        )
        val allCompactions = listOf(commonCompaction, branchACompaction, blankCompaction, foreignCompaction)

        // Branch A selects deeper m7A despite C_common having a newer updatedAt
        assertEquals(
            branchACompaction,
            MessageTree.selectActiveCompaction(allCompactions, "c1", pathA),
        )
        // Branch B does not contain m7A, so it falls back cleanly to C_common (m3)
        assertEquals(
            commonCompaction,
            MessageTree.selectActiveCompaction(allCompactions, "c1", pathB),
        )
        // Null conversation or empty path yields null
        assertNull(MessageTree.selectActiveCompaction(allCompactions, null, pathA))
        assertNull(MessageTree.selectActiveCompaction(allCompactions, "c1", emptyList()))
    }

    @Test
    fun `editing clearing and recompacting a shared summary are local to the chosen subtree`() {
        val rows = listOf(
            MessagePathRow("root", "", true),
            MessagePathRow("a", "root", true),
            MessagePathRow("b", "root", false),
            MessagePathRow("a1", "a", true),
        )
        val pathA = listOf("root", "a", "a1")
        val pathB = listOf("root", "b")
        val prefix = listOf("root")
        val scope = MessageTree.compactionScopeFor(rows, pathA)
        assertEquals("a", scope)
        val shared = CompactionEntity("common", "c", "root", "original", 1L, 1L)
        val olderLocal = shared.copy(id = "old", throughMessageId = "a1", summary = "older")
        val edited = shared.copy(id = "local", scopeMessageId = scope, summary = "edited", updatedAt = 2L)
        fun active(record: CompactionEntity, path: List<String>) =
            MessageTree.selectActiveCompaction(listOf(shared, olderLocal, record), "c", path)

        assertEquals(edited, active(edited, pathA))
        assertEquals(shared, active(edited, pathB))
        assertEquals(shared, active(edited, prefix))
        val clear = edited.copy(summary = "", throughMessageId = scope, updatedAt = 3L)
        assertNull(active(clear, pathA))
        assertNull(active(clear, listOf("root", "a", "future-child")))
        assertEquals(shared, active(clear, pathB))
        assertEquals(clear, MessageTree.selectCompactionRecord(listOf(shared, olderLocal, clear), "c", pathA))
        val regenerated = clear.copy(id = "new", summary = "new summary", throughMessageId = "a1", updatedAt = 4L)
        val afterRecompaction = listOf(shared, olderLocal, clear, regenerated)
        assertEquals(regenerated, MessageTree.selectActiveCompaction(afterRecompaction, "c", pathA))
        assertEquals(shared, MessageTree.selectActiveCompaction(afterRecompaction, "c", pathB))
        assertNull(MessageTree.selectActiveCompaction(afterRecompaction, "c", listOf("root", "a", "future-child")))
        // An independent conversation fork copies this path without its siblings.
        assertEquals(scope, MessageTree.compactionScopeFor(rows.filterNot { it.id == "b" }, pathA, scope))
    }
}
