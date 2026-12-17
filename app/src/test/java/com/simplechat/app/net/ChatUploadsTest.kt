package com.simplechat.app.net

import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.OriginalFileImport
import java.io.RandomAccessFile
import java.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okio.Buffer
import okio.Sink
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChatUploadsTest {
    @get:Rule val folder = TemporaryFolder()
    private val json = "application/json; charset=utf-8".toMediaType()

    @Test fun mixedStreamsUseWireOrderExactUtf8LengthAndReplayFromStart() {
        val uploads = ChatUploads()
        assertTrue(uploads.isEmpty)
        val bytes = listOf(1, 2, 3, 8191, 8192, 8193, 16385).map { size ->
            ByteArray(size) { (it * 31).toByte() }
        }
        val tokens = bytes.map { data ->
            val file = folder.newFile().apply { writeBytes(data) }
            uploads.register(file, file.length())
        }
        assertFalse(uploads.isEmpty)
        fun payload(parts: List<String>) = parts.reversed().joinToString(
            prefix = """{"text":"图书📚 /tmp/path __original_user__","files":[""",
            postfix = "]}",
        ) { """"data:application/pdf;base64,$it"""" }
        val expected = payload(bytes.map { Base64.getEncoder().encodeToString(it) })
        val body = uploads.requestBody(payload(tokens), json)
        assertEquals(json, body.contentType())
        assertEquals(expected.toByteArray().size.toLong(), body.contentLength())
        repeat(2) {
            val sink = Buffer()
            body.writeTo(sink)
            assertEquals(expected, sink.readUtf8())
        }
    }

    @Test fun fullSizeUploadIsWrittenInBoundedChunks() {
        val size = OriginalFileImport.MAX_BYTES.toLong()
        val file = folder.newFile()
        RandomAccessFile(file, "rw").use { it.setLength(size) }
        val uploads = ChatUploads()
        val token = uploads.register(file, size)
        val body = uploads.requestBody(""""$token"""", json)
        var received = 0L
        val output = object : Sink {
            override fun write(source: Buffer, byteCount: Long) {
                assertTrue(byteCount <= 64 * 1024)
                received += byteCount
                source.skip(byteCount)
            }
            override fun flush() = Unit
            override fun close() = Unit
            override fun timeout() = Timeout.NONE
        }
        output.buffer().use(body::writeTo)
        assertEquals((size + 2) / 3 * 4 + 2, received)
        assertEquals(body.contentLength(), received)
    }

    @Test fun eachRegisteredOccurrenceIsUniqueAndMustAppearExactlyOnce() {
        val uploads = ChatUploads()
        val file = folder.newFile().apply { writeText("a") }
        val first = uploads.register(file, 1)
        val second = uploads.register(file, 1)
        assertThrows(AppTextException::class.java) { uploads.requestBody("""["$first"]""", json) }
        assertThrows(AppTextException::class.java) {
            uploads.requestBody("""["$first","$second","$first"]""", json)
        }
        val body = uploads.requestBody("""["$first","$second"]""", json)
        val sink = Buffer()
        body.writeTo(sink)
        assertEquals("""["YQ==","YQ=="]""", sink.readUtf8())
    }

    @Test fun missingTruncatedOrGrownFileFailsLocallyOnReplay() {
        val uploads = ChatUploads()
        val file = folder.newFile().apply { writeText("ab") }
        val token = uploads.register(file, file.length())
        val body = uploads.requestBody("""{"data":"$token"}""", json)
        body.writeTo(Buffer())
        file.writeText("a")
        assertThrows(UploadReadFailure::class.java) { body.writeTo(Buffer()) }
        file.writeText("abc")
        assertThrows(UploadReadFailure::class.java) { body.writeTo(Buffer()) }
        assertTrue(file.delete())
        assertThrows(UploadReadFailure::class.java) { body.writeTo(Buffer()) }
    }
}
