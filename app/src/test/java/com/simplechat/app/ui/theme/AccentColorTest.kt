package com.simplechat.app.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test

/** V3 只留几支蜡笔色：旧版本存下的主题色一律迁到默认的柿子橙。 */
class AccentColorTest {

    @Test
    fun `默认是柿子橙`() {
        assertEquals(AccentColor.PERSIMMON, AccentColor.Default)
        assertEquals(AccentColor.Default, AccentColor.fromId(null))
    }

    @Test
    fun `旧主题色回落到默认`() {
        for (old in listOf("BLUE", "GREEN", "RED", "PINK", "PURPLE", "BROWN", "GRAY", "", "garbage")) {
            assertEquals(old, AccentColor.Default, AccentColor.fromId(old))
        }
    }

    @Test
    fun `新主题色原样读回`() {
        for (c in AccentColor.entries) assertEquals(c, AccentColor.fromId(c.name))
    }
}
