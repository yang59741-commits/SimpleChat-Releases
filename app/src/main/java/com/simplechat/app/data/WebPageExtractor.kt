package com.simplechat.app.data

import com.simplechat.app.R
import com.simplechat.app.data.import.DocumentTextExtractors
import com.simplechat.app.net.NetworkRouting
import java.io.ByteArrayOutputStream
import java.net.Proxy
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 网页正文免依赖本地抽取器（与服务商解耦）。
 *
 * 用户把链接贴进输入框后，本地直接用 OkHttp 拉取 HTML 并剥离导航/脚本/广告噪声，
 * 输出干净 Markdown 作为 [Attachment.Kind.TEXT] 附带，让 DeepSeek、Claude、
 * OpenCode Go、自定义 OpenAI 中转等所有模型都能稳定「读懂网页」。
 */
internal object WebPageExtractor {

    const val MAX_BODY_BYTES = 2 * 1024 * 1024
    const val MAX_EXTRACTED_CHARS = 80_000
    private const val TIMEOUT_SECONDS = 15L

    data class ExtractedPage(
        val url: String,
        val title: String,
        val markdown: String,
        val truncated: Boolean = false,
    )

    /** 从输入草稿中提取合法的公网 HTTP/HTTPS 链接（自动剥离尾部中英文标点）。 */
    fun extractUrls(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val seen = LinkedHashSet<String>()
        for (match in URL_REGEX.findAll(text)) {
            val cleaned = trimTrailingPunctuation(match.value)
            if (isSafePublicUrl(cleaned)) {
                seen += cleaned
            }
        }
        return seen.toList()
    }

    /** 仅允许公开 HTTP/HTTPS 地址，阻断回环地址与内网 IP 避免 SSRF。 */
    fun isSafePublicUrl(raw: String): Boolean {
        val parsed = raw.trim().toHttpUrlOrNull() ?: return false
        if (parsed.scheme != "http" && parsed.scheme != "https") return false
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return false
        val host = parsed.host.lowercase()
        if (host.isBlank() || host == "localhost" || host.endsWith(".local") || host.endsWith(".internal")) {
            return false
        }
        if (isPrivateOrLoopbackLiteral(host)) return false
        return true
    }

    /** 供输入框提示胶囊展示的短域名路径（如 `mp.weixin.qq.com/s/…`）。 */
    fun shortLabel(url: String): String {
        val parsed = url.toHttpUrlOrNull() ?: return url.take(32)
        val path = parsed.encodedPath.trimEnd('/')
        val combined = if (path.isEmpty()) parsed.host else "${parsed.host}$path"
        return if (combined.length > 36) combined.take(35) + "…" else combined
    }

    /** 将 HTML 清洗为结构清晰的正文 Markdown（纯函数，有单测）。 */
    fun extractReadablePage(html: String, url: String, maxChars: Int = MAX_EXTRACTED_CHARS): ExtractedPage {
        val title = extractTitle(html).ifBlank { url.toHttpUrlOrNull()?.host ?: url }
        val description = extractMetaDescription(html)

        val cleanedDom = html
            .replace(HTML_COMMENT_REGEX, " ")
            .replace(NOISE_TAG_BLOCK_REGEX, " ")

        val bodySlice = BODY_TAG_REGEX.find(cleanedDom)?.groupValues?.get(1) ?: cleanedDom
        val primarySlice = selectMainContent(bodySlice)
        val bodyText = htmlFragmentToMarkdown(primarySlice)

        val assembled = buildString {
            append("# ").append(title).append('\n')
            append("Source: ").append(url).append("\n\n")
            if (description.isNotBlank() && description !in bodyText.take(600)) {
                append("> ").append(description).append("\n\n")
            }
            append(bodyText)
        }.trim()

        val truncated = assembled.length > maxChars
        val finalText = if (truncated) assembled.substring(0, maxChars).trimEnd() else assembled
        return ExtractedPage(
            url = url,
            title = title,
            markdown = finalText,
            truncated = truncated,
        )
    }

