package com.simplechat.app.media.offline

import com.simplechat.app.ui.chat.AlieSticker
import com.simplechat.app.ui.chat.AlieStickers
import com.simplechat.app.ui.chat.appendOfflineTranscript
import com.simplechat.app.ui.chat.withDraftSticker
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class OfflineInputRegressionTest {
    @Test
    fun recordingCompletesAtTheLimitWithoutAnExtraRead() {
        var next = 0
        val lengths = mutableListOf<Int>()
        val pcm = readOfflinePcm(4, 10, { false }) { chunk, length ->
            lengths += length
            repeat(length) { chunk[it] = (next++).toByte() }
            length
        }
        assertEquals(listOf(4, 4, 2), lengths)
        assertArrayEquals(ByteArray(10) { it.toByte() }, pcm)
    }

    @Test
    fun interruptingABlockedReadKeepsTheCapturedPrefix() {
        var stopping = false
        var first = true
        val pcm = readOfflinePcm(4, 10, { stopping }) { chunk, _ ->
            if (first) {
                first = false
                chunk[0] = 42
                1
            } else {
                stopping = true
                -3
            }
        }
        assertArrayEquals(byteArrayOf(42), pcm)
    }

    @Test
    fun transcriptUsesCurrentTextAndKeepsCurrentStickerLast() {
        val previous = AlieStickers.customFlow.value
        val sticker = AlieSticker(id = "custom_hug", label = "抱抱", englishLabel = "hug", customFile = "custom_hug.png")
        AlieStickers.setCustomStickers(listOf(sticker))
        try {
            val updated = withDraftSticker("edited while waiting", sticker)
            assertEquals(withDraftSticker("edited while waiting spoken", sticker), appendOfflineTranscript(updated, "spoken"))
            assertEquals("spoken", appendOfflineTranscript("", "spoken"))
        } finally {
            AlieStickers.setCustomStickers(previous)
        }
    }
}
