package com.simplechat.app.ui.chat

import androidx.compose.runtime.Immutable
import com.simplechat.app.data.MessageDigests
import com.simplechat.app.db.BranchTreeRow
import com.simplechat.app.db.MessageEntity

/**
 * 迷你分支树里的一个节点（供滑出面板的「分支树」页签直接渲染）。
 *
 * [branchDepth] 只在**真正出现分叉（兄弟数 > 1）**时才递增缩进，线性对话保持在同一列，
 * 避免 50 轮对话缩进到屏幕外。
 */
@Immutable
data class BranchTreeNode(
    val id: String,
    val parentId: String,
    val role: MessageRole,
    val preview: String,
    val model: String?,
    val variantIndex: Int,
    val siblingCount: Int,
    val onActivePath: Boolean,
    val branchDepth: Int,
    val customLabel: String?,
    val turnNumber: Int,
) {
    val isForkChoice: Boolean get() = siblingCount > 1
}

@Immutable
data class BranchTreeSnapshot(
    val nodes: List<BranchTreeNode>,
    val forkPointCount: Int,
    val totalBranches: Int,
) {
    val hasBranches: Boolean get() = forkPointCount > 0
}

/**
 * 将数据库里的完整消息树（含所有未激活历史分支）整理为线性缩进的可视化分支树（纯函数，有单测）。
 */
internal object BranchTreeModel {

    private const val MAX_VISUAL_DEPTH = 5

    fun build(
        rows: List<BranchTreeRow>,
        labels: Map<String, String> = emptyMap(),
        digests: Map<String, String> = emptyMap(),
    ): BranchTreeSnapshot {
        if (rows.isEmpty()) return BranchTreeSnapshot(emptyList(), 0, 0)

        val childrenByParent = LinkedHashMap<String, MutableList<BranchTreeRow>>()
        for (row in rows) {
            childrenByParent.getOrPut(row.parentId) { mutableListOf() }.add(row)
        }
        childrenByParent.values.forEach { list ->
            list.sortWith(compareBy<BranchTreeRow> { it.variantIndex }.thenBy { it.createdAt })
        }

        val activeIds = computeActivePathIds(rows)
        val forkParents = childrenByParent.filterValues { it.size > 1 }.keys
        val totalBranches = childrenByParent.values.count { it.isEmpty() } +
            rows.count { it.id !in childrenByParent }

        val out = ArrayList<BranchTreeNode>(rows.size)
        val visited = HashSet<String>()

        data class Frame(val children: List<BranchTreeRow>, val depth: Int, val turnCount: Int, var index: Int = 0)
        val stack = ArrayDeque<Frame>()
        stack.addLast(Frame(childrenByParent[MessageEntity.ROOT_PARENT].orEmpty(), 0, 0))
        while (stack.isNotEmpty()) {
            val frame = stack.last()
            if (frame.index == frame.children.size) {
                stack.removeLast()
                continue
            }
            val index = frame.index++
            val row = frame.children[index]
            if (!visited.add(row.id)) continue
            val role = if (row.role == "user") MessageRole.USER else MessageRole.ASSISTANT
            val nextTurn = if (role == MessageRole.USER) frame.turnCount + 1 else frame.turnCount
            val rawPreview = AlieStickers.previewText(row.content, singleTrailing = role == MessageRole.ASSISTANT)
                .replace(WHITESPACE_REGEX, " ")
                .trim()
                .take(56)
            val cleanPreview = MessageDigests.branchPreview(
                roleIsAssistant = role == MessageRole.ASSISTANT,
                rawPreview = rawPreview,
                spokenSummary = digests[row.id],
                maxChars = 56,
            )
            out += BranchTreeNode(
                id = row.id,
                parentId = row.parentId,
                role = role,
                preview = cleanPreview,
                model = row.model?.takeIf { it.isNotBlank() },
                variantIndex = index,
                siblingCount = frame.children.size,
                onActivePath = row.id in activeIds,
                branchDepth = frame.depth,
                customLabel = labels[row.id]?.takeIf { it.isNotBlank() },
                turnNumber = nextTurn.coerceAtLeast(1),
            )
            childrenByParent[row.id]?.let { children ->
                val depth = if (frame.children.size > 1) (frame.depth + 1).coerceAtMost(MAX_VISUAL_DEPTH) else frame.depth
                stack.addLast(Frame(children, depth, nextTurn))
            }
        }
        return BranchTreeSnapshot(
            nodes = out,
            forkPointCount = forkParents.size,
            totalBranches = totalBranches.coerceAtLeast(1),
        )
    }

    private fun computeActivePathIds(rows: List<BranchTreeRow>): Set<String> {
        val firstActiveByParent = HashMap<String, BranchTreeRow>()
        for (row in rows) {
            if (row.active) firstActiveByParent.putIfAbsent(row.parentId, row)
        }
        val out = HashSet<String>()
        var parentId = MessageEntity.ROOT_PARENT
        while (true) {
            val next = firstActiveByParent[parentId] ?: break
            if (!out.add(next.id)) break
            parentId = next.id
        }
        return out
    }

    private val WHITESPACE_REGEX = Regex("""\s+""")
}
