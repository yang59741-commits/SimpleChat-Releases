package com.simplechat.app.data

import com.simplechat.app.R
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OriginalFileImportTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun spaceErrorsAreRecognizedEvenWhenWrappedButOtherReadFailuresAreNot() {
        assertTrue(IOException("write failed", IOException("ENOSPC (No space left on device)")).isStorageFull())
        assertTrue(IOException("EDQUOT").isStorageFull())
        assertFalse(IOException("EACCES").isStorageFull())
    }

    private fun readOriginal(
        name: String,
        mime: String,
        size: Long,
        selected: List<Attachment>,
        open: () -> InputStream?,
    ) = runBlocking { OriginalFileImport.readOriginal(temporary.root, name, mime, size, selected, open = open) }

    private fun storedFile(item: Attachment): File {
        assertEquals("", item.data)
        val path = checkNotNull(item.path)
        assertTrue(path.startsWith(OriginalDraftFiles.PREFIX))
        return File(temporary.root, path.removePrefix(OriginalDraftFiles.PREFIX))
    }

    private fun importSample(name: String, header: String, type: String = "application/octet-stream"): Attachment {
        val bytes = header.toByteArray(Charsets.ISO_8859_1) + ByteArray(320) { it.toByte() }
        val item = readOriginal(name, type, 0, emptyList()) { bytes.inputStream() }
        assertEquals(Attachment.Kind.ORIGINAL, item.kind)
        assertEquals(bytes.size, item.byteCount)
        assertArrayEquals(bytes, storedFile(item).readBytes())
        return item
    }

    @Test fun storedOriginalsKeepCanonicalExtensionsAndPassFileAndInlineValidation() {
        val cases = listOf(
            Triple("clip.WAV", "RIFF....WAVE", "audio/wav"),
            Triple("clip.mp3", "ID3", "audio/mpeg"),
            Triple("clip.mp3", "\u00ff\u00fb", "audio/mpeg"),
            Triple("clip.m4a", "....ftypM4A ", "audio/mp4"),
            Triple("clip.aac", "\u00ff\u00f1", "audio/aac"),
            Triple("clip.ogg", "OggS", "audio/ogg"),
            Triple("clip.flac", "fLaC", "audio/flac"),
            Triple("film.mp4", "....ftypisom", "video/mp4"),
            Triple("film.webm", "\u001aE\u00df\u00a3....webm", "video/webm"),
            Triple("film.mov", "....ftypqt  ", "video/quicktime"),
            Triple("report.PDF", "%PDF-1.7\n", "application/pdf"),
        )
        for ((name, header, mime) in cases) {
            val bytes = header.toByteArray(Charsets.ISO_8859_1) + ByteArray(320) { it.toByte() }
            val file = temporary.newFile().apply { writeBytes(bytes) }
            assertTrue(OriginalFileImport.supportedMime(mime))
            assertEquals(name.substringAfterLast('.').lowercase(), OriginalFileImport.extensionForMime(mime))
            assertTrue(OriginalFileImport.matchesHeader(bytes, mime))
            assertTrue(OriginalFileImport.matchesHeader(file, mime))
            assertArrayEquals(bytes, file.readBytes())
        }
        assertFalse(OriginalFileImport.supportedMime("audio/x-wav"))
        assertFalse(OriginalFileImport.supportedMime("video/avi"))
        assertFalse(OriginalFileImport.matchesHeader("%PDF-1.7".toByteArray(), "audio/mpeg"))
        assertFalse(OriginalFileImport.matchesHeader("....ftypavif".toByteArray(), "video/mp4"))
    }

    @Test fun webmMarkerAtLastSupportedOffsetFitsTheHeaderSample() {
        val signature = "\u001aE\u00df\u00a3"
        val file = temporary.newFile()
        file.writeBytes((signature.padEnd(256, '.') + "webm").toByteArray(Charsets.ISO_8859_1))
        assertTrue(OriginalFileImport.matchesHeader(file, "video/webm"))
    }

    @Test fun pdfPreservesEveryByteWithGenericOrNormalizedProviderType() {
        val named = importSample("report.PDF", "%PDF-1.7\n")
        assertEquals("report.PDF", named.name)
        assertEquals("application/pdf", named.mime)
        val unnamed = importSample("folder/report", "%PDF-1.7\n", " Application/PDF; version=1.7")
        assertEquals("report", unnamed.name)
        assertEquals("application/pdf", unnamed.mime)
    }

    @Test fun incompatibleOrConflictingTypesAreRejectedBeforePolicyOrOpening() {
        val target = File(temporary.root, "unused")
        for ((name, type) in listOf(
            "clip.mp3" to "audio/mpeg", "movie.mp4" to "application/octet-stream",
            "recording" to "audio/x-wav", "clip.mp4" to "audio/mp4",
            "movie.mp4" to "application/pdf", "fake.pdf" to "audio/mpeg",
            "fake.pdf" to "video/mp4", "unknown" to "",
        )) {
            val rejected = assertThrows(AppTextException::class.java) {
                runBlocking {
                    OriginalFileImport.readOriginal(
                        target, name, type, -1, emptyList(),
                        mimeProblem = { error("must reject before model policy") },
                    ) { error("must not open") }
                }
            }
            assertEquals(R.string.chat_original_unsupported, rejected.text.resId)
            assertFalse(target.exists())
        }
    }

    @Test fun mismatchedOrEmptyContentCannotBecomeAPdfAttachment() {
        for (header in listOf("ID3clip", "....ftypisom", "")) {
            val error = assertThrows(AppTextException::class.java) {
                readOriginal("fake.pdf", "application/pdf", 0, emptyList()) { header.byteInputStream() }
            }
            assertEquals(R.string.chat_original_unreadable, error.text.resId)
            assertTrue(temporary.root.listFiles()!!.isEmpty())
        }
    }

    private val alreadySelected = listOf(
        Attachment(Attachment.Kind.IMAGE, "image.png", data = "", byteCount = 80),
        Attachment(Attachment.Kind.ORIGINAL, "first.mp3", data = "", byteCount = OriginalFileImport.MAX_BYTES - 8),
    )

    @Test fun modelPolicyCanRejectPdfBeforeOpeningOrAllocatingStorage() {
        val target = File(temporary.root, "unused")
        val rejected = assertThrows(AppTextException::class.java) {
            runBlocking {
                OriginalFileImport.readOriginal(
                    target, "report.pdf", "application/octet-stream", -1, emptyList(),
                    mimeProblem = { mime ->
                        assertEquals("application/pdf", mime)
                        R.string.chat_original_deepseek_pdf
                    },
                ) { error("PDF must not open") }
            }
        }
        assertEquals(R.string.chat_original_deepseek_pdf, rejected.text.resId)
        assertFalse(target.exists())
    }

    @Test fun declaredOversizeIsRejectedBeforeOpeningAndExactLimitIsAllowed() {
        val error = assertThrows(AppTextException::class.java) {
            readOriginal("next.pdf", "", 9, alreadySelected) { error("must not open") }
        }
        assertEquals(R.string.chat_original_too_large, error.text.resId)
        val exact = readOriginal("next.pdf", "", -1, alreadySelected) {
            "%PDF-1.7".byteInputStream()
        }
        assertEquals(8, exact.byteCount)
    }

    @Test fun unknownOrUnderstatedSizesNeverProduceTruncatedOriginals() {
        for (size in listOf(-1L, 0L, 4L)) {
            val input = "%PDF-1.7-and-many-more-bytes".byteInputStream()
            val originalSize = input.available()
            val error = assertThrows(AppTextException::class.java) {
                readOriginal("next.pdf", "", size, alreadySelected) { input }
            }
            assertEquals(R.string.chat_original_too_large, error.text.resId)
            assertEquals(9, originalSize - input.available())
            assertTrue(temporary.root.listFiles()!!.isEmpty())
        }
    }

    @Test fun largeOriginalWithShortReadsIsStoredWithoutInlining() {
        val size = 17 * 1024 * 1024 + 7
        val input = object : InputStream() {
            var offset = 0
            override fun read(): Int = error("expected a bounded bulk read")
            override fun read(buffer: ByteArray, start: Int, length: Int): Int {
                assertTrue(length <= 64 * 1024)
                if (offset == size) return -1
                val count = minOf(if (offset < 5) 1 else 4093, length, size - offset)
                if (offset < 5) buffer[start] = "%PDF-"[offset].code.toByte()
                else buffer.fill(42, start, start + count)
                offset += count
                return count
            }
        }
        val item = readOriginal("report.pdf", "", -1, emptyList()) { input }
        assertEquals(size, item.byteCount)
        val file = storedFile(item)
        assertEquals(size.toLong(), file.length())
        assertEquals("pdf", file.extension)
        assertTrue(OriginalFileImport.matchesHeader(file, "application/pdf"))
    }

    @Test fun declaredLengthLargerThanValidPrefixRejectsTruncatedFile() {
        val error = assertThrows(AppTextException::class.java) {
            readOriginal("next.pdf", "", 20, emptyList()) { "%PDF-1.7".byteInputStream() }
        }
        assertEquals(R.string.chat_original_unreadable, error.text.resId)
        assertTrue(temporary.root.listFiles()!!.isEmpty())
    }

    private fun interruptedInput(interrupt: () -> Unit) = object : InputStream() {
        var first = true
        override fun read(): Int = error("expected a bounded bulk read")
        override fun read(buffer: ByteArray, start: Int, length: Int): Int {
            if (first) {
                first = false
                "%PDF-".toByteArray().copyInto(buffer, start)
                return 5
            }
            interrupt()
            return -1
        }
    }

    @Test fun providerFailureDeletesPartialFile() {
        assertThrows(IOException::class.java) {
            readOriginal("report.pdf", "", -1, emptyList()) {
                interruptedInput { throw IOException("provider disconnected") }
            }
        }
        assertTrue(temporary.root.listFiles()!!.isEmpty())
    }

    @Test fun cancellationAfterFirstChunkDeletesPartialFile() {
        assertThrows(CancellationException::class.java) {
            runBlocking {
                OriginalFileImport.readOriginal(temporary.root, "report.pdf", "", -1, emptyList()) {
                    interruptedInput { cancel() }
                }
            }
        }
        assertTrue(temporary.root.listFiles()!!.isEmpty())
    }
}
