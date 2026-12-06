package com.simplechat.app.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.data.Attachment
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkupExportTest {
    @Test fun disjointMarksReachBothPositionsInTheScaledSecondImage() = runBlocking {
        val bitmap = Bitmap.createBitmap(3000, 1500, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        val bytes = ByteArrayOutputStream().use { out ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
            out.toByteArray()
        }
        bitmap.recycle()
        val source = Attachment(Attachment.Kind.IMAGE, "sheet.png", "image/png", Base64.getEncoder().encodeToString(bytes))
        val marks = listOf(0.25f, 0.75f).map { x ->
            MarkupStroke(listOf(NormPoint(x, 0.25f), NormPoint(x, 0.75f)))
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val result = requireNotNull(prepareMarkupSubmission("recolor", marks) {
            renderAnnotatedAttachment(context, source, marks)
        }?.annotatedAttachment)
        val jpeg = Base64.getDecoder().decode(result.data)
        val rendered = requireNotNull(BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size))
        try {
            assertEquals(1440, rendered.width)
            assertEquals(720, rendered.height)
            for (x in listOf(360, 1080)) {
                val pixel = rendered.getPixel(x, 360)
                assertTrue(Color.red(pixel) > Color.green(pixel) + 60)
            }
            assertTrue(Color.green(rendered.getPixel(720, 360)) > 230)
        } finally {
            rendered.recycle()
        }
        assertNull(prepareMarkupSubmission("recolor", marks) {
            renderAnnotatedAttachment(context, source.copy(data = ""), marks)
        })
    }
}
