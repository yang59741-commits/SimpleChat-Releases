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
