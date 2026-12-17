package com.simplechat.app.data

import java.nio.charset.Charset
import org.junit.Assert.*
import org.junit.Test

class ImportCharsetsTest {
    @Test fun detectsBomAndChineseLegacyEncodings() {
        val text = "文档与表格"
        assertEquals(text, decodePlainText(text.toByteArray(Charsets.UTF_16)))
        assertEquals(text, decodePlainText(text.toByteArray(Charset.forName("GB18030"))))
        assertTrue(runCatching { decodePlainText(byteArrayOf(0, 1, 2)) }.isFailure)
    }

    @Test fun webEncodingUsesTransportBeforeMetaAndHonorsByteLimit() {
        val html = "<meta charset=gb18030><p>文档</p>"
        val bytes = html.toByteArray(Charset.forName("GB18030"))
        assertEquals(html, decodeWebBody(bytes + 0, bytes.size, null))
        assertEquals(html, decodeWebBody(html.toByteArray(), 999, Charsets.UTF_8))
    }

    @Test fun rangeIsInclusiveAndBounded() {
        assertEquals(18..29, AttachmentImport.parsePdfRange("18–29", 100))
        assertEquals(81..81, AttachmentImport.parsePdfRange("81", 100))
        assertNull(AttachmentImport.parsePdfRange("18-30", 100))
        assertNull(AttachmentImport.parsePdfRange("0-12", 100))
    }
}
