package com.simplechat.app.ui.adventure

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdventureReplyDeliveryTest {
    private val dialogue = AdventurePassage("“跟我走。”", narration = false)
    private val scene = AdventurePassage("下雨了。", narration = true)

    @Test fun sceneryStreamsThroughThePauseBetweenTwoBubbles() {
        val parts = listOf(dialogue, scene, dialogue)
        val delivery = AdventureReplyDelivery(0)
        assertEquals(0L, delivery.waitMillis(100L, parts))
        delivery.reveal(100L, dialogue)
        assertEquals(0L, delivery.waitMillis(110L, parts))
        delivery.reveal(110L, scene)
        assertEquals(2, delivery.visibleCount)
        assertTrue(delivery.waitMillis(120L, parts) > 0L)
        assertEquals(0L, delivery.waitMillis(600L, parts))
    }

    @Test fun existingPassagesDoNotReplayAndABurstShortensTheRemainingWait() {
        val delivery = AdventureReplyDelivery(2)
        val burst = List(12) { dialogue }
        assertEquals(0L, delivery.waitMillis(700L, burst))
        delivery.reveal(700L, dialogue)
        assertEquals(3, delivery.visibleCount)
        val singleWait = delivery.waitMillis(700L, burst.take(4))
        assertTrue(singleWait in 100L..500L)
        assertEquals(singleWait - 40L, delivery.waitMillis(740L, burst.take(5)))
        assertTrue(delivery.waitMillis(740L, burst) in 1L until singleWait - 40L)
    }
}
