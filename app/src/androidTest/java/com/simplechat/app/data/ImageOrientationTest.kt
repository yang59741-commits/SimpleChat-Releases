package com.simplechat.app.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.zine.ZineStore
import java.io.File
import java.io.IOException
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ImageOrientationTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    @get:Rule val temp = TemporaryFolder(context.cacheDir)

    // Six grayscale tiles in reading order. Sample their centers to tolerate JPEG rounding.
    private fun jpeg(orientation: Int): File {
        val file = temp.newFile("orientation-$orientation.jpg")
        val pixels = IntArray(48 * 32) { i ->
            val tile = (i / 48 / 16) * 3 + (i % 48 / 16)
            val gray = 20 + 40 * tile
            Color.rgb(gray, gray, gray)
        }
        val bitmap = Bitmap.createBitmap(pixels, 48, 32, Bitmap.Config.ARGB_8888)
        try {
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
        ExifInterface(file.absolutePath).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
            setAttribute(ExifInterface.TAG_ARTIST, "Fixture")
            saveAttributes()
        }
        return file
    }

    private fun tiles(bitmap: Bitmap): String = try {
        (8 until bitmap.height step 16).joinToString("/") { y ->
            (8 until bitmap.width step 16).joinToString("") { x ->
                val tile = Color.red(bitmap.getPixel(x, y)) / 40
                ('A' + tile).toString()
            }
        }
    } finally {
        bitmap.recycle()
    }

    @Test fun importAndJournalCoverEachApplyAllEightOrientationsOnce() = runBlocking {
        val store = ZineStore(temp.root)
        val expected = listOf("ABC/DEF", "CBA/FED", "FED/CBA", "DEF/ABC", "AD/BE/CF", "DA/EB/FC", "FC/EB/DA", "CF/BE/AD")
        for ((index, order) in expected.withIndex()) {
            val source = jpeg(index + 1)
            assertEquals("Fixture", ExifInterface(source.absolutePath).getAttribute(ExifInterface.TAG_ARTIST))
            val imported = AttachmentImport.decodeImage(context, Uri.fromFile(source))
            assertEquals("Import EXIF ${index + 1}", order, tiles(imported))

            val attachment = Attachment(
                Attachment.Kind.IMAGE, source.name, "image/jpeg", Base64.getEncoder().encodeToString(source.readBytes()),
            )
            val name = store.saveCoverImage("2026-W10", attachment)
            val cover = requireNotNull(store.coverFile(name))
            assertEquals("Cover EXIF ${index + 1}", order, tiles(requireNotNull(BitmapFactory.decodeFile(cover.path))))
            val metadata = ExifInterface(cover.absolutePath)
            assertNull(metadata.getAttribute(ExifInterface.TAG_ARTIST))
            val tag = metadata.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED)
            assertTrue(tag == ExifInterface.ORIENTATION_UNDEFINED || tag == ExifInterface.ORIENTATION_NORMAL)
        }
    }

    @Test fun unreadableOrTruncatedExifLeavesDecodedPixelsAlone() {
        val truncated = byteArrayOf(-1, -40, -1, -31, 0, 64, 69, 120, 105, 102, 0, 0, 73, 73)
        assertNull(exifOrientationMatrix { truncated.inputStream() })
        assertNull(exifOrientationMatrix { throw IOException("unavailable metadata") })
    }
}
