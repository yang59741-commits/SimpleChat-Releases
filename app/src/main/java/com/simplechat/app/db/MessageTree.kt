package com.simplechat.app.db

/**
 * 消息树的纯函数。
 *
 * 刻意不做成递归 SQL：会话规模就几百条，一次读回来在内存里走更简单 ——
 * 可读、可测、不受 SQLite 方言影响。抽成纯函数是为了能直接单测
 * （见 `MessageTreeTest`），树的行走逻辑一旦错就是"顺序全乱"这种极难查的问题。
 */
object MessageTree {

    /**
     * 当前对话 = 从根沿 `active` 一路走到底的那条路径。
     *
     * 遇到环就停（数据损坏时的防御，正常不会出现）——
     * 这是个会用在 UI 线程上的函数，宁可少显示也不能死循环。
     */
    fun activePath(all: List<MessageEntity>): List<MessageEntity> {
        val path = ArrayList<MessageEntity>()
        walkActivePath(all, MessageEntity::id, MessageEntity::parentId, MessageEntity::active) { path.add(it) }
        return path
    }

    /** 当前激活路径的末尾 id；没有激活根节点时返回根哨兵。 */
    fun activeTailId(all: List<MessagePathRow>): String =
        walkActivePath(all, MessagePathRow::id, MessagePathRow::parentId, MessagePathRow::active) {}

    fun activeIds(all: List<MessagePathRow>): List<String> = buildList {
        walkActivePath(all, MessagePathRow::id, MessagePathRow::parentId, MessagePathRow::active) { add(it.id) }
    }

    /** Select only the sibling versions needed to show a search hit, including its inactive ancestors. */
    fun branchesToActivate(rows: List<MessagePathRow>, targetId: String): List<MessagePathRow> {
        val byId = rows.associateBy { it.id }
        val selectedByParent = HashMap<String, String>()
        for (row in rows) if (row.active) selectedByParent.putIfAbsent(row.parentId, row.id)

        val changes = mutableListOf<MessagePathRow>()
        val visited = HashSet<String>()
        var id = targetId
        while (id != MessageEntity.ROOT_PARENT) {
            val row = byId[id] ?: return emptyList()
            if (!visited.add(id)) return emptyList()
            if (selectedByParent[row.parentId] != id) changes += row
            id = row.parentId
        }
        return changes.asReversed()
    }

    private inline fun <T : Any> walkActivePath(
        all: List<T>,
        idOf: (T) -> String,
        parentIdOf: (T) -> String,
        isActive: (T) -> Boolean,
        visit: (T) -> Unit,
    ): String {
        val firstActiveByParent = HashMap<String, T>()
        for (node in all) {
            if (isActive(node)) firstActiveByParent.putIfAbsent(parentIdOf(node), node)
        }
        val visited = HashSet<String>()

        var parentId = MessageEntity.ROOT_PARENT
        while (true) {
            val next = firstActiveByParent[parentId] ?: return parentId
            val id = idOf(next)
            if (!visited.add(id)) return parentId
            visit(next)
            parentId = id
        }
    }

    /** `parentId` → 兄弟数量。用于渲染 `‹ n/m ›`。 */
    fun siblingCounts(all: List<MessageEntity>): Map<String, Int> =
        siblingCountsOf(all.map { it.parentId })

    /**
     * 同上，但只吃 `parentId` 列表。
     *
     * 给数据库用：数版本号不需要把整条消息（可能带着图片 base64）读出来。
     */
    fun siblingCountsOf(parentIds: List<String>): Map<String, Int> =
        parentIds.groupingBy { it }.eachCount()

    /**
     * 某节点**整棵子树**（含自己）的 id 列表。
     *
     * 删除一条消息 = 删它的子树：下游都是基于它生成的，
     * 留着一个"没有前文的下文"没有任何意义。
     */
    fun subtreeIds(all: List<MessageEntity>, rootId: String): List<String> {
        val childrenByParent = all.groupBy { it.parentId }
        val out = ArrayList<String>()
        val seen = HashSet<String>()
        val stack = ArrayDeque<String>().apply { addLast(rootId) }

        while (stack.isNotEmpty()) {
            val id = stack.removeLast()
            if (!seen.add(id)) continue
            out += id
            childrenByParent[id]?.forEach { stack.addLast(it.id) }
        }
        return out
    }

    /** 某个父节点下，`variantIndex` 最大的那个兄弟（删除后用来接管 active）。 */
    fun lastSibling(all: List<MessageEntity>, parentId: String): MessageEntity? =
        all.filter { it.parentId == parentId }.maxByOrNull { it.variantIndex }

