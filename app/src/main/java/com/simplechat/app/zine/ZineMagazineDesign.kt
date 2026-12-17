package com.simplechat.app.zine

import java.util.Locale
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal enum class MagazineLayoutVariant(val slug: String, val layoutGuide: String) {
    CLASSIC_FRAME(
        slug = "01_classic_frame",
        layoutGuide = "Classic TIME-inspired bordered hero cover: thick solid seasonal outer border with a crisp white inner hairline frame, small uppercase VOL. and date tucked cleanly along the upper border and footer, giant editorial serif WEEKLY masthead across the top (allowing subtle natural overlap by the hero's top silhouette), focal subject positioned slightly right-of-center, stacked 2–3 line Chinese serif cover headline on the left with a refined warm accent highlight, a sharp translucent lower-left SPECIAL FEATURE callout box, and a concise lower-right closing tagline.",
    ),
    FULLBLEED_CINEMA(
        slug = "02_fullbleed_cinema",
        layoutGuide = "Full-bleed edge-to-edge cinematic cover: no thick outer border; delicate inset top and bottom hairline rules with crisp top metadata (VOL. and date), giant centered serif WEEKLY masthead floating cleanly above the scene, dramatic lower-left serif headline resting over a smooth dark atmospheric vignette for crisp contrast, and a sleek 2-column horizontal bottom teaser strip separated by a fine vertical hairline.",
    ),
    MASTHEAD_BAND(
        slug = "03_masthead_band",
        layoutGuide = "Solid colored top masthead band (~19% height) framing the giant serif WEEKLY masthead, thin champagne-gold divider rules, and VOL./date metadata cleanly above the full-width artwork; narrow ivory outer margin framing the artwork, a refined top-left editorial kicker tag, and a crisp lower-right translucent story card topped with a thin accent bar.",
    ),
    SIDEBAR_INDEX(
        slug = "04_sidebar_index",
        layoutGuide = "Thin ivory outer border with a ~25% deep-tinted vertical left editorial rail holding VOL., date, and 2–3 concise mini feature items separated by fine hairlines; giant serif WEEKLY masthead bridging across both the sidebar rail and the full-height right-side hero illustration, balanced by an oversized lower-right stacked headline over a subtle dark gradient.",
    ),
    ARCHIVAL_SPECIAL(
        slug = "05_archival_special",
        layoutGuide = "Generous warm archival ivory mat border framed by double thin hairline rules, corner VOL. and date metadata, stately centered serif WEEKLY masthead in the upper mat, a tall inset hairline-framed portrait illustration window showcasing the hero artwork cleanly, and a lower mat apron holding the centered serif headline, a fine gold rule divider, italic subtitle, and clean footer caption.",
    ),
}

internal data class MagazineCoverTemplate(
    val season: String,
    val layout: MagazineLayoutVariant,
) {
    val code: String get() = "ref:$season:${layout.slug}"
    val assetPath: String get() = "zine_magazine_refs/${season}_${layout.slug}.jpg"
}

internal object ZineMagazineDesign {
    const val SCHEMA: String =
        """{"style":"gouache|risograph|pencil|papercut","palette":"peach|lagoon|lilac|honey|sage","motif":"garden|sky|sea|tea|forest|music"}"""

    private val seasons = listOf("spring", "summer", "autumn", "winter")

    private val choices = linkedMapOf(
        "style" to mapOf(
            "gouache" to "matte painted shapes with dry brush edges",
            "risograph" to "overlapping grainy ink layers with slight print misregistration",
            "pencil" to "soft colored strokes with delicate crosshatching",
            "papercut" to "layered paper cutouts with tiny torn fibers",
        ),
        "palette" to mapOf(
            "peach" to "blush paper with coral and teal accents",
            "lagoon" to "pale aqua paper with cobalt and tangerine accents",
            "lilac" to "misty lavender paper with plum and lime accents",
            "honey" to "buttercream paper with marigold and denim blue accents",
            "sage" to "pale mint paper with olive and raspberry accents",
        ),
        "motif" to mapOf(
            "garden" to "wildflowers, buds and tiny butterflies",
            "sky" to "cloud wisps, crescent moons and sparkling stars",
            "sea" to "scallop shells, ripples and pearls",
            "tea" to "porcelain cups, citrus slices and biscuits",
            "forest" to "ferns, acorns and mushrooms",
            "music" to "vinyl records, headphones and rhythmic dots",
        ),
    )

