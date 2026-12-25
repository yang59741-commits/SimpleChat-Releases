package com.simplechat.app.update

import java.io.IOException
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppUpdateClientTest {
    @get:Rule val folder = TemporaryFolder()

    private val contents = "PK\u0003\u0004verified APK test bytes".toByteArray()
    private val digest = MessageDigest.getInstance("SHA-256").digest(contents).joinToString("") { "%02x".format(it) }

    private companion object {
        val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        const val VERSION = "1.8.0-public"
        const val PATH = "v$VERSION/Fu-chat-$VERSION.apk"
    }

    private val urls = listOf("$CNB_DOWNLOAD/$PATH", "https://dl.287471.xyz/$PATH",
        "https://github.com/$REPOSITORY/releases/download/$PATH")
    private val payload = """
        {"packageName":"com.simplechat.app.publicedition","versionName":"$VERSION","versionCode":11,
         "publishedAt":"2026-12-25","notes":"- 可信日志\n- 新线路","fileName":"Fu-chat-$VERSION.apk",
         "size":${contents.size},"sha256":"$digest","urls":["${urls.joinToString("\",\"")}"]}
    """.trimIndent()

    private fun signed(json: String = payload, keyData: String = json): String {
        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(keys.private)
        signer.update(keyData.toByteArray())
        val encoder = Base64.getEncoder()
        return """{"payload":"${encoder.encodeToString(json.toByteArray())}","signature":"${encoder.encodeToString(signer.sign())}"}"""
    }

    private fun client(respond: (Request) -> Response) = AppUpdateClient(
        OkHttpClient.Builder().addInterceptor { respond(it.request()) }.build(),
    ) { keys.public }

    private fun Request.response(
        data: ByteArray,
        code: Int = 200,
        range: String? = null,
        contentType: String? = null,
        chunked: Boolean = false,
    ): Response {
        val mediaType = contentType?.toMediaTypeOrNull()
        val body = if (!chunked) {
            data.toResponseBody(mediaType)
        } else {
            object : ResponseBody() {
                override fun contentType() = mediaType
                override fun contentLength() = -1L
                override fun source(): BufferedSource = Buffer().write(data)
            }
        }
        return Response.Builder().request(this).protocol(Protocol.HTTP_1_1).code(code).message("Test")
            .apply {
                if (range != null) header("Content-Range", range)
                if (contentType != null) header("Content-Type", contentType)
            }.body(body).build()
    }

    @Test fun `site signed release is authoritative including notes and version code`() = runBlocking {
        val requests = mutableListOf<String>()
        val client = client {
            requests.add(it.url.toString())
            it.response(signed().toByteArray())
        }
        val release = requireNotNull(client.check("1.7.0-public", 10))
        assertEquals(listOf(SITE_MANIFEST), requests)
        assertEquals("• 可信日志\n• 新线路", release.readableNotes)
        assertEquals(urls, release.urls)
        assertEquals(11, release.versionCode)
        assertNull(client.check(VERSION, 11))
        assertEquals(2, requests.size)
        val failure = assertThrows(UpdateFailure::class.java) { release.newerThan(requireNotNull(versionOf("1.7.0-public")), 11) }
        assertEquals(UpdateFailure.Reason.INVALID_RELEASE, failure.reason)
    }

    @Test fun `changes to signed content and even signed out of policy fields are refused`() {
        for (change in listOf("可信日志" to "伪造日志", VERSION to "9.9.9-public", digest to "0".repeat(64))) {
            val bad = signed(payload.replace(change.first, change.second), payload)
            assertEquals(UpdateFailure.Reason.INVALID_SIGNATURE, assertThrows(UpdateFailure::class.java) {
                verifyPublicManifest(bad, keys.public)
            }.reason)
        }
        for (bad in listOf(
            payload.replace("publicedition", "other"), payload.replace("-public", "-personal"),
            payload.replace(urls[0], urls[1]), payload.replace("https:", "http:"),
            payload.replace("Fu-chat-", "../Fu-chat-"), payload.replace(digest, "x"),
            payload.replace("\"versionCode\":11", "\"versionCode\":0"),
        )) {
            assertEquals(UpdateFailure.Reason.INVALID_RELEASE, assertThrows(UpdateFailure::class.java) {
                verifyPublicManifest(signed(bad), keys.public)
            }.reason)
        }
    }

    @Test fun `malicious site fails closed and CNB is tried before GitHub`() = runBlocking {
        val requests = mutableListOf<String>()
        val client = client {
            requests.add(it.url.toString())
            val json = if (it.url.toString() == SITE_MANIFEST) signed(payload.replace("可信日志", "x"), payload) else signed()
            it.response(json.toByteArray())
        }
        assertEquals("- 可信日志\n- 新线路", client.check("1.7.0-public", 10)?.notes)
        assertEquals(listOf(SITE_MANIFEST, SITE_MANIFEST, CNB_MANIFEST), requests)
    }

    @Test fun `anonymous CNB pointer follows consecutive signed releases at one stable URL`() = runBlocking {
        val pointer = "https://cnb.cool/fuchat-app/releases/-/releases/download/public-manifest/latest-public.json"
        var current = signed()
        val client = client {
            if (it.url.toString() == SITE_MANIFEST) throw IOException("Site offline")
            assertEquals(pointer, it.url.toString())
            assertNull(it.header("Authorization"))
            assertTrue(it.cacheControl.noCache)
            it.response(current.toByteArray())
        }
        assertEquals(VERSION, client.check("1.7.0-public", 10)?.versionName)
        val next = "1.8.1-public"
        current = signed(payload.replace(VERSION, next).replace("\"versionCode\":11", "\"versionCode\":12")
            .replace("可信日志", "下一版"))
        val release = requireNotNull(client.check(VERSION, 11))
        assertEquals(next, release.versionName)
        assertEquals(12, release.versionCode)
        assertEquals("- 下一版\n- 新线路", release.notes)
        assertEquals(urls.map { it.replace(VERSION, next) }, release.urls)
    }

    @Test fun `tampered or stale CNB pointer falls through to signed GitHub notes`() = runBlocking {
        for (bad in listOf(
            signed(payload.replace("可信日志", "伪造日志"), payload),
            signed(payload.replace(VERSION, "9.9.9-public"), payload),
            signed(payload.replace(VERSION, "1.7.0-public").replace("\"versionCode\":11", "\"versionCode\":10")),
            signed(payload.replace(VERSION, "1.6.1-public").replace("\"versionCode\":11", "\"versionCode\":9")),
        )) {
            var cnbRequested = false
            val client = client {
                when (it.url.toString()) {
                    SITE_MANIFEST -> throw IOException("Site offline")
                    CNB_MANIFEST -> {
                        cnbRequested = true
                        it.response(bad.toByteArray())
                    }
                    "https://api.github.com/repos/$REPOSITORY/releases?per_page=20&page=1" ->
                        it.response("[${metadata(VERSION)}]".toByteArray())
                    "https://github.com/$REPOSITORY/releases/download/v$VERSION/latest-public.json" ->
                        it.response(signed(payload.replace("可信日志", "GitHub 签名日志")).toByteArray())
                    else -> error("Unexpected update source")
                }
            }
            val release = requireNotNull(client.check("1.7.0-public", 10))
            assertTrue(cnbRequested)
            assertEquals(VERSION, release.versionName)
            assertEquals("- GitHub 签名日志\n- 新线路", release.notes)
        }
    }

    @Test fun `a lagging CNB pointer cannot turn a failed GitHub check into a successful no update`() {
        val client = client {
            if (it.url.toString() == CNB_MANIFEST) it.response(signed().toByteArray())
            else throw IOException("Unavailable")
        }
        assertThrows(IOException::class.java) { runBlocking { client.check(VERSION, 11) } }
    }

    @Test fun `GitHub fallback still requires signed manifest agreeing with the APK asset`() {
        val api = "https://api.github.com/repos/$REPOSITORY/releases?per_page=20&page=1"
        val manifest = "https://github.com/$REPOSITORY/releases/download/v$VERSION/latest-public.json"
        val requests = mutableListOf<String>()
        var expected = signed()
        val client = client {
            val url = it.url.toString()
            requests.add(url)
            when (url) {
                api -> it.response("[${metadata(VERSION)}]".toByteArray())
                manifest -> it.response(expected.toByteArray())
                else -> throw IOException("Unavailable")
            }
        }
        assertEquals("- 可信日志\n- 新线路", runBlocking { client.check("1.7.0-public", 10) }?.notes)
        assertEquals(listOf(SITE_MANIFEST, SITE_MANIFEST, CNB_MANIFEST, CNB_MANIFEST, api, manifest), requests)
        for (invalid in listOf("{}", signed(payload.replace(digest, "a".repeat(64))), signed(payload.replace(VERSION, "2.0.0-public")))) {
            expected = invalid
            assertThrows(UpdateFailure::class.java) { runBlocking { client.check("1.7.0-public", 10) } }
        }
    }

    @Test fun `download switches sources with identity and exact byte ranges and verifies the prefix`() = runBlocking {
        val release = verifyPublicManifest(signed(), keys.public)
        val dir = folder.newFolder()
        val part = dir.resolve("${release.fileName}.part")
        part.writeBytes(contents.copyOf(4))
        val requests = mutableListOf<String>()
        val client = client {
            val url = it.url.toString()
            requests.add(url)
            assertEquals("identity", it.header("Accept-Encoding"))
            assertEquals("bytes=4-", it.header("Range"))
            when (url) {
                urls[0] -> throw IOException("Unavailable")
                urls[1] -> it.response(contents.copyOfRange(4, contents.size), 206, "bytes 0-5/6")
                else -> it.response(contents.copyOfRange(4, contents.size), 206, "bytes 4-${contents.lastIndex}/${contents.size}")
            }
        }
        val apk = client.download(release, dir) {}
        assertEquals(listOf(urls[0], urls[0], urls[1], urls[1], urls[2]), requests)
        assertTrue(contents.contentEquals(apk.readBytes()))
        assertEquals(listOf(apk.name), dir.list()!!.toList())
    }

    @Test fun `signed manifest ignores unknown future fields while still authenticating them`() {
        val extended = payload.replace("\"urls\":[", "\"schemaVersion\":2,\"minSdk\":26,\"urls\":[")
        val envelope = signed(extended).replace("}", ",\"keyId\":\"v1\"}")
        val release = verifyPublicManifest(envelope, keys.public)
        assertEquals(VERSION, release.versionName)
        assertEquals(11, release.versionCode)
        assertEquals(urls, release.urls)
        val tampered = signed(extended.replace("\"minSdk\":26", "\"minSdk\":28"), extended)
        assertEquals(UpdateFailure.Reason.INVALID_SIGNATURE, assertThrows(UpdateFailure::class.java) {
            verifyPublicManifest(tampered, keys.public)
        }.reason)
    }

    @Test fun `direct route fallback IO error does not mask an earlier signature failure`() {
        val failure = assertThrows(UpdateFailure::class.java) {
            runBlocking {
                withUpdateRoutes(domestic = true) { direct ->
                    if (!direct) throw UpdateFailure(UpdateFailure.Reason.INVALID_SIGNATURE)
                    throw IOException("No physical network")
                }
            }
        }
        assertEquals(UpdateFailure.Reason.INVALID_SIGNATURE, failure.reason)
    }

    @Test fun `200 replaces partial data and bad digest never becomes installable`() = runBlocking {
        val release = verifyPublicManifest(signed(), keys.public)
        val dir = folder.newFolder()
        val part = dir.resolve("${release.fileName}.part")
        part.writeBytes(contents.copyOf(4))
        val apk = client {
            assertEquals("bytes=4-", it.header("Range"))
            it.response(contents)
        }.download(release, dir) {}
        assertTrue(contents.contentEquals(apk.readBytes()))
        val badSha = contents.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }
        for (bad in listOf(ByteArray(contents.size), badSha)) {
            val corrupt = client { it.response(bad) }
            assertThrows(UpdateFailure::class.java) { runBlocking { corrupt.download(release, dir) {} } }
            assertEquals(listOf(apk.name), dir.list()!!.toList())
            assertTrue(contents.contentEquals(apk.readBytes()))
        }
    }

    @Test fun `chunked HTML non-ZIP and oversized replies never poison subsequent mirrors`() = runBlocking {
        val release = verifyPublicManifest(signed(), keys.public)
        // 1. Fresh download: HTML text/html + non-ZIP application/octet-stream must not leave .part behind.
        val freshDir = folder.newFolder()
        val freshRanges = mutableListOf<String?>()
        val freshApk = client {
            when (it.url.toString()) {
                urls[0] -> it.response("<html>portal</html>".toByteArray(), contentType = "text/html; charset=utf-8", chunked = true)
                urls[1] -> it.response("<html>502</html>".toByteArray(), contentType = "application/octet-stream", chunked = true)
                else -> {
                    freshRanges.add(it.header("Range"))
                    it.response(contents)
                }
            }
        }.download(release, freshDir) {}
        assertEquals(listOf<String?>(null), freshRanges)
        assertTrue(contents.contentEquals(freshApk.readBytes()))

        // 2. Existing valid ZIP prefix: portal HTML or non-ZIP 200 must preserve the good .part prefix for mirror 3.
        val resumeDir = folder.newFolder()
        resumeDir.resolve("${release.fileName}.part").writeBytes(contents.copyOf(6))
        val resumeRanges = mutableListOf<String?>()
        val resumedApk = client {
            when (it.url.toString()) {
                urls[0] -> it.response("<html>portal</html>".toByteArray(), contentType = "text/html", chunked = true)
                urls[1] -> it.response("{\"error\":502}".toByteArray(), contentType = "application/octet-stream", chunked = true)
                else -> {
                    resumeRanges.add(it.header("Range"))
                    it.response(contents.copyOfRange(6, contents.size), 206, "bytes 6-${contents.lastIndex}/${contents.size}")
                }
            }
        }.download(release, resumeDir) {}
        assertEquals(listOf("bytes=6-"), resumeRanges)
        assertTrue(contents.contentEquals(resumedApk.readBytes()))

        // 3. Chunked clean-EOF short ZIP and oversized chunked stream must delete .part before mirror 3.
        val shortAndBigDir = folder.newFolder()
        val fallbackRanges = mutableListOf<String?>()
        val recoveredApk = client {
            when (it.url.toString()) {
                urls[0] -> it.response(contents.copyOf(8), contentType = "application/octet-stream", chunked = true)
                urls[1] -> it.response(contents + ByteArray(8), contentType = "application/octet-stream", chunked = true)
                else -> {
                    fallbackRanges.add(it.header("Range"))
                    it.response(contents)
                }
            }
        }.download(release, shortAndBigDir) {}
        assertEquals(listOf<String?>(null), fallbackRanges)
        assertTrue(contents.contentEquals(recoveredApk.readBytes()))

        // 4. Pre-existing corrupted non-ZIP .part on disk is purged before requesting Range.
        val dirtyDir = folder.newFolder()
        dirtyDir.resolve("${release.fileName}.part").writeBytes("<html>stale</html>".toByteArray())
        val dirtyRanges = mutableListOf<String?>()
        val cleanApk = client {
            dirtyRanges.add(it.header("Range"))
            it.response(contents)
        }.download(release, dirtyDir) {}
        assertEquals(listOf<String?>(null), dirtyRanges)
        assertTrue(contents.contentEquals(cleanApk.readBytes()))
        assertFalse(dirtyDir.resolve("${release.fileName}.part").exists())
    }

    @Test fun `interruption leaves only a resumable signed prefix and encoded replies cannot corrupt it`() {
        val release = verifyPublicManifest(signed(), keys.public)
        val dir = folder.newFolder()
        val part = dir.resolve("${release.fileName}.part")
        val prefix = contents.copyOf(5)
        assertThrows(UpdateFailure::class.java) { storeUpdateApk(release, dir, prefix.inputStream(), {}, {}) }
        val client = client {
            assertEquals("bytes=5-", it.header("Range"))
            it.response(contents).newBuilder().header("Content-Encoding", "gzip").build()
        }
        assertThrows(UpdateFailure::class.java) { runBlocking { client.download(release, dir) {} } }
        assertEquals(listOf(part.name), dir.list()!!.toList())
        assertTrue(prefix.contentEquals(part.readBytes()))
    }

    @Test fun `space check runs before networking`() {
        val release = verifyPublicManifest(signed(), keys.public)
        val full = object : java.io.File(folder.newFolder().path) {
            override fun getUsableSpace() = 0L
        }
        val client = client { error("Request on a full disk") }
        val failure = assertThrows(UpdateFailure::class.java) { runBlocking { client.download(release, full) {} } }
        assertEquals(UpdateFailure.Reason.NO_SPACE, failure.reason)
    }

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
