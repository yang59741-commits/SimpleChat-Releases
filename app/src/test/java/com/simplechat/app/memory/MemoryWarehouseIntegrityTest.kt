package com.simplechat.app.memory

import java.io.File
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MemoryWarehouseIntegrityTest {
    @get:Rule val folder = TemporaryFolder()

    private val file get() = File(folder.root, "test.enc")
    private val key = KeyGenerator.getInstance("AES").generateKey()

    private fun encrypt(plain: ByteArray): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run {
        init(Cipher.ENCRYPT_MODE, key)
        iv + doFinal(plain)
    }

    private fun decrypt(bytes: ByteArray): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run {
        init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
        doFinal(bytes, 12, bytes.size - 12)
    }

    private fun store() = MemoryWarehouseStore(file, ::encrypt, ::decrypt)

    private fun entry(id: String) = WarehouseEntry(
        MemoryEntry(id = id, content = "Preference $id", topic = id, category = "preference"),
        archivedAt = 100L,
    )

    private val batch = listOf(entry("lemonplanet"), entry("cocoa"), entry("cherry"))
    private val group = CompressedCluster(
        id = "flavors", topic = "Dessert", category = "preference",
        summary = "Likes fruity chocolate", keywords = listOf("cocoa", "cherry"), compressedAt = 200L,
    )
    private val plan = MemoryWarehouseCompression.Plan(
        listOf(group), MemoryWarehouseCompression.sources(MemoryWarehouseState(entries = batch)), null,
    )

    private fun assertNoSnapshots() {
        val plain = decrypt(file.readBytes()).decodeToString()
        for (field in listOf("rawSnapshots", "snapshotReasons", "compressionUndo")) {
            assertFalse("unexpected legacy data: $field", field in plain)
        }
    }

    @Test fun compressionKeepsOnlySearchableSummaryAndKeywords() = runBlocking {
        val ws = store()
        ws.restore { MemoryWarehouseState(entries = batch) to Unit }
        assertTrue(ws.applyCompressionPlan(plan))
        val after = store().read()
        assertTrue(after.entries.isEmpty())
        assertTrue(after.pending.isEmpty())
        assertEquals(listOf(group), after.clusters)
        assertNoSnapshots()
        assertFalse(decrypt(file.readBytes()).decodeToString().contains("lemonplanet"))
        assertTrue(MemoryWarehouseSearch.search(after, "lemonplanet").compressedMatches.isEmpty())
        assertTrue(MemoryWarehouseSearch.search(after, "cocoa").compressedMatches.isNotEmpty())
        assertTrue(ws.deleteCluster(group.id))
        assertTrue(store().read().clusters.isEmpty())
        assertTrue(store().read().entries.isEmpty())
    }

    @Test fun legacyWarehouseKeepsOriginalsAsSeparateEntriesAndRewritesOnce() = runBlocking {
        val v1 = """
            {
              "schemaVersion":1,
              "entries":[{"entry":{"id":"raw","content":"待提炼旧条目","updatedAt":10},"archivedAt":100}],
              "clusters":[{
                "id":"flavors","topic":"Dessert","category":"preference","summary":"Likes fruity chocolate",
                "keywords":["cocoa","cherry"],"compressedAt":200,
                "rawSnapshots":[{"id":"s1","content":"lemonplanet"},{"id":"s2","content":"old detail"}],
                "snapshotReasons":{"s1":"capacity_evicted","s2":"manual_archived"}
              }],
              "compressionUndo":{"createdAt":200,"createdClusterIds":["flavors"],
                "replacedEntries":[{"entry":{"id":"s1","content":"lemonplanet"},"archivedAt":90}]}
            }
        """.trimIndent()
        val legacy = encrypt(v1.encodeToByteArray())
        file.writeBytes(legacy)
        val migrated = store().read()
        assertEquals(2, migrated.schemaVersion)
        assertEquals(listOf("lemonplanet", "old detail"), migrated.entries.map { it.entry.content })
        assertEquals(listOf("capacity_evicted", "manual_archived"), migrated.entries.map { it.reason })
        assertTrue(migrated.entries.all { it.archivedAt == group.compressedAt })
        assertEquals("待提炼旧条目", migrated.pending.single().entry.content)
        assertEquals(listOf(group), migrated.clusters)
        val upgraded = file.readBytes()
        assertFalse(legacy.contentEquals(upgraded))
        assertFalse(upgraded.decodeToString().contains("待提炼旧条目"))
        assertNoSnapshots()
        assertEquals(migrated, store().read())
        assertTrue(upgraded.contentEquals(file.readBytes()))
    }

    @Test fun missingLegacyVersionPreservesEachOriginalOnceAndPrefersStandaloneEntries() = runBlocking {
        val legacy = """
            {"entries":[{"entry":{"id":"a","content":"current"},"archivedAt":1}],
             "clusters":[{"id":"c","topic":"Topic","category":"daily","summary":"Summary","compressedAt":2,
                "rawSnapshots":[{"id":"a","content":"old"},{"id":"b","content":"kept"}]}]}
        """.trimIndent()
        file.writeBytes(encrypt(legacy.encodeToByteArray()))
        val migrated = store().read()
        assertEquals("current", migrated.pending.single().entry.content)
        assertEquals("kept", migrated.entries.single().entry.content)
        assertEquals("Summary", migrated.clusters.single().summary)
        assertNoSnapshots()
        assertEquals(migrated, store().read())
    }

    @Test fun activeIdsSuppressBothPendingAndDistilledDuplicatesOnly() = runBlocking {
        val ws = store()
        val waiting = entry("waiting")
        val pending = entry("pending")
        ws.restore { MemoryWarehouseState(entries = batch, clusters = listOf(group), pending = listOf(waiting, pending)) to Unit }
        val ids = setOf("lemonplanet", "waiting")
        val view = ws.readDeduplicated(ids)
        assertEquals(batch.drop(1), view.entries)
        assertEquals(listOf(pending), view.pending)
        assertEquals(listOf(group), view.clusters)
        assertEquals(batch, store().read().entries)
        assertTrue(ws.pruneActiveDuplicates(ids))
        assertFalse(ws.commitBriefs(listOf(waiting), listOf(waiting)))
        assertEquals(view, store().read())
    }

    @Test fun insertingAndCompressingBeyondLegacyLimitsPreservesUnrelatedData() = runBlocking {
        val ws = store()
        val existing = List(401) { entry("existing-$it") }
        val groups = List(200) { group.copy(id = "old-$it", summary = "Earlier summary $it") }
        ws.restore { MemoryWarehouseState(clusters = groups) to Unit }
        val pending = entry("untouched")
        val incoming = existing + batch
        ws.enqueue(incoming + pending)
        assertTrue(ws.commitBriefs(incoming, incoming))
        assertEquals(incoming, store().read().entries)
        assertTrue(ws.applyCompressionPlan(plan))
        val after = store().read()
        assertEquals(existing, after.entries)
        assertEquals(groups + group, after.clusters)
        assertEquals(listOf(pending), after.pending)
        assertTrue(ws.deleteEntry(existing.first().entry.id))
        assertEquals(existing.drop(1), store().read().entries)
        assertEquals(after.clusters, store().read().clusters)
    }

    @Test fun lateCompressionReplyCannotOverwriteAnEdit() = runBlocking {
        val ws = store()
        ws.restore { MemoryWarehouseState(entries = batch) to Unit }
        val revised = "New preference"
        assertTrue(ws.updateEntry(batch.first().entry.copy(content = revised)))
        assertFalse(ws.applyCompressionPlan(plan))
        val after = store().read()
        assertEquals(revised, after.entries.first().entry.content)
        assertEquals(batch.drop(1), after.entries.drop(1))
        assertTrue(after.clusters.isEmpty())
    }

    @Test fun lateRecompressionReplyCannotOverwriteAnEditedSummary() = runBlocking {
        val ws = store()
        val initial = MemoryWarehouseState(entries = batch, clusters = listOf(group))
        ws.restore { initial to Unit }
        val merge = MemoryWarehouseCompression.Plan(
            listOf(group.copy(id = "merged")), MemoryWarehouseCompression.sources(initial), null,
        )
        assertTrue(ws.editClusterSummary(group.id, "Drinks", "Likes tea"))
        assertFalse(ws.applyCompressionPlan(merge))
        val after = store().read()
        assertEquals(batch, after.entries)
        assertEquals("Likes tea", after.clusters.single().summary)
        assertTrue(after.clusters.single().keywords.isEmpty())
    }
}
