package com.simplechat.app.memory

import android.content.SharedPreferences
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.SplashBirthday
import java.lang.reflect.Proxy
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryStoreCacheTest {
    private val entry = MemoryEntry(id = "memory", content = "喜欢读科幻小说", updatedAt = 1)
    private val remembered = MemoryState(entries = listOf(entry))

    @Test
    fun `birthday follows chat and voice memory permissions without creating an entry`() = runBlocking {
        val fixture = Fixture(MemoryState())
        val today = LocalDate.of(2026, 2, 17)
        val engine = MemoryEngine(fixture.store, nowMs = { today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() })
        val birthday = SplashBirthday(1, 1, lunar = true)
        val greeting = birthdayMemory(birthday, today)
        assertTrue("生日祝福" in greeting)

        suspend fun checkContext(id: String, setting: SplashBirthday?, expected: String) {
            val chat = engine.contextWithSources("你好", conversationId = id, birthday = setting)
            assertEquals(expected, chat.systemMemory)
            assertTrue(chat.text.isEmpty() && chat.entries.isEmpty() && chat.aliases.isEmpty())
            assertEquals(expected, engine.voiceContext(id, birthday = setting))
        }

        checkContext("first", birthday, greeting)
        checkContext("first", null, "")
        assertEquals(0, fixture.commits)
        fixture.store.setConversationPaused("first", true)
        checkContext("first", birthday, "")
        checkContext("second", birthday, greeting)
        fixture.store.setEnabled(false)
        checkContext("second", birthday, "")
        assertTrue(fixture.store.read().entries.isEmpty())
    }

    @Test
    fun `new flow collectors reuse the parsed state for the same ciphertext`() = runBlocking {
        val fixture = Fixture(remembered)
        assertNull(fixture.store.cachedStateOrNull())
        assertEquals(0, fixture.preferenceReads)

        val first = fixture.store.flow.first()
        assertEquals(remembered, first)
        assertSame(first, fixture.store.cachedStateOrNull())
        assertSame(first, fixture.store.flow.first())
        assertSame(first, fixture.store.read())
        assertEquals(1, fixture.decryptCalls)
    }

    @Test
    fun `successful updates and clear publish the actual committed state`() = runBlocking {
        val fixture = Fixture(remembered.copy(consolidationUndoEntries = listOf(entry)))
        fixture.store.read()

        fixture.store.setPinned(entry.id, true)
        val updated = checkNotNull(fixture.store.cachedStateOrNull())
        assertTrue(updated.entries.single().pinned)
        assertNull(updated.consolidationUndoEntries)
        assertSame(updated, fixture.store.read())

        fixture.store.clear()
        val cleared = checkNotNull(fixture.store.cachedStateOrNull())
        assertEquals(MemoryState(), cleared)
        assertSame(cleared, fixture.store.read())
        assertEquals(1, fixture.decryptCalls)
        assertEquals(2, fixture.commits)
    }

    @Test
    fun `external ciphertext replacement and removal invalidate the previous snapshot`() = runBlocking {
        val fixture = Fixture(remembered)
        fixture.store.read()

        val replacement = remembered.copy(enabled = false)
        val replacementCiphertext = ciphertext(Json.encodeToString(replacement))
        fixture.raw = replacementCiphertext
        assertNull(fixture.store.cachedStateOrNull())
        val loaded = fixture.store.read()
        assertEquals(replacement, loaded)
        assertSame(loaded, fixture.store.cachedStateOrNull())
        assertEquals(2, fixture.decryptCalls)

        fixture.raw = null
        assertNull(fixture.store.cachedStateOrNull())
        assertEquals(MemoryState(), fixture.store.read())
        assertEquals(2, fixture.decryptCalls)

        fixture.raw = replacementCiphertext
        assertNull(fixture.store.cachedStateOrNull())
        assertEquals(replacement, fixture.store.read())
        assertEquals(3, fixture.decryptCalls)
    }

    @Test
    fun `decrypt failure blocks backup restore and leaves the ciphertext in place`() {
        val fixture = Fixture(remembered)
        runBlocking { fixture.store.read() }
        fixture.raw = "unreadable ciphertext"
        assertNull(fixture.store.cachedStateOrNull())

        val error = assertThrows(AppTextException::class.java) {
            runBlocking {
                fixture.store.restore<Unit> { error("Restore must first read the existing memories") }
            }
        }
        assertEquals(R.string.err_memory_decrypt_failed, error.text.resId)
        assertEquals("unreadable ciphertext", fixture.raw)
        assertEquals(0, fixture.commits)
        assertNull(fixture.store.cachedStateOrNull())
    }

    @Test
    fun `decrypted invalid JSON still fails to read and is never cached`() {
        val fixture = Fixture(remembered)
        fixture.raw = ciphertext("invalid JSON")

        val error = assertThrows(AppTextException::class.java) { runBlocking { fixture.store.read() } }
        assertEquals(R.string.err_memory_read_failed, error.text.resId)
        assertNull(fixture.store.cachedStateOrNull())
    }

    private class Fixture(initial: MemoryState) {
        var raw: String? = ciphertext(Json.encodeToString(initial))
        var preferenceReads = 0
            private set
        var decryptCalls = 0
            private set
        var commits = 0
            private set

        private val prefs = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getString" -> {
                    assertEquals("state", args!![0])
                    preferenceReads++
                    raw ?: args[1]
                }
                "edit" -> editor()
                "registerOnSharedPreferenceChangeListener", "unregisterOnSharedPreferenceChangeListener" -> null
                else -> error("Unexpected preferences operation ${method.name}")
            }
        } as SharedPreferences

        val store = MemoryStore(prefs, encrypt = ::ciphertext, decrypt = { encrypted ->
            decryptCalls++
            encrypted.removePrefix(CIPHER_PREFIX).takeIf { encrypted.startsWith(CIPHER_PREFIX) }.orEmpty()
        })

        private fun editor(): SharedPreferences.Editor {
            var pending: String? = null
            return Proxy.newProxyInstance(
                SharedPreferences.Editor::class.java.classLoader,
                arrayOf(SharedPreferences.Editor::class.java),
            ) { editor, method, args ->
                when (method.name) {
                    "putString" -> {
                        assertEquals("state", args!![0])
                        pending = args[1] as String?
                        editor
                    }
                    "commit" -> {
                        raw = pending
                        commits++
                        true
                    }
                    else -> error("Unexpected editor operation ${method.name}")
                }
            } as SharedPreferences.Editor
        }
    }

    private companion object {
        const val CIPHER_PREFIX = "cipher:"

        fun ciphertext(plain: String): String = CIPHER_PREFIX + plain
    }
}