    /** 通过 OkHttp 抓取网页并封装成可直接发送的文本附件。 */
    suspend fun fetchAsAttachment(client: OkHttpClient, url: String, allowProxy: Boolean = false): Result<Attachment> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!isSafePublicUrl(url)) {
                    throw AppTextException(R.string.err_webpage_invalid_url)
                }
                val parsed = url.toHttpUrlOrNull() ?: throw AppTextException(R.string.err_webpage_invalid_url)
                val routed = NetworkRouting.webPageClient(client, allowProxy)
                openPublicPage(routed, parsed, allowProxy).use { response ->
                    if (!response.isSuccessful) {
                        throw AppTextException(R.string.err_webpage_http, response.code)
                    }
                    val finalUrl = response.request.url.toString()
                    if (!isSafePublicUrl(finalUrl)) {
                        throw AppTextException(R.string.err_webpage_invalid_url)
                    }
                    val body = response.body
                    val contentType = body.contentType()
                    val mime = contentType?.let { "${it.type}/${it.subtype}" }?.lowercase().orEmpty()
                    if (mime.isNotEmpty() && !isTextualMime(mime)) {
                        throw AppTextException(R.string.err_webpage_unsupported_type, mime)
                    }
                    val rawBytes = readBoundedBytes(body.byteStream(), MAX_BODY_BYTES + 1)
                    val truncatedByBytes = rawBytes.size > MAX_BODY_BYTES
                    val rawText = decodeWebBody(rawBytes, MAX_BODY_BYTES, contentType?.charset())
                    if (rawText.isBlank()) throw AppTextException(R.string.err_webpage_empty)

                    val isHtml = mime.contains("html") || mime.contains("xml") ||
                        rawText.trimStart().startsWith("<", ignoreCase = true)

                    if (isHtml) {
                        val page = extractReadablePage(rawText, finalUrl)
                        if (page.markdown.length < 24) throw AppTextException(R.string.err_webpage_empty)
                        val fileName = sanitizeFileName(page.title) + ".md"
                        Attachment(
                            kind = Attachment.Kind.TEXT,
                            name = fileName,
                            mime = "text/markdown",
                            data = page.markdown,
                            sourceTruncated = truncatedByBytes || page.truncated,
                        )
                    } else {
                        val text = rawText.trim()
                        val truncated = text.length > MAX_EXTRACTED_CHARS
                        val clipped = text.take(MAX_EXTRACTED_CHARS)
                        val host = parsed.host
                        Attachment(
                            kind = Attachment.Kind.TEXT,
                            name = sanitizeFileName(host) + ".txt",
                            mime = "text/plain",
                            data = "Source: $finalUrl\n\n$clipped",
                            sourceTruncated = truncatedByBytes || truncated,
                        )
                    }
                }
            }
        }

    internal fun openPublicPage(route: OkHttpClient, initial: HttpUrl, allowProxy: Boolean = false): Response {
        val resolver = route.dns
        val client = route.newBuilder()
            .connectionPool(ConnectionPool())
            .proxy(Proxy.NO_PROXY)
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    val addresses = resolver.lookup(hostname)
                    if (addresses.isEmpty() || addresses.any { !isPublicAddress(it) }) {
                        throw AppTextIOException(AppText.of(R.string.err_webpage_invalid_url))
                    }
                    return addresses
                }
            })
            .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        var current = initial
        repeat(11) { hop ->
            if (!isSafePublicUrl(current.toString())) throw AppTextException(R.string.err_webpage_invalid_url)
            val proxy = route.proxy ?: route.proxySelector.select(current.toUri()).firstOrNull()
            val hopClient = if (proxy != null && proxy.type() != Proxy.Type.DIRECT) {
                if (!allowProxy) throw AppTextException(R.string.err_webpage_proxy_destination)
                // OkHttp resolves and validates the target first. The tunnel receives only that numeric address.
                client.newBuilder().connectionPool(ConnectionPool()).socketFactory(PublicPageProxySockets(proxy)).build()
            } else client
            val request = Request.Builder().url(current)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36")
                .header("Accept", "text/html,application/xhtml+xml,text/markdown,text/plain;q=0.9,*/*;q=0.5")
                .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
                .build()
            val response = hopClient.newCall(request).execute()
            if (!response.isRedirect) return response
            current = response.use {
                if (hop == 10) throw AppTextException(R.string.err_webpage_http, it.code)
                it.header("Location")?.let(current::resolve) ?: throw AppTextException(R.string.err_webpage_http, it.code)
            }
        }
        error("Unreachable redirect count")
    }

    private fun readBoundedBytes(input: java.io.InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        input.use { stream ->
            while (total < limit) {
                val read = stream.read(buf, 0, minOf(buf.size, limit - total))
                if (read <= 0) break
                out.write(buf, 0, read)
                total += read
            }
        }
        return out.toByteArray()
    }

    private fun isTextualMime(mime: String): Boolean =
        mime.startsWith("text/") ||
            mime == "application/xhtml+xml" ||
            mime == "application/xml" ||
            mime == "application/json" ||
            mime == "application/rss+xml" ||
            mime == "application/atom+xml"

    private fun selectMainContent(body: String): String {
        val article = ARTICLE_TAG_REGEX.findAll(body)
            .map { it.groupValues[1] }
            .maxByOrNull { stripTagsQuick(it).length }
        if (article != null && stripTagsQuick(article).length >= 200) return article

        val main = MAIN_TAG_REGEX.findAll(body)
            .map { it.groupValues[1] }
            .maxByOrNull { stripTagsQuick(it).length }
        if (main != null && stripTagsQuick(main).length >= 200) return main

        return body
    }

    private fun stripTagsQuick(html: String): String =
        html.replace(ANY_TAG_REGEX, " ").replace(MULTI_SPACE_REGEX, " ").trim()

    private fun extractTitle(html: String): String {
        val og = OG_TITLE_REGEX.find(html)?.groupValues?.get(1)
            ?: OG_TITLE_REV_REGEX.find(html)?.groupValues?.get(1)
        val raw = og?.takeIf { it.isNotBlank() }
            ?: TITLE_TAG_REGEX.find(html)?.groupValues?.get(1).orEmpty()
        return DocumentTextExtractors.decodeXmlEntities(raw.replace(ANY_TAG_REGEX, ""))
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
    }

    private fun extractMetaDescription(html: String): String {
        val raw = META_DESC_REGEX.find(html)?.groupValues?.get(1)
            ?: META_DESC_REV_REGEX.find(html)?.groupValues?.get(1)
            ?: return ""
        return DocumentTextExtractors.decodeXmlEntities(raw)
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
    }

    private fun htmlFragmentToMarkdown(fragment: String): String {
        var s = fragment
        s = HEADING_REGEX.replace(s) { m ->
            val level = m.groupValues[1].toIntOrNull()?.coerceIn(1, 6) ?: 2
            val inner = m.groupValues[2].replace(ANY_TAG_REGEX, "").trim()
            if (inner.isEmpty()) "" else "\n\n${"#".repeat(level)} $inner\n\n"
        }
        s = LI_OPEN_REGEX.replace(s, "\n- ")
        s = BR_REGEX.replace(s, "\n")
        s = BLOCK_CLOSE_REGEX.replace(s, "\n\n")
        s = ROW_CLOSE_REGEX.replace(s, "\n")
        s = CELL_CLOSE_REGEX.replace(s, " | ")
        s = ANY_TAG_REGEX.replace(s, "")
        s = DocumentTextExtractors.decodeXmlEntities(s)
        return DocumentTextExtractors.cleanMultilineText(s)
    }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw.replace(INVALID_FILENAME_REGEX, " ").replace(MULTI_SPACE_REGEX, " ").trim()
        return cleaned.take(40).ifBlank { "webpage" }
    }

    private fun trimTrailingPunctuation(url: String): String {
        var end = url.length
        while (end > 0) {
            val ch = url[end - 1]
            val shouldTrim = ch in TRAILING_PUNCT ||
                (ch == ')' && url.substring(0, end).count { it == '(' } < url.substring(0, end).count { it == ')' })
            if (!shouldTrim) break
            end--
        }
        return url.substring(0, end)
    }

    private fun isPrivateOrLoopbackLiteral(host: String): Boolean {
        val clean = host.trim('[', ']')
        if (':' !in clean && !clean.all { it in '0'..'9' || it == '.' }) return false
        // Bracketed IPv6 and numeric IPv4 literals do not need a DNS lookup.
        return runCatching { !isPublicAddress(InetAddress.getByName(clean)) }.getOrDefault(true)
    }

    internal fun isPublicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress) return false
        val b = address.address.map { it.toInt() and 255 }
        if (b.size == 16) {
            if (b[0] !in 0x20..0x3f || (b[0] == 0x20 && b[1] == 0x02)) return false
            return !(b[0] == 0x20 && b[1] == 1 && (b[2] < 2 || (b[2] == 0x0d && b[3] == 0xb8)))
        }
        return when (b[0]) {
            0, in 224..255 -> false
            100 -> b[1] !in 64..127
            192 -> !(b[1] == 0 && (b[2] == 0 || b[2] == 2) || b[1] == 88 && b[2] == 99)
            198 -> b[1] !in 18..19 && !(b[1] == 51 && b[2] == 100)
            203 -> !(b[1] == 0 && b[2] == 113)
            else -> true
        }
    }

    private val URL_REGEX = Regex("""https?://[^\s<>"，。；：！？、【】《》「」『』（）]+""", RegexOption.IGNORE_CASE)
    private const val TRAILING_PUNCT = ".,;:!?\"'，。；：！？、】》」』）"

    private val HTML_COMMENT_REGEX = Regex("""<!--[\s\S]*?-->""")
    private val NOISE_TAG_BLOCK_REGEX = Regex(
        """<(script|style|noscript|template|svg|iframe|nav|header|footer|aside|form|button)\b[^>]*>[\s\S]*?</\1>""",
        RegexOption.IGNORE_CASE,
    )
    private val BODY_TAG_REGEX = Regex("""<body\b[^>]*>([\s\S]*?)</body>""", RegexOption.IGNORE_CASE)
    private val ARTICLE_TAG_REGEX = Regex("""<article\b[^>]*>([\s\S]*?)</article>""", RegexOption.IGNORE_CASE)
    private val MAIN_TAG_REGEX = Regex("""<main\b[^>]*>([\s\S]*?)</main>""", RegexOption.IGNORE_CASE)
    private val TITLE_TAG_REGEX = Regex("""<title\b[^>]*>([\s\S]*?)</title>""", RegexOption.IGNORE_CASE)
    private val OG_TITLE_REGEX = Regex("""<meta\b[^>]*property\s*=\s*["']og:title["'][^>]*content\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val OG_TITLE_REV_REGEX = Regex("""<meta\b[^>]*content\s*=\s*["']([^"']+)["'][^>]*property\s*=\s*["']og:title["']""", RegexOption.IGNORE_CASE)
    private val META_DESC_REGEX = Regex("""<meta\b[^>]*name\s*=\s*["']description["'][^>]*content\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val META_DESC_REV_REGEX = Regex("""<meta\b[^>]*content\s*=\s*["']([^"']+)["'][^>]*name\s*=\s*["']description["']""", RegexOption.IGNORE_CASE)

    private val HEADING_REGEX = Regex("""<h([1-6])\b[^>]*>([\s\S]*?)</h\1>""", RegexOption.IGNORE_CASE)
    private val LI_OPEN_REGEX = Regex("""<li\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val BR_REGEX = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
    private val BLOCK_CLOSE_REGEX = Regex("""</(?:p|div|section|article|blockquote|pre|ul|ol|dl)>""", RegexOption.IGNORE_CASE)
    private val ROW_CLOSE_REGEX = Regex("""</tr>""", RegexOption.IGNORE_CASE)
    private val CELL_CLOSE_REGEX = Regex("""</(?:td|th)>""", RegexOption.IGNORE_CASE)
    private val ANY_TAG_REGEX = Regex("""<[^>]+>""")
    private val MULTI_SPACE_REGEX = Regex("""\s+""")
    private val INVALID_FILENAME_REGEX = Regex("""[\\/:*?"<>|\r\n\t]+""")
}