    fun allTemplates(): List<MagazineCoverTemplate> =
        seasons.flatMap { season -> MagazineLayoutVariant.entries.map { MagazineCoverTemplate(season, it) } }

    fun seasonKey(month: Int, seasonAnimal: String? = null): String = when (resolvedMonth(month, seasonAnimal)) {
        in 3..5 -> "spring"
        in 6..8 -> "summer"
        in 9..11 -> "autumn"
        else -> "winter"
    }

    fun monthlyPaletteNote(month: Int, seasonAnimal: String? = null): String = when (resolvedMonth(month, seasonAnimal)) {
        1 -> "January New Year winter edition: deep crimson and antique gold accents, crisp snow-ivory highlights, serene celebratory stillness."
        2 -> "February late-winter lantern edition: warm cinnabar vermilion and burnished brass accents, soft plum shadows, festive candlelit warmth."
        3 -> "March early-spring blossom edition: sakura blush and pale celadon accents, pearly morning mist, fresh botanical delicacy."
        4 -> "April spring rain edition: rain-washed emerald and muted sage accents, misty cream paper tones, crisp tender renewal."
        5 -> "May late-spring garden edition: eucalyptus green and warm buttercream accents, sunlit honey highlights, airy editorial brightness."
        6 -> "June summer solstice edition: cerulean blue and sea-salt ivory accents, crisp coastal clarity, luminous early-summer freshness."
        7 -> "July midsummer edition: deep marine navy and sunlit ochre accents, warm golden contrast, vibrant high-summer energy."
        8 -> "August late-summer twilight edition: twilight coral and deep teal accents, dusky apricot glow, breezy evening poise."
        9 -> "September Mid-Autumn harvest edition: harvest-moon gold and deep indigo accents, crisp osmanthus warmth, poetic lunar elegance."
        10 -> "October autumn foliage edition: maple terracotta and rich amber accents, warm parchment neutrals, classic literary richness."
        11 -> "November late-autumn study edition: roasted chestnut brown and cedar moss accents, soft oat-cream typography, quiet fireside calm."
        else -> "December winter solstice edition: deep holiday crimson, evergreen pine, and brushed champagne gold accents, crisp winter grandeur."
    }

    fun pickTemplate(
        month: Int,
        volume: Int,
        seasonAnimal: String? = null,
        usedDesigns: Collection<String> = emptyList(),
        excludeDesign: String? = null,
        randomSeed: Int? = null,
    ): MagazineCoverTemplate {
        val season = seasonKey(month, seasonAnimal)
        val seasonal = MagazineLayoutVariant.entries.map { MagazineCoverTemplate(season, it) }
        val excludedSlug = excludeDesign?.let(::extractLayoutSlug)
        val usedSlugs = usedDesigns.mapNotNull(::extractLayoutSlug).toSet()
        val freshInMonth = seasonal.filter { it.layout.slug !in usedSlugs && it.layout.slug != excludedSlug }
        val notExcluded = seasonal.filter { it.layout.slug != excludedSlug }
        val candidates = when {
            freshInMonth.isNotEmpty() -> freshInMonth
            notExcluded.isNotEmpty() -> notExcluded
            else -> seasonal
        }
        val effectiveMonth = resolvedMonth(month, seasonAnimal)
        val index = if (randomSeed != null) {
            (randomSeed + volume + effectiveMonth).mod(candidates.size)
        } else {
            (volume + effectiveMonth * 2).mod(candidates.size)
        }
        return candidates[index]
    }

    private fun extractLayoutSlug(design: String): String? {
        if (!design.startsWith("ref:")) return null
        val slug = design.split(':').getOrNull(2) ?: return null
        return slug.takeIf { candidate -> MagazineLayoutVariant.entries.any { it.slug == candidate } }
    }

