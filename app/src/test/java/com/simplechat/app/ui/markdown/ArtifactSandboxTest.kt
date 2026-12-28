package com.simplechat.app.ui.markdown

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtifactSandboxTest {

    @Test
    fun `detects previewable languages case insensitively`() {
        assertTrue(ArtifactSandbox.isPreviewableLanguage("html"))
        assertTrue(ArtifactSandbox.isPreviewableLanguage("HTML"))
        assertTrue(ArtifactSandbox.isPreviewableLanguage("htm"))
        assertTrue(ArtifactSandbox.isPreviewableLanguage("svg"))
        assertFalse(ArtifactSandbox.isPreviewableLanguage("kotlin"))
        assertFalse(ArtifactSandbox.isPreviewableLanguage("mermaid"))
        assertFalse(ArtifactSandbox.isPreviewableLanguage(null))
    }

    @Test
    fun `injects strict csp into svg html fragments and full html docs`() {
        val svgDoc = ArtifactSandbox.wrapDocument("<svg><circle r='10'/></svg>", "svg", dark = false)
        assertTrue(svgDoc.contains(ArtifactSandbox.STRICT_CSP))
        assertTrue(svgDoc.contains("svg-stage"))
        assertTrue(svgDoc.contains("#FBF8F1"))

        val fullDoc = ArtifactSandbox.wrapDocument(
            "<!DOCTYPE html><html><head><title>Demo</title></head><body><h1>Hi</h1></body></html>",
            "html",
            dark = true,
        )
        assertTrue(fullDoc.contains(ArtifactSandbox.STRICT_CSP))
        assertTrue(fullDoc.contains("<h1>Hi</h1>"))
    }

    @Test
    fun `full documents receive low specificity paper and ink before author styles`() {
        for (source in listOf(
            "<html><head><style>body{color:orange}</style></head><body>Hi</body></html>",
            "<html><body>Hi</body></html>",
            "<!DOCTYPE html><body>Hi</body>",
        )) {
            val result = ArtifactSandbox.wrapDocument(source, "html", dark = true, bgHex = "#24211A", fgHex = "#FFEEDD")
            assertTrue(result.contains(":where(:root){color-scheme:dark}"))
            assertTrue(result.contains(":where(html,body){background:#24211A;color:#FFEEDD}"))
            assertTrue(result.indexOf(ArtifactSandbox.STRICT_CSP) < result.indexOf(":where(:root)"))
            assertTrue(result.indexOf(":where(:root)") < result.indexOf("<body>"))
            if (source.contains("orange")) assertTrue(result.indexOf("#FFEEDD") < result.indexOf("orange"))
        }
    }

    @Test
    fun injectsOnlyAfterTheRealHeadIncludingQuotedAttributes() {
        val shell = """<!DOCTYPE html><!-- <head> --><html lang="en" data-example="<head>">""" +
            """<!-- <head title="demo"> --><HEAD data-a='a>b' data-b="c>d">"""
        val html = ArtifactSandbox.wrapDocument("$shell<title>Title</title></head></html>", "html", false)
        assertTrue(html.startsWith(shell + "\n<meta http-equiv=\"Content-Security-Policy\""))
        assertTrue(html.indexOf(ArtifactSandbox.STRICT_CSP) < html.indexOf("<title>"))
    }

    @Test
    fun policyPrecedesAuthorContentEvenWithMisleadingTagsOrUnfinishedMarkup() {
        for ((source, firstContent) in listOf(
            """<!-- <html><head> --> <div data-markup="<head>">hello</div>""" to "<!--",
            """<html><script>const sample = '<head>'</script></html>""" to "<script>const",
            """<!doctype html><html><head title="broken><head>""" to "<head title=",
            """<html><!---><style>body{color:blue}</style><!-- <head> -->""" to "<!--->",
        )) {
            val html = ArtifactSandbox.wrapDocument(source, "html", false)
            val policy = html.indexOf(ArtifactSandbox.STRICT_CSP)
            assertTrue(policy in 0 until html.indexOf(firstContent))
        }
    }

    @Test
    fun `blocks external and file urls inside sandbox`() {
        assertTrue(ArtifactSandbox.isAllowedSandboxUrl("about:blank"))
        assertTrue(ArtifactSandbox.isAllowedSandboxUrl("data:image/png;base64,AAA"))
        assertTrue(ArtifactSandbox.isAllowedSandboxUrl("blob:null/abc"))
        assertFalse(ArtifactSandbox.isAllowedSandboxUrl("https://evil.example/script.js"))
        assertFalse(ArtifactSandbox.isAllowedSandboxUrl("http://127.0.0.1:8080/"))
        assertFalse(ArtifactSandbox.isAllowedSandboxUrl("file:///etc/hosts"))
        assertFalse(ArtifactSandbox.isAllowedSandboxUrl("content://com.example/secret"))
    }
}
