package com.simplechat.app.data.import

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentTextExtractorsTest {

    private fun buildZip(entries: Map<String, String>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    @Test
    fun `extracts epub in opf spine order and strips script and head`() {
        val zip = buildZip(
            mapOf(
                "META-INF/container.xml" to """
                    <container><rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>
                """.trimIndent(),
                "OEBPS/content.opf" to """
                    <package>
                      <manifest>
                        <item id="c2" href="text/ch2.xhtml" media-type="application/xhtml+xml"/>
                        <item id="c1" href="text/ch1.xhtml" media-type="application/xhtml+xml"/>
                      </manifest>
                      <spine>
                        <itemref idref="c1"/>
                        <itemref idref="c2"/>
                      </spine>
                    </package>
                """.trimIndent(),
                "OEBPS/text/ch1.xhtml" to """
                    <html><head><title>Ignored</title><style>p{color:red}</style></head>
                    <body><h1>Chapter 1</h1><p>Hello &amp; welcome.</p><script>alert(1)</script></body></html>
                """.trimIndent(),
                "OEBPS/text/ch2.xhtml" to """
                    <html><body><p>Second chapter text.</p></body></html>
                """.trimIndent(),
            ),
        )

        val result = DocumentTextExtractors.extractZip(zip)
        assertNotNull(result)
        assertEquals(DocumentTextExtractors.Format.EPUB, result!!.format)
        assertEquals(2, result.sectionCount)
        assertTrue(result.text.indexOf("Chapter 1") < result.text.indexOf("Second chapter text."))
        assertTrue(result.text.contains("Hello & welcome."))
        assertFalse(result.text.contains("alert(1)"))
        assertFalse(result.text.contains("color:red"))
    }

    @Test
    fun `extracts pptx slides in numeric order with speaker notes`() {
        val zip = buildZip(
            mapOf(
                "ppt/slides/slide10.xml" to "<p:sld><a:p><a:r><a:t>Slide Ten</a:t></a:r></a:p></p:sld>",
                "ppt/slides/slide2.xml" to "<p:sld><a:p><a:r><a:t>Slide Two</a:t></a:r></a:p></p:sld>",
                "ppt/slides/slide1.xml" to "<p:sld><a:p><a:r><a:t>Title &lt;1&gt;</a:t></a:r></a:p></p:sld>",
                "ppt/notesSlides/notesSlide1.xml" to "<p:notes><a:p><a:r><a:t>Remember pause</a:t></a:r></a:p></p:notes>",
            ),
        )

        val result = DocumentTextExtractors.extractZip(zip)
        assertNotNull(result)
        assertEquals(DocumentTextExtractors.Format.PPTX, result!!.format)
        assertEquals(3, result.sectionCount)
        val idx1 = result.text.indexOf("Title <1>")
        val idx2 = result.text.indexOf("Slide Two")
        val idx10 = result.text.indexOf("Slide Ten")
        assertTrue(idx1 in 0 until idx2 && idx2 < idx10)
        assertTrue(result.text.contains("Remember pause"))
    }

    @Test
    fun `extracts xlsx shared strings inline strings and sparse columns`() {
        val zip = buildZip(
            mapOf(
                "xl/sharedStrings.xml" to """
                    <sst><si><t>Name</t></si><si><t>Score</t></si><si><r><t>Ali</t></r><r><t>ce</t></r></si></sst>
                """.trimIndent(),
                "xl/workbook.xml" to """
                    <workbook><sheets><sheet name="Grades" sheetId="1" r:id="rId1"/></sheets></workbook>
                """.trimIndent(),
                "xl/_rels/workbook.xml.rels" to """
                    <Relationships><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>
                """.trimIndent(),
                "xl/worksheets/sheet1.xml" to """
                    <worksheet><sheetData>
                      <row r="1"><c r="A1" t="s"><v>0</v></c><c r="C1" t="s"><v>1</v></c></row>
                      <row r="2"><c r="A2" t="s"><v>2</v></c><c r="C2"><v>98</v></c><c r="D2" t="inlineStr"><is><t>Pass</t></is></c></row>
                    </sheetData></worksheet>
                """.trimIndent(),
            ),
        )

        val result = DocumentTextExtractors.extractZip(zip)
        assertNotNull(result)
        assertEquals(DocumentTextExtractors.Format.XLSX, result!!.format)
        assertTrue(result.text.contains("--- Sheet: Grades ---"))
        assertTrue(result.text.contains("Name |  | Score"))
        assertTrue(result.text.contains("Alice |  | 98 | Pass"))
    }

    @Test
    fun `gracefully truncates oversized zip document and returns null for plain zip`() {
        val plainZip = buildZip(mapOf("notes/readme.txt" to "hello"))
        assertNull(DocumentTextExtractors.extractZip(plainZip))

        val longSlide = buildZip(
            mapOf("ppt/slides/slide1.xml" to "<p:sld><a:p><a:r><a:t>${"a".repeat(200)}</a:t></a:r></a:p></p:sld>"),
        )
        val clipped = DocumentTextExtractors.extractZip(longSlide, maxChars = 50)
        assertNotNull(clipped)
        assertTrue(clipped!!.truncated)
        assertEquals(50, clipped.text.length)
        assertTrue(clipped.totalChars > 50)
    }
    @Test
    fun reorderedPresentationUsesLinkedSlideAndSpeakerNotes() {
        fun text(value: String) = "<a:p><a:r><a:t>$value</a:t></a:r></a:p>"
        fun rel(id: String, type: String, target: String) =
            """<Relationship Id="$id" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/$type" Target="$target"/>"""
        val zip = buildZip(mapOf(
            "ppt/presentation.xml" to """<p:sldIdLst><p:sldId r:id="second"/><p:sldId r:id="first"/></p:sldIdLst>""",
            "ppt/_rels/presentation.xml.rels" to rel("first", "slide", "slides/slide1.xml") + rel("second", "slide", "slides/slide2.xml"),
            "ppt/slides/slide1.xml" to text("Closing"),
            "ppt/slides/slide2.xml" to text("Opening"),
            "ppt/slides/_rels/slide2.xml.rels" to rel("notes", "notesSlide", "../notesSlides/notesSlide1.xml"),
            "ppt/notesSlides/notesSlide1.xml" to text("Introduce the topic"),
        ))
        assertEquals("--- Slide 1 ---\nOpening\n[Notes]\nIntroduce the topic\n\n--- Slide 2 ---\nClosing",
            DocumentTextExtractors.extractZip(zip)?.text)
    }

    @Test
    fun styledBlanksAndFarColumnsPreserveCellAddresses() {
        val rows = DocumentTextExtractors.parseWorksheetRows(
            """<row/><row><c r="A2" s="1"/><c r="B2"><v>12</v></c></row><row><c r="BM3"><v>65</v></c><c r="XFD3"><v>last</v></c></row>""",
            emptyList(),
        )
        assertEquals(listOf("", "12"), rows.first())
        assertEquals(listOf("BM: 65", "XFD: last"), rows.last())
    }

    @Test(expected = DocumentTextExtractors.ArchiveLimitExceeded::class)
    fun archiveEntryLimitIsReportedEvenWhenSomeSlidesWereRead() {
        val entries = mutableMapOf("ppt/slides/slide1.xml" to "<a:p><a:t>Introduction</a:t></a:p>")
        repeat(1024) { entries["ppt/media/photo$it.txt"] = "Image caption" }
        DocumentTextExtractors.extractZip(buildZip(entries))
    }
}
