package com.simplechat.app.data

import java.net.Proxy
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebPageExtractorTest {

    @Test
    fun `extracts public urls and strips trailing punctuation while blocking private hosts`() {
        val urls = WebPageExtractor.extractUrls(
            "帮我看看这篇 https://example.com/post/42，顺便对比 (https://docs.kotlinlang.org/api/)。忽略 http://127.0.0.1:8080/secret 和 http://192.168.1.5/admin",
        )
        assertEquals(
            listOf("https://example.com/post/42", "https://docs.kotlinlang.org/api/"),
            urls,
        )
        assertFalse(WebPageExtractor.isSafePublicUrl("http://localhost:3000/test"))
        assertFalse(WebPageExtractor.isSafePublicUrl("http://10.0.0.1/status"))
        assertFalse(WebPageExtractor.isSafePublicUrl("http://169.254.169.254/latest/meta-data/"))
    }

    @Test
    fun `extracts readable article markdown and removes scripts nav and footer`() {
        val bodyParagraph = "这是一段用于测试网页正文提取器的主文章内容，包含足够多的字数以便触发 article 优先选择逻辑。".repeat(6)
        val html = """
            <!doctype html>
            <html>
            <head>
              <title>测试文章标题</title>
              <meta name="description" content="文章摘要说明">
              <script>window.track()</script>
            </head>
            <body>
              <nav><a href="/">首页导航噪声</a></nav>
              <article>
                <h1>主标题</h1>
                <p>$bodyParagraph</p>
                <ul><li>要点一</li><li>要点二 &amp; 补充</li></ul>
              </article>
              <footer>版权声明页脚噪声</footer>
            </body>
            </html>
        """.trimIndent()

        val page = WebPageExtractor.extractReadablePage(html, "https://example.com/article")
        assertEquals("测试文章标题", page.title)
        assertTrue(page.markdown.contains("# 测试文章标题"))
        assertTrue(page.markdown.contains("> 文章摘要说明"))
        assertTrue(page.markdown.contains("- 要点一"))
        assertTrue(page.markdown.contains("- 要点二 & 补充"))
        assertFalse(page.markdown.contains("首页导航噪声"))
        assertFalse(page.markdown.contains("版权声明页脚噪声"))
        assertFalse(page.markdown.contains("window.track"))
    }
    @Test
    fun keepsUnicodePathsAndDomainNamesBeginningWithFd() {
        assertEquals(listOf("https://fda.gov/中文/文章"), WebPageExtractor.extractUrls("链接 https://fda.gov/中文/文章。"))
    }

    @Test
    fun publicRedirectsResolveRelativeLocationsWithoutNetworkAccess() {
        val paths = mutableListOf<String>()
        val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).addInterceptor {
            val request = it.request()
            paths += request.url.encodedPath
            val builder = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .body("article".toResponseBody())
            if (paths.size == 1) builder.code(302).message("Found").header("Location", "latest").build()
            else builder.code(200).message("OK").build()
        }.build()
        WebPageExtractor.openPublicPage(client, "https://example.org/news/index".toHttpUrl()).use {
            assertEquals(200, it.code)
            assertEquals(listOf("/news/index", "/news/latest"), paths)
        }
    }
}
