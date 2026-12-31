package com.simplechat.app.media

import android.graphics.BitmapFactory
import androidx.test.platform.app.InstrumentationRegistry
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatStickerAssetsTest {
    @Test fun nativeStickersReachTheMultiImageBodyAsTransparentWebp() = runBlocking {
        val body = stickerBody("doubao-seedream-5-5", transparent = false)
        val images = body.getValue("image").jsonArray
        assertEquals(5, images.size)
        images.forEach { checkAlpha(it.jsonPrimitive.content, "image/webp") }
    }

    @Test fun transparentProRequestUsesOneDecodablePng() = runBlocking {
        val body = stickerBody("doubao-seedream-5-0-pro", transparent = true)
        assertEquals("transparent", body.getValue("background").jsonPrimitive.content)
        checkAlpha(body.getValue("image").jsonPrimitive.content, "image/png")
    }

    private suspend fun stickerBody(model: String, transparent: Boolean): kotlinx.serialization.json.JsonObject {
        val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets
        val config = MediaConfig(imageModel = model)
        var captured: PendingImageProposal? = null
        val tools = ChatImageTools.enhanced(
            userText = "画一张阿烈开心的表情包",
            slots = emptyMap(),
            hasRecentImage = false,
            pricingModel = ImageOptions.pricingModel(config),
            stickerLoader = { id, png -> loadChatStickerReference(assets, id, png) },
            onPendingProposal = { captured = it },
            generate = { error("No generation before confirmation") },
        )
        tools.execute("generate_image", """{"prompt":"开心","transparent":$transparent}""")
        val request = requireNotNull(captured)
        assertTrue(request.isChatSticker)
        val names = if (transparent) listOf("alie_confused.png") else listOf(
            "alie_confused.webp", "alie_happy.webp", "alie_cheer.webp", "alie_ok.webp", "alie_hug.webp",
        )
        assertEquals(names, request.references.map { it.name })
        assertEquals(transparent, MediaApi.validateTransparentInput(config, request.options, request.references))
        return MediaApi.imageBody(config, request.prompt, request.references, request.options)
    }

    private fun checkAlpha(uri: String, mime: String) {
        assertTrue(uri.startsWith("data:$mime;base64,"))
        val bytes = Base64.getDecoder().decode(uri.substringAfter(','))
        val options = BitmapFactory.Options()
        val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options))
        try {
            assertEquals(mime, options.outMimeType)
            assertTrue(bitmap.hasAlpha())
        } finally {
            bitmap.recycle()
        }
    }
}
