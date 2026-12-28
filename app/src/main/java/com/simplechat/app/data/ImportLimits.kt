package com.simplechat.app.data

import com.simplechat.app.R
import java.io.DataInputStream
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

internal object ImportLimits {
    private const val MIB = 1024 * 1024
    const val STORY = 4 * MIB
    const val MANIFEST = 8 * MIB
    const val SESSION = 24 * MIB
    const val BACKUP = 64 * MIB
    const val IMAGE = 64 * MIB
    const val MEDIA_TOTAL = 2048L * MIB
    const val INLINE_TOTAL = 32L * MIB
}

// One budget per sequential import. Count decompressed bytes even when a later write fails.
internal class ImportBudget(limit: Long = ImportLimits.MEDIA_TOTAL) {
    var remaining: Long = limit
        private set

    fun consume(bytes: Int) {
        if (bytes > remaining) {
            remaining = 0
            throw AppTextException(R.string.import_size_exceeded)
        }
        remaining -= bytes
    }
}

internal fun InputStream.limitedImport(limit: Int, budget: ImportBudget? = null): InputStream =
    object : InputStream() {
        private var remaining = limit

        private fun record(bytes: Int) {
            budget?.consume(bytes)
            remaining -= bytes
            if (remaining < 0) throw AppTextException(R.string.import_size_exceeded)
        }

        override fun read(): Int = this@limitedImport.read().also { if (it >= 0) record(1) }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            // Read one extra byte to distinguish exact-size input from silent truncation.
            val allowed = minOf(remaining.toLong(), budget?.remaining ?: Long.MAX_VALUE).coerceAtLeast(0)
            val count = this@limitedImport.read(buffer, offset, minOf(length.toLong(), allowed + 1).toInt())
            if (count > 0) record(count)
            return count
        }

        override fun close() = this@limitedImport.close()
    }

internal fun ZipFile.readImportBytes(entry: ZipEntry, limit: Int, budget: ImportBudget? = null): ByteArray {
    if (entry.size > limit || entry.size > (budget?.remaining ?: Long.MAX_VALUE)) {
        throw AppTextException(R.string.import_size_exceeded)
    }
    return getInputStream(entry).limitedImport(limit, budget).use { input ->
        if (entry.size < 0) return@use input.readBytes()
        val body = ByteArray(entry.size.toInt())
        DataInputStream(input).readFully(body)
        if (input.read() != -1) throw AppTextException(R.string.err_archive_damaged)
        body
    }
}