    private val sensitiveCopy = Regex(
        """https?://|www\.|[\w.+-]+@[\w.-]+\.|(?:sk-|mqb_)[a-z0-9_-]{6,}|\d{6,}|(?:\d[ -]?){10,}|验证码|verification code""",
        RegexOption.IGNORE_CASE,
    )

    private fun cleanCoverCopy(raw: String, maxChars: Int): String {
        val cleaned = ZineCompiler.sanitizeDisplayText(raw)
            .checkInText()
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trim('"', '“', '”', '‘', '’', '\'')
        if (sensitiveCopy.containsMatchIn(cleaned)) return ""
        return if (cleaned.length <= maxChars) cleaned else splitGraphemes(cleaned).take(maxChars).joinToString("").trimEnd()
    }

    fun editorialCoverPrompt(
        issue: ZineIssue,
        template: MagazineCoverTemplate,
        month: Int,
        hasLayoutRef: Boolean = true,
    ): String {
        val volLabel = String.format(Locale.US, "VOL.%02d", issue.vol)
        val dateLabel = cleanCoverCopy(issue.dateRange, 20).ifBlank { cleanCoverCopy(issue.postmarkDate, 16) }
        val place = issue.postmarkPlace.trim()
        fun copy(raw: String, limit: Int): String =
            if (place.isNotEmpty() && raw.contains(place, ignoreCase = true)) "" else cleanCoverCopy(raw, limit)

        val title = copy(issue.title, 18).ifBlank { "本周手账拾光" }
        val subtitle = copy(issue.epigraph, 26)
        val topics = issue.topics.map { copy(it.name, 12) }.filter { it.isNotBlank() }.distinct().take(3)
        val secondaryTopics = topics.drop(1)
        val moods = issue.moods.map { copy(it, 6) }.filter { it.isNotBlank() }.distinct().take(3)
        val paletteNote = monthlyPaletteNote(month, issue.seasonAnimal)

        val copyLines = buildList {
            add("- Giant Masthead: \"WEEKLY\" paired cleanly with small crisp Chinese sub-masthead \"手账周刊\"")
            val meta = listOf(volLabel, dateLabel).filter { it.isNotBlank() }.joinToString(" · ")
            add("- Issue Metadata: \"$meta\"")
            add("- Main Cover Headline (exact Chinese serif): \"$title\"")
            if (subtitle.isNotBlank()) add("- Subtitle / Deck: \"$subtitle\"")
            topics.firstOrNull()?.let { add("- Featured Story Callout (SPECIAL REPORT): \"$it\"") }
            if (secondaryTopics.isNotEmpty()) {
                add("- Secondary Sidebar / Strip Topics: ${secondaryTopics.joinToString(" | ") { "\"$it\"" }}")
            }
            if (moods.isNotEmpty()) add("- Editorial Mood Tags: \"${moods.joinToString(" · ")}\"")
        }.joinToString("\n")

        val imageInstructions = if (hasLayoutRef) {
            """
            IMAGE 1 (Source Artwork — MANDATORY HERO): Preserve the exact subject, character identity, art style, brushstrokes, color harmony, and lighting soul of Image 1. Seamlessly expand and outpaint Image 1 edge-to-edge so it fills the magazine's portrait illustration area naturally as one unified artwork. NEVER paste Image 1 as a floating card, Polaroid, sticker, or boxed rectangle.
            IMAGE 2 (Editorial Layout Reference — STRUCTURE ONLY): Copy ONLY the graphic layout blueprint from Image 2: outer border geometry, hairline rules, masthead placement and weight, headline alignment, callout box or sidebar proportions, and editorial hierarchy. NEVER copy any character, animal, scene, color cast that clashes with Image 1, or English placeholder words from Image 2.
            """.trimIndent()
        } else {
            """
            IMAGE 1 (Source Artwork — MANDATORY HERO): Preserve the exact subject, character identity, art style, brushstrokes, color harmony, and lighting soul of Image 1. Seamlessly expand and outpaint Image 1 edge-to-edge so it fills the magazine's portrait illustration area naturally as one unified artwork. NEVER paste Image 1 as a floating card, Polaroid, sticker, or boxed rectangle.
            """.trimIndent()
        }

