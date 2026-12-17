package com.simplechat.app.ui.chat

import com.simplechat.app.data.Attachment
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageFileAttachmentTest {
    @Test fun fixedShelfFillsFirstRowThenSharesOverflowAcrossTwoRows() {
        val mixed = listOf(40, 40, 94, 38, 40)
        assertEquals(1, shelfSplit(listOf(94), available = 260, gap = 2))
        assertEquals(5, shelfSplit(mixed, available = 260, gap = 2))
        assertEquals(4, shelfSplit(mixed, available = 259, gap = 2))
        assertEquals(3, shelfSplit(mixed, available = 198, gap = 2))
        assertEquals(5, shelfSplit(List(10) { 40 }, available = 170, gap = 2))
        assertEquals(2, shelfSplit(listOf(94, 40, 40, 40, 40), available = 106, gap = 2))
    }

    @Test fun longBookTitlesKeepAllTextForLayoutAndKeepTheFormatSeparate() {
        val title = "海岸旅行手记.旧灯塔和海边小镇的三天.第十二期.修订版"
        val file = Attachment(Attachment.Kind.TEXT, "$title.DoCx", "text/plain", "notes")
        assertEquals(MessageFileLabel(title, "DOCX"), file.messageFileLabel())
        assertEquals(MessageFileLabel(title, "MD"), file.copy(name = "$title.markdown").messageFileLabel())
        assertEquals(MessageFileLabel(".env", "TXT"), file.copy(name = ".env").messageFileLabel())
        assertEquals(MessageFileLabel("手记.2026", "TXT"), file.copy(name = "手记.2026").messageFileLabel())
    }

    @Test fun extensionlessOriginalsUseTheActualFileType() {
        for ((mime, format) in listOf("application/pdf" to "PDF", "audio/mp4" to "M4A", "video/quicktime" to "MOV")) {
            val file = Attachment(Attachment.Kind.ORIGINAL, "海边", mime, "", path = "stored")
            assertEquals(MessageFileLabel("海边", format), file.messageFileLabel())
        }
    }

    @Test fun filmstripSamplesEachThirdEvenWhenTheClipIsLessThanOneSecond() {
        assertArrayEquals(longArrayOf(50_000, 150_000, 250_000), filmstripTimesUs(300))
        assertTrue(filmstripTimesUs(0).isEmpty())
        assertTrue(filmstripTimesUs(-1).isEmpty())
    }
}
