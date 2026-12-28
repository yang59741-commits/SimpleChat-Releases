package com.simplechat.app.adventure

import java.util.UUID

private val markerId = Regex("[a-zA-Z0-9_-]+")

/** 与剧情标记解析器、按阶段绘制的进度树使用同一套 ID 和父子关系。允许省略中间阶段。 */
private fun List<AdventureNodeDef>.isPlayableGraph(): Boolean {
    if (count { it.kind == AdventureNodeKind.OPENING } != 1 || none { it.kind == AdventureNodeKind.ENDING }) return false
    if (count { it.kind == AdventureNodeKind.EXPLORE } > 1 || count { it.kind == AdventureNodeKind.CORE_EVENT } > 1) return false
    if (any { !markerId.matches(it.id) || it.title.isBlank() } || distinctBy { it.id.lowercase() }.size != size) return false
    val byId = associateBy { it.id }
    val parents = mutableSetOf<String>()
    for (node in this) {
        if (node.parentIds.isEmpty() != (node.kind == AdventureNodeKind.OPENING)) return false
        for (id in node.parentIds) {
            val parent = byId[id] ?: return false
            // 每一步均来自更早的阶段，因此不能成环，且所有节点均可回溯至唯一开端。
            if (parent.kind.ordinal >= node.kind.ordinal) return false
            parents += id
        }
    }
    return all { it.kind == AdventureNodeKind.ENDING || it.id in parents }
}

internal fun AdventureBlueprint.forCustomImport(): AdventureBlueprint? {
    if (title.isBlank() || background.isBlank()) return null
    val key = id.trim()
    val customId = if (!markerId.matches(key) || key.startsWith("builtin_") ||
        key == AdventureBlueprint.LEGACY_CLOUD_ID
    ) "custom_${UUID.randomUUID()}" else key
    return copy(
        id = customId, builtIn = false, coverArtId = null, customCoverFile = null,
    ).normalized().takeIf { it.nodes.isPlayableGraph() }
}

private fun AdventureBlueprint.contentKey() =
    copy(id = "", createdAt = 0, customCoverFile = null, coverArtId = null)

/** 同一个文件可能来自模板或另一台设备。内容不同的书不可共享进度，也不能占用归档中的 ID。 */
internal fun AdventureStoreState.mergeImportedStories(
    incoming: List<AdventureBlueprint>,
    archive: Boolean = false,
    fromBackup: Boolean = false,
): Pair<AdventureStoreState, List<AdventureBlueprint>> {
    val visible = customStories.associateByTo(linkedMapOf()) { it.id }
    val archived = archivedStories.toMutableMap()
    // 备份中两本不同 ID 的同文书可能各有存档，不能按正文合并它们的节点。
    val known = if (fromBackup) null else
        (customStories + archivedStories.values).associateByTo(mutableMapOf()) { it.contentKey() }
    val saved = incoming.mapNotNull { raw ->
        if (fromBackup && raw.builtIn) return@mapNotNull null
        val clean = raw.forCustomImport() ?: return@mapNotNull null
        val content = clean.contentKey()
        val reusable = if (fromBackup && raw.id.trim() != clean.id) {
            // 旧文件的非法 ID 会被重新分配，随后同一剧本各局仍应指向同一本书。
            (visible.values + archived.values).firstOrNull { it.contentKey() == content }
        } else known?.get(content)
        val story = reusable ?: run {
            var id = clean.id
            var suffix = 1
            while (true) {
                val existing = visible[id] ?: archived[id] ?: break
                if (existing.contentKey() == content) return@run existing
                id = "${clean.id}_import_${suffix++}"
            }
            clean.copy(id = id).also { known?.put(content, it) }
        }
        if (archive && story.id !in visible) {
            archived[story.id] = story
        } else {
            archived.remove(story.id)
            visible[story.id] = story
        }
        story
    }
    return copy(customStories = visible.values.toList(), archivedStories = archived) to saved
}
