package com.simplechat.app.ui.chat

import com.simplechat.app.chat.distinctLocalReferences
import com.simplechat.app.chat.localReferences
import com.simplechat.app.chat.memoryMutations
import com.simplechat.app.chat.referencedLocalSources
import com.simplechat.app.chat.referencesFromEvidence
import com.simplechat.app.chat.withoutLocalReceipts
import com.simplechat.app.memory.MemoryContext
import com.simplechat.app.net.LocalReference
import com.simplechat.app.net.MemoryMutation
import com.simplechat.app.net.ReplyBlock
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 两种协议共用本轮的引用与变更回执。并发工具可追加来源，流式发布时只读快照。 */
internal class ChatTurnReceipts(
    private val conversationId: String,
    prefix: List<ReplyBlock>,
    initialMutations: List<MemoryMutation>,
) {
    private val references = localReferences(prefix).toMutableList()
    private val mutations = (initialMutations + memoryMutations(prefix)).distinct().toMutableList()
    private val sources = ConcurrentHashMap.newKeySet<String>()
    val memorySources: Set<String> get() = sources
    val aliases = LocalRefAliases().apply { seed(references) }

    val hasMutations: Boolean get() = synchronized(this) { mutations.isNotEmpty() }
    val isEmpty: Boolean get() = synchronized(this) { references.isEmpty() && mutations.isEmpty() }

    @Synchronized
    fun recordMutation(mutation: MemoryMutation) {
        mutations += mutation
    }

    @Synchronized
    fun recordHistory(evidence: String) {
        references += referencesFromEvidence(evidence)
    }

    @Synchronized
    fun recordMemory(context: MemoryContext) {
        for (entry in context.entries) {
            references += LocalReference(
                kind = "memory",
                id = entry.id,
                title = entry.topic,
                preview = entry.content,
                conversationId = entry.sourceConversationId,
                sourceMessageId = entry.sourceMessageId,
                alias = context.aliases[entry.id].orEmpty(),
            )
            rememberSource(entry.sourceConversationId)
        }
    }

    private fun rememberSource(id: String) {
        if (id.isNotBlank() && id != conversationId) sources.add(id)
    }

    @Synchronized
    fun resolveMemoryAlias(token: String): String? = references.firstOrNull {
        it.kind == "memory" && it.alias.isNotBlank() && it.alias.equals(token, ignoreCase = true)
    }?.id

    fun recordMemoryResult(name: String, result: String): Boolean {
        val entries = parseMemoryReferences(name, result)
        if (entries.isEmpty()) return false
        synchronized(this) {
            for (entry in entries) {
                references.removeAll { it.kind == "memory" && it.id == entry.id }
                references += entry
                rememberSource(entry.conversationId)
            }
        }
        return true
    }

    fun withReferences(blocks: List<ReplyBlock>, citedOnlyFromText: String? = null): List<ReplyBlock> {
        val (all, changes) = synchronized(this) { references.distinctLocalReferences() to mutations.distinct() }
        val cited = if (citedOnlyFromText == null) all else referencedLocalSources(citedOnlyFromText, all)
        val content = withoutLocalReceipts(blocks)
        if (cited.isEmpty() && changes.isEmpty()) return content
        return content + ReplyBlock.Text("", localReferences = cited, memoryMutations = changes)
    }
}

private fun parseMemoryReferences(name: String, result: String): List<LocalReference> {
    val root = try {
        Json.parseToJsonElement(result) as? JsonObject ?: return emptyList()
    } catch (_: IllegalArgumentException) {
        return emptyList()
    }
    fun JsonObject.field(key: String): String = (get(key) as? JsonPrimitive)?.content.orEmpty()
    fun JsonObject.objects(key: String) = (get(key) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
    val entries = when {
        name == "read_memories" -> buildList {
            addAll(root.objects("entries"))
            addAll(root.objects("warehouse_entries"))
            root.objects("compressed_matches").forEach { addAll(it.objects("matched_raw_entries")) }
        }
        root.field("status") in setOf("saved", "updated", "existing", "restored", "already_active") ->
            listOf(root["entry"] as? JsonObject ?: root)
        else -> return emptyList()
    }
    return entries.mapNotNull { entry ->
        val id = entry.field("memory_id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
        LocalReference(
            kind = "memory",
            id = id,
            title = entry.field("topic"),
            preview = entry.field("content"),
            conversationId = entry.field("source_conversation_id"),
            sourceMessageId = entry.field("source_message_id"),
            alias = entry.field("ref_id"),
        )
    }
}
