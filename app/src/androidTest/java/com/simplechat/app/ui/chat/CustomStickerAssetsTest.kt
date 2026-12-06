package com.simplechat.app.ui.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class CustomStickerAssetsTest {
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
