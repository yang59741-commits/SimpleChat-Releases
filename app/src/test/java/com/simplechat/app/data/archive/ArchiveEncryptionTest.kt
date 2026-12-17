package com.simplechat.app.data.archive

import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class ArchiveEncryptionTest {
    @Test fun authenticatesMultipleSegmentsAndRejectsWrongPasswordOrModifiedTail() {
        val data = ByteArray(150_000) { (it % 127).toByte() }
        val password = "手账 backup".toCharArray()
        fun encrypt() = ByteArrayOutputStream().also { buffer ->
            ArchiveEncryption.encrypt(buffer, password).use { it.write(data) }
        }.toByteArray()
        fun restore(bytes: ByteArray, key: CharArray = password) =
            ArchiveEncryption.decrypt(bytes.inputStream(), key).use { it.readBytes() }
        val encrypted = encrypt()
        assertFalse(encrypted.contentEquals(encrypt()))
        assertArrayEquals(data, restore(encrypted))
        assertThrows(IOException::class.java) { restore(encrypted, "incorrect".toCharArray()) }
        assertThrows(IOException::class.java) { restore(encrypted.copyOf(encrypted.size - 64)) }
        encrypted[encrypted.lastIndex] = (encrypted.last().toInt() xor 1).toByte()
        assertThrows(IOException::class.java) { restore(encrypted) }
    }
}
