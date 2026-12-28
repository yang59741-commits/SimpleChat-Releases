package com.simplechat.app.notes

import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Rule
import org.junit.rules.TemporaryFolder

abstract class StickyNoteFileFixture {
    @get:Rule
    val tempFolder = TemporaryFolder()

    /** 确定性可逆假加密（XOR 0x5A + 魔数头），用于在纯 JVM 下验证二进制加密落盘与 fail-closed 行为。 */
    protected fun xorEncrypt(bytes: ByteArray): ByteArray =
        byteArrayOf(0x73, 0x6E, 0x01) + bytes.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()

    protected fun xorDecrypt(bytes: ByteArray): ByteArray? {
        if (bytes.size <= 3 || bytes[0] != 0x73.toByte() || bytes[1] != 0x6E.toByte() || bytes[2] != 0x01.toByte()) {
            return null
        }
        return bytes.copyOfRange(3, bytes.size).map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
    }
}

abstract class StickyNoteReminderFixture : StickyNoteFileFixture() {
    protected val zone: ZoneId = ZoneId.of("Asia/Shanghai")

    protected fun epoch(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Long =
        LocalDateTime.of(year, month, day, hour, minute).atZone(zone).toInstant().toEpochMilli()
}

abstract class StickyNoteStoreFixture : StickyNoteFileFixture() {
    protected val utc: ZoneOffset = ZoneOffset.UTC

    protected fun epochUtc(year: Int, month: Int, day: Int, hour: Int = 9, minute: Int = 0): Long =
        LocalDateTime.of(year, month, day, hour, minute).toInstant(utc).toEpochMilli()

    protected fun newStore(
        file: File = File(tempFolder.root, "notes/sticky_notes.enc"),
        clock: () -> Long = { epochUtc(2026, 12, 16, 10, 0) },
        encrypt: (ByteArray) -> ByteArray? = ::xorEncrypt,
        decrypt: (ByteArray) -> ByteArray? = ::xorDecrypt,
    ): StickyNoteStore = StickyNoteStore(
        file = file,
        encryptBytes = encrypt,
        decryptBytes = decrypt,
        clock = clock,
    )
}
