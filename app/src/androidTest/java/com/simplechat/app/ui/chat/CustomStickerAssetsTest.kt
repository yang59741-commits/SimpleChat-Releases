package com.simplechat.app.ui.chat

import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.AttachmentFiles
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CustomStickerAssetsTest {
    @Test fun chatStickersKeepTheirShapeAndUseLocalFramingForOpaqueFiles() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(app.cacheDir, "sticker-test-${UUID.randomUUID()}").apply { mkdirs() }
        val context = object : ContextWrapper(app) {
            override fun getFilesDir(): File = root
        }
        val registry = AlieStickers.customFlow.value
        val bitmap = Bitmap.createBitmap(2048, 1024, Bitmap.Config.ARGB_8888)
        fun bytes() = ByteArrayOutputStream().use { stream ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
            stream.toByteArray()
        }
        try {
            val store = CustomStickerStore(root)
            val paper = Paint().apply { color = Color.WHITE }
            val canvas = Canvas(bitmap)
            canvas.drawRect(512f, 128f, 1536f, 896f, paper)
            paper.color = Color.BLUE
            canvas.drawRect(576f, 192f, 1472f, 832f, paper)
            val image = Attachment(Attachment.Kind.IMAGE, "test.png", "image/png", Base64.getEncoder().encodeToString(bytes()))
            val first = store.saveChatSticker(context, image, " Blue ")
            assertEquals("Blue", first.label)
            val transparent = BitmapFactory.decodeFile(File(store.dir, first.file).path)
            try {
                assertEquals(512, transparent.width)
                assertEquals(512, transparent.height)
                assertEquals(Color.BLUE, transparent.getPixel(256, 256))
                assertEquals(Color.WHITE, transparent.getPixel(135, 256))
                assertEquals(Color.TRANSPARENT, transparent.getPixel(125, 256))
                assertEquals(Color.TRANSPARENT, transparent.getPixel(256, 155))
            } finally {
                transparent.recycle()
            }
            bitmap.eraseColor(Color.RED)
            val stored = image.copy(data = "", path = requireNotNull(AttachmentFiles.save(context, bytes(), image.mime)))
            val second = store.saveChatSticker(context, stored, "Red")
            val framed = BitmapFactory.decodeFile(File(store.dir, second.file).path)
            try {
                assertEquals(512, framed.width)
                assertEquals(Color.TRANSPARENT, framed.getPixel(0, 0))
                assertEquals(Color.RED, framed.getPixel(256, 256))
            } finally {
                framed.recycle()
            }
            assertEquals(listOf(first, second), store.snapshotForBackup()?.stickers)
            assertEquals(listOf(first, second), CustomStickerStore(root).read())
        } finally {
            bitmap.recycle()
            AlieStickers.setCustomStickers(registry)
            root.deleteRecursively()
        }
    }

    @Test fun onlyPaidExtractionCanKeepAnOpaqueResultWithRoundedCorners() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(app.cacheDir, "sticker-test-${UUID.randomUUID()}").apply { mkdirs() }
        val registry = AlieStickers.customFlow.value
        val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.BLUE)
            val bytes = ByteArrayOutputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                it.toByteArray()
            }
            val store = CustomStickerStore(root)
            assertThrows(IllegalArgumentException::class.java) { store.saveProcessedPng("Blue", bytes) }
            val image = Attachment(Attachment.Kind.IMAGE, "test.png", "image/png", Base64.getEncoder().encodeToString(bytes))
            val paid = store.saveExtractedSticker("Blue", image)
            assertEquals(listOf(paid), CustomStickerStore(root).read())
            val saved = BitmapFactory.decodeFile(File(store.dir, paid.file).path)
            try {
                assertEquals(Color.TRANSPARENT, saved.getPixel(0, 0))
                assertEquals(Color.BLUE, saved.getPixel(256, 256))
            } finally { saved.recycle() }
        } finally {
            bitmap.recycle()
            AlieStickers.setCustomStickers(registry)
            root.deleteRecursively()
        }
    }

    @Test fun onlyTransparentExtractsAreAddedAndTheirOutlineSurvivesReopening() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(app.cacheDir, "sticker-test-${UUID.randomUUID()}").apply { mkdirs() }
        val registry = AlieStickers.customFlow.value
        val bmp = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        fun bytes() = ByteArrayOutputStream().use { out ->
            check(bmp.compress(Bitmap.CompressFormat.PNG, 100, out))
            out.toByteArray()
        }
        try {
            val store = CustomStickerStore(root)
            bmp.eraseColor(Color.BLUE)
            assertThrows(IllegalArgumentException::class.java) { store.saveProcessedPng("Blue", bytes()) }
            assertTrue(store.read().isEmpty())
            bmp.setPixel(0, 0, Color.TRANSPARENT)
            val art = store.saveProcessedPng("Blue", bytes())
            assertEquals(listOf(art), CustomStickerStore(root).read())
            val saved = BitmapFactory.decodeFile(File(store.dir, art.file).path)
            try {
                assertEquals(512, saved.width)
                assertEquals(0, Color.alpha(saved.getPixel(0, 0)))
            } finally { saved.recycle() }
        } finally {
            bmp.recycle()
            AlieStickers.setCustomStickers(registry)
            root.deleteRecursively()
        }
    }
}
