package com.simplechat.app.data

import com.simplechat.app.R
import com.simplechat.app.data.archive.ChatArchive
import com.simplechat.app.data.import.ExternalBackup
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportLimitsTest {
    @Test
    fun scriptLimitCountsUtf8BytesAndClosesOversizeSource() {
        val text = "剧本".encodeToByteArray()
        assertEquals("剧本", text.inputStream().limitedImport(text.size).bufferedReader().use { it.readText() })
        var closed = false
        val input = object : ByteArrayInputStream(text) {
            override fun close() {
                closed = true
                super.close()
            }
        }
        val failure = assertThrows(AppTextException::class.java) {
            input.limitedImport(text.size - 1).bufferedReader().use { it.readText() }
        }
        assertEquals(R.string.import_size_exceeded, failure.text.resId)
        assertTrue(closed)
    }

    @Test
    fun mediaEntriesShareActualByteCountAcrossReadMethods() {
        val budget = ImportBudget(5)
        ByteArray(3).inputStream().limitedImport(3, budget).use {
            assertEquals(0, it.read())
            assertEquals(2, it.readBytes().size)
        }
        val output = ByteArrayOutputStream()
        assertThrows(AppTextException::class.java) {
            ByteArray(3).inputStream().limitedImport(3, budget).use { it.copyTo(output) }
        }
        assertTrue(output.size() <= 2)
        assertEquals(0L, budget.remaining)
    }

    @Test
    fun oversizedStreamingManifestCannotFallBackToLegacyBackup() {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry(ChatArchive.MANIFEST))
            zip.write("""{"format":"simplechat-archive","version":2}""".encodeToByteArray())
            val padding = ByteArray(8192) { 32 }
            repeat(128) { zip.write(padding) }
            zip.closeEntry()
            zip.putNextEntry(ZipEntry(ChatArchive.BACKUP))
            zip.write("""{"exportedAt":1}""".encodeToByteArray())
            zip.closeEntry()
        }
        val failure = assertThrows(AppTextException::class.java) { ExternalBackup.parse(output.toByteArray()) }
        assertEquals(R.string.import_size_exceeded, failure.text.resId)
    }
}
