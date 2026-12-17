package com.simplechat.app.data.archive

import com.google.crypto.tink.subtle.AesGcmHkdfStreaming
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** The format version fixes the KDF parameters. Tink authenticates the header and the final segment. */
internal object ArchiveEncryption {
    private val magic = "SimpleChat-Encrypted-1\n".toByteArray(Charsets.US_ASCII)
    private const val saltBytes = 16

    fun isEncrypted(file: File): Boolean = file.inputStream().use { input ->
        file.length() >= magic.size && ByteArray(magic.size).also { DataInputStream(input).readFully(it) }.contentEquals(magic)
    }

    fun encrypt(out: OutputStream, password: CharArray): OutputStream {
        val salt = ByteArray(saltBytes).also(SecureRandom()::nextBytes)
        val header = magic + salt
        val codec = codec(password, salt)
        out.write(header)
        return codec.newEncryptingStream(out, header)
    }

    fun decrypt(input: InputStream, password: CharArray): InputStream {
        val header = ByteArray(magic.size + saltBytes)
        DataInputStream(input).readFully(header)
        if (!header.copyOf(magic.size).contentEquals(magic)) throw IOException("Invalid encrypted archive header")
        return codec(password, header.copyOfRange(magic.size, header.size)).newDecryptingStream(input, header)
    }

    private fun codec(password: CharArray, salt: ByteArray): AesGcmHkdfStreaming {
        require(password.isNotEmpty())
        val spec = PBEKeySpec(password, salt, 600_000, 256)
        val key = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        return try {
            AesGcmHkdfStreaming(key, "HmacSha256", 32, 64 * 1024, 0)
        } finally {
            key.fill(0)
        }
    }
}
