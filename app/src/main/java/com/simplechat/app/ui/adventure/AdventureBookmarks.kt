package com.simplechat.app.ui.adventure

import com.simplechat.app.adventure.AdventureBookProgress
import com.simplechat.app.db.ConversationEntity

/** 旧的单个书签可能已被删除、结束或被导入顺序覆盖。继续和回顾各自以实际会话为准。 */
internal fun AdventureBookProgress.forShelf(
    rows: Map<String, ConversationEntity>,
    endings: Map<String, String>,
): AdventureBookProgress {
    val runs = conversationIds.mapNotNull(rows::get).filter { it.fictionalChat }
    val playing = runs.filter { it.adventureState == "active" }.maxByOrNull { it.updatedAt }
    val history = runs.filter { it.adventureState == "ended" || it.adventureState == "returned" }
        .maxWithOrNull(compareBy<ConversationEntity> { it.id in endings }.thenBy { it.adventureEndedAt ?: it.updatedAt })
    return copy(activeConversationId = playing?.id, latestConversationId = history?.id)
}
