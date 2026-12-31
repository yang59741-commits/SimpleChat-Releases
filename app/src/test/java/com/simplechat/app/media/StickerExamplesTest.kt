package com.simplechat.app.media

import com.simplechat.app.ui.chat.AlieStickers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StickerExamplesTest {
    private fun stickerEmotionIds(text: String) = stickerExampleIds(text, 5).drop(3)

    @Test fun smallBudgetsKeepAnOpenEyeViewAlongsideTheRequestedAction() {
        assertEquals(listOf("alie_confused"), stickerExampleIds("抱抱", 1))
        assertEquals(listOf("alie_confused", "alie_hug"), stickerExampleIds("抱抱", 2))
        assertEquals(listOf("alie_confused", "alie_sleepy", "alie_happy"), stickerExampleIds("晚安", 3))
        assertEquals(listOf("alie_confused", "alie_cheer"), stickerExampleIds("加油", 2))
    }
    @Test fun everyLabelKeepsFiveDifferentOrdinaryExamples() {
        val ordinary = AlieStickers.builtIn
        val ids = ordinary.map { it.id }
        for (sticker in ordinary) {
            for (label in listOf(sticker.label, sticker.englishLabel)) {
                val matches = stickerEmotionIds(label)
                val all = stickerExampleIds(label, 5)
                assertEquals(stickerStyleIds, all.take(3))
                assertEquals(label, 2, matches.size)
                assertEquals(label, 5, all.distinct().size)
                assertTrue(label, ids.containsAll(all))
                if (sticker.id !in stickerStyleIds) assertEquals(label, sticker.id, matches.first())
            }
        }
    }

    @Test fun explicitActionsComeBeforeRelatedPoses() {
        assertEquals(listOf("alie_shy", "alie_love"), stickerEmotionIds("脸红着比心"))
        assertEquals(listOf("alie_sleepy", "alie_hug"), stickerEmotionIds("YAWNING while hugging"))
        assertEquals("alie_sleepy", stickerEmotionIds("打哈欠").first())
        assertEquals("alie_angry", stickerEmotionIds("气鼓鼓地挥手").first())
        assertEquals("alie_shock", stickerEmotionIds("surprised").first())
    }

    @Test fun specificActionsKeepTheirOwnReferenceEvenWithOnlyOneActionSlot() {
        val actions = mapOf(
            "alie_salute" to listOf("眨眼敬礼", "敬礼", "Winking salute"),
            "alie_flower" to listOf("献花", "offering a flower"),
            "alie_yawn" to listOf("抱着枕头打了个哈欠", "yawning while hugging a pillow"),
            "alie_peek" to listOf("从门后偷偷看", "peek"),
            "alie_tears" to listOf("委屈咬手帕", "委屈地咬着手帕", "biting a handkerchief"),
            "alie_cake" to listOf("接住一块蛋糕", "catch a cake"),
            "alie_boba" to listOf("喝珍珠奶茶", "drinking boba"),
            "alie_facepalm" to listOf("捂脸笑哭", "捂着脸笑哭", "facepalming"),
            "alie_eyeroll" to listOf("翻白眼", "rolling his eyes"),
            "alie_sigh" to listOf("叹了口气", "sighing"),
            "alie_nope" to listOf("摆手拒绝", "crossing both paws in an X"),
            "alie_please" to listOf("双爪合十", "paws pressed together"),
            "alie_kiss" to listOf("飞吻", "blow kisses"),
            "alie_clap" to listOf("拍手", "clapping"),
            "alie_party" to listOf("撒彩纸", "throwing streamers"),
            "alie_melon" to listOf("吃西瓜", "Eating melon", "eating watermelon"),
            "alie_waiting" to listOf("敲碗", "waiting eagerly"),
            "alie_morning" to listOf("早上好", "sipping coffee"),
            "alie_typing" to listOf("敲键盘", "typing fast"),
            "alie_shy" to listOf("捂脸"),
            "alie_eat" to listOf("吃饭", "eating"),
            "alie_sad" to listOf("委屈", "流泪"),
            "alie_ok" to listOf("眨眼", "winking"),
            "alie_sleepy" to listOf("打哈欠", "yawning"),
        )
        for ((id, phrases) in actions) {
            for (phrase in phrases) {
                assertEquals(phrase, listOf("alie_confused", id), stickerExampleIds(phrase, 2))
            }
        }
    }

    @Test fun incidentalWordsDoNotReplaceAnExplicitPose() {
        val hug = stickerEmotionIds("抱抱")
        assertEquals(hug, stickerEmotionIds("拜托帮我画一个抱抱"))
        assertEquals(hug, stickerEmotionIds("Please draw a hug while waiting"))
        assertEquals(hug, stickerEmotionIds("A hug at a morning party with a keyboard in sight"))
    }

    @Test fun fixedExamplesAreSupplementedByRelatedPoses() {
        assertEquals(listOf("alie_ok", "alie_hug"), stickerEmotionIds("挥手"))
        assertEquals(stickerEmotionIds("挥手"), stickerEmotionIds("Waving"))
        assertEquals(listOf("alie_thinking", "alie_sweat"), stickerEmotionIds("困惑"))
        assertEquals(listOf("alie_love", "alie_shy"), stickerEmotionIds("比心"))
    }

    @Test fun unrelatedWordsUseTheOrdinaryFallback() {
        val fallback = stickerEmotionIds("")
        assertEquals(5, (stickerStyleIds + fallback).distinct().size)
        assertTrue(nativeStickers.map { it.id }.containsAll(fallback))
        assertEquals(fallback, stickerEmotionIds("a huge book with creative acrylic art"))
    }
}
