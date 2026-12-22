package com.simplechat.app.medication

import java.time.LocalDate
import java.util.Random

/**
 * 每日奖励图里「今天在做什么」的场景，时间从白天到傍晚。
 *
 * 本地场景表确定活动、地点和时段，再结合天气搭配光线，避免每天只重复参考图的站姿。
 * 场景文案使用英文，与最终拼接的提示词保持一致。
 *
 * @property key 稳定标识，存进打卡记录里用来做「7 天内不重复」。改文案可以，别改 key。
 * @property seasons 空集合 = 四季通用。
 * @property sky 场景对天气的要求：露天活动不该配雨雪，雨天窗边也不该配晴天。
 */
internal data class RewardScene(
    val key: String,
    val text: String,
    val seasons: Set<Season> = emptySet(),
    val sky: Sky = Sky.ANY,
    val time: RewardTime = RewardTime.AFTERNOON,
    val outdoor: Boolean = false,
)

internal enum class RewardTime(val description: String) {
    MORNING("morning"), AFTERNOON("afternoon"), SUNSET("sunset"), DUSK("dusk");
}

/** 场景要什么样的天。只在查到天气时生效；没设城市就四季表照常挑。 */
internal enum class Sky {
    /** 室内或不挑天气。 */
    ANY,

    /** 要露天、看得到天空：下雨下雪时不选。 */
    DRY,

    /** 画的就是雨：查到不下雨时不选。 */
    WET,
}

internal enum class Season {
    SPRING, SUMMER, AUTUMN, WINTER;

    companion object {
        /** 按北半球月份划季节。 */
        fun of(day: LocalDate): Season = when (day.monthValue) {
            3, 4, 5 -> SPRING
            6, 7, 8 -> SUMMER
            9, 10, 11 -> AUTUMN
            else -> WINTER
        }
    }
}

internal object RewardScenes {

    /** 同一个场景至少隔这么多天才再出现。 */
    const val NO_REPEAT_DAYS = 7L