    /**
     * 活跃路径上**到 [messageId] 为止**（含）的那一段。
     *
     * 供「从这里新建对话」用：把那一段复制成另一个会话（§21）。
     * 目标不在当前路径上（理论上不可能，菜单只挂在当前列表上）时返回空列表。
     */
    fun pathTo(all: List<MessageEntity>, messageId: String): List<MessageEntity> {
        val path = activePath(all)
        val end = path.indexOfFirst { it.id == messageId }
        return if (end < 0) emptyList() else path.subList(0, end + 1).toList()
    }

    /**
     * 把一段路径复制成**另一个会话**的消息：id 与 `parentId` 全部重挂。
     *
     * 抽成纯函数是为了能单测 —— 这条链错一处，表现就是"打开新会话一片空白"，
     * 从界面上几乎看不出是哪一环断的。
     *
     * - 每条都取一个新 id（沿用旧 id 会撞主键）
     * - `parentId` 指向**新链上的前一条**，首条指向 [MessageEntity.ROOT_PARENT]
     * - `variantIndex` 归零、`active` 置真 —— 新会话里全是单版本
     *   （只复制当前选中的那一版，不搬兄弟，见 §21.4）
     */
    fun forkMessages(
        path: List<MessageEntity>,
        conversationId: String,
        newId: () -> String,
    ): List<MessageEntity> {
        val out = ArrayList<MessageEntity>(path.size)
        var parentId: String = MessageEntity.ROOT_PARENT

        for (source in path) {
            val id = newId()
            out += source.copy(
                id = id,
                conversationId = conversationId,
                parentId = parentId,
                variantIndex = 0,
                active = true,
            )
            parentId = id
        }
        return out
    }

    /**
     * 判断某条压缩摘要锚点 [anchorId] 是否还被当前活跃路径之外的其他分支共享。
     *
     * 沿着 `parentId -> children` 向下遍历 [anchorId] 的所有后代（带环路防护）；
     * 只要遇到任意不在 [activePathIds] 里的后代节点，即说明有另一条分支也经过 [anchorId]
     * 并依赖其摘要，此时更新当前分支摘要不得原地覆写。
     */
    fun isAnchorSharedWithOtherBranch(
        all: List<MessagePathRow>,
        anchorId: String,
        activePathIds: Set<String>,
    ): Boolean {
        if (anchorId.isBlank()) return false
        val childrenByParent = all.groupBy { it.parentId }
        val seen = HashSet<String>().apply { add(anchorId) }
        val stack = ArrayDeque<String>()
        childrenByParent[anchorId]?.forEach { stack.addLast(it.id) }

        while (stack.isNotEmpty()) {
            val id = stack.removeLast()
            if (!seen.add(id)) continue
            if (id !in activePathIds) return true
            childrenByParent[id]?.forEach { stack.addLast(it.id) }
        }
        return false
    }

    /** Keep edits on the selected side of the last fork, including future descendants. */
    fun compactionScopeFor(
        all: List<MessagePathRow>,
        pathMessageIds: List<String>,
        inheritedScope: String? = null,
    ): String {
        val childCounts = all.groupingBy { it.parentId }.eachCount()
        for (i in pathMessageIds.lastIndex downTo 1) {
            val id = pathMessageIds[i]
            if (id == inheritedScope || (childCounts[pathMessageIds[i - 1]] ?: 0) > 1) return id
        }
        return pathMessageIds.first()
    }

    fun selectActiveCompaction(
        compactions: List<CompactionEntity>,
        conversationId: String?,
        pathMessageIds: List<String>,
    ): CompactionEntity? = selectCompactionRecord(compactions, conversationId, pathMessageIds)
        ?.takeIf { it.summary.isNotBlank() }

    /** A scoped empty record hides inherited summaries until this branch is compacted again. */
    fun selectCompactionRecord(
        compactions: List<CompactionEntity>,
        conversationId: String?,
        pathMessageIds: List<String>,
    ): CompactionEntity? {
        if (conversationId == null || compactions.isEmpty() || pathMessageIds.isEmpty()) return null
        val indexById = pathMessageIds.withIndex().associate { (idx, id) -> id to idx }
        return compactions
            .asSequence()
            .filter {
                it.conversationId == conversationId &&
                    (it.scopeMessageId?.let(indexById::containsKey) ?: it.summary.isNotBlank()) &&
                    it.throughMessageId in indexById
            }
            .maxWithOrNull(
                compareBy<CompactionEntity>(
                    { it.scopeMessageId?.let(indexById::getValue) ?: -1 },
                    { if (it.scopeMessageId != null) it.updatedAt else 0L },
                    { indexById.getValue(it.throughMessageId) },
                    { it.updatedAt },
                    { it.createdAt },
                ),
            )
    }
}
