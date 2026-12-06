package com.simplechat.app.update

import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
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

    private fun metadata(version: String = "1.1.10-personal", fileName: String = "Fu-chat-$version.apk"): String {
        return """
            {"tag_name":"v$version","draft":false,"prerelease":false,"body":"Release notes",
             "assets":[{"name":"$fileName","state":"uploaded","size":${contents.size},"digest":"sha256:$digest",
             "browser_download_url":"https://github.com/yang59741-commits/SimpleChat-Releases/releases/download/v$version/$fileName"}]}
        """.trimIndent()
    }

    @Test fun `stable versions compare numerically and match the exact repository APK`() {
        val release = requireNotNull(parseAppRelease(metadata(), "1.1.9-personal"))
        assertEquals("1.1.10-personal", release.versionName)
        assertEquals("Release notes", release.notes)
        assertEquals("Fu-chat-1.1.10-personal.apk", release.fileName)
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
            metadata("1.1.10-beta"), json.replace("Fu-chat-1.1.10-personal.apk", "debug.apk"),
            json.replace("yang59741-commits", "other-owner"),
            json.replace("uploaded", "open"), json.replace("\"sha256:$digest\"", "null"),
            json.replace(digest, "invalid"), json.replace("\"size\":${contents.size}", "\"size\":0"),
        )) {
            val failure = assertThrows(UpdateFailure::class.java) { parseAppRelease(invalid, "1.1.10-personal") }
            assertEquals(UpdateFailure.Reason.INVALID_RELEASE, failure.reason)
        }
    }

    @Test fun `public updates search all pages for the highest stable public version`() = runBlocking {
        val first = listOf(
            metadata("9.0.0-personal"),
            metadata("8.0.0-public").replace("\"draft\":false", "\"draft\":true"),
            metadata("7.0.0-public").replace("\"prerelease\":false", "\"prerelease\":true"),
            metadata("5.0.0-public").replace("\"v5.0.0-public\"", "\"5.0.0-public\""),
        )
        val second = listOf(metadata("1.1.0-public"), metadata("1.1.12-public"), metadata("1.1.3-public"))
        val pages = listOf(first, second)
        var requests = 0
        val release = requireNotNull(findAppUpdate("1.1.0-public") { path ->
            assertEquals("releases?per_page=20&page=${requests + 1}", path)
            val json = pages[requests++].joinToString(",", "[", "]")
            ReleaseMetadata(json, requests < pages.size)
        })
        assertEquals(pages.size, requests)
        assertEquals("Fu-chat-1.1.12-public.apk", release.fileName)
        assertEquals(
            "https://github.com/yang59741-commits/SimpleChat-Releases/releases/download/v1.1.12-public/Fu-chat-1.1.12-public.apk",
            release.downloadUrl,
        )
        assertEquals(digest, release.sha256)
    }

    @Test fun `missing and older public releases are ordinary no update results`() = runBlocking {
        for (releases in listOf(
            "[]", "[${metadata("2.0.0-personal")}]",
            "[${metadata("1.0.0-public")},${metadata("1.1.0-public")}]",
        )) {
            assertNull(findAppUpdate("1.1.0-public") { ReleaseMetadata(releases) })
        }
    }

    @Test fun `public releases enforce the expected download URL digest size and name`() {
        val valid = metadata("1.2.0-public")
        for (bad in listOf(
            valid.replace("yang59741-commits", "other-owner"),
            valid.replace(digest, "invalid"),
            valid.replace("\"size\":${contents.size}", "\"size\":0"),
            valid.replace("Fu-chat-1.2.0-public.apk", "debug.apk"),
        )) {
            val failure = assertThrows(UpdateFailure::class.java) {
                runBlocking { findAppUpdate("1.1.0-public") { ReleaseMetadata("[$bad]") } }
            }
            assertEquals(UpdateFailure.Reason.INVALID_RELEASE, failure.reason)
        }
    }

    @Test fun `personal installations continue to check latest only`() = runBlocking {
        val release = findAppUpdate("1.1.9-personal") { path ->
            assertEquals("releases/latest", path)
            ReleaseMetadata(metadata())
        }
        assertEquals("1.1.10-personal", release?.versionName)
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