    val all: List<RewardScene> = listOf(
        RewardScene("desk-lamp", "reading a book beside a bedroom window", time = RewardTime.MORNING),
        RewardScene("windowsill", "sitting on a windowsill watching city rooftops", time = RewardTime.SUNSET),
        RewardScene("rooftop-stars", "lying on a rooftop watching clouds drift across the sky", sky = Sky.DRY, time = RewardTime.AFTERNOON, outdoor = true),
        RewardScene("cocoa", "making a mug of hot cocoa in a kitchen", time = RewardTime.MORNING),
        RewardScene("sofa-blanket", "curled up on a sofa under a fluffy blanket with a cat", time = RewardTime.AFTERNOON),
        RewardScene("street-lamps", "walking home along a street lined with lamps", time = RewardTime.SUNSET, outdoor = true),
        RewardScene("balcony-plants", "watering potted plants on a small balcony", sky = Sky.DRY, time = RewardTime.MORNING, outdoor = true),
        RewardScene("rainy-window", "listening to music with big headphones beside a rain-streaked window", sky = Sky.WET, time = RewardTime.AFTERNOON),
        RewardScene("telescope", "looking at distant mountains through a small telescope on a grassy hill", sky = Sky.DRY, time = RewardTime.AFTERNOON, outdoor = true),
        RewardScene("sketchbook", "drawing in a sketchbook at a cluttered desk", time = RewardTime.MORNING),
        RewardScene("baking", "pulling a tray of fresh cookies out of the oven in a kitchen", time = RewardTime.AFTERNOON),
        RewardScene("puzzle", "finishing a big jigsaw puzzle on the living room floor", time = RewardTime.AFTERNOON),
        RewardScene("aquarium", "watching glowing jellyfish drift past in a dim aquarium tunnel", time = RewardTime.AFTERNOON),
        RewardScene("tea-rain", "sipping tea in a small café beside a rain-streaked window overlooking the street", sky = Sky.WET, time = RewardTime.MORNING),
        RewardScene("lanterns", "strolling under cherry blossoms decorated with paper lanterns", setOf(Season.SPRING), Sky.DRY, RewardTime.AFTERNOON, true),
        RewardScene("kite", "flying a kite on a breezy hill with petals drifting in the wind", setOf(Season.SPRING), Sky.DRY, RewardTime.SUNSET, true),
        RewardScene("spring-rain", "holding a clear umbrella on a street in spring rain, puddles reflecting pastel buildings", setOf(Season.SPRING), Sky.WET, RewardTime.AFTERNOON, true),
        RewardScene("fireflies", "watching dragonflies drift over a pond", setOf(Season.SUMMER), Sky.DRY, RewardTime.AFTERNOON, true),
        RewardScene("pier", "sitting on a wooden pier with feet in the water", setOf(Season.SUMMER), Sky.DRY, RewardTime.SUNSET, true),
        RewardScene("fireworks", "eating watermelon on a porch while clouds drift across the sky", setOf(Season.SUMMER), Sky.DRY, RewardTime.AFTERNOON, true),
        RewardScene("storm-porch", "watching a summer storm from a covered porch with a cold drink, rain pouring off the eaves", setOf(Season.SUMMER), Sky.WET, RewardTime.AFTERNOON, true),
        RewardScene("maple-park", "walking through a park of golden maple leaves", setOf(Season.AUTUMN), Sky.DRY, RewardTime.DUSK, true),
        RewardScene("campfire", "roasting marshmallows by a small campfire among autumn trees", setOf(Season.AUTUMN), Sky.DRY, RewardTime.AFTERNOON, true),
        RewardScene("harvest-moon", "watching golden fields from a farm path", setOf(Season.AUTUMN), Sky.DRY, RewardTime.SUNSET, true),
        // 雪景不限定正在下雪；实时天气决定是否有降雪。
        RewardScene("snowman", "building a small snowman in fresh snow", setOf(Season.WINTER), time = RewardTime.MORNING, outdoor = true),
        RewardScene("fireplace", "warming hands by a crackling fireplace beside a frosty window", setOf(Season.WINTER), time = RewardTime.AFTERNOON),
        RewardScene("snowy-street", "walking down a snowy street past decorated shop windows", setOf(Season.WINTER), time = RewardTime.MORNING, outdoor = true),
        RewardScene("summer-beach", "collecting seashells on a sandy beach beside rolling waves", setOf(Season.SUMMER), Sky.DRY, RewardTime.MORNING, true),
        RewardScene("beach-sandcastle", "building a sandcastle on a beach beside a striped parasol", setOf(Season.SPRING, Season.SUMMER, Season.AUTUMN), Sky.DRY, RewardTime.AFTERNOON, true),
        RewardScene("field-path", "cycling along a field path between crops and wildflowers", setOf(Season.SPRING, Season.SUMMER, Season.AUTUMN), Sky.DRY, RewardTime.MORNING, true),
        RewardScene("meadow-picnic", "unpacking a picnic basket on a meadow beside tall grasses", setOf(Season.SPRING, Season.SUMMER, Season.AUTUMN), Sky.DRY, RewardTime.AFTERNOON, true),
        RewardScene("park-bench", "reading on a park bench beside a stone fountain", sky = Sky.DRY, time = RewardTime.AFTERNOON, outdoor = true),
        RewardScene("park-frisbee", "throwing a frisbee across a park lawn", sky = Sky.DRY, time = RewardTime.SUNSET, outdoor = true),
        RewardScene("street-market", "browsing fruit stalls along a cobbled market street", sky = Sky.DRY, time = RewardTime.MORNING, outdoor = true),
        RewardScene("riverside-walk", "walking along a riverside promenade past moored boats", sky = Sky.DRY, time = RewardTime.DUSK, outdoor = true),
        RewardScene("forest-trail", "hiking a forest trail among mossy stones and tall trees", sky = Sky.DRY, time = RewardTime.MORNING, outdoor = true),
        RewardScene("lakeside-sketch", "sketching reeds and distant hills on a lakeside boardwalk", sky = Sky.DRY, time = RewardTime.SUNSET, outdoor = true),
        RewardScene("rainy-park", "walking under an umbrella along a rain-soaked park path", sky = Sky.WET, time = RewardTime.MORNING, outdoor = true),
        RewardScene("rainy-arcade", "browsing an open-air street bookstall under a covered arcade as rain falls beyond the awning", sky = Sky.WET, time = RewardTime.AFTERNOON, outdoor = true),
        RewardScene("lake-shelter", "watching rain ripple across a lake from a roofed lakeside pavilion", sky = Sky.WET, time = RewardTime.DUSK, outdoor = true),
        RewardScene("forest-shelter", "resting at an open-sided forest shelter as rain drips from leaves", sky = Sky.WET, time = RewardTime.AFTERNOON, outdoor = true),
    )

