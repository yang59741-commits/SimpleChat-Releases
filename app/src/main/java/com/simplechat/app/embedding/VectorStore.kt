package com.simplechat.app.embedding

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.PriorityQueue

internal data class VectorEntry(
    val itemKey: String,
    val kind: String,
    val conversationId: String,
    val refId: String,
    val createdAt: Long,
    val contentHash: String,
    val vector: ByteArray,
)

internal data class VectorHit(
    val itemKey: String,
    val kind: String,
    val conversationId: String,
    val refId: String,
    val createdAt: Long,
    val score: Float,
)

internal interface VectorStorage {
    fun storedHashes(signature: String): Map<String, String>
    fun count(signature: String): Int
    fun upsertBatch(signature: String, entries: List<VectorEntry>)
    fun deleteKeys(signature: String, itemKeys: Collection<String>)
    fun deleteOtherSignatures(keepSignature: String)
    fun deleteConversation(conversationId: String)
    fun clearConversations()
    fun clearAll()
    fun search(
        signature: String,
        queryVector: ByteArray,
        kinds: Set<String>,
        excludeConversationId: String = "",
        minScore: Float = 0.30f,
        since: Long? = null,
        until: Long? = null,
        limit: Int = 60,
        eligibleRefIds: Set<String>? = null,
    ): List<VectorHit>
    fun scoreConversationMessages(
        signature: String,
        conversationId: String,
        queryVector: ByteArray,
        minScore: Float = 0.28f,
        limit: Int = 3,
    ): List<VectorHit>
}

/**
 * 独立的可再生 SQLite 向量缓存库（`semantic_vectors.db`）。
 *
 * 与主聊天数据库 `simplechat.db` 物理隔离：不进入用户备份包，更换模型或维度时按 `signature` 自动隔离与清理。
 */
