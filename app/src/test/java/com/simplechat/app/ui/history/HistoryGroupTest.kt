package com.simplechat.app.ui.history

import com.simplechat.app.db.ConversationEntity
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryGroupTest {
    @Test
    fun `yesterday starts at local midnight even when the conversation is only minutes old`() {
        val zone = ZoneId.systemDefault()
        val midnight = LocalDate.of(2026, 12, 11).atStartOfDay(zone)
        val timestamp = midnight.minusMinutes(1).toInstant().toEpochMilli()
        val conversation = ConversationEntity(
            id = "test", title = "History", mode = "CREATIVE", provider = "", model = "",
            createdAt = timestamp, updatedAt = timestamp,
        )
        assertEquals(HistoryGroup.YESTERDAY, groupOf(conversation, midnight.plusMinutes(1).toInstant().toEpochMilli()))
    }
}
