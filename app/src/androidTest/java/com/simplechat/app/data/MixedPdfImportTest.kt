package com.simplechat.app.data

import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class MixedPdfImportTest {
    @Test
    fun textCoverAndGraphicPageAreBothAttached() {
        assumeTrue(android.os.Build.VERSION.SDK_INT >= 35)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File.createTempFile("mixed-document", ".pdf", context.cacheDir)
        try {
            val pdf = PdfDocument()
            try {
                val cover = pdf.startPage(PdfDocument.PageInfo.Builder(600, 800, 1).create())
                cover.canvas.drawText("Meeting notes and supporting chart for the quarterly report", 20f, 50f, Paint())
                pdf.finishPage(cover)
                val chart = pdf.startPage(PdfDocument.PageInfo.Builder(600, 800, 2).create())
                chart.canvas.drawRect(30f, 60f, 200f, 400f, Paint())
                pdf.finishPage(chart)
                file.outputStream().use { pdf.writeTo(it) }
            } finally {
                pdf.close()
            }
            val result = runBlocking { AttachmentImport.document(context, Uri.fromFile(file)).getOrThrow() }
            assertTrue(result.attachments.single { it.kind == Attachment.Kind.TEXT }.data.contains("Meeting notes"))
            assertEquals(1, result.attachments.count { it.kind == Attachment.Kind.IMAGE })
        } finally {
            file.delete()
        }
    }
}
