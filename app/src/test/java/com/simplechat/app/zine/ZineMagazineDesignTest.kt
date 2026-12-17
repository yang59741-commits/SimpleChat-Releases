package com.simplechat.app.zine

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZineMagazineDesignTest {
    private fun parse(json: String) = ZineMagazineDesign.parse(Json.parseToJsonElement(json))

    @Test fun onlyCompleteChoicesAreSavedInCanonicalOrder() {
        assertEquals(
            "pencil:peach:tea",
            parse("""{"motif":"tea","style":" Pencil ","palette":"PEACH"}"""),
        )
        assertNull(ZineMagazineDesign.parse(null))
        assertNull(parse("null"))
        assertNull(parse("\"pencil:peach:tea\""))
        assertNull(parse("""{"style":"pencil","palette":"peach"}"""))
        assertNull(parse("""{"style":"pencil","palette":"peach","motif":"tea","title":"private"}"""))
        assertNull(parse("""{"style":"pencil","palette":"peach","motif":["tea"]}"""))
        assertNull(parse("""{"style":"pencil","palette":"peach","motif":"tea private"}"""))
        assertNull(parse(ZineMagazineDesign.SCHEMA))
    }

    @Test fun untrustedBackupCodesFallBackAsAWhole() {
        val fallback = ZineMagazineDesign.prompt(null, 12, 87531)
        assertFalse(fallback.contains("87531"))
        for (code in listOf("pencil:peach", "tea:peach:pencil", "pencil:peach:tea:private", "private:peach:tea")) {
            assertEquals(fallback, ZineMagazineDesign.prompt(code, 12, 87531))
        }
    }

    @Test fun selectedArtDependsOnEachChoiceAndSeasonWithoutSendingIssueDetails() {
        val code = "pencil:peach:tea"
        val prompt = ZineMagazineDesign.prompt(code, 3, 87531)
        assertFalse(prompt.contains(code))
        assertFalse(prompt.contains("87531"))
        assertEquals(prompt, ZineMagazineDesign.prompt(code, 5, 1))
        assertNotEquals(prompt, ZineMagazineDesign.prompt(code, 6, 1))
        for (other in listOf("gouache:peach:tea", "pencil:sage:tea", "pencil:peach:sea")) {
            assertNotEquals(prompt, ZineMagazineDesign.prompt(other, 3, 87531))
        }
    }

    @Test fun olderIssuesGetRepeatableVarietyWithinTheSameSeason() {
        val prompt = ZineMagazineDesign.prompt(null, 7, 10)
        assertEquals(prompt, ZineMagazineDesign.prompt(null, 7, 10))
        assertNotEquals(prompt, ZineMagazineDesign.prompt(null, 7, 11))
        assertNotEquals(prompt, ZineMagazineDesign.prompt(null, 8, 10))
    }

    @Test fun fallbackReachesAllStylePaletteMotifCombinationsWithoutParityLock() {
        val prompts = (0 until 120).map { vol -> ZineMagazineDesign.prompt(null, 4, vol) }.toSet()
        assertEquals(120, prompts.size)
    }

    @Test fun missingMonthFallsBackToSeasonAnimalAtmosphere() {
        val spring = ZineMagazineDesign.prompt("gouache:peach:garden", 0, 1, seasonAnimal = "dog")
        val summer = ZineMagazineDesign.prompt("gouache:peach:garden", 0, 1, seasonAnimal = "tiger")
        val autumn = ZineMagazineDesign.prompt("gouache:peach:garden", 0, 1, seasonAnimal = "bear")
        val winter = ZineMagazineDesign.prompt("gouache:peach:garden", 0, 1, seasonAnimal = "wolf")
        assertEquals(ZineMagazineDesign.prompt("gouache:peach:garden", 4, 1), spring)
        assertEquals(ZineMagazineDesign.prompt("gouache:peach:garden", 7, 1), summer)
        assertEquals(ZineMagazineDesign.prompt("gouache:peach:garden", 10, 1), autumn)
        assertEquals(ZineMagazineDesign.prompt("gouache:peach:garden", 1, 1), winter)
    }

    @Test fun allTemplatesCoversAllTwentySeasonAndLayoutCombinations() {
        val templates = ZineMagazineDesign.allTemplates()
        assertEquals(20, templates.size)
        assertEquals(20, templates.map { it.code }.toSet().size)
        assertEquals(20, templates.map { it.assetPath }.toSet().size)
        assertEquals(setOf("spring", "summer", "autumn", "winter"), templates.map { it.season }.toSet())
        for (template in templates) {
            assertTrue(template.assetPath.startsWith("zine_magazine_refs/${template.season}_"))
            assertTrue(template.assetPath.endsWith(".jpg"))
        }
        val monthlyNotes = (1..12).map { ZineMagazineDesign.monthlyPaletteNote(it) }.toSet()
        assertEquals(12, monthlyNotes.size)
    }

    @Test fun pickTemplateAvoidsRepeatingLayoutsWithinMonthAndExcludesCurrentOnRedraw() {
        val used = mutableListOf<String>()
        val picked = mutableListOf<MagazineCoverTemplate>()
        for (vol in 1..5) {
            val template = ZineMagazineDesign.pickTemplate(month = 10, volume = vol, usedDesigns = used)
            assertEquals("autumn", template.season)
            picked += template
            used += template.code
        }
        assertEquals(5, picked.map { it.layout }.toSet().size)

        val current = picked.first()
        val othersInMonth = picked.drop(1).map { it.code }
        for (seed in 0..10) {
            val redrawn = ZineMagazineDesign.pickTemplate(
                month = 10,
                volume = 1,
                usedDesigns = othersInMonth,
                excludeDesign = current.code,
                randomSeed = seed,
            )
            assertNotEquals(current.code, redrawn.code)
            assertEquals("autumn", redrawn.season)
        }
    }

    @Test fun coverCopyOmitsPrivateFieldsBeforeTruncatingAndKeepsWholeCharacters() {
        val issue = ZineIssue(
            id = "2026-W49", vol = 7, monthGroup = "2026 年 12 月",
            weekStartIso = "2026-11-30", weekEndIso = "2026-12-06", dateRange = "11.30 — 12.06",
            postmarkPlace = "北城", postmarkDate = "2026.12.06", title = "北城探店",
            epigraph = "写信给 test@example.org", coverCaption = "不公开的图说",
            topics = listOf(
                ZineTopic(name = "旅行", turns = 4, pct = 50, quote = "不要转述这句话"),
                ZineTopic(name = "联系 138 1234 5678", turns = 4, pct = 50, quote = ""),
            ),
            moods = listOf("sk-testkey123", "https://example.org", "一二三四五🐱六"),
        )
        val template = MagazineCoverTemplate("winter", MagazineLayoutVariant.CLASSIC_FRAME)
        val prompt = ZineMagazineDesign.editorialCoverPrompt(issue, template, month = 12)
        for (privateText in listOf("北城", "写信给", "不公开", "不要转述", "联系", "sk-test", "https://")) {
            assertFalse(privateText, prompt.contains(privateText))
        }
        assertTrue(prompt.contains("旅行"))
        assertTrue(prompt.contains("一二三四五🐱"))
    }

    @Test fun editorialCoverPromptSanitizesCheckInLabelsAndDistinguishesImageRoles() {
        val issue = ZineIssue(
            id = "2026-W49",
            vol = 7,
            monthGroup = "2026 年 12 月",
            weekStartIso = "2026-11-30",
            weekEndIso = "2026-12-06",
            dateRange = "11.30 — 12.06",
            postmarkPlace = "北城",
            postmarkDate = "2026.12.06",
            title = "雪夜按时私密打卡的温暖周记",
            epigraph = "Morning private check-ins proof image",
            moods = listOf("私密打卡", "暖灯", "初雪"),
            coverCaption = "check-in photo walk",
            seasonAnimal = "wolf",
            medSummary = ZineMedSummary(done = 7, total = 7, headline = "本周 7/7 满勤私密打卡"),
            topics = listOf(
                ZineTopic(name = "冬日私密打卡计划", turns = 12, pct = 100, quote = "坚持保管好签到凭证"),
                ZineTopic(name = "深夜散步", turns = 6, pct = 50, quote = "路灯下飘小雪"),
            ),
        )
        val template = MagazineCoverTemplate("winter", MagazineLayoutVariant.CLASSIC_FRAME)
        val withRef = ZineMagazineDesign.editorialCoverPrompt(issue, template, month = 12, hasLayoutRef = true)

        assertTrue(withRef.contains("IMAGE 1"))
        assertTrue(withRef.contains("IMAGE 2"))
        assertTrue(withRef.contains("WEEKLY"))
        assertTrue(withRef.contains("手账周刊"))
        assertTrue(withRef.contains("VOL.07"))
        assertTrue(withRef.contains("11.30 — 12.06"))
        assertTrue(withRef.contains("深夜散步"))
        assertTrue(withRef.contains("Morning check-in check-in"))
        assertTrue(withRef.contains("AI生成"))
        assertFalse(withRef.contains("私密打卡"))
        assertFalse(withRef.contains("签到凭证"))
        assertFalse(withRef.contains("private check-in", ignoreCase = true))
        assertFalse(withRef.contains("proof image", ignoreCase = true))
        assertFalse(withRef.contains("check-in photo", ignoreCase = true))
        assertFalse(withRef.contains("7/7"))

        val withoutRef = ZineMagazineDesign.editorialCoverPrompt(issue, template, month = 12, hasLayoutRef = false)
        assertTrue(withoutRef.contains("IMAGE 1"))
        assertFalse(withoutRef.contains("IMAGE 2"))
    }
}
