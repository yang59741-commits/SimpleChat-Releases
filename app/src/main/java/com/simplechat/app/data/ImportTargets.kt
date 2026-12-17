package com.simplechat.app.data

import com.simplechat.app.R
import com.simplechat.app.db.LinkedConversationRow

internal data class ImportDecision(
    val replaceId: String? = null,
    val copyTitle: String? = null,
    val preservedTitleConflict: Boolean = false,
)

/** 覆盖只能消费导入前的会话。按创建时间和 ID 依次匹配，同批刚写入的同名会话不会成为候选。 */
internal class ImportTargets(
    candidates: List<LinkedConversationRow> = emptyList(),
    titles: List<String> = emptyList(),
) {
    private val byTitle = candidates.groupBy({ it.title }, { it.id })
    private val available = candidates.mapTo(HashSet()) { it.id }
    private val taken = titles.toMutableSet()
    val takenTitles: Set<String> get() = taken

    private val removed = mutableListOf<String>()
    private val added = mutableListOf<String>()

    /** null 表示跳过。正式写入查当前事务，预览用内存里的会话快照模拟同一选择。 */
    suspend fun decide(
        mode: ImportMode,
        id: String,
        title: String,
        exists: Boolean,
        titleOf: suspend (String) -> String?,
    ): ImportDecision? = when (mode) {
        ImportMode.MERGE -> if (exists) null else ImportDecision()
        ImportMode.REPLACE_SAME -> if (exists && !canReplace(id)) null else {
            val other = otherWithTitle(title, id)?.takeIf { titleOf(it) == title }
            ImportDecision(
                replaceId = if (exists) id else other,
                preservedTitleConflict = exists && other != null,
            )
        }
        ImportMode.RENAME -> if (!exists && title !in taken) ImportDecision() else {
            ImportDecision(copyTitle = uniqueCopyTitle(
                title = title,
                taken = taken,
                suffix = Res.get(R.string.conversation_fork_suffix),
                suffixN = { n -> Res.get(R.string.conversation_fork_suffix_n, n) },
            ))
        }
    }

    fun canReplace(id: String): Boolean = id in available

    fun otherWithTitle(title: String, exceptId: String): String? =
        byTitle[title]?.firstOrNull { it != exceptId && it in available }

    fun reserveReplacement(id: String) {
        if (available.remove(id)) removed += id
    }

    fun reserveTitle(title: String) {
        if (taken.add(title)) added += title
    }

    /** Room 回滚不改变内存，逐条重试前需撤销本批对 ID 和标题的占用。 */
    suspend fun <T> batch(write: suspend () -> T): T {
        try {
            return write()
        } catch (failure: Throwable) {
            available.addAll(removed)
            added.forEach(taken::remove)
            throw failure
        } finally {
            removed.clear()
            added.clear()
        }
    }
}
