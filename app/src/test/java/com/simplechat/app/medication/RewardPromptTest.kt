package com.simplechat.app.medication

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RewardPromptTest {

    @Test
    fun `scene keys are unique and every season has enough scenes`() {
        assertEquals(RewardScenes.all.size, RewardScenes.all.map { it.key }.toSet().size)
        for (season in Season.entries) {
            val pool = RewardScenes.all.count { it.seasons.isEmpty() || season in it.seasons }
            // 要比「不重复天数」多，才永远有新场景可挑
            assertTrue("$season has $pool scenes", pool > RewardScenes.NO_REPEAT_DAYS)
        }
    }

    @Test
    fun `scenes follow the season`() {
        val winter = RewardScenes.all.filter { Season.WINTER in it.seasons }.map { it.key }.toSet()
        var day = LocalDate.of(2026, 7, 1)
        val used = mutableMapOf<LocalDate, String>()
        repeat(62) {
            val scene = RewardScenes.pick(day, used)
            assertFalse("${scene.key} in summer", scene.key in winter)
            used[day] = scene.key
            day = day.plusDays(1)
        }
    }

    @Test
    fun `no scene repeats within seven days over a whole year`() {
        val used = mutableMapOf<LocalDate, String>()
        var day = LocalDate.of(2026, 1, 1)
        repeat(365) {
            val scene = RewardScenes.pick(day, used)
            for (back in 1..RewardScenes.NO_REPEAT_DAYS) {
                assertNotEquals("$day repeats ${day.minusDays(back)}", used[day.minusDays(back)], scene.key)
            }
            used[day] = scene.key
            day = day.plusDays(1)
        }
    }

    @Test
    fun `pick is deterministic`() {
        val day = LocalDate.of(2026, 11, 18)
        val used = mapOf(day.minusDays(1) to "cocoa")
        assertEquals(RewardScenes.pick(day, used), RewardScenes.pick(day, used))
    }

    @Test
    fun `regenerating the same day picks a different scene`() {
        val day = LocalDate.of(2026, 11, 18)
        val first = RewardScenes.pick(day, emptyMap())
        val second = RewardScenes.pick(day, mapOf(day to first.key))
        assertNotEquals(first.key, second.key)
    }

    @Test
    fun `seasons by month`() {
        assertEquals(Season.WINTER, Season.of(LocalDate.of(2026, 1, 15)))
        assertEquals(Season.SPRING, Season.of(LocalDate.of(2026, 3, 1)))
        assertEquals(Season.SUMMER, Season.of(LocalDate.of(2026, 8, 31)))
        assertEquals(Season.AUTUMN, Season.of(LocalDate.of(2026, 11, 18)))
        assertEquals(Season.WINTER, Season.of(LocalDate.of(2026, 12, 1)))
    }

    private val scene = RewardScene("cocoa", "making cocoa")

    @Test
    fun `prompt names image 1 as character and image 2 as style`() {
        val prompt = RewardPrompt.build(scene, characterImages = 1, hasStyle = true, characterNote = "", styleNote = "")
        assertTrue(prompt.contains("Image 1 is the character reference"))
        assertTrue(prompt.contains("Image 2 is the style reference"))
        assertTrue(prompt.contains("Scene: the character is making cocoa."))
        assertTrue(prompt.contains("No text"))
        assertFalse(prompt.contains("Style: soft"))
    }

    @Test
    fun `single reference is not called image 1`() {
        val character = RewardPrompt.build(scene, characterImages = 1, hasStyle = false, characterNote = "", styleNote = "")
        assertFalse(character.contains("Image 1"))
        assertTrue(character.contains("The reference image is the character reference"))
        // 角色图也提供默认画风。
        assertTrue(character.contains("Style: continue the character reference's art style."))
        assertFalse(character.contains("Style: detailed illustration."))

        val style = RewardPrompt.build(scene, characterImages = 0, hasStyle = true, characterNote = "a fox", styleNote = "")
        assertTrue(style.contains("The reference image is the style reference"))
        assertTrue(style.contains("Character: a fox"))
    }

    @Test
    fun `character identity takes priority while clothing poses and expression can change`() {
        for (hasStyle in listOf(false, true)) {
            val prompt = RewardPrompt.build(scene, 1, hasStyle, "", "")
            for (identity in listOf("species", "facial structure", "feature proportions", "eye shape", "eye colour", "hairstyle", "hair colour", "fur colours", "marking placement", "body proportions", "ears and tail")) {
                assertTrue(identity, prompt.contains(identity))
            }
            assertTrue(prompt.contains("Character identity takes priority over style"))
            assertTrue(prompt.contains("Clothing may change to suit the weather and activity"))
            assertTrue(prompt.contains("poses and facial expressions may vary naturally"))
            assertFalse(prompt.contains("face and outfit"))
            if (hasStyle) {
                assertTrue(prompt.contains("do not copy its character or composition"))
                assertTrue(prompt.contains("or override the character reference's inherent colours"))
                assertTrue(prompt.contains("rendering techniques, line work, brushwork, textures and shading only"))
            }
        }
    }

    @Test
    fun `generic illustration applies only without references or style notes`() {
        val generic = RewardPrompt.build(scene, 0, false, "a person", "")
        assertTrue(generic.contains("Style: detailed illustration."))
        assertFalse(generic.contains("anthropomorphic"))
        val noted = RewardPrompt.build(scene, 0, false, "a person", "watercolour")
        assertTrue(noted.contains("Style notes: watercolour"))
        assertFalse(noted.contains("Style: detailed illustration."))
        val style = RewardPrompt.build(scene, 0, true, "a person", "")
        assertFalse(style.contains("Style: detailed illustration."))
        assertFalse(style.contains("Image 2"))
    }

    @Test
    fun `catalog keeps legacy keys and expands distinct outdoor activities`() {
        val legacy = setOf(
            "desk-lamp", "windowsill", "rooftop-stars", "cocoa", "sofa-blanket", "street-lamps",
            "balcony-plants", "rainy-window", "telescope", "sketchbook", "baking", "puzzle", "aquarium",
            "tea-rain", "lanterns", "kite", "spring-rain", "fireflies", "pier", "fireworks", "storm-porch",
            "maple-park", "campfire", "harvest-moon", "snowman", "fireplace", "snowy-street",
        )
        for (key in legacy) assertEquals(key, RewardScenes.byKey(key)?.key)
        val added = RewardScenes.all.filter { it.key !in legacy && it.outdoor }
        for (place in listOf("beach", "field", "park", "street", "forest", "lake")) {
            assertTrue(place, added.any { place in it.text })
        }
        assertTrue(added.count { it.sky == Sky.WET && it.seasons.isEmpty() } >= 3)
        assertTrue(added.any { it.seasons.isEmpty() && it.sky == Sky.DRY })
    }

    @Test
    fun `outdoor lighting follows the selected time and weather`() {
        val clearLight = mapOf(
            RewardTime.MORNING to "morning sunlight",
            RewardTime.AFTERNOON to "afternoon sunlight",
            RewardTime.SUNSET to "golden sunset light",
            RewardTime.DUSK to "blue-hour natural light",
        )
        for ((time, expected) in clearLight) {
            val outdoor = scene.copy(time = time, outdoor = true)
            for (kind in listOf(null, WeatherKind.CLEAR, WeatherKind.PARTLY_CLOUDY)) {
                val prompt = RewardPrompt.build(outdoor, 1, false, "", "", kind?.let { WeatherNow(it, 18) })
                assertTrue(prompt, prompt.contains("Time of day: ${time.description}."))
                assertTrue(prompt, prompt.contains(expected))
                assertFalse(prompt, prompt.contains("diffuse soft natural light"))
            }
            for (kind in listOf(WeatherKind.CLOUDY, WeatherKind.DRIZZLE, WeatherKind.RAIN, WeatherKind.SNOW, WeatherKind.THUNDER)) {
                val prompt = RewardPrompt.build(outdoor, 1, false, "", "", WeatherNow(kind, 5))
                assertTrue(prompt, prompt.contains("diffuse soft natural light under cloud cover at ${time.description}"))
                assertFalse(prompt, prompt.contains(expected))
            }
            val fog = RewardPrompt.build(outdoor, 1, false, "", "", WeatherNow(WeatherKind.FOG, 18))
            assertTrue(fog.contains("softened, low-contrast natural light in mist"))
        }
        val aquarium = RewardScenes.byKey("aquarium")!!
        val interior = RewardPrompt.build(aquarium, 1, false, "", "", WeatherNow(WeatherKind.CLEAR, 18))
        assertTrue(interior.contains("dim aquarium tunnel"))
        assertTrue(interior.contains("soft ambient and side lighting"))
        assertFalse(interior.contains("sunlight"))
    }

    @Test
    fun `notes are trimmed and blank notes are left out`() {
        val prompt = RewardPrompt.build(scene, characterImages = 1, hasStyle = false, characterNote = "  ", styleNote = " 厚涂 ")
        assertFalse(prompt.contains("Character:"))
        assertTrue(prompt.contains("Style notes: 厚涂"))
        assertFalse(prompt.contains("Style: continue"))
        assertFalse(prompt.contains("Style: detailed illustration."))
    }

    @Test
    fun `readiness reports the first missing piece`() {
        val on = RewardSettings(enabled = true)
        assertEquals(RewardReadiness.OFF, RewardReadiness.of(RewardSettings(), "key"))
        assertEquals(RewardReadiness.NO_KEY, RewardReadiness.of(on, " "))
        assertEquals(RewardReadiness.NO_SUBJECT, RewardReadiness.of(on, "key"))
        assertEquals(RewardReadiness.READY, RewardReadiness.of(on.copy(styles = listOf(RewardStyle("a", ref = "s.jpg"))), "key"))
        assertEquals(RewardReadiness.NO_SUBJECT, RewardReadiness.of(on.copy(characterNote = "a cartoon traveler"), "key"))
    }

    @Test
    fun `several character images are one individual and the style image comes after them`() {
        val prompt = RewardPrompt.build(scene, characterImages = 3, hasStyle = true, characterNote = "", styleNote = "")
        assertTrue(prompt.contains("Images 1 to 3 are character references, all showing the same individual from different angles or poses"))
        assertTrue(prompt.contains("Image 4 is the style reference"))
        assertTrue(prompt.contains("Character identity takes priority over style"))
        assertTrue(prompt.contains("or override the character reference's inherent colours"))
        assertFalse(prompt.contains("Image 2 is the style reference"))

        val two = RewardPrompt.build(scene, characterImages = 2, hasStyle = true, characterNote = "", styleNote = "")
        assertTrue(two.contains("Images 1 to 2 are character references"))
        assertTrue(two.contains("Image 3 is the style reference"))

        val noStyle = RewardPrompt.build(scene, characterImages = 2, hasStyle = false, characterNote = "", styleNote = "")
        assertTrue(noStyle.contains("The reference images are character references, all showing the same individual"))
        assertFalse(noStyle.contains("Image 1"))
        assertTrue(noStyle.contains("Style: continue the character reference's art style."))
    }

    @Test
    fun `style alone asks for an original character while a supplied description takes precedence`() {
        val styleOnly = RewardPrompt.build(scene, 0, true, "  ", "")
        assertTrue(styleOnly.contains("Create an original character"))
        assertFalse(styleOnly.contains("described character"))
        val described = RewardPrompt.build(scene, 0, true, "a fox", "")
        assertTrue(described.contains("Character: a fox"))
        assertTrue(described.contains("the described character's inherent colours"))
        assertFalse(described.contains("Create an original character"))
    }

    @Test
    fun `style pick skips empty styles and uses every non-empty one`() {
        val styles = listOf(
            RewardStyle("empty"),
            RewardStyle("blank", note = "   "),
            RewardStyle("ink", ref = "ink.jpg"),
            RewardStyle("oil", note = "厚涂"),
        )
        val random = kotlin.random.Random(7)
        val picked = (1..200).mapNotNull { RewardStyles.pick(styles, random)?.id }.toSet()
        assertEquals(setOf("ink", "oil"), picked)
        assertEquals(null, RewardStyles.pick(emptyList(), random))
        assertEquals(null, RewardStyles.pick(listOf(RewardStyle("empty")), random))
    }

    @Test
    fun `reference lists round trip and bad data reads as empty`() {
        val names = listOf("ref-character-1-0.jpg", "ref-character-1-1.jpg")
        assertEquals(names, RewardRefs.decodeNames(RewardRefs.encodeNames(names)))
        assertEquals(emptyList<String>(), RewardRefs.decodeNames(""))
        assertEquals(listOf("a.jpg"), RewardRefs.decodeNames("a.jpg||a.jpg"))

        val styles = listOf(RewardStyle("1", "s.jpg", "水彩"), RewardStyle("2", note = "厚涂"))
        assertEquals(styles, RewardRefs.decodeStyles(RewardRefs.encodeStyles(styles)))
        assertEquals(emptyList<RewardStyle>(), RewardRefs.decodeStyles("{oops"))
        assertEquals(listOf(RewardStyle("1")), RewardRefs.decodeStyles("""[{"id":"1"},{"id":""},{"id":"1","note":"dup"}]"""))
    }

    @Test
    fun `readiness counts character images and styles with an image`() {
        val on = RewardSettings(enabled = true)
        assertEquals(RewardReadiness.READY, RewardReadiness.of(on.copy(characterRefs = listOf("c.jpg")), "key"))
        // 只写了画风描述、没有角色也没有任何图：还是不知道画谁
        assertEquals(
            RewardReadiness.NO_SUBJECT,
            RewardReadiness.of(on.copy(styles = listOf(RewardStyle("a", note = "水彩"))), "key"),
        )
    }

    @Test
    fun `readiness requires at least one uploaded reference image`() {
        val on = RewardSettings(enabled = true)
        assertEquals(
            RewardReadiness.NO_SUBJECT,
            RewardReadiness.of(
                on.copy(
                    characterNote = "a cartoon traveler",
                    styles = listOf(RewardStyle("a", note = "水彩")),
                ),
                "key",
            ),
        )
        assertEquals(
            RewardReadiness.READY,
            RewardReadiness.of(on.copy(characterRefs = listOf("c.jpg")), "key"),
        )
        assertEquals(
            RewardReadiness.READY,
            RewardReadiness.of(on.copy(styles = listOf(RewardStyle("a", ref = "s.jpg"))), "key"),
        )
    }

    @Test
    fun `reward records round trip and drop broken entries`() {
        val images = mapOf(
            LocalDate.of(2026, 11, 17) to RewardImage("2026-11-17-1.jpg", "cocoa"),
            LocalDate.of(2026, 11, 18) to RewardImage("2026-11-18-2.jpg", ""),
        )
        assertEquals(images, RewardRecords.decode(RewardRecords.encode(images)))
        assertEquals(emptyMap<LocalDate, RewardImage>(), RewardRecords.decode(setOf("bad", "2026-13-01=a.jpg=x", "2026-11-01==x")))
    }

    @Test
    fun `records carry the weather and old three part records still load`() {
        val day = LocalDate.of(2026, 11, 18)
        val images = mapOf(day to RewardImage("a.jpg", "tea-rain", WeatherNow(WeatherKind.RAIN, 12)))
        assertEquals(setOf("2026-11-18=a.jpg=tea-rain=RAIN:12"), RewardRecords.encode(images))
        assertEquals(images, RewardRecords.decode(RewardRecords.encode(images)))
        assertEquals(RewardImage("a.jpg", "cocoa"), RewardRecords.decode(setOf("2026-11-18=a.jpg=cocoa"))[day])
        // 天气那段坏了：图照样认，只是没有天气
        assertEquals(RewardImage("a.jpg", "cocoa"), RewardRecords.decode(setOf("2026-11-18=a.jpg=cocoa=HAIL:x"))[day])
        assertEquals(WeatherNow(WeatherKind.SNOW, -3), WeatherNow.decode("SNOW:-3"))
    }

    @Test
    fun `wet weather avoids dry outdoor scenes and dry weather avoids rain scenes`() {
        val dry = RewardScenes.all.filter { it.sky == Sky.DRY }.map { it.key }.toSet()
        val wet = RewardScenes.all.filter { it.sky == Sky.WET }.map { it.key }.toSet()
        for (weather in WeatherKind.entries) {
            val used = mutableMapOf<LocalDate, String>()
            var day = LocalDate.of(2026, 1, 1)
            repeat(365) {
                val scene = RewardScenes.pick(day, used, weather)
                if (weather.wet) assertFalse("$day $weather got ${scene.key}", scene.key in dry)
                if (!weather.rainy) assertFalse("$day $weather got ${scene.key}", scene.key in wet)
                for (back in 1..RewardScenes.NO_REPEAT_DAYS) {
                    assertNotEquals("$day $weather repeats ${day.minusDays(back)}", used[day.minusDays(back)], scene.key)
                }
                used[day] = scene.key
                day = day.plusDays(1)
            }
        }
    }

    @Test
    fun `weather filtering still avoids repeats`() {
        // 下雨时可选的场景最少（四季通用的室内 + 雨景），也要比「不重复天数」多
        for (season in Season.entries) {
            for (weather in listOf(WeatherKind.RAIN, WeatherKind.CLEAR)) {
                val pool = RewardScenes.all.count {
                    (it.seasons.isEmpty() || season in it.seasons) &&
                        (if (weather.rainy) it.sky != Sky.DRY else it.sky != Sky.WET)
                }
                assertTrue("$season $weather pool $pool", pool > RewardScenes.NO_REPEAT_DAYS)
            }
        }
        val used = mutableMapOf<LocalDate, String>()
        var day = LocalDate.of(2026, 6, 1)
        repeat(90) {
            val scene = RewardScenes.pick(day, used, WeatherKind.RAIN)
            for (back in 1..RewardScenes.NO_REPEAT_DAYS) {
                assertNotEquals(used[day.minusDays(back)], scene.key)
            }
            used[day] = scene.key
            day = day.plusDays(1)
        }
    }

    @Test
    fun `milestone scenes round trip through their key`() {
        for (days in MedicationSchedule.MILESTONES) {
            val scene = RewardScenes.milestone(days)
            assertEquals(days, RewardScenes.milestoneOf(scene.key))
            assertEquals(scene, RewardScenes.byKey(scene.key))
            assertFalse("milestone $days mentions a number", scene.text.any { it.isDigit() })
        }
        assertEquals(null, RewardScenes.milestoneOf("cocoa"))
        assertEquals(null, RewardScenes.milestoneOf("milestone-x"))
        assertEquals(null, RewardImage("a.jpg", "cocoa").milestone)
        assertEquals(7, RewardImage("a.jpg", "milestone-7").milestone)
        // 普通挑选永远挑不到纪念版
        assertTrue(RewardScenes.all.none { RewardScenes.milestoneOf(it.key) != null })
    }

    @Test
    fun `streak if checked in counts the run before the day`() {
        val day = LocalDate.of(2026, 11, 18)
        assertEquals(1, RewardScenes.streakIfCheckedIn(emptySet(), day))
        val run = (1L..6L).map { day.minusDays(it) }.toSet()
        assertEquals(7, RewardScenes.streakIfCheckedIn(run, day))
        // 已经打过当天也一样
        assertEquals(7, RewardScenes.streakIfCheckedIn(run + day, day))
        // 中间断了一天
        assertEquals(3, RewardScenes.streakIfCheckedIn(run - day.minusDays(3), day))
    }

    @Test
    fun `prompt adds weather clothing and celebration without fixing mood`() {
        val rainy = RewardPrompt.build(scene, 1, false, "", "", weather = WeatherNow(WeatherKind.RAIN, 5))
        assertTrue(rainy.contains("Today's weather: rain"))
        assertTrue(rainy.contains("chilly"))
        assertTrue(rainy.contains("wears warm clothes"))
        assertFalse(rainy.contains("Mood:"))
        assertFalse(rainy.contains("show it through"))
        val mild = RewardPrompt.build(scene, 1, false, "", "", weather = WeatherNow(WeatherKind.CLEAR, 18))
        assertTrue(mild.contains("Today's weather: a clear sky outdoors"))
        val plain = RewardPrompt.build(scene, 1, false, "", "")
        assertFalse(plain.contains("Today's weather:"))
        val special = RewardPrompt.build(RewardScenes.milestone(30), 1, false, "", "", special = true)
        assertTrue(special.contains("special milestone celebration"))
        assertFalse(special.contains("Mood:"))
        assertFalse(special.contains("joyful"))
        assertFalse(special.contains("calm, cozy"))
        assertTrue(special.contains("No text, letters, numbers"))
    }

    @Test
    fun `daily milestone and weather prompts specify one daytime period`() {
        val scenes = RewardScenes.all + MedicationSchedule.MILESTONES.map(RewardScenes::milestone) + RewardScenes.milestone(2)
        val prompts = scenes.map {
            RewardPrompt.build(it, 1, false, "", "", special = RewardScenes.milestoneOf(it.key) != null)
        } + WeatherKind.entries.flatMap { kind ->
            listOf(-2, 5, 18, 30).map { temperature ->
                RewardPrompt.build(scene, 1, false, "", "", weather = WeatherNow(kind, temperature))
            }
        }
        val nightOnly = Regex("\\b(night|nighttime|tonight|stars|starry|Milky Way|fireflies|aurora)\\b", RegexOption.IGNORE_CASE)
        val fixedExpression = Regex("\\b(smiling|smile|happy|proud|joyful)\\b", RegexOption.IGNORE_CASE)
        for (prompt in prompts) {
            assertTrue(prompt, Regex("(?m)^Time of day: (morning|afternoon|sunset|dusk)\\.$").containsMatchIn(prompt))
            assertEquals(1, prompt.lineSequence().count { it.startsWith("Time of day:") })
            assertTrue(prompt, prompt.contains("Lighting:"))
            assertFalse(prompt, prompt.contains("anywhere from"))
            assertFalse(prompt, nightOnly.containsMatchIn(prompt))
            assertFalse(prompt, fixedExpression.containsMatchIn(prompt))
        }
    }
}
