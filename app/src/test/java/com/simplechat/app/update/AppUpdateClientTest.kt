package com.simplechat.app.update

import java.io.IOException
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppUpdateClientTest {
    @get:Rule val folder = TemporaryFolder()

    private val contents = "verified APK test bytes".toByteArray()
    private val digest = MessageDigest.getInstance("SHA-256").digest(contents).joinToString("") { "%02x".format(it) }

    private fun metadata(version: String = "1.1.10-personal"): String {
        val file = "DSH-po-$version.apk"
        return """
            {"tag_name":"v$version","draft":false,"prerelease":false,"body":"Release notes",
             "assets":[{"name":"$file","state":"uploaded","size":${contents.size},"digest":"sha256:$digest",
             "browser_download_url":"https://github.com/yang59741-commits/SimpleChat-Releases/releases/download/v$version/$file"}]}
        """.trimIndent()
    }

    @Test fun `stable versions compare numerically and match the exact repository APK`() {
        val release = requireNotNull(parseAppRelease(metadata(), "1.1.9-personal"))
        assertEquals("1.1.10-personal", release.versionName)
        assertEquals("Release notes", release.notes)
        assertEquals("DSH-po-1.1.10-personal.apk", release.fileName)
        assertEquals(digest, release.sha256)
        assertNull(parseAppRelease(metadata(), "1.1.10-personal"))
        assertNull(parseAppRelease(metadata(), "1.2.0-personal"))
    }

    @Test fun `drafts unexpected assets and incomplete manifests fail distinctly from up to date`() {
        val json = metadata()
        for (invalid in listOf(
            "{}", "bad json", json.replace("\"draft\":false", "\"draft\":true"),
            json.replace("\"prerelease\":false", "\"prerelease\":true"),
            json.replace("\"v1.1.10-personal\"", "\"1.1.10-personal\""),
            metadata("1.1.10-beta"), json.replace("DSH-po-1.1.10-personal.apk", "debug.apk"),
            json.replace("yang59741-commits", "other-owner"),
            json.replace("uploaded", "open"), json.replace("\"sha256:$digest\"", "null"),
            json.replace(digest, "invalid"), json.replace("\"size\":${contents.size}", "\"size\":0"),
        )) {
            val failure = assertThrows(UpdateFailure::class.java) { parseAppRelease(invalid, "1.1.10-personal") }
            assertEquals(UpdateFailure.Reason.INVALID_RELEASE, failure.reason)
        }
    }

    @Test fun `only a complete verified download becomes installable`() {
        val release = requireNotNull(parseAppRelease(metadata(), "1.1.9-personal"))
        val dir = folder.newFolder()
        val progress = mutableListOf<Int>()
        val apk = storeUpdateApk(release, dir, contents.inputStream(), { progress.add(it) }, {})
        assertEquals(release.fileName, apk.name)
        assertTrue(contents.contentEquals(apk.readBytes()))
        assertEquals(0, progress.first())
        assertEquals(100, progress.last())

        for (invalid in listOf(contents.copyOf(contents.size - 1), contents + 1.toByte(), ByteArray(contents.size))) {
            val failure = assertThrows(UpdateFailure::class.java) {
                storeUpdateApk(release, dir, invalid.inputStream(), {}, {})
            }
            assertEquals(UpdateFailure.Reason.INVALID_DOWNLOAD, failure.reason)
            assertTrue(contents.contentEquals(apk.readBytes()))
            assertEquals(listOf(apk.name), dir.list()!!.toList())
        }
    }

    @Test fun `interrupted writes leave no partial APK`() {
        val release = requireNotNull(parseAppRelease(metadata(), "1.1.9-personal"))
        val dir = folder.newFolder()
        assertThrows(IOException::class.java) {
            storeUpdateApk(release, dir, contents.inputStream(), {}, { throw IOException("Cancelled") })
        }
        assertTrue(dir.list()!!.isEmpty())
    }
}