    /**
     * 里程碑纪念版：比平时更隆重一点，越往后越盛大。不进 [all]，[pick] 永远挑不到它们。
     * 文案里不出现数字 —— 模型画数字十有八九画错，纪念的「第几天」由界面上的徽章来说。
     */
    private val milestoneScenes: Map<Int, RewardScene> = listOf(
        RewardScene("milestone-3", "blowing out a single candle on a little cupcake at a kitchen table", time = RewardTime.MORNING),
        RewardScene("milestone-7", "holding a colourful paper lantern in a garden", time = RewardTime.SUNSET, outdoor = true),
        RewardScene("milestone-14", "celebrating in a room strung with fairy lights and colourful balloons", time = RewardTime.AFTERNOON),
        RewardScene("milestone-21", "holding a bouquet of flowers on a terrace", time = RewardTime.SUNSET, outdoor = true),
        RewardScene("milestone-30", "standing on a hilltop as colourful confetti swirls", time = RewardTime.AFTERNOON, outdoor = true),
        RewardScene("milestone-60", "sitting at a festive garden table with a decorated cake", time = RewardTime.AFTERNOON, outdoor = true),
        RewardScene("milestone-100", "riding in a hot-air balloon while confetti swirls around", time = RewardTime.DUSK, outdoor = true),
        RewardScene("milestone-180", "standing in a meadow holding a small golden trophy as ribbons flutter in the breeze", time = RewardTime.MORNING, outdoor = true),
        RewardScene("milestone-365", "wearing a flower crown at a lantern festival with confetti overhead", time = RewardTime.SUNSET, outdoor = true),
    ).associateBy { it.key.removePrefix("milestone-").toInt() }

    private const val MILESTONE_PREFIX = "milestone-"

    /** 连续第 [days] 天的纪念场景；不在表里的天数给一个通用的庆祝场景。 */
    fun milestone(days: Int): RewardScene = milestoneScenes[days] ?: RewardScene(
        key = "$MILESTONE_PREFIX$days",
        text = "celebrating a special day in a room with lanterns, flowers and a small cake",
        time = RewardTime.AFTERNOON,
        outdoor = false,
    )

    /** 场景 key 是纪念版就返回第几天，否则 null。 */
    fun milestoneOf(key: String): Int? =
        key.takeIf { it.startsWith(MILESTONE_PREFIX) }?.removePrefix(MILESTONE_PREFIX)?.toIntOrNull()?.takeIf { it > 0 }

    fun byKey(key: String): RewardScene? = all.firstOrNull { it.key == key } ?: milestoneOf(key)?.let(::milestone)

    /**
     * [day] 这天打了卡之后是连续第几天：数 [day] 之前连着打卡的天数再加一。
     * 预生成时当天还没打卡，按「会打」来算，这样纪念版能提前画好。
     */
    fun streakIfCheckedIn(checked: Set<LocalDate>, day: LocalDate): Int {
        var cursor = day.minusDays(1)
        var count = 1
        while (cursor in checked) {
            count++
            cursor = cursor.minusDays(1)
        }
        return count
    }

    /**
     * 选今天的场景：当季、合天气的场景里，去掉最近 [NO_REPEAT_DAYS] 天（含当天之前生成过的那张）用过的，
     * 再按日期确定性地挑一个。同样的输入永远得到同样的结果 —— 可单测，也不依赖随机数状态。
     *
     * 挑不出来时逐级放宽：先不管「不重复」，再不管天气 —— 总能挑到一个。
     *
     * @param used 哪天 → 那天用过的场景 key。
     * @param weather 当天的天气；null = 没查到，不按天气筛。
     */
    fun pick(day: LocalDate, used: Map<LocalDate, String>, weather: WeatherKind? = null): RewardScene {
        val season = Season.of(day)
        val pool = all.filter { it.seasons.isEmpty() || season in it.seasons }
        val fits = pool.filter { it.fits(weather) }.ifEmpty { pool }
        val recent = used.filterKeys { !it.isAfter(day) && !it.isBefore(day.minusDays(NO_REPEAT_DAYS)) }.values.toSet()
        val fresh = fits.filter { it.key !in recent }.ifEmpty { fits }
        // 黄金比例常数打散相邻日期的种子，避免连着几天落在表里相邻的位置
        val seed = day.toEpochDay() * -0x61c8864680b583ebL
        return fresh[Random(seed).nextInt(fresh.size)]
    }

    private fun RewardScene.fits(weather: WeatherKind?): Boolean = when {
        weather == null -> true
        // 雨雪时不选需要干燥天气的露天场景
        sky == Sky.DRY -> !weather.wet
        sky == Sky.WET -> weather.rainy
        else -> true
    }
}

/** 拼奖励图的提示词。纯函数，单测覆盖各种参考图组合。 */
internal object RewardPrompt {

