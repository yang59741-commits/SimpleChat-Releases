package com.simplechat.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.Color
import com.simplechat.app.R.drawable as Art
import com.simplechat.app.medication.Season
import com.simplechat.app.ui.SplashOccasion.*

internal enum class SplashFlourish { STARS, CONFETTI, HEARTS, LEAVES, SNOW, QUIET, PAWS, BUBBLES, PETALS }

internal data class SplashLook(
    @DrawableRes val character: Int,
    @DrawableRes val entrance: Int,
    @DrawableRes val layer: Int,
    val accent: Color,
    val flourish: SplashFlourish,
)

// Only the chosen pair and its matching colour layer are decoded.
internal fun SplashDay.look(): SplashLook = when (occasion) {
    EVERYDAY -> when (season) {
        Season.SPRING -> SplashLook(
            Art.splash_pose_spring, Art.splash_pose_peek_spring, Art.splash_knit_spring,
            Color(0xFFEF7794), SplashFlourish.STARS,
        )
        Season.SUMMER -> SplashLook(
            Art.splash_pose_summer, Art.splash_pose_peek_summer, Art.splash_knit_summer,
            Color(0xFF169FAE), SplashFlourish.STARS,
        )
        Season.AUTUMN -> SplashLook(
            Art.splash_pose_autumn, Art.splash_pose_peek_autumn, Art.splash_knit_autumn,
            Color(0xFFDE7434), SplashFlourish.LEAVES,
        )
        Season.WINTER -> SplashLook(
            Art.splash_pose_winter, Art.splash_pose_peek_winter, Art.splash_knit_winter,
            Color(0xFF559BD5), SplashFlourish.SNOW,
        )
    }
    BIRTHDAY -> when (season) {
        Season.SPRING -> SplashLook(
            Art.splash_pose_birthday_spring, Art.splash_pose_peek_birthday_spring, Art.splash_knit_birthday_spring,
            Color(0xFFEF668A), SplashFlourish.CONFETTI,
        )
        Season.SUMMER -> SplashLook(
            Art.splash_pose_birthday_summer, Art.splash_pose_peek_birthday_summer, Art.splash_knit_birthday_summer,
            Color(0xFF0DB1B4), SplashFlourish.CONFETTI,
        )
        Season.AUTUMN -> SplashLook(
            Art.splash_pose_birthday_autumn, Art.splash_pose_peek_birthday_autumn, Art.splash_knit_birthday_autumn,
            Color(0xFFE57635), SplashFlourish.CONFETTI,
        )
        Season.WINTER -> SplashLook(
            Art.splash_pose_birthday_winter, Art.splash_pose_peek_birthday_winter, Art.splash_knit_birthday_winter,
            Color(0xFF6586E7), SplashFlourish.CONFETTI,
        )
    }
    NEW_YEAR -> SplashLook(
        Art.splash_pose_new_year, Art.splash_pose_peek_new_year, Art.splash_knit_new_year,
        Color(0xFFFA8334), SplashFlourish.CONFETTI,
    )
    LITTLE_NEW_YEAR -> SplashLook(
        Art.splash_pose_little_new_year, Art.splash_pose_peek_little_new_year, Art.splash_knit_little_new_year,
        Color(0xFFEF6246), SplashFlourish.STARS,
    )
    NEW_YEAR_EVE -> SplashLook(
        Art.splash_pose_new_year_eve, Art.splash_pose_peek_new_year_eve, Art.splash_knit_new_year_eve,
        Color(0xFFDB4336), SplashFlourish.CONFETTI,
    )
    SPRING_FESTIVAL -> SplashLook(
        Art.splash_pose_spring_festival, Art.splash_pose_peek_spring_festival, Art.splash_knit_spring_festival,
        Color(0xFFE84B39), SplashFlourish.CONFETTI,
    )
    LANTERN -> SplashLook(
        Art.splash_pose_lantern, Art.splash_pose_peek_lantern, Art.splash_knit_lantern,
        Color(0xFFDE5839), SplashFlourish.STARS,
    )
    QINGMING -> SplashLook(
        Art.splash_pose_qingming, Art.splash_pose_peek_qingming, Art.splash_knit_qingming,
        Color(0xFF679C7E), SplashFlourish.QUIET,
    )
    LABOUR -> SplashLook(
        Art.splash_pose_labour, Art.splash_pose_peek_labour, Art.splash_knit_labour,
        Color(0xFF438FBA), SplashFlourish.STARS,
    )
    CHILDREN -> SplashLook(
        Art.splash_pose_children, Art.splash_pose_peek_children, Art.splash_knit_children,
        Color(0xFFF46792), SplashFlourish.CONFETTI,
    )
    DRAGON_BOAT -> SplashLook(
        Art.splash_pose_dragon_boat, Art.splash_pose_peek_dragon_boat, Art.splash_knit_dragon_boat,
        Color(0xFF399874), SplashFlourish.LEAVES,
    )
    QIXI -> SplashLook(
        Art.splash_pose_qixi, Art.splash_pose_peek_qixi, Art.splash_knit_qixi,
        Color(0xFFB672D1), SplashFlourish.HEARTS,
    )
    MID_AUTUMN -> SplashLook(
        Art.splash_pose_mid_autumn, Art.splash_pose_peek_mid_autumn, Art.splash_knit_mid_autumn,
        Color(0xFF8D73BF), SplashFlourish.STARS,
    )
    NATIONAL_DAY -> SplashLook(
        Art.splash_pose_national_day, Art.splash_pose_peek_national_day, Art.splash_knit_national_day,
        Color(0xFFE34832), SplashFlourish.CONFETTI,
    )
    DOUBLE_NINTH -> SplashLook(
        Art.splash_pose_double_ninth, Art.splash_pose_peek_double_ninth, Art.splash_knit_double_ninth,
        Color(0xFFDB8436), SplashFlourish.LEAVES,
    )
    WINTER_SOLSTICE -> SplashLook(
        Art.splash_pose_winter_solstice, Art.splash_pose_peek_winter_solstice, Art.splash_knit_winter_solstice,
        Color(0xFF6A93C6), SplashFlourish.SNOW,
    )
    LABA -> SplashLook(
        Art.splash_pose_laba, Art.splash_pose_peek_laba, Art.splash_knit_laba,
        Color(0xFFCA6C52), SplashFlourish.STARS,
    )
    VALENTINE -> SplashLook(
        Art.splash_pose_valentine, Art.splash_pose_peek_valentine, Art.splash_knit_love,
        Color(0xFFED5777), SplashFlourish.HEARTS,
    )
    EASTER -> SplashLook(
        Art.splash_pose_easter, Art.splash_pose_peek_easter, Art.splash_knit_easter,
        Color(0xFFA36BD8), SplashFlourish.STARS,
    )
    MOTHER -> SplashLook(
        Art.splash_pose_mother, Art.splash_pose_peek_mother, Art.splash_knit_mother,
        Color(0xFFEF7192), SplashFlourish.HEARTS,
    )
    FATHER -> SplashLook(
        Art.splash_pose_father, Art.splash_pose_peek_father, Art.splash_knit_father,
        Color(0xFFBF5360), SplashFlourish.HEARTS,
    )
    HALLOWEEN -> SplashLook(
        Art.splash_pose_halloween, Art.splash_pose_peek_halloween, Art.splash_knit_halloween,
        Color(0xFF9559BE), SplashFlourish.STARS,
    )
    THANKSGIVING -> SplashLook(
        Art.splash_pose_thanksgiving, Art.splash_pose_peek_thanksgiving, Art.splash_knit_thanksgiving,
        Color(0xFFD67A3E), SplashFlourish.LEAVES,
    )
    CHRISTMAS -> SplashLook(
        Art.splash_pose_christmas, Art.splash_pose_peek_christmas, Art.splash_knit_christmas,
        Color(0xFFDC463D), SplashFlourish.SNOW,
    )
    SPRING_BEGINS -> SplashLook(
        Art.splash_pose_spring_begins, Art.splash_pose_peek_spring_begins, Art.splash_knit_spring_begins,
        Color(0xFF47A675), SplashFlourish.LEAVES,
    )
    RAIN_WATER -> SplashLook(
        Art.splash_pose_rain_water, Art.splash_pose_peek_rain_water, Art.splash_knit_rain_water,
        Color(0xFF29A6D3), SplashFlourish.BUBBLES,
    )
    INSECTS_AWAKEN -> SplashLook(
        Art.splash_pose_insects_awaken, Art.splash_pose_peek_insects_awaken, Art.splash_knit_insects_awaken,
        Color(0xFFF58439), SplashFlourish.LEAVES,
    )
    SPRING_EQUINOX -> SplashLook(
        Art.splash_pose_spring_equinox, Art.splash_pose_peek_spring_equinox, Art.splash_knit_spring_equinox,
        Color(0xFFF285A1), SplashFlourish.PETALS,
    )
    GRAIN_RAIN -> SplashLook(
        Art.splash_pose_grain_rain, Art.splash_pose_peek_grain_rain, Art.splash_knit_grain_rain,
        Color(0xFF459F83), SplashFlourish.BUBBLES,
    )
    DRAGON_HEAD -> SplashLook(
        Art.splash_pose_dragon_head, Art.splash_pose_peek_dragon_head, Art.splash_knit_dragon_head,
        Color(0xFFE65535), SplashFlourish.CONFETTI,
    )
    SUMMER_BEGINS -> SplashLook(
        Art.splash_pose_summer_begins, Art.splash_pose_peek_summer_begins, Art.splash_knit_summer_begins,
        Color(0xFFF49432), SplashFlourish.STARS,
    )
    GRAIN_BUDS -> SplashLook(
        Art.splash_pose_grain_buds, Art.splash_pose_peek_grain_buds, Art.splash_knit_grain_buds,
        Color(0xFF85A543), SplashFlourish.LEAVES,
    )
    GRAIN_IN_EAR -> SplashLook(
        Art.splash_pose_grain_in_ear, Art.splash_pose_peek_grain_in_ear, Art.splash_knit_grain_in_ear,
        Color(0xFFDA962A), SplashFlourish.LEAVES,
    )
    SUMMER_SOLSTICE -> SplashLook(
        Art.splash_pose_summer_solstice, Art.splash_pose_peek_summer_solstice, Art.splash_knit_summer_solstice,
        Color(0xFFF09D23), SplashFlourish.STARS,
    )
    MINOR_HEAT -> SplashLook(
        Art.splash_pose_minor_heat, Art.splash_pose_peek_minor_heat, Art.splash_knit_minor_heat,
        Color(0xFF16AEAC), SplashFlourish.BUBBLES,
    )
    MAJOR_HEAT -> SplashLook(
        Art.splash_pose_major_heat, Art.splash_pose_peek_major_heat, Art.splash_knit_major_heat,
        Color(0xFFEF6254), SplashFlourish.BUBBLES,
    )
    AUTUMN_BEGINS -> SplashLook(
        Art.splash_pose_autumn_begins, Art.splash_pose_peek_autumn_begins, Art.splash_knit_autumn_begins,
        Color(0xFFDA792F), SplashFlourish.LEAVES,
    )
    END_HEAT -> SplashLook(
        Art.splash_pose_end_heat, Art.splash_pose_peek_end_heat, Art.splash_knit_end_heat,
        Color(0xFF53A58A), SplashFlourish.LEAVES,
    )
    WHITE_DEW -> SplashLook(
        Art.splash_pose_white_dew, Art.splash_pose_peek_white_dew, Art.splash_knit_white_dew,
        Color(0xFF66A9C4), SplashFlourish.BUBBLES,
    )
    AUTUMN_EQUINOX -> SplashLook(
        Art.splash_pose_autumn_equinox, Art.splash_pose_peek_autumn_equinox, Art.splash_knit_autumn_equinox,
        Color(0xFFCB6B42), SplashFlourish.LEAVES,
    )
    COLD_DEW -> SplashLook(
        Art.splash_pose_cold_dew, Art.splash_pose_peek_cold_dew, Art.splash_knit_cold_dew,
        Color(0xFF5888BD), SplashFlourish.BUBBLES,
    )
    FROST_DESCENT -> SplashLook(
        Art.splash_pose_frost_descent, Art.splash_pose_peek_frost_descent, Art.splash_knit_frost_descent,
        Color(0xFFE5813E), SplashFlourish.LEAVES,
    )
    WINTER_BEGINS -> SplashLook(
        Art.splash_pose_winter_begins, Art.splash_pose_peek_winter_begins, Art.splash_knit_winter_begins,
        Color(0xFF6391CE), SplashFlourish.SNOW,
    )
    LIGHT_SNOW -> SplashLook(
        Art.splash_pose_light_snow, Art.splash_pose_peek_light_snow, Art.splash_knit_light_snow,
        Color(0xFF6EAACE), SplashFlourish.SNOW,
    )
    HEAVY_SNOW -> SplashLook(
        Art.splash_pose_heavy_snow, Art.splash_pose_peek_heavy_snow, Art.splash_knit_heavy_snow,
        Color(0xFF5B90BC), SplashFlourish.SNOW,
    )
    MINOR_COLD -> SplashLook(
        Art.splash_pose_minor_cold, Art.splash_pose_peek_minor_cold, Art.splash_knit_minor_cold,
        Color(0xFF5891CE), SplashFlourish.SNOW,
    )
    GREAT_COLD -> SplashLook(
        Art.splash_pose_great_cold, Art.splash_pose_peek_great_cold, Art.splash_knit_great_cold,
        Color(0xFFDF5F56), SplashFlourish.SNOW,
    )
    FLOWER_FESTIVAL -> SplashLook(
        Art.splash_pose_flower_festival, Art.splash_pose_peek_flower_festival, Art.splash_knit_flower_festival,
        Color(0xFFE674A2), SplashFlourish.PETALS,
    )
    VISITING_HOME -> SplashLook(
        Art.splash_pose_visiting_home, Art.splash_pose_peek_visiting_home, Art.splash_knit_visiting_home,
        Color(0xFFE75436), SplashFlourish.CONFETTI,
    )
    WELCOME_FORTUNE -> SplashLook(
        Art.splash_pose_welcome_fortune, Art.splash_pose_peek_welcome_fortune, Art.splash_knit_welcome_fortune,
        Color(0xFFE44826), SplashFlourish.CONFETTI,
    )
    RENRI -> SplashLook(
        Art.splash_pose_renri, Art.splash_pose_peek_renri, Art.splash_knit_renri,
        Color(0xFFE87649), SplashFlourish.PETALS,
    )
    GRANARY -> SplashLook(
        Art.splash_pose_granary, Art.splash_pose_peek_granary, Art.splash_knit_granary,
        Color(0xFFD59336), SplashFlourish.LEAVES,
    )
    SHANGSI -> SplashLook(
        Art.splash_pose_shangsi, Art.splash_pose_peek_shangsi, Art.splash_knit_shangsi,
        Color(0xFF49A78E), SplashFlourish.PETALS,
    )
    BUDDHA_BIRTHDAY -> SplashLook(
        Art.splash_pose_buddha_birthday, Art.splash_pose_peek_buddha_birthday, Art.splash_knit_buddha_birthday,
        Color(0xFFDB8B85), SplashFlourish.PETALS,
    )
    SUN_CLOTHES -> SplashLook(
        Art.splash_pose_sun_clothes, Art.splash_pose_peek_sun_clothes, Art.splash_knit_sun_clothes,
        Color(0xFF268BB2), SplashFlourish.STARS,
    )
    ZHONGYUAN -> SplashLook(
        Art.splash_pose_zhongyuan, Art.splash_pose_peek_zhongyuan, Art.splash_knit_zhongyuan,
        Color(0xFF8579AC), SplashFlourish.QUIET,
    )
    WINTER_CLOTHES -> SplashLook(
        Art.splash_pose_winter_clothes, Art.splash_pose_peek_winter_clothes, Art.splash_knit_winter_clothes,
        Color(0xFF708CAB), SplashFlourish.QUIET,
    )
    XIAYUAN -> SplashLook(
        Art.splash_pose_xiayuan, Art.splash_pose_peek_xiayuan, Art.splash_knit_xiayuan,
        Color(0xFF637C9E), SplashFlourish.QUIET,
    )
    TOFU_DAY -> SplashLook(
        Art.splash_pose_tofu_day, Art.splash_pose_peek_tofu_day, Art.splash_knit_tofu_day,
        Color(0xFFA58D44), SplashFlourish.STARS,
    )
    PAPER_CUTTING -> SplashLook(
        Art.splash_pose_paper_cutting, Art.splash_pose_peek_paper_cutting, Art.splash_knit_paper_cutting,
        Color(0xFFE25138), SplashFlourish.CONFETTI,
    )
    WOMEN -> SplashLook(
        Art.splash_pose_women, Art.splash_pose_peek_women, Art.splash_knit_women,
        Color(0xFFCE648F), SplashFlourish.PETALS,
    )
    ARBOR -> SplashLook(
        Art.splash_pose_arbor, Art.splash_pose_peek_arbor, Art.splash_knit_arbor,
        Color(0xFF389F77), SplashFlourish.LEAVES,
    )
    SPACE_CHINA -> SplashLook(
        Art.splash_pose_space_china, Art.splash_pose_peek_space_china, Art.splash_knit_space_china,
        Color(0xFF5076D2), SplashFlourish.STARS,
    )
    YOUTH -> SplashLook(
        Art.splash_pose_youth, Art.splash_pose_peek_youth, Art.splash_knit_youth,
        Color(0xFF3E95C8), SplashFlourish.CONFETTI,
    )
    NURSE -> SplashLook(
        Art.splash_pose_nurse, Art.splash_pose_peek_nurse, Art.splash_knit_nurse,
        Color(0xFF22A6AD), SplashFlourish.HEARTS,
    )
    TOURISM -> SplashLook(
        Art.splash_pose_tourism, Art.splash_pose_peek_tourism, Art.splash_knit_tourism,
        Color(0xFF3FA285), SplashFlourish.LEAVES,
    )
    LOVE_520 -> SplashLook(
        Art.splash_pose_love_520, Art.splash_pose_peek_love_520, Art.splash_knit_love_520,
        Color(0xFFF05F75), SplashFlourish.HEARTS,
    )
    JULY_FIRST -> SplashLook(
        Art.splash_pose_july_first, Art.splash_pose_peek_july_first, Art.splash_knit_july_first,
        Color(0xFFD94734), SplashFlourish.STARS,
    )
    AUGUST_FIRST -> SplashLook(
        Art.splash_pose_august_first, Art.splash_pose_peek_august_first, Art.splash_knit_august_first,
        Color(0xFFD8332F), SplashFlourish.STARS,
    )
    DOCTORS -> SplashLook(
        Art.splash_pose_doctors, Art.splash_pose_peek_doctors, Art.splash_knit_doctors,
        Color(0xFF299F95), SplashFlourish.HEARTS,
    )
    TEACHERS -> SplashLook(
        Art.splash_pose_teachers, Art.splash_pose_peek_teachers, Art.splash_knit_teachers,
        Color(0xFF58876C), SplashFlourish.HEARTS,
    )
    YEAR_END -> SplashLook(
        Art.splash_pose_year_end, Art.splash_pose_peek_year_end, Art.splash_knit_year_end,
        Color(0xFF7867BD), SplashFlourish.CONFETTI,
    )
    WHITE_DAY -> SplashLook(
        Art.splash_pose_white_day, Art.splash_pose_peek_white_day, Art.splash_knit_white_day,
        Color(0xFFD576A1), SplashFlourish.HEARTS,
    )
    ST_PATRICK -> SplashLook(
        Art.splash_pose_st_patrick, Art.splash_pose_peek_st_patrick, Art.splash_knit_st_patrick,
        Color(0xFF299769), SplashFlourish.LEAVES,
    )
    APRIL_FOOLS -> SplashLook(
        Art.splash_pose_april_fools, Art.splash_pose_peek_april_fools, Art.splash_knit_april_fools,
        Color(0xFFEF729D), SplashFlourish.CONFETTI,
    )
    HINAMATSURI -> SplashLook(
        Art.splash_pose_hinamatsuri, Art.splash_pose_peek_hinamatsuri, Art.splash_knit_hinamatsuri,
        Color(0xFFE67790), SplashFlourish.PETALS,
    )
    KOINOBORI -> SplashLook(
        Art.splash_pose_koinobori, Art.splash_pose_peek_koinobori, Art.splash_knit_koinobori,
        Color(0xFF3C9AD4), SplashFlourish.BUBBLES,
    )
    TANABATA -> SplashLook(
        Art.splash_pose_tanabata, Art.splash_pose_peek_tanabata, Art.splash_knit_tanabata,
        Color(0xFFA26DD5), SplashFlourish.STARS,
    )
    SONGKRAN -> SplashLook(
        Art.splash_pose_songkran, Art.splash_pose_peek_songkran, Art.splash_knit_songkran,
        Color(0xFF1BAECE), SplashFlourish.BUBBLES,
    )
    CARNIVAL -> SplashLook(
        Art.splash_pose_carnival, Art.splash_pose_peek_carnival, Art.splash_knit_carnival,
        Color(0xFFDD54AE), SplashFlourish.CONFETTI,
    )
    TOMATINA -> SplashLook(
        Art.splash_pose_tomatina, Art.splash_pose_peek_tomatina, Art.splash_knit_tomatina,
        Color(0xFFE34132), SplashFlourish.CONFETTI,
    )
    HOLI -> SplashLook(
        Art.splash_pose_holi, Art.splash_pose_peek_holi, Art.splash_knit_holi,
        Color(0xFFD553A9), SplashFlourish.CONFETTI,
    )
    DIWALI -> SplashLook(
        Art.splash_pose_diwali, Art.splash_pose_peek_diwali, Art.splash_knit_diwali,
        Color(0xFFDF7838), SplashFlourish.STARS,
    )
    EID -> SplashLook(
        Art.splash_pose_eid, Art.splash_pose_peek_eid, Art.splash_knit_eid,
        Color(0xFF2FA58A), SplashFlourish.STARS,
    )
    FRANCE_DAY -> SplashLook(
        Art.splash_pose_france_day, Art.splash_pose_peek_france_day, Art.splash_knit_france_day,
        Color(0xFF5172C0), SplashFlourish.CONFETTI,
    )
    OKTOBERFEST -> SplashLook(
        Art.splash_pose_oktoberfest, Art.splash_pose_peek_oktoberfest, Art.splash_knit_oktoberfest,
        Color(0xFF408CCC), SplashFlourish.CONFETTI,
    )
    SHICHIGOSAN -> SplashLook(
        Art.splash_pose_shichigosan, Art.splash_pose_peek_shichigosan, Art.splash_knit_shichigosan,
        Color(0xFFEA7668), SplashFlourish.PETALS,
    )
    DAY_OF_DEAD -> SplashLook(
        Art.splash_pose_day_of_dead, Art.splash_pose_peek_day_of_dead, Art.splash_knit_day_of_dead,
        Color(0xFFA05CAD), SplashFlourish.PETALS,
    )
    CHRISTMAS_EVE -> SplashLook(
        Art.splash_pose_christmas_eve, Art.splash_pose_peek_christmas_eve, Art.splash_knit_christmas_eve,
        Color(0xFFD44B3F), SplashFlourish.SNOW,
    )
    BOXING_DAY -> SplashLook(
        Art.splash_pose_boxing_day, Art.splash_pose_peek_boxing_day, Art.splash_knit_boxing_day,
        Color(0xFF299A87), SplashFlourish.CONFETTI,
    )
    POLAR_BEAR -> SplashLook(
        Art.splash_pose_polar_bear, Art.splash_pose_peek_polar_bear, Art.splash_knit_polar_bear,
        Color(0xFF5289CA), SplashFlourish.PAWS,
    )
    PANDA -> SplashLook(
        Art.splash_pose_panda, Art.splash_pose_peek_panda, Art.splash_knit_panda,
        Color(0xFF398C75), SplashFlourish.PAWS,
    )
    PENGUIN -> SplashLook(
        Art.splash_pose_penguin, Art.splash_pose_peek_penguin, Art.splash_knit_penguin,
        Color(0xFF4D94BC), SplashFlourish.SNOW,
    )
    SEA_TURTLE -> SplashLook(
        Art.splash_pose_sea_turtle, Art.splash_pose_peek_sea_turtle, Art.splash_knit_sea_turtle,
        Color(0xFF289D9E), SplashFlourish.BUBBLES,
    )
    TIGER -> SplashLook(
        Art.splash_pose_tiger, Art.splash_pose_peek_tiger, Art.splash_knit_tiger,
        Color(0xFFD87427), SplashFlourish.PAWS,
    )
    CAT -> SplashLook(
        Art.splash_pose_cat, Art.splash_pose_peek_cat, Art.splash_knit_cat,
        Color(0xFFDD708A), SplashFlourish.PAWS,
    )
    ELEPHANT -> SplashLook(
        Art.splash_pose_elephant, Art.splash_pose_peek_elephant, Art.splash_knit_elephant,
        Color(0xFF6B92B2), SplashFlourish.HEARTS,
    )
    WOLF -> SplashLook(
        Art.splash_pose_wolf, Art.splash_pose_peek_wolf, Art.splash_knit_wolf,
        Color(0xFF736AC5), SplashFlourish.PAWS,
    )
    DOG -> SplashLook(
        Art.splash_pose_dog, Art.splash_pose_peek_dog, Art.splash_knit_dog,
        Color(0xFFD38242), SplashFlourish.PAWS,
    )
    ANIMAL_DAY -> SplashLook(
        Art.splash_pose_animal_day, Art.splash_pose_peek_animal_day, Art.splash_knit_animal_day,
        Color(0xFFCE704A), SplashFlourish.PAWS,
    )
    MIGRATORY_BIRDS -> SplashLook(
        Art.splash_pose_migratory_birds, Art.splash_pose_peek_migratory_birds, Art.splash_knit_migratory_birds,
        Color(0xFF4799BE), SplashFlourish.LEAVES,
    )
    RED_PANDA -> SplashLook(
        Art.splash_pose_red_panda, Art.splash_pose_peek_red_panda, Art.splash_knit_red_panda,
        Color(0xFFE06132), SplashFlourish.PAWS,
    )
    WETLANDS -> SplashLook(
        Art.splash_pose_wetlands, Art.splash_pose_peek_wetlands, Art.splash_knit_wetlands,
        Color(0xFF419D94), SplashFlourish.BUBBLES,
    )
    FORESTS -> SplashLook(
        Art.splash_pose_forests, Art.splash_pose_peek_forests, Art.splash_knit_forests,
        Color(0xFF359458), SplashFlourish.LEAVES,
    )
    WATER -> SplashLook(
        Art.splash_pose_water, Art.splash_pose_peek_water, Art.splash_knit_water,
        Color(0xFF348AC7), SplashFlourish.BUBBLES,
    )
    WEATHER -> SplashLook(
        Art.splash_pose_weather, Art.splash_pose_peek_weather, Art.splash_knit_weather,
        Color(0xFF2A91BC), SplashFlourish.BUBBLES,
    )
    EARTH -> SplashLook(
        Art.splash_pose_earth, Art.splash_pose_peek_earth, Art.splash_knit_earth,
        Color(0xFF24A18C), SplashFlourish.LEAVES,
    )
    BIODIVERSITY -> SplashLook(
        Art.splash_pose_biodiversity, Art.splash_pose_peek_biodiversity, Art.splash_knit_biodiversity,
        Color(0xFF6FA247), SplashFlourish.PETALS,
    )
    ENVIRONMENT -> SplashLook(
        Art.splash_pose_environment, Art.splash_pose_peek_environment, Art.splash_knit_environment,
        Color(0xFF269260), SplashFlourish.LEAVES,
    )
    OCEANS -> SplashLook(
        Art.splash_pose_oceans, Art.splash_pose_peek_oceans, Art.splash_knit_oceans,
        Color(0xFF249DB8), SplashFlourish.BUBBLES,
    )
    MOON -> SplashLook(
        Art.splash_pose_moon, Art.splash_pose_peek_moon, Art.splash_knit_moon,
        Color(0xFF746AC0), SplashFlourish.STARS,
    )
    FOOD -> SplashLook(
        Art.splash_pose_food, Art.splash_pose_peek_food, Art.splash_knit_food,
        Color(0xFFD69231), SplashFlourish.LEAVES,
    )
    SCIENCE -> SplashLook(
        Art.splash_pose_science, Art.splash_pose_peek_science, Art.splash_knit_science,
        Color(0xFF5C7AC5), SplashFlourish.STARS,
    )
    MOUNTAINS -> SplashLook(
        Art.splash_pose_mountains, Art.splash_pose_peek_mountains, Art.splash_knit_mountains,
        Color(0xFF427FAD), SplashFlourish.SNOW,
    )
    EDUCATION -> SplashLook(
        Art.splash_pose_education, Art.splash_pose_peek_education, Art.splash_knit_education,
        Color(0xFF4B75B3), SplashFlourish.CONFETTI,
    )
    RADIO -> SplashLook(
        Art.splash_pose_radio, Art.splash_pose_peek_radio, Art.splash_knit_radio,
        Color(0xFF3A9B8D), SplashFlourish.STARS,
    )
    HEALTH -> SplashLook(
        Art.splash_pose_health, Art.splash_pose_peek_health, Art.splash_knit_health,
        Color(0xFF29A9A9), SplashFlourish.BUBBLES,
    )
    ART -> SplashLook(
        Art.splash_pose_art, Art.splash_pose_peek_art, Art.splash_knit_art,
        Color(0xFFE3658B), SplashFlourish.CONFETTI,
    )
    BOOK -> SplashLook(
        Art.splash_pose_book, Art.splash_pose_peek_book, Art.splash_knit_book,
        Color(0xFF588E72), SplashFlourish.STARS,
    )
    DANCE -> SplashLook(
        Art.splash_pose_dance, Art.splash_pose_peek_dance, Art.splash_knit_dance,
        Color(0xFFDD5F48), SplashFlourish.PETALS,
    )
    MUSEUM -> SplashLook(
        Art.splash_pose_museum, Art.splash_pose_peek_museum, Art.splash_knit_museum,
        Color(0xFF4D7CBE), SplashFlourish.STARS,
    )
    TEA -> SplashLook(
        Art.splash_pose_tea, Art.splash_pose_peek_tea, Art.splash_knit_tea,
        Color(0xFF469964), SplashFlourish.LEAVES,
    )
    FOOTBALL -> SplashLook(
        Art.splash_pose_football, Art.splash_pose_peek_football, Art.splash_knit_football,
        Color(0xFF358EBD), SplashFlourish.CONFETTI,
    )
    BICYCLE -> SplashLook(
        Art.splash_pose_bicycle, Art.splash_pose_peek_bicycle, Art.splash_knit_bicycle,
        Color(0xFFEB7926), SplashFlourish.STARS,
    )
    FRIENDSHIP -> SplashLook(
        Art.splash_pose_friendship, Art.splash_pose_peek_friendship, Art.splash_knit_friendship,
        Color(0xFFDD7380), SplashFlourish.HEARTS,
    )
    POST -> SplashLook(
        Art.splash_pose_post, Art.splash_pose_peek_post, Art.splash_knit_post,
        Color(0xFF389566), SplashFlourish.HEARTS,
    )
    VOLUNTEERS -> SplashLook(
        Art.splash_pose_volunteers, Art.splash_pose_peek_volunteers, Art.splash_knit_volunteers,
        Color(0xFFDA5554), SplashFlourish.HEARTS,
    )
    PEACE -> SplashLook(
        Art.splash_pose_peace, Art.splash_pose_peek_peace, Art.splash_knit_peace,
        Color(0xFF418FBC), SplashFlourish.LEAVES,
    )
    JAZZ -> SplashLook(
        Art.splash_pose_jazz, Art.splash_pose_peek_jazz, Art.splash_knit_jazz,
        Color(0xFFCC8B31), SplashFlourish.STARS,
    )
    TELEVISION -> SplashLook(
        Art.splash_pose_television, Art.splash_pose_peek_television, Art.splash_knit_television,
        Color(0xFFEA713B), SplashFlourish.STARS,
    )
    TOURISM_WORLD -> SplashLook(
        Art.splash_pose_tourism_world, Art.splash_pose_peek_tourism_world, Art.splash_knit_tourism_world,
        Color(0xFF289FB3), SplashFlourish.STARS,
    )
    CHINESE_LANGUAGE -> SplashLook(
        Art.splash_pose_chinese_language, Art.splash_pose_peek_chinese_language, Art.splash_knit_chinese_language,
        Color(0xFF488772), SplashFlourish.LEAVES,
    )
    HAPPINESS -> SplashLook(
        Art.splash_pose_happiness, Art.splash_pose_peek_happiness, Art.splash_knit_happiness,
        Color(0xFFEEA023), SplashFlourish.HEARTS,
    )
    FAMILY_DAY -> SplashLook(
        Art.splash_pose_family_day, Art.splash_pose_peek_family_day, Art.splash_knit_family_day,
        Color(0xFFB87391), SplashFlourish.HEARTS,
    )
}