internal class SqliteVectorStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION),
    VectorStorage {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS embeddings (
                signature TEXT NOT NULL,
                itemKey TEXT NOT NULL,
                kind TEXT NOT NULL,
                conversationId TEXT NOT NULL,
                refId TEXT NOT NULL,
                createdAt INTEGER NOT NULL,
                contentHash TEXT NOT NULL,
                vector BLOB NOT NULL,
                PRIMARY KEY (signature, itemKey)
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_embeddings_sig_kind ON embeddings(signature, kind)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_embeddings_conv ON embeddings(conversationId)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS embeddings")
        onCreate(db)
    }

    override fun storedHashes(signature: String): Map<String, String> {
        if (signature.isBlank()) return emptyMap()
        val result = HashMap<String, String>()
        readableDatabase.rawQuery(
            "SELECT itemKey, contentHash FROM embeddings WHERE signature = ?",
            arrayOf(signature),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result[cursor.getString(0)] = cursor.getString(1)
            }
        }
        return result
    }

    override fun count(signature: String): Int {
        if (signature.isBlank()) return 0
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM embeddings WHERE signature = ?",
            arrayOf(signature),
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    override fun upsertBatch(signature: String, entries: List<VectorEntry>) {
        if (signature.isBlank() || entries.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.compileStatement(
                """
                INSERT OR REPLACE INTO embeddings(
                    signature, itemKey, kind, conversationId, refId, createdAt, contentHash, vector
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
            ).use { stmt ->
                for (e in entries) {
                    stmt.bindString(1, signature)
                    stmt.bindString(2, e.itemKey)
                    stmt.bindString(3, e.kind)
                    stmt.bindString(4, e.conversationId)
                    stmt.bindString(5, e.refId)
                    stmt.bindLong(6, e.createdAt)
                    stmt.bindString(7, e.contentHash)
                    stmt.bindBlob(8, e.vector)
                    stmt.executeInsert()
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override fun deleteKeys(signature: String, itemKeys: Collection<String>) {
        if (signature.isBlank() || itemKeys.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.compileStatement("DELETE FROM embeddings WHERE signature = ? AND itemKey = ?").use { stmt ->
                for (key in itemKeys) {
                    stmt.bindString(1, signature)
                    stmt.bindString(2, key)
                    stmt.executeUpdateDelete()
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override fun deleteOtherSignatures(keepSignature: String) {
        if (keepSignature.isBlank()) return
        writableDatabase.execSQL("DELETE FROM embeddings WHERE signature != ?", arrayOf(keepSignature))
    }

    override fun deleteConversation(conversationId: String) {
        if (conversationId.isBlank()) return
        writableDatabase.execSQL(
            "DELETE FROM embeddings WHERE conversationId = ? AND kind != ?",
            arrayOf(conversationId, KIND_MEMORY),
        )
    }

    override fun clearConversations() {
        writableDatabase.execSQL("DELETE FROM embeddings WHERE kind != ?", arrayOf(KIND_MEMORY))
    }

    override fun clearAll() {
        writableDatabase.execSQL("DELETE FROM embeddings")
    }

    override fun search(
        signature: String,
        queryVector: ByteArray,
        kinds: Set<String>,
        excludeConversationId: String,
        minScore: Float,
        since: Long?,
        until: Long?,
        limit: Int,
        eligibleRefIds: Set<String>?,
    ): List<VectorHit> {
        if (signature.isBlank() || kinds.isEmpty() || limit <= 0 || queryVector.size <= 4) return emptyList()
        val placeholders = kinds.joinToString(",") { "?" }
        val args = ArrayList<String>(1 + kinds.size).apply {
            add(signature)
            addAll(kinds)
        }
        val heap = PriorityQueue<VectorHit>(limit + 1, compareBy { it.score })
        readableDatabase.rawQuery(
            "SELECT itemKey, kind, conversationId, refId, createdAt, vector FROM embeddings WHERE signature = ? AND kind IN ($placeholders)",
            args.toTypedArray(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val refId = cursor.getString(3)
                if (eligibleRefIds != null && refId !in eligibleRefIds) continue
                val convId = cursor.getString(2)
                if (excludeConversationId.isNotEmpty() && convId == excludeConversationId) continue
                val kind = cursor.getString(1)
                val createdAt = cursor.getLong(4)
                if (kind == KIND_USER && ((since != null && createdAt < since) || (until != null && createdAt > until))) {
                    continue
                }
                val score = VectorQuantizer.cosine(queryVector, cursor.getBlob(5))
                if (score < minScore) continue
                if (heap.size < limit || score > heap.peek()!!.score) {
                    heap.offer(VectorHit(cursor.getString(0), kind, convId, refId, createdAt, score))
                    if (heap.size > limit) heap.poll()
                }
            }
        }
        return heap.sortedByDescending { it.score }
    }

    override fun scoreConversationMessages(
        signature: String,
        conversationId: String,
        queryVector: ByteArray,
        minScore: Float,
        limit: Int,
    ): List<VectorHit> {
        if (signature.isBlank() || conversationId.isBlank() || limit <= 0 || queryVector.size <= 4) return emptyList()
        val hits = ArrayList<VectorHit>()
        readableDatabase.rawQuery(
            "SELECT itemKey, refId, createdAt, vector FROM embeddings WHERE signature = ? AND conversationId = ? AND kind = ?",
            arrayOf(signature, conversationId, KIND_USER),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val score = VectorQuantizer.cosine(queryVector, cursor.getBlob(3))
                if (score >= minScore) {
                    hits += VectorHit(cursor.getString(0), KIND_USER, conversationId, cursor.getString(1), cursor.getLong(2), score)
                }
            }
        }
        return hits.sortedByDescending { it.score }.take(limit)
    }

    companion object {
        private const val DB_NAME = "semantic_vectors.db"
        private const val DB_VERSION = 1
        const val KIND_MEMORY = "mem"
        const val KIND_SUMMARY = "sum"
        const val KIND_USER = "usr"
    }
}

/** 纯内存实现，供单元测试零 Android 依赖验证索引、去重与混合召回。 */
internal class InMemoryVectorStore : VectorStorage {
    private val data = LinkedHashMap<String, LinkedHashMap<String, VectorEntry>>()

    @Synchronized
    override fun storedHashes(signature: String): Map<String, String> =
        data[signature]?.mapValues { it.value.contentHash } ?: emptyMap()

    @Synchronized
    override fun count(signature: String): Int = data[signature]?.size ?: 0

    @Synchronized
    override fun upsertBatch(signature: String, entries: List<VectorEntry>) {
        val bucket = data.getOrPut(signature) { LinkedHashMap() }
        entries.forEach { bucket[it.itemKey] = it }
    }

    @Synchronized
    override fun deleteKeys(signature: String, itemKeys: Collection<String>) {
        val bucket = data[signature] ?: return
        itemKeys.forEach { bucket.remove(it) }
    }

    @Synchronized
    override fun deleteOtherSignatures(keepSignature: String) {
        data.keys.retainAll(setOf(keepSignature))
    }

    @Synchronized
    override fun deleteConversation(conversationId: String) {
        data.values.forEach { bucket ->
            bucket.entries.removeIf {
                it.value.conversationId == conversationId && it.value.kind != SqliteVectorStore.KIND_MEMORY
            }
        }
    }

    @Synchronized
    override fun clearConversations() {
        data.values.forEach { bucket ->
            bucket.entries.removeIf { it.value.kind != SqliteVectorStore.KIND_MEMORY }
        }
    }

    @Synchronized
    override fun clearAll() {
        data.clear()
    }

    @Synchronized
    override fun search(
        signature: String,
        queryVector: ByteArray,
        kinds: Set<String>,
        excludeConversationId: String,
        minScore: Float,
        since: Long?,
        until: Long?,
        limit: Int,
        eligibleRefIds: Set<String>?,
    ): List<VectorHit> {
        val bucket = data[signature] ?: return emptyList()
        return bucket.values.asSequence()
            .filter { it.kind in kinds }
            .filter { eligibleRefIds == null || it.refId in eligibleRefIds }
            .filter { excludeConversationId.isEmpty() || it.conversationId != excludeConversationId }
            .filter {
                it.kind != SqliteVectorStore.KIND_USER ||
                    ((since == null || it.createdAt >= since) && (until == null || it.createdAt <= until))
            }
            .mapNotNull { entry ->
                val score = VectorQuantizer.cosine(queryVector, entry.vector)
                if (score >= minScore) {
                    VectorHit(entry.itemKey, entry.kind, entry.conversationId, entry.refId, entry.createdAt, score)
                } else null
            }
            .sortedByDescending { it.score }
            .take(limit)
            .toList()
    }

    @Synchronized
    override fun scoreConversationMessages(
        signature: String,
        conversationId: String,
        queryVector: ByteArray,
        minScore: Float,
        limit: Int,
    ): List<VectorHit> {
        val bucket = data[signature] ?: return emptyList()
        return bucket.values.asSequence()
            .filter { it.conversationId == conversationId && it.kind == SqliteVectorStore.KIND_USER }
            .mapNotNull { entry ->
                val score = VectorQuantizer.cosine(queryVector, entry.vector)
                if (score >= minScore) {
                    VectorHit(entry.itemKey, entry.kind, entry.conversationId, entry.refId, entry.createdAt, score)
                } else null
            }
            .sortedByDescending { it.score }
            .take(limit)
            .toList()
    }
}
