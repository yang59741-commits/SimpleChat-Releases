package com.simplechat.app.data

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CharacterCodingException

private fun ByteArray.starts(vararg bytes: Int): Boolean =
    size >= bytes.size && bytes.indices.all { (this[it].toInt() and 255) == bytes[it] }

private fun ByteArray.bomCharset(): Pair<Charset, Int>? = when {
    starts(0xef, 0xbb, 0xbf) -> Charsets.UTF_8 to 3
    starts(0xfe, 0xff) -> Charsets.UTF_16BE to 2
    starts(0xff, 0xfe) -> Charsets.UTF_16LE to 2
    else -> null
}

internal fun decodePlainText(bytes: ByteArray): String {
    val (charset, offset) = bytes.bomCharset() ?: (Charsets.UTF_8 to 0)
    fun decode(c: Charset) = c.newDecoder().decode(ByteBuffer.wrap(bytes, offset, bytes.size - offset)).toString()
    val text = try { decode(charset) } catch (invalid: CharacterCodingException) {
        if (offset > 0) throw invalid
        decode(Charset.forName("GB18030"))
    }
    require(text.none { it.isISOControl() && it !in "\r\n\t\u000c" })
    return text
}

internal fun decodeWebBody(bytes: ByteArray, limit: Int, transport: Charset?): String {
    val (bom, offset) = bytes.bomCharset() ?: (null to 0)
    val count = minOf(bytes.size, limit)
    val head = String(bytes, 0, minOf(count, 4096), Charsets.ISO_8859_1)
    val meta = Regex("""(?i)<meta\b[^>]*?\bcharset\s*=\s*["']?([a-z0-9._-]+)""").find(head)?.groupValues?.get(1)
    val charset = bom ?: transport ?: meta?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
    return String(bytes, offset, count - offset, charset)
}
