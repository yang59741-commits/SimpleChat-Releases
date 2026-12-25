package com.simplechat.app.update

import com.simplechat.app.R
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppUpdatesTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun `only recent successful checks can defer the next quiet check`() {
        val day = 86_400_000L
        val now = 3 * day
        assertEquals(0L, updateCheckCooldown(0, now))
        assertEquals(0L, updateCheckCooldown(now + 1, now))
        assertEquals(0L, updateCheckCooldown(now - day, now))
        assertEquals(1L, updateCheckCooldown(now - day + 1, now))
        assertEquals(day, updateCheckCooldown(now, now))
    }

    @Test fun `signer rejection deletes the package and its partial file but leaves other versions alone`() {
        val apk = folder.newFile("Fu-chat-1.8.0-public.apk")
        val part = File(apk.parentFile, "${apk.name}.part").apply { writeText("partial") }
        val other = folder.newFile("Fu-chat-1.9.0-public.apk")
        assertEquals(R.string.update_invalid_file, verifyUpdateFile(apk) { throw SecurityException() })
        assertFalse(apk.exists())
        assertFalse(part.exists())
        assertEquals(R.string.update_missing_file, verifyUpdateFile(apk) { error("Missing file") })
        assertNull(verifyUpdateFile(other) {})
        assertTrue(other.isFile)
    }
}
