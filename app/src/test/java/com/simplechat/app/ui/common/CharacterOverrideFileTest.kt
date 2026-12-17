package com.simplechat.app.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class CharacterOverrideFileTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun appearanceSurvivesReferenceChangesAndRestoringDoesNotTouchSlots() {
        val dir = temp.newFolder()
        val slot = dir.resolve("avatar_day.png").apply { writeText("my avatar") }
        val reference = dir.resolve("reference.png").apply { writeText("first") }
        val original = CharacterOverrideFile(dir)
        assertTrue(writeCharacterFile(original.file) { it.write(reference.readBytes()); true })
        reference.writeText("second")
        val reopened = CharacterOverrideFile(dir)
        assertTrue(reopened.version > 0L)
        assertEquals("first", reopened.file.readText())
        assertTrue(writeCharacterFile(reopened.file) { it.write(reference.readBytes()); true })
        assertEquals("second", reopened.file.readText())
        assertTrue(reopened.clear())
        assertEquals(0L, CharacterOverrideFile(dir).version)
        assertEquals("my avatar", slot.readText())
        assertEquals("second", reference.readText())
    }

    @Test fun failedReplacementKeepsAppliedAppearance() {
        val appearance = CharacterOverrideFile(temp.newFolder())
        assertTrue(writeCharacterFile(appearance.file) { it.write("first".toByteArray()); true })
        assertFalse(writeCharacterFile(appearance.file) { it.write(42); false })
        assertFalse(writeCharacterFile(appearance.file) { throw IOException("disk full") })
        assertEquals("first", appearance.file.readText())
    }
}