        return """
            Design a complete, print-ready, flat 2D front cover for a luxury illustrated weekly editorial magazine in portrait 2:3 (1024x1536), inspired by classic TIME and Monocle print typography.
            $imageInstructions
            LAYOUT BLUEPRINT (${template.layout.slug}): ${template.layout.layoutGuide}
            SEASONAL COLOR DIRECTION: $paletteNote Harmonize border, masthead, rule, and accent colors naturally with Image 1's artwork palette.
            EXACT COPY TO TYPESET VERBATIM (render every Chinese and English character crisp, legible, balanced, and clear of the hero's face):
            $copyLines
            STRICT EXCLUSIONS: Flat edge-to-edge 2D cover design only. NO 3D magazine mockups, NO desks or tables, NO hands, NO page curls or spine shadows, NO barcodes, NO price tags, NO QR codes, NO watermarks, NO "AI生成" stamps, and NO invented extra words, Latin filler, or garbled text.
        """.trimIndent()
    }

    fun parse(value: JsonElement?): String? {
        if (value !is JsonObject || value.keys != choices.keys) return null
        return choices.map { (field, options) ->
            val item = value[field] as? JsonPrimitive ?: return null
            if (!item.isString) return null
            item.content.trim().lowercase().takeIf { it in options } ?: return null
        }.joinToString(":")
    }

    // Backups can bypass parse. Only local descriptions may enter the image request.
    private fun descriptions(code: String?): List<String>? {
        val keys = code?.split(':', limit = choices.size + 1) ?: return null
        if (keys.size != choices.size) return null
        return choices.values.mapIndexed { index, options -> options[keys[index]] ?: return null }
    }

    internal fun resolvedMonth(month: Int, seasonAnimal: String? = null): Int =
        if (month in 1..12) month
        else when (ZineSeasonAnimal.fromId(seasonAnimal)) {
            ZineSeasonAnimal.DOG -> 4
            ZineSeasonAnimal.TIGER -> 7
            ZineSeasonAnimal.BEAR -> 10
            ZineSeasonAnimal.WOLF -> 1
        }

    private fun fallbackDescriptions(month: Int, volume: Int): List<String> {
        val styles = choices.getValue("style").values
        val palettes = choices.getValue("palette").values
        val motifs = choices.getValue("motif").values
        val styleIdx = (volume + month).mod(styles.size)
        val paletteIdx = (volume + month * 2).mod(palettes.size)
        val motifIdx = (volume.floorDiv(styles.size) + volume + month * 3).mod(motifs.size)
        return listOf(
            styles.elementAt(styleIdx),
            palettes.elementAt(paletteIdx),
            motifs.elementAt(motifIdx),
        )
    }

    fun prompt(code: String?, month: Int, volume: Int, seasonAnimal: String? = null): String {
        val effectiveMonth = resolvedMonth(month, seasonAnimal)
        val atmosphere = when (effectiveMonth) {
            in 3..5 -> "fresh spring light and a soft breeze"
            in 6..8 -> "bright summer sunshine and translucent shadows"
            in 9..11 -> "mellow autumn light and a warm haze"
            else -> "crisp winter air and a pearly glow"
        }
        val (style, palette, motif) = descriptions(code) ?: fallbackDescriptions(effectiveMonth, volume)
        return """
            Flat full-bleed decorative paper for a refined journal magazine, portrait 2:3.
            Use $style on $palette, with $atmosphere.
            Run a faint repeating texture edge to edge. Cluster small hand-drawn collage elements
            of $motif at all four corners and along the upper and lower edges.
            Keep the top center quiet for a later masthead. A separate landscape illustration will
            cover the central 90% of width and 46% of height. Continue the texture through that area.
            No frames, blank rectangles, text, letters, numbers, people, photos, book mockups, logos or trademarks.
        """.trimIndent()
    }
}