    /**
     * @param characterImages 角色参考图张数，排在最前（Image 1…n）；同一个角色的不同角度。
     * @param hasStyle 有没有画风参考图，排在角色图后面（Image n+1）。
     */
    fun build(
        scene: RewardScene,
        characterImages: Int,
        hasStyle: Boolean,
        characterNote: String,
        styleNote: String,
        weather: WeatherNow? = null,
        special: Boolean = false,
    ): String = buildList {
        val hasCharacter = characterImages > 0
        add("A vertical phone wallpaper illustration in 9:16 portrait.")
        if (hasCharacter) {
            val reference = when {
                characterImages == 1 && hasStyle -> "Image 1 is the character reference"
                characterImages == 1 -> "The reference image is the character reference"
                hasStyle -> "Images 1 to $characterImages are character references, all showing the same individual from different angles or poses"
                else -> "The reference images are character references, all showing the same individual from different angles or poses"
            }
            add("$reference: preserve the same individual's species, facial structure and feature proportions, eye shape and eye colour, hairstyle and hair colour or fur colours and marking placement, body proportions, and visible ears and tail. Character identity takes priority over style.")
            add("Clothing may change to suit the weather and activity; poses and facial expressions may vary naturally.")
        }
        if (hasStyle) {
            val reference = if (hasCharacter) "Image ${characterImages + 1}" else "The reference image"
            val identity = when {
                hasCharacter -> ", or override the character reference's inherent colours."
                characterNote.isNotBlank() -> ", or override the described character's inherent colours."
                else -> ". Create an original character suited to the scene."
            }
            add("$reference is the style reference: borrow rendering techniques, line work, brushwork, textures and shading only; do not copy its character or composition$identity Follow the lighting specified below.")
        }
        characterNote.trim().takeIf { it.isNotEmpty() }?.let { add("Character: $it") }
        styleNote.trim().takeIf { it.isNotEmpty() }?.let { add("Style notes: $it") }
        if (!hasStyle && styleNote.isBlank()) {
            if (hasCharacter) add("Style: continue the character reference's art style.")
            else add("Style: detailed illustration.")
        }
        add("Scene: the character is ${scene.text}.")
        add("Time of day: ${scene.time.description}.")
        add("Lighting: ${lighting(scene.time, scene.outdoor, weather?.kind)}.")
        weather?.let { add(weatherLine(it)) }
        if (special) add("Occasion: a special milestone celebration with festive decorations.")
        add("One clear focal character, full or half body; keep the top quarter calm and uncluttered so a lock-screen clock stays readable.")
        add("No text, letters, numbers, logos or watermarks in the picture.")
    }.joinToString("\n")

    private fun lighting(time: RewardTime, outdoor: Boolean, weather: WeatherKind?): String {
        if (!outdoor) return "soft ambient and side lighting suited to the interior, retaining any dim surroundings and local light sources"
        return when (weather) {
            WeatherKind.FOG -> "softened, low-contrast natural light in mist at ${time.description}"
            WeatherKind.CLOUDY, WeatherKind.DRIZZLE, WeatherKind.RAIN, WeatherKind.SNOW, WeatherKind.THUNDER ->
                "diffuse soft natural light under cloud cover at ${time.description}, without direct sunbeams"
            else -> when (time) {
                RewardTime.MORNING -> "low-angle morning sunlight with soft elongated shadows"
                RewardTime.AFTERNOON -> "natural afternoon sunlight with defined shadows"
                RewardTime.SUNSET -> "low golden sunset light with long shadows"
                RewardTime.DUSK -> "fading blue-hour natural light with subdued shadows"
            }
        }
    }

    private fun weatherLine(weather: WeatherNow): String {
        val sky = when (weather.kind) {
            WeatherKind.CLEAR -> "a clear sky"
            WeatherKind.PARTLY_CLOUDY -> "a few soft clouds drifting across the sky"
            WeatherKind.CLOUDY -> "an overcast sky"
            WeatherKind.FOG -> "mist"
            WeatherKind.DRIZZLE -> "a light drizzle, everything damp and glistening"
            WeatherKind.RAIN -> "rain with wet, reflective ground"
            WeatherKind.SNOW -> "snow falling softly"
            WeatherKind.THUNDER -> "a thunderstorm"
        }
        val temperature = when {
            weather.temperature <= 0 -> "; freezing cold, the character is bundled up warmly"
            weather.temperature <= 8 -> "; chilly, the character wears warm clothes"
            weather.temperature >= 28 -> "; hot weather, the character wears light clothes"
            else -> "; mild weather, the character wears comfortable midweight clothes"
        }
        return "Today's weather: $sky outdoors$temperature."
    }
}

/** 奖励图能不能生成。按先后顺序检查，界面只显示第一个缺的。 */
internal enum class RewardReadiness {
    OFF, NO_KEY, NO_SUBJECT, READY;

    companion object {
        fun of(settings: RewardSettings, imageApiKey: String): RewardReadiness = when {
            !settings.enabled -> OFF
            imageApiKey.isBlank() -> NO_KEY
            settings.characterRefs.isEmpty() && settings.styles.none { it.ref != null } -> NO_SUBJECT
            else -> READY
        }
    }
}
