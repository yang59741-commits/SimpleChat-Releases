package com.simplechat.app.memory

import android.content.SharedPreferences
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryWarehouseTest : MemoryWarehouseFixtures() {
    @Test
    fun `C10 encrypted warehouse round-trips cleanly and fails closed without overwriting corrupt disk state`() = runBlocking {
        val file = File(tempDir, "memory/warehouse.enc")
        var allowDecrypt = true
        val store = MemoryWarehouseStore(
            file = file,
            encrypt = { plain -> MAGIC_HEADER + plain.map { (it.toInt() xor 0x5A).toByte() }.toByteArray() },
            decrypt = { cipher ->
                if (!allowDecrypt || cipher.size <= MAGIC_HEADER.size) null
                else if (!cipher.copyOfRange(0, MAGIC_HEADER.size).contentEquals(MAGIC_HEADER)) null
                else cipher.copyOfRange(MAGIC_HEADER.size, cipher.size).map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
            },
            nowMs = { baseNowMs },
        )

        val cold = WarehouseEntry(
            entry = MemoryEntry(id = "w1", topic = "摄影", content = "喜欢胶片质感人像", category = "preference", updatedAt = oldEnoughMs),
            archivedAt = baseNowMs,
            archivedAtTurn = 25L,
            reason = WarehouseReason.STALE_UNREFERENCED,
        )
        store.enqueue(listOf(cold))
        assertTrue(file.isFile)
        // Raw bytes on disk must be encrypted (never contain plaintext).
        assertFalse(file.readBytes().toString(Charsets.UTF_8).contains("胶片质感"))

        // Reopen with a fresh store instance -> exact round-trip.
        val reopened = MemoryWarehouseStore(
            file = file,
            encrypt = { plain -> MAGIC_HEADER + plain.map { (it.toInt() xor 0x5A).toByte() }.toByteArray() },
            decrypt = { cipher ->
                if (!allowDecrypt || cipher.size <= MAGIC_HEADER.size) null
                else cipher.copyOfRange(MAGIC_HEADER.size, cipher.size).map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
            },
            nowMs = { baseNowMs },
        )
        val loaded = reopened.flow.first()
        assertEquals(listOf(cold), loaded.pending)

        // Simulate Keystore temporarily unavailable on cold read -> fail closed, file untouched.
        val savedCipher = file.readBytes()
        allowDecrypt = false
        val coldStore = MemoryWarehouseStore(
            file = file,
            encrypt = { plain -> MAGIC_HEADER + plain.map { (it.toInt() xor 0x5A).toByte() }.toByteArray() },
            decrypt = { cipher ->
                if (!allowDecrypt || cipher.size <= MAGIC_HEADER.size) null
                else if (!cipher.copyOfRange(0, MAGIC_HEADER.size).contentEquals(MAGIC_HEADER)) null
                else cipher.copyOfRange(MAGIC_HEADER.size, cipher.size).map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
            },
            nowMs = { baseNowMs },
        )
        val decryptErr = assertThrows(AppTextException::class.java) {
            runBlocking { coldStore.restore<Unit> { error("must fail before running plan") } }
        }
        assertEquals(R.string.err_memory_decrypt_failed, decryptErr.text.resId)
        assertTrue(file.readBytes().contentEquals(savedCipher))

        // Corrupt ciphertext on disk also invalidates warm cache and fails closed without overwriting.
        allowDecrypt = true
        val corruptBytes = byteArrayOf(0x00, 0x01, 0x02, 0x03)
        file.writeBytes(corruptBytes)
        val corruptErr = assertThrows(AppTextException::class.java) {
            runBlocking { reopened.restore<Unit> { error("must fail before running plan") } }
        }
        assertEquals(R.string.err_memory_decrypt_failed, corruptErr.text.resId)
        assertTrue(file.readBytes().contentEquals(corruptBytes))

        // Corrupt JSON payload inside valid encryption -> fail closed with err_memory_read_failed.
        file.writeBytes(MAGIC_HEADER + "not-json".toByteArray(Charsets.UTF_8).map { (it.toInt() xor 0x5A).toByte() }.toByteArray())
        val readErr = assertThrows(AppTextException::class.java) {
            runBlocking { reopened.read() }
        }
        assertEquals(R.string.err_memory_read_failed, readErr.text.resId)
    }

    @Test
    fun `C6 crash recovery deduplicates Active wins across pending entries and briefs`() = runBlocking {
        val fixture = StoreFixture(tempDir, nowMs = { baseNowMs })
        val dupA = MemoryEntry(id = "dup-a", topic = "咖啡", content = "喜欢美式", category = "preference")
        val siblingB = MemoryEntry(id = "sib-b", topic = "茶饮", content = "也喜欢乌龙茶", category = "preference")
        val dupEntry = MemoryEntry(id = "dup-c", topic = "运动", content = "每周游泳", category = "preference")

        // Simulate post-crash state where dup-a and dup-c exist in BOTH Active and Warehouse.
        fixture.memoryStore.restore { MemoryState(entries = listOf(dupA, dupEntry)) to Unit }
        fixture.warehouseStore.restore {
            MemoryWarehouseState(
                entries = listOf(WarehouseEntry(dupEntry, archivedAt = baseNowMs, reason = WarehouseReason.CAPACITY_EVICTED)),
                pending = listOf(
                    WarehouseEntry(dupA, archivedAt = baseNowMs),
                    WarehouseEntry(siblingB, archivedAt = baseNowMs, reason = WarehouseReason.MANUAL_ARCHIVED),
                ),
            ) to Unit
        }

        val deduped = fixture.memoryStore.readWarehouse()
        assertTrue(deduped.entries.isEmpty())
        assertEquals(listOf("sib-b"), deduped.pending.map { it.entry.id })
        assertEquals(WarehouseReason.MANUAL_ARCHIVED, deduped.pending.single().reason)
    }

    @Test
    fun expiredBriefsAndPendingRecordsCannotReturnAfterSevenDays() = runBlocking {
        var now = baseNowMs
        val fixture = StoreFixture(tempDir) { now }
        val briefs = coldEntries(4).map { it.copy(archivedAt = now) }
        fixture.seedBriefs(briefs.take(2))
        fixture.warehouseStore.enqueue(briefs.drop(2))
        now = briefs.first().restoreUntilMs - 1L
        for (i in listOf(0, 2)) {
            assertEquals("promoted", fixture.engine.promoteFromWarehouse(briefs[i].entry.id).status)
        }
        now++
        for (i in listOf(1, 3)) {
            assertEquals("expired", fixture.engine.promoteFromWarehouse(briefs[i].entry.id).status)
        }
        val remaining = fixture.warehouseStore.read()
        assertEquals(listOf(briefs[1]), remaining.entries)
        assertEquals(listOf(briefs[3]), remaining.pending)
        assertEquals(setOf("cold-0", "cold-2"), fixture.memoryStore.read().entries.map { it.id }.toSet())
    }

    @Test
    fun editingAndDeletingASummaryDoesNotRecreateSourceRecords() = runBlocking {
        val fixture = StoreFixture(tempDir) { baseNowMs }
        val summary = CompressedCluster(
            id = "food", topic = "日料偏好", category = "preference",
            summary = "偏好拉面与抹茶", keywords = listOf("日料", "拉面"), compressedAt = baseNowMs,
        )
        fixture.warehouseStore.restore { it.copy(clusters = listOf(summary)) to Unit }
        assertTrue(fixture.warehouseStore.editClusterSummary("food", "日本料理偏好", "喜欢寿喜烧和抹茶"))
        val edited = fixture.warehouseStore.read().clusters.single()
        assertEquals("日本料理偏好", edited.topic)
        assertEquals("喜欢寿喜烧和抹茶", edited.summary)
        assertTrue(edited.keywords.isEmpty())
        assertTrue(fixture.warehouseStore.deleteCluster("food"))
        assertEquals(0, fixture.warehouseStore.read().totalEntryCount)
        assertTrue(fixture.memoryStore.read().entries.isEmpty())
    }

    @Test
    fun `C11 legacy JSON without tier fields deserializes with safe defaults and warehouse state round-trips`() {
        val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
        val legacyEntry = json.decodeFromString<MemoryEntry>("""{"id":"old-1","content":"喜欢喝茶","updatedAt":100}""")
        assertEquals(0, legacyEntry.referenceCount)
        assertEquals(0L, legacyEntry.lastReferencedTurn)
        assertEquals(0.0, legacyEntry.decayScore, 1e-9)
        assertEquals(0L, legacyEntry.promotedAtTurn)

        val legacyState = json.decodeFromString<MemoryState>("""{"enabled":true,"entries":[{"id":"old-1","content":"喜欢喝茶"}]}""")
        assertEquals(0L, legacyState.globalTurnCounter)

        val warehouse = MemoryWarehouseState(
            entries = listOf(WarehouseEntry(legacyEntry, archivedAt = baseNowMs, archivedAtTurn = 12L, reason = WarehouseReason.MANUAL_ARCHIVED)),
            clusters = listOf(
                CompressedCluster(
                    id = "cl-1",
                    topic = "饮品",
                    category = "preference",
                    summary = "喝茶习惯",
                    keywords = listOf("茶"),
                    compressedAt = baseNowMs,
                ),
            ),
            pending = listOf(WarehouseEntry(legacyEntry.copy(id = "pending"), archivedAt = baseNowMs)),
            lastCompressionFailedAt = 1234L,
        )
        val decoded = json.decodeFromString<MemoryWarehouseState>(json.encodeToString(warehouse))
        assertEquals(warehouse, decoded)
    }

    @Test
    fun `clear removes active and archived memories including pending items and summaries`() = runBlocking {
        val fixture = StoreFixture(tempDir) { baseNowMs }
        val active = MemoryEntry(id = "hot", content = "Active item")
        fixture.seedRawState(MemoryState(entries = listOf(active), undoOperations = mapOf("hot" to "saved")))
        fixture.seedBriefs(coldEntries())
        fixture.warehouseStore.enqueue(listOf(WarehouseEntry(MemoryEntry(id = "next", content = "待提炼"), baseNowMs)))
        val result = fixture.engine.compressWarehouseWith(manual = false) { _, prompt -> grouping(prompt) }
        assertEquals("compressed", result.status)
        val grouped = fixture.warehouseStore.read()
        assertTrue(grouped.entries.isNotEmpty())
        assertTrue(grouped.clusters.isNotEmpty())
        assertEquals("next", grouped.pending.single().entry.id)

        fixture.memoryStore.clear()
        val state = fixture.memoryStore.read()
        assertTrue(state.entries.isEmpty())
        assertTrue(state.undoOperations.isEmpty())
        assertEquals(MemoryWarehouseState(), fixture.warehouseStore.read())
    }

    internal class StoreFixture(
        dir: File,
        nowMs: () -> Long,
    ) {
        private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
        var rawPrefs: String? = null

        private val prefs = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getString" -> rawPrefs ?: args!![1]
                "edit" -> editor()
                "registerOnSharedPreferenceChangeListener", "unregisterOnSharedPreferenceChangeListener" -> null
                else -> error("Unexpected preferences op ${method.name}")
            }
        } as SharedPreferences

        val warehouseStore = MemoryWarehouseStore(
            file = File(dir, "memory/warehouse.enc"),
            encrypt = { plain -> MAGIC_HEADER + plain },
            decrypt = { cipher ->
                if (cipher.size <= MAGIC_HEADER.size) null else cipher.copyOfRange(MAGIC_HEADER.size, cipher.size)
            },
            nowMs = nowMs,
        )

        val memoryStore = MemoryStore(
            prefs = prefs,
            encrypt = { plain -> "enc:$plain" },
            decrypt = { raw -> raw.removePrefix("enc:").takeIf { raw.startsWith("enc:") }.orEmpty() },
            warehouseStore = warehouseStore,
            nowMs = nowMs,
        )

        val engine = MemoryEngine(memoryStore = memoryStore, nowMs = nowMs)

        fun seedRawState(state: MemoryState) {
            rawPrefs = "enc:" + json.encodeToString(state)
        }

        suspend fun seedBriefs(entries: List<WarehouseEntry>) {
            warehouseStore.restore { state -> state.copy(entries = entries) to Unit }
        }

        private fun editor(): SharedPreferences.Editor {
            var pending: String? = null
            return Proxy.newProxyInstance(
                SharedPreferences.Editor::class.java.classLoader,
                arrayOf(SharedPreferences.Editor::class.java),
            ) { editor, method, args ->
                when (method.name) {
                    "putString" -> {
                        pending = args!![1] as String?
                        editor
                    }
                    "commit" -> {
                        rawPrefs = pending
                        true
                    }
                    else -> error("Unexpected editor op ${method.name}")
                }
            } as SharedPreferences.Editor
        }
    }

    companion object {
        private val MAGIC_HEADER = byteArrayOf(0x53, 0x43, 0x57, 0x31)
    }
}
