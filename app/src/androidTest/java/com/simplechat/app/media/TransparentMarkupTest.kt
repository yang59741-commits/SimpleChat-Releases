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
import org.junit.Assert.assertTrue
import org.junit.Test

class TransparentMarkupTest {
    @Test fun transparentStickerKeepsAlphaOutsideTheMark() = runBlocking {
        val source = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
        val png = ByteArrayOutputStream().use { out ->
            source.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
        source.recycle()
        val attachment = Attachment(Attachment.Kind.IMAGE, "sticker.png", "image/png", Base64.getEncoder().encodeToString(png))
        val mark = MarkupStroke(listOf(NormPoint(.25f, .5f), NormPoint(.75f, .5f)))
        val result = requireNotNull(renderAnnotatedAttachment(InstrumentationRegistry.getInstrumentation().targetContext, attachment, listOf(mark)))
        assertEquals("image/png", result.mime)
        val bytes = Base64.getDecoder().decode(result.data)
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        try {
            assertEquals(0, Color.alpha(bitmap.getPixel(1, 1)))
            assertTrue(Color.alpha(bitmap.getPixel(40, 40)) > 0)
        } finally {
            bitmap.recycle()
        }
    }
}
