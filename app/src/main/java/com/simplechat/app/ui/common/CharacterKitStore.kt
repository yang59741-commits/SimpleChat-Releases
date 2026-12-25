package com.simplechat.app.ui.common

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Base64
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 角色素材工坊的四大种类。
 */
enum class CharacterAssetCategory(
    @StringRes val labelRes: Int,
    @StringRes val descriptionRes: Int,
) {
    AVATAR(
        labelRes = R.string.fu_studio_cat_avatar,
        descriptionRes = R.string.fu_studio_cat_avatar_desc,
    ),
    SPLASH(
        labelRes = R.string.fu_studio_cat_splash,
        descriptionRes = R.string.fu_studio_cat_splash_desc,
    ),
    DRAWER(
        labelRes = R.string.fu_studio_cat_drawer,
        descriptionRes = R.string.fu_studio_cat_drawer_desc,
    ),
    STICKER(
        labelRes = R.string.fu_studio_cat_sticker,
        descriptionRes = R.string.fu_studio_cat_sticker_desc,
    ),
}

/**
 * 持久化在 `filesDir/character_kit/` 下的 14 个角色素材槽位：
 * - 主头像（日间 / 夜间）
 * - 开屏动画 6 枚表情圆章
 * - 侧边历史记录栏 6 枚主题小头像
 */
enum class CharacterAssetSlot(
    val id: String,
    val fileName: String,
    val category: CharacterAssetCategory,
    @StringRes val labelRes: Int,
    @StringRes val subtitleRes: Int,
    val promptZh: String,
    val promptEn: String,
    val badgeBgLight: Color,
    val badgeBgDark: Color,
) {
    AVATAR_DAY(
        id = "avatar_day",
        fileName = "avatar_day.png",
        category = CharacterAssetCategory.AVATAR,
        labelRes = R.string.fu_slot_avatar_day,
        subtitleRes = R.string.fu_slot_avatar_day_sub,
        promptZh = "日间主头像：角色面带元气灿烂的微笑，一只手轻快挥手打招呼，眼神明亮温柔，头肩特写居中，适合圆形头像裁切",
        promptEn = "Daytime main avatar: cheerful bright smile, one hand giving a friendly wave, warm lively eyes, centered head-and-shoulders close-up framed cleanly for circular avatar cropping",
        badgeBgLight = Color(0xFFF7E9C4),
        badgeBgDark = Color(0xFF453A23),
    ),
    AVATAR_NIGHT(
        id = "avatar_night",
        fileName = "avatar_night.png",
        category = CharacterAssetCategory.AVATAR,
        labelRes = R.string.fu_slot_avatar_night,
        subtitleRes = R.string.fu_slot_avatar_night_sub,
        promptZh = "夜间主头像：角色露出柔和安心的晚安微笑，带一点慵懒暖意，身旁点缀淡淡暖黄小星月元素，头肩特写居中，适合圆形头像裁切",
        promptEn = "Nighttime main avatar: gentle cozy goodnight smile with calm sleepy warmth, tiny warm crescent moon and soft star accents nearby, centered head-and-shoulders close-up framed for circular avatar cropping",
        badgeBgLight = Color(0xFFE8E0F2),
        badgeBgDark = Color(0xFF3A3148),
    ),
    SPLASH_BLISS(
        id = "splash_bliss",
        fileName = "splash_bliss.png",
        category = CharacterAssetCategory.SPLASH,
        labelRes = R.string.fu_slot_splash_bliss,
        subtitleRes = R.string.fu_slot_splash_bliss_sub,
        promptZh = "开屏表情圆章「开心眯眼笑」：角色幸福地眯起弯弯月牙眼大笑，双颊暖橘腮红，洋溢治愈喜悦，大头特写居中，纯白干净抠图底",
        promptEn = "Splash medallion expression 'Joyful Smile': happy curved squinting eyes with a radiant cheerful laugh and warm peach blush, centered chibi head close-up on pure white cutout background",
        badgeBgLight = Color(0xFFF7E9C4),
        badgeBgDark = Color(0xFF453A23),
    ),
    SPLASH_POUT(
        id = "splash_pout",
        fileName = "splash_pout.png",
        category = CharacterAssetCategory.SPLASH,
        labelRes = R.string.fu_slot_splash_pout,
        subtitleRes = R.string.fu_slot_splash_pout_sub,
        promptZh = "开屏表情圆章「鼓嘴嘟腮」：角色可爱地鼓起腮帮子微微嘟嘴，带着一点俏皮小傲娇眼神，大头特写居中，纯白干净抠图底",
        promptEn = "Splash medallion expression 'Playful Pout': cute puffed cheeks and a tiny playful pout with endearing side-glance eyes, centered chibi head close-up on pure white cutout background",
        badgeBgLight = Color(0xFFD6EAF3),
        badgeBgDark = Color(0xFF253B46),
    ),
    SPLASH_SHOCK(
        id = "splash_shock",
        fileName = "splash_shock.png",
        category = CharacterAssetCategory.SPLASH,
        labelRes = R.string.fu_slot_splash_shock,
        subtitleRes = R.string.fu_slot_splash_shock_sub,
        promptZh = "开屏表情圆章「惊讶瞪眼」：角色睁大圆溜溜的眼睛，小嘴微张呈可爱 O 形，头顶带轻巧手绘小惊叹线条，大头特写居中，纯白干净抠图底",
        promptEn = "Splash medallion expression 'Surprised': wide sparkling round eyes and a cute small O-shaped mouth with tiny sketched surprise lines, centered chibi head close-up on pure white cutout background",
        badgeBgLight = Color(0xFFDBEBD4),
        badgeBgDark = Color(0xFF293E28),
    ),
    SPLASH_SHY(
        id = "splash_shy",
        fileName = "splash_shy.png",
        category = CharacterAssetCategory.SPLASH,
        labelRes = R.string.fu_slot_splash_shy,
        subtitleRes = R.string.fu_slot_splash_shy_sub,
        promptZh = "开屏表情圆章「害羞捂脸」：角色两颊泛起明显橘粉斜线腮红，双手轻捧脸颊或半遮小嘴，眼神羞涩闪躲，大头特写居中，纯白干净抠图底",
        promptEn = "Splash medallion expression 'Shy Blush': rosy diagonal crayon cheek blush, hands gently cupping cheeks in a bashful shy pose, centered chibi head close-up on pure white cutout background",
        badgeBgLight = Color(0xFFF7DCD6),
        badgeBgDark = Color(0xFF492E2B),
    ),
    SPLASH_SLEEPY(
        id = "splash_sleepy",
        fileName = "splash_sleepy.png",
        category = CharacterAssetCategory.SPLASH,
        labelRes = R.string.fu_slot_splash_sleepy,
        subtitleRes = R.string.fu_slot_splash_sleepy_sub,
        promptZh = "开屏表情圆章「困倦打盹」：角色半眯着迷糊睡眼打小哈欠或歪头犯困，带着软绵绵的放松神态，大头特写居中，纯白干净抠图底",
        promptEn = "Splash medallion expression 'Sleepy Doze': drowsy half-closed eyes, soft head tilt and gentle sleepy yawn, cozy relaxed mood, centered chibi head close-up on pure white cutout background",
        badgeBgLight = Color(0xFFE8E0F2),
        badgeBgDark = Color(0xFF3A3148),
    ),
    SPLASH_WINK(
        id = "splash_wink",
        fileName = "splash_wink.png",
        category = CharacterAssetCategory.SPLASH,
        labelRes = R.string.fu_slot_splash_wink,
        subtitleRes = R.string.fu_slot_splash_wink_sub,
        promptZh = "开屏表情圆章「俏皮眨眼」：角色单眼灵动眨眼（Wink），嘴角上扬露出小机灵微笑，眼角点缀一颗极小暖星，大头特写居中，纯白干净抠图底",
        promptEn = "Splash medallion expression 'Cheeky Wink': lively playful one-eye wink with a cheerful grin and a tiny warm sparkle near the cheek, centered chibi head close-up on pure white cutout background",
        badgeBgLight = Color(0xFFFBE1D2),
        badgeBgDark = Color(0xFF4A3224),
    ),
    DRAWER_1(
        id = "drawer_1",
        fileName = "drawer_1.png",
        category = CharacterAssetCategory.DRAWER,
        labelRes = R.string.fu_slot_drawer_1,
        subtitleRes = R.string.fu_slot_drawer_1_sub,
        promptZh = "侧边栏主题头像「阅读笔记」：角色专注而愉快地捧着一本小小翻开的笔记本阅读，大头半身构图居中，轮廓清晰醒目",
        promptEn = "Sidebar portrait 'Reading Notes': character happily reading a small open notebook with bright focused eyes, clean centered head-and-shoulders framing readable even at small avatar sizes",
        badgeBgLight = Color(0xFFF7E9C4),
        badgeBgDark = Color(0xFF453A23),
    ),
    DRAWER_2(
        id = "drawer_2",
        fileName = "drawer_2.png",
        category = CharacterAssetCategory.DRAWER,
        labelRes = R.string.fu_slot_drawer_2,
        subtitleRes = R.string.fu_slot_drawer_2_sub,
        promptZh = "侧边栏主题头像「托腮思考」：角色单手轻轻托着下巴微微歪头，露出灵光一闪的好奇思考神情，大头半身构图居中",
        promptEn = "Sidebar portrait 'Deep Thought': character resting chin thoughtfully on one hand with a gentle curious head tilt, clean centered head-and-shoulders framing",
        badgeBgLight = Color(0xFFD6EAF3),
        badgeBgDark = Color(0xFF253B46),
    ),
    DRAWER_3(
        id = "drawer_3",
        fileName = "drawer_3.png",
        category = CharacterAssetCategory.DRAWER,
        labelRes = R.string.fu_slot_drawer_3,
        subtitleRes = R.string.fu_slot_drawer_3_sub,
        promptZh = "侧边栏主题头像「元气挥手」：角色眉眼弯弯朝画面挥手问候，充满活力与亲和力，大头半身构图居中",
        promptEn = "Sidebar portrait 'Cheerful Wave': character waving warmly toward the viewer with a bright welcoming smile, clean centered head-and-shoulders framing",
        badgeBgLight = Color(0xFFDBEBD4),
        badgeBgDark = Color(0xFF293E28),
    ),
    DRAWER_4(
        id = "drawer_4",
        fileName = "drawer_4.png",
        category = CharacterAssetCategory.DRAWER,
        labelRes = R.string.fu_slot_drawer_4,
        subtitleRes = R.string.fu_slot_drawer_4_sub,
        promptZh = "侧边栏主题头像「捧杯休憩」：角色双手捧着一杯冒着淡淡热气的暖色马克杯，神情惬意满足，大头半身构图居中",
        promptEn = "Sidebar portrait 'Tea Break': character holding a warm steaming mug with both hands and a content cozy expression, clean centered head-and-shoulders framing",
        badgeBgLight = Color(0xFFFBE1D2),
        badgeBgDark = Color(0xFF4A3224),
    ),
    DRAWER_5(
        id = "drawer_5",
        fileName = "drawer_5.png",
        category = CharacterAssetCategory.DRAWER,
        labelRes = R.string.fu_slot_drawer_5,
        subtitleRes = R.string.fu_slot_drawer_5_sub,
        promptZh = "侧边栏主题头像「夜晚星光」：角色托着一颗发光的小小弯月或暖星，眼神温柔宁静，大头半身构图居中",
        promptEn = "Sidebar portrait 'Starry Night': character gently cradling a tiny glowing star or crescent charm with a serene smile, clean centered head-and-shoulders framing",
        badgeBgLight = Color(0xFFE8E0F2),
        badgeBgDark = Color(0xFF3A3148),
    ),
    DRAWER_6(
        id = "drawer_6",
        fileName = "drawer_6.png",
        category = CharacterAssetCategory.DRAWER,
        labelRes = R.string.fu_slot_drawer_6,
        subtitleRes = R.string.fu_slot_drawer_6_sub,
        promptZh = "侧边栏主题头像「手账记录」：角色拿着一支粗蜡笔认真写手账，露出小小得意笑容，大头半身构图居中",
        promptEn = "Sidebar portrait 'Journaling': character holding a chunky crayon pen writing happily in a journal, clean centered head-and-shoulders framing",
        badgeBgLight = Color(0xFFF7DCD6),
        badgeBgDark = Color(0xFF492E2B),
    ),
    ;

    companion object {
        val AvatarSlots: List<CharacterAssetSlot> = listOf(AVATAR_DAY, AVATAR_NIGHT)
        val SplashSlots: List<CharacterAssetSlot> = listOf(
            SPLASH_BLISS, SPLASH_POUT, SPLASH_SHOCK, SPLASH_SHY, SPLASH_SLEEPY, SPLASH_WINK,
        )
        val DrawerSlots: List<CharacterAssetSlot> = listOf(
            DRAWER_1, DRAWER_2, DRAWER_3, DRAWER_4, DRAWER_5, DRAWER_6,
        )
    }
}

/**
 * 聊天表情贴纸预设（8 种常用高频表达），绘制或上传后直接写入 `CustomStickerStore`。
 */
@Immutable
data class CharacterStickerPreset(
    val id: String,
    @StringRes val labelRes: Int,
    val labelZh: String,
    val labelEn: String,
    val sceneHint: String,
    val promptZh: String,
    val promptEn: String,
    val tintLight: Color,
    val tintDark: Color,
) {
    fun localizedLabel(english: Boolean): String = if (english) labelEn else labelZh
}

/**
 * 精准还原当前 Fu chat 视觉风格的蜡笔手账角色画风总纲与四大种类提示词库。
 */
object CharacterKitPrompts {

    const val DEFAULT_STYLE_PROMPT_ZH: String =
        "温暖手绘粗蜡笔与油画棒质感的日系手账 Q 版角色插画：深暖棕炭色（#3E3028）粗颗粒感轮廓线，线条略带自然手绘微抖；" +
            "柔和哑光水粉与厚涂上色，色彩温暖低饱和，自然适配米白暖色手账纸面 UI；可爱 Q 版圆润大头比例，五官灵动立体，" +
            "面颊带淡橘粉色斜线手绘腮红；主体完整居中、构图干净利落，纯白贴纸抠图底色，无文字、无水印、无签名、无杂乱背景。" +
            "若附带人物参考图，请严格保持参考人物的发型、发色、五官特征、瞳色与标志配饰完全一致，仅将其重绘为统一蜡笔手账画风与指定表情动作。"

    const val DEFAULT_STYLE_PROMPT_EN: String =
        "Warm hand-drawn chunky crayon and oil-pastel journal chibi character illustration: textured dark warm charcoal-brown (#3E3028) " +
            "outlines with subtle hand-sketched wobble; soft matte gouache coloring in cozy low-saturation hues harmonizing with cream paper journal UI; " +
            "cute rounded chibi big-head proportions with lively expressive features and soft peach-pink diagonal crayon blush lines on the cheeks; " +
            "clean centered composition on a pure white sticker-cutout background, strictly no text, no watermark, no signature, and no busy background. " +
            "When a reference photo is provided, strictly preserve the reference character's hairstyle, hair color, facial features, eye color, and signature " +
            "accessories, redrawing them faithfully into this unified crayon-journal style with the requested pose and expression."

    val StickerPresets: List<CharacterStickerPreset> = listOf(
        CharacterStickerPreset(
            id = "laugh",
            labelRes = R.string.fu_sticker_laugh,
            labelZh = "开心大笑",
            labelEn = "Big Laugh",
            sceneHint = "happy laughing joyful celebration",
            promptZh = "聊天表情贴纸「开心大笑」：角色开怀大笑到眼睛弯成月牙，双手欢快举起，身旁点缀两颗小小暖黄星芒，动作生动可爱，完整不裁边，纯白贴纸白边构图，无文字",
            promptEn = "Chat sticker 'Big Laugh': character laughing heartily with joyful curved eyes and raised hands, two tiny warm sparkles beside them, full uncropped die-cut sticker pose on pure white background, no text",
            tintLight = Color(0xFFF7E9C4),
            tintDark = Color(0xFF453A23),
        ),
        CharacterStickerPreset(
            id = "hug",
            labelRes = R.string.fu_sticker_hug,
            labelZh = "张臂抱抱",
            labelEn = "Warm Hug",
            sceneHint = "comforting warm hug affection",
            promptZh = "聊天表情贴纸「张臂抱抱」：角色张开双臂向前给出温暖大拥抱，眼神软绵绵充满安慰感，双颊暖橘腮红，完整不裁边，纯白贴纸白边构图，无文字",
            promptEn = "Chat sticker 'Warm Hug': character opening both arms wide for a cozy comforting hug with a tender smile and warm blush, full uncropped die-cut sticker pose on pure white background, no text",
            tintLight = Color(0xFFFBE1D2),
            tintDark = Color(0xFF4A3224),
        ),
        CharacterStickerPreset(
            id = "heart",
            labelRes = R.string.fu_sticker_heart,
            labelZh = "比心点赞",
            labelEn = "Heart Like",
            sceneHint = "love appreciation heart thumbs up",
            promptZh = "聊天表情贴纸「比心点赞」：角色眉眼弯弯双手比心或俏皮竖起大拇指，旁边飘出一颗手绘柿子橙小爱心，完整不裁边，纯白贴纸白边构图，无文字",
            promptEn = "Chat sticker 'Heart Like': character smiling brightly while making a cute heart gesture with a tiny hand-drawn persimmon heart floating nearby, full uncropped sticker on pure white background, no text",
            tintLight = Color(0xFFF7DCD6),
            tintDark = Color(0xFF492E2B),
        ),
        CharacterStickerPreset(
            id = "cheer",
            labelRes = R.string.fu_sticker_cheer,
            labelZh = "加油打气",
            labelEn = "Cheer On",
            sceneHint = "encouragement cheer fighting spirit",
            promptZh = "聊天表情贴纸「加油打气」：角色元气满满地握紧小拳头加油鼓劲，眼神闪亮充满干劲，完整不裁边，纯白贴纸白边构图，无文字",
            promptEn = "Chat sticker 'Cheer On': character pumping small fists enthusiastically with sparkling encouraging eyes, energetic cute pose, full uncropped sticker on pure white background, no text",
            tintLight = Color(0xFFDBEBD4),
            tintDark = Color(0xFF293E28),
        ),
        CharacterStickerPreset(
            id = "curious",
            labelRes = R.string.fu_sticker_curious,
            labelZh = "歪头疑惑",
            labelEn = "Curious Tilt",
            sceneHint = "curious confused question head tilt",
            promptZh = "聊天表情贴纸「歪头疑惑」：角色可爱地歪着小脑袋、睁大疑惑的眼睛，手指轻点脸颊，头顶一颗无字手绘小星点或气泡，完整不裁边，纯白贴纸白边构图，无文字",
            promptEn = "Chat sticker 'Curious Tilt': character tilting head curiously with wide inquiring eyes and finger tapping cheek, clean uncropped sticker on pure white background, no text",
            tintLight = Color(0xFFD6EAF3),
            tintDark = Color(0xFF253B46),
        ),
        CharacterStickerPreset(
            id = "shy",
            labelRes = R.string.fu_sticker_shy,
            labelZh = "害羞脸红",
            labelEn = "Shy Blush",
            sceneHint = "shy embarrassed blushing cute",
            promptZh = "聊天表情贴纸「害羞脸红」：角色脸颊红扑扑、双手捧脸或对指害羞低头，可爱腼腆，完整不裁边，纯白贴纸白边构图，无文字",
            promptEn = "Chat sticker 'Shy Blush': character blushing warmly with rosy crayon cheeks, gently touching fingertips together in an adorable shy pose, full uncropped sticker on pure white background, no text",
            tintLight = Color(0xFFF7DCD6),
            tintDark = Color(0xFF492E2B),
        ),
        CharacterStickerPreset(
            id = "pout",
            labelRes = R.string.fu_sticker_pout,
            labelZh = "委屈巴巴",
            labelEn = "Pouty Eyes",
            sceneHint = "pouting sad puppy eyes seeking comfort",
            promptZh = "聊天表情贴纸「委屈巴巴」：角色眼眶微润、轻撇小嘴露出一副可怜巴巴求安慰的小表情，可爱惹人怜，完整不裁边，纯白贴纸白边构图，无文字",
            promptEn = "Chat sticker 'Pouty Eyes': character with big glistening puppy eyes and a soft pouting expression asking for comfort, adorable uncropped sticker on pure white background, no text",
            tintLight = Color(0xFFD6EAF3),
            tintDark = Color(0xFF253B46),
        ),
        CharacterStickerPreset(
            id = "goodnight",
            labelRes = R.string.fu_sticker_goodnight,
            labelZh = "晚安困困",
            labelEn = "Goodnight",
            sceneHint = "sleepy goodnight rest bedtime",
            promptZh = "聊天表情贴纸「晚安困困」：角色抱着松软小枕头迷糊微笑，身旁飘着一颗小小淡黄弯月与星星，软绵治愈，完整不裁边，纯白贴纸白边构图，无文字",
            promptEn = "Chat sticker 'Goodnight': character hugging a fluffy pillow with a cozy sleepy smile and a tiny pastel crescent moon nearby, full uncropped sticker on pure white background, no text",
            tintLight = Color(0xFFE8E0F2),
            tintDark = Color(0xFF3A3148),
        ),
    )

    fun defaultStylePrompt(english: Boolean): String =
        if (english) DEFAULT_STYLE_PROMPT_EN else DEFAULT_STYLE_PROMPT_ZH

    fun effectiveStylePrompt(customStylePrompt: String, english: Boolean): String =
        customStylePrompt.trim().ifBlank { defaultStylePrompt(english) }

    fun categoryGuide(category: CharacterAssetCategory, english: Boolean): String = when (category) {
        CharacterAssetCategory.AVATAR -> if (english) {
            "Category framing (Main Avatar): 1:1 square centered head-and-shoulders portrait with comfortable breathing room around the head so circular avatar cropping looks balanced."
        } else {
            "种类构图（主头像）：1:1 正方形居中头肩/大头特写，头顶与两侧留出适度留白，确保圆形头像裁切完整美观。"
        }
        CharacterAssetCategory.SPLASH -> if (english) {
            "Category framing (Splash Expression Medallion): 1:1 square chibi big-head close-up with lively high-impact expression on a pure white background, centered cleanly for circular splash medallions."
        } else {
            "种类构图（开屏动画表情圆章）：1:1 正方形 Q 版大头特写，表情张力足、纯白干净抠图底色、圆章居中构图，不裁切头部轮廓。"
        }
        CharacterAssetCategory.DRAWER -> if (english) {
            "Category framing (Sidebar Portrait): 1:1 square charming head-and-shoulders mini portrait with one simple signature prop and bold silhouette readable at small 34dp drawer size."
        } else {
            "种类构图（侧边栏主题形象）：1:1 正方形头肩小景头像，配一件简约手账感小道具，线条简明醒目，在 34dp 缩略圆章下也能一眼看清。"
        }
        CharacterAssetCategory.STICKER -> if (english) {
            "Category framing (Chat Sticker): 1:1 square full expressive chibi sticker with generous white margin around the silhouette like a hand-cut journal sticker, crisp pure white background, strictly no text."
        } else {
            "种类构图（聊天表情贴纸）：1:1 正方形可爱完整 Q 版动作贴纸，主体四周留白充足、自带手账白边贴纸感，纯白干净底色，严禁出现任何文字。"
        }
    }

    fun buildSlotPrompt(
        slot: CharacterAssetSlot,
        customStylePrompt: String,
        hasReference: Boolean,
        english: Boolean,
    ): String {
        val style = effectiveStylePrompt(customStylePrompt, english)
        val guide = categoryGuide(slot.category, english)
        val detail = if (english) slot.promptEn else slot.promptZh
        val refLead = if (hasReference) {
            if (english) {
                "Reference fidelity: strictly match the character in the attached reference image (keep hairstyle, hair color, face shape, eye color, and signature accessories identical), redrawing them into the journal crayon art style below."
            } else {
                "参考图还原要求：请严格以附带的人物参考图为主角原型（完全保留发型、发色、脸型、瞳色与标志配饰特征），仅按下方蜡笔手账画风与指定动作表情重绘。"
            }
        } else {
            ""
        }
        return listOf(refLead, style, guide, detail).filter(String::isNotBlank).joinToString("\n\n")
    }

    fun buildStickerPrompt(
        preset: CharacterStickerPreset,
        customStylePrompt: String,
        hasReference: Boolean,
        english: Boolean,
        template: com.simplechat.app.media.StickerTemplate? = null,
    ): String {
        if (template?.customStyle == true) {
            val subject = if (english) "Image 1 defines the character. Preserve its identity and signature features."
                else "图1是角色参考图，保留角色身份、五官和标志性特征。"
            val styleRef = if (template.styleFile == null) "" else if (english)
                "Use image 2 only for its art style, colors and linework." else "图2仅参考画风、色彩和笔触，不沿用其中的人物。"
            val framing = if (english) "Draw one square sticker with a clear silhouette, space around the edges and no text."
                else "绘制一枚正方形表情，轮廓清楚，四周留白，不加文字。"
            return listOf(subject, styleRef, template.stylePrompt, framing, if (english) preset.promptEn else preset.promptZh)
                .filter(String::isNotBlank).joinToString("\n\n")
        }
        val style = effectiveStylePrompt(customStylePrompt, english)
        val guide = categoryGuide(CharacterAssetCategory.STICKER, english)
        val detail = if (english) preset.promptEn else preset.promptZh
        val refLead = if (hasReference) {
            if (english) {
                "Reference fidelity: strictly match the character in the attached reference image (keep hairstyle, hair color, face shape, eye color, and signature accessories identical), redrawing them into the journal crayon sticker style below."
            } else {
                "参考图还原要求：请严格以附带的人物参考图为主角原型（完全保留发型、发色、脸型、瞳色与标志配饰特征），仅按下方蜡笔手账贴纸画风与指定表情动作重绘。"
            }
        } else {
            ""
        }
        return listOf(refLead, style, guide, detail).filter(String::isNotBlank).joinToString("\n\n")
    }

    fun buildCategorySamplePrompt(
        category: CharacterAssetCategory,
        customStylePrompt: String,
        hasReference: Boolean,
        english: Boolean,
    ): String = when (category) {
        CharacterAssetCategory.AVATAR -> buildSlotPrompt(CharacterAssetSlot.AVATAR_DAY, customStylePrompt, hasReference, english)
        CharacterAssetCategory.SPLASH -> buildSlotPrompt(CharacterAssetSlot.SPLASH_BLISS, customStylePrompt, hasReference, english)
        CharacterAssetCategory.DRAWER -> buildSlotPrompt(CharacterAssetSlot.DRAWER_1, customStylePrompt, hasReference, english)
        CharacterAssetCategory.STICKER -> buildStickerPrompt(StickerPresets.first(), customStylePrompt, hasReference, english)
    }
}

@Immutable
data class CharacterKitState(
    val hasReference: Boolean = false,
    val referenceVersion: Long = 0L,
    val slotVersions: Map<CharacterAssetSlot, Long> = emptyMap(),
    val customStylePrompt: String = "",
    val initialized: Boolean = false,
    val overrideVersion: Long = 0L,
) {
    fun hasSlot(slot: CharacterAssetSlot): Boolean = (slotVersions[slot] ?: 0L) > 0L

    fun slotVersion(slot: CharacterAssetSlot): Long = slotVersions[slot] ?: 0L

    val avatarCount: Int get() = CharacterAssetSlot.AvatarSlots.count { hasSlot(it) }
    val splashCount: Int get() = CharacterAssetSlot.SplashSlots.count { hasSlot(it) }
    val drawerCount: Int get() = CharacterAssetSlot.DrawerSlots.count { hasSlot(it) }
    val totalCustomAssets: Int get() = slotVersions.values.count { it > 0L } +
        (if (hasReference) 1 else 0) + (if (overrideVersion > 0L) 1 else 0)

    val splashSignature: String
        get() = CharacterAssetSlot.SplashSlots.joinToString(":") { slotVersion(it).toString() }

    val drawerSignature: String
        get() = CharacterAssetSlot.DrawerSlots.joinToString(":") { slotVersion(it).toString() }
}

private val characterKitBitmapCache = object : LruCache<String, ImageBitmap>(8 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
}

/** 释放角色素材工坊的内存缩略图与原图缓存（供内存回收与重置调用）。 */
fun clearCharacterKitCache() {
    characterKitBitmapCache.evictAll()
}

/**
 * Fu chat 公开版角色素材包本地存储（`filesDir/character_kit/` + SharedPreferences `simplechat_character_kit`）。
 *
 * - 响应式 `StateFlow<CharacterKitState>` 驱动主头像（日/夜）、开屏 6 表情、侧边栏 6 形象与工坊预览实时生效；
 * - 保存或清空 `avatar_day.png` 时同步更新 `filesDir/assistant/avatar.png` 与 `SettingsStore.setAssistantAvatarVersion(...)`；
 * - 所有文件读写与图片编解码都在 IO 线程原子落盘，绝不阻塞主线程。
 */
class CharacterKitStore private constructor(context: Context) {

    private val appContext: Context = context.applicationContext
    val dir: File = File(appContext.filesDir, DIR_NAME)
    private val referenceFile: File = File(dir, REFERENCE_FILE)
    private val appearance = CharacterOverrideFile(dir)
    private val assistantAvatarFile: File = File(appContext.filesDir, "assistant/avatar.png")
    private val prefs by lazy {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    private val _state = MutableStateFlow(CharacterKitState())
    val state: StateFlow<CharacterKitState> = _state.asStateFlow()

    init {
        ioScope.launch { refreshFromDisk() }
    }

    fun slotFile(slot: CharacterAssetSlot): File {
        val kitFile = File(dir, slot.fileName)
        if (slot == CharacterAssetSlot.AVATAR_DAY && !kitFile.isFile && assistantAvatarFile.isFile) {
            return assistantAvatarFile
        }
        return kitFile
    }

    fun referenceFileOrNull(): File? = referenceFile.takeIf { it.isFile && it.length() > 0L }

    suspend fun refreshFromDisk() = withContext(Dispatchers.IO) {
        val refVer = referenceFile.takeIf { it.isFile && it.length() > 0L }?.lastModified()?.coerceAtLeast(1L) ?: 0L
        val versions = buildMap {
            for (slot in CharacterAssetSlot.entries) {
                val file = slotFile(slot)
                if (file.isFile && file.length() > 0L) {
                    put(slot, file.lastModified().coerceAtLeast(1L))
                }
            }
        }
        val savedStyle = prefs.getString(KEY_STYLE_PROMPT, "").orEmpty()
        _state.value = CharacterKitState(
            hasReference = refVer > 0L,
            referenceVersion = refVer,
            overrideVersion = appearance.version,
            slotVersions = versions,
            customStylePrompt = savedStyle,
            initialized = true,
        )
    }

    suspend fun setCustomStylePrompt(prompt: String) = withContext(Dispatchers.IO) {
        val cleaned = prompt.trim()
        prefs.edit().putString(KEY_STYLE_PROMPT, cleaned).apply()
        _state.value = _state.value.copy(customStylePrompt = cleaned, initialized = true)
    }

    suspend fun resetStylePrompt() {
        setCustomStylePrompt("")
    }

    suspend fun saveReference(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val decoded = decodeUriBitmap(uri, maxEdge = REFERENCE_MAX_EDGE) ?: return@withContext false
        try {
            val ok = writePngAtomically(referenceFile, decoded)
            if (ok) {
                val ver = System.currentTimeMillis()
                evictPrefix("ref:")
                _state.value = _state.value.copy(
                    hasReference = true,
                    referenceVersion = ver,
                    initialized = true,
                )
            }
            ok
        } finally {
            decoded.recycle()
        }
    }

    suspend fun clearReference() = withContext(Dispatchers.IO) {
        runCatching { referenceFile.delete() }
        evictPrefix("ref:")
        _state.value = _state.value.copy(
            hasReference = false,
            referenceVersion = 0L,
            initialized = true,
        )
    }

    /** 单独保存已确认的方形快照，随后更换绘图参考时不改变当前角色。 */
    suspend fun applyReferenceAsOverride(): Boolean = withContext(Dispatchers.IO) {
        val file = referenceFileOrNull() ?: return@withContext false
        val source = BitmapFactory.decodeFile(file.path) ?: return@withContext false
        try {
            val square = centerCropSquare(source, SLOT_EDGE_PX) ?: return@withContext false
            try {
                if (!writePngAtomically(appearance.file, square)) return@withContext false
                evictPrefix("appearance:")
                val version = appearance.version
                _state.update { it.copy(overrideVersion = max(version, it.overrideVersion + 1L)) }
                true
            } finally {
                if (square !== source) square.recycle()
            }
        } finally {
            source.recycle()
        }
    }

    suspend fun clearOverride(): Boolean = withContext(Dispatchers.IO) {
        if (!appearance.clear()) return@withContext false
        evictPrefix("appearance:")
        _state.update { it.copy(overrideVersion = 0L) }
        true
    }

    suspend fun loadOverrideBitmap(targetPx: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val version = _state.value.overrideVersion
        if (version == 0L) return@withContext null
        val size = targetPx.coerceIn(64, SLOT_EDGE_PX)
        val key = "appearance:$version:$size"
        characterKitBitmapCache.get(key)?.let { return@withContext it }
        decodeSampledFile(appearance.file, size)?.also { characterKitBitmapCache.put(key, it) }
    }

    suspend fun loadReferenceAttachment(): Attachment? = loadAttachment(referenceFile)

    suspend fun loadOverrideAttachment(): Attachment? = loadAttachment(appearance.file)

    private suspend fun loadAttachment(file: File): Attachment? = withContext(Dispatchers.IO) {
        if (!file.isFile) return@withContext null
        runCatching {
            val bytes = file.readBytes()
            if (bytes.isEmpty()) return@runCatching null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            Attachment(
                kind = Attachment.Kind.IMAGE,
                name = file.name,
                mime = "image/png",
                data = Base64.getEncoder().encodeToString(bytes),
                width = bounds.outWidth.coerceAtLeast(0),
                height = bounds.outHeight.coerceAtLeast(0),
            )
        }.getOrNull()
    }

    suspend fun saveSlotFromUri(slot: CharacterAssetSlot, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val decoded = decodeUriBitmap(uri, maxEdge = SLOT_EDGE_PX * 2) ?: return@withContext false
        try {
            saveSlotBitmap(slot, decoded)
        } finally {
            decoded.recycle()
        }
    }

    internal suspend fun prepareTrialBitmap(source: Bitmap): Bitmap = withContext(Dispatchers.Default) {
        val result = checkNotNull(centerCropSquare(source, SLOT_EDGE_PX))
        if (result !== source) source.recycle()
        result
    }

    suspend fun saveSlotBitmap(slot: CharacterAssetSlot, source: Bitmap): Boolean = withContext(Dispatchers.IO) {
        val squared = centerCropSquare(source, SLOT_EDGE_PX) ?: return@withContext false
        try {
            val target = File(dir, slot.fileName)
            val ok = writePngAtomically(target, squared)
            if (!ok) return@withContext false
            val ver = System.currentTimeMillis()
            if (slot == CharacterAssetSlot.AVATAR_DAY) {
                if (!writePngAtomically(assistantAvatarFile, squared)) return@withContext false
                (appContext as? App)?.container?.settingsStore?.setAssistantAvatarVersion(ver)
            }
            if (slot.category == CharacterAssetCategory.DRAWER) {
                ConversationAvatarCache.clear()
            }
            evictPrefix("${slot.id}:")
            val nextMap = _state.value.slotVersions.toMutableMap().apply { put(slot, ver) }
            _state.value = _state.value.copy(slotVersions = nextMap, initialized = true)
            true
        } finally {
            if (squared !== source) squared.recycle()
        }
    }

    /** 与 `AssistantProfileSheet` 保持同步：在快速头像弹窗中保存或恢复默认时更新日间头像槽位。 */
    suspend fun syncDayAvatarFromExternal(bitmap: Bitmap?, cleared: Boolean) = withContext(Dispatchers.IO) {
        val target = File(dir, CharacterAssetSlot.AVATAR_DAY.fileName)
        if (cleared) {
            runCatching { target.delete() }
            evictPrefix("${CharacterAssetSlot.AVATAR_DAY.id}:")
            val nextMap = _state.value.slotVersions.toMutableMap().apply { remove(CharacterAssetSlot.AVATAR_DAY) }
            _state.value = _state.value.copy(slotVersions = nextMap, initialized = true)
        } else if (bitmap != null) {
            val squared = centerCropSquare(bitmap, SLOT_EDGE_PX)
            if (squared != null) {
                try {
                    if (writePngAtomically(target, squared)) {
                        val ver = System.currentTimeMillis()
                        evictPrefix("${CharacterAssetSlot.AVATAR_DAY.id}:")
                        val nextMap = _state.value.slotVersions.toMutableMap().apply {
                            put(CharacterAssetSlot.AVATAR_DAY, ver)
                        }
                        _state.value = _state.value.copy(slotVersions = nextMap, initialized = true)
                    }
                } finally {
                    if (squared !== bitmap) squared.recycle()
                }
            }
        }
    }

    suspend fun clearSlot(slot: CharacterAssetSlot) = withContext(Dispatchers.IO) {
        val target = File(dir, slot.fileName)
        if (target.exists() && !target.delete()) return@withContext false
        if (slot == CharacterAssetSlot.AVATAR_DAY) {
            if (assistantAvatarFile.exists() && !assistantAvatarFile.delete()) return@withContext false
            (appContext as? App)?.container?.settingsStore?.setAssistantAvatarVersion(0L)
        }
        if (slot.category == CharacterAssetCategory.DRAWER) {
            ConversationAvatarCache.clear()
        }
        evictPrefix("${slot.id}:")
        val nextMap = _state.value.slotVersions.toMutableMap().apply { remove(slot) }
        _state.value = _state.value.copy(slotVersions = nextMap, initialized = true)
        true
    }

    suspend fun resetAll() = withContext(Dispatchers.IO) {
        if (!appearance.clear()) return@withContext false
        runCatching { referenceFile.delete() }
        for (slot in CharacterAssetSlot.entries) {
            runCatching { File(dir, slot.fileName).delete() }
        }
        runCatching { assistantAvatarFile.delete() }
        (appContext as? App)?.container?.settingsStore?.setAssistantAvatarVersion(0L)
        prefs.edit().remove(KEY_STYLE_PROMPT).apply()
        ConversationAvatarCache.clear()
        clearCharacterKitCache()
        _state.value = CharacterKitState(initialized = true)
        true
    }

    suspend fun loadReferenceBitmap(targetPx: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val file = referenceFileOrNull() ?: return@withContext null
        val version = _state.value.referenceVersion.takeIf { it > 0L } ?: file.lastModified()
        val key = "ref:$version:$targetPx"
        characterKitBitmapCache.get(key)?.let { return@withContext it }
        decodeSampledFile(file, targetPx)?.also { characterKitBitmapCache.put(key, it) }
    }

    suspend fun loadSlotBitmap(slot: CharacterAssetSlot, targetPx: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val file = slotFile(slot)
        if (!file.isFile || file.length() <= 0L) return@withContext null
        val version = _state.value.slotVersion(slot).takeIf { it > 0L } ?: file.lastModified()
        val key = "${slot.id}:$version:$targetPx"
        characterKitBitmapCache.get(key)?.let { return@withContext it }
        decodeSampledFile(file, targetPx)?.also { characterKitBitmapCache.put(key, it) }
    }

    suspend fun decodeUriBitmap(uri: Uri, maxEdge: Int = 1024): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(appContext.contentResolver, uri)) { decoder, info, _ ->
                    val longest = max(info.size.width, info.size.height)
                    if (longest > maxEdge) {
                        val scale = maxEdge.toFloat() / longest
                        decoder.setTargetSize(
                            (info.size.width * scale).roundToInt().coerceAtLeast(1),
                            (info.size.height * scale).roundToInt().coerceAtLeast(1),
                        )
                    }
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                appContext.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                val longest = max(bounds.outWidth, bounds.outHeight)
                if (longest <= 0) return@runCatching null
                var sample = 1
                while (longest / (sample * 2) >= maxEdge) sample *= 2
                val raw = appContext.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
                } ?: return@runCatching null
                val rawLongest = max(raw.width, raw.height)
                if (rawLongest > maxEdge) {
                    val scale = maxEdge.toFloat() / rawLongest
                    val scaled = Bitmap.createScaledBitmap(
                        raw,
                        (raw.width * scale).roundToInt().coerceAtLeast(1),
                        (raw.height * scale).roundToInt().coerceAtLeast(1),
                        true,
                    )
                    if (scaled !== raw) raw.recycle()
                    scaled
                } else {
                    raw
                }
            }
        }.getOrNull()
    }

    fun decodeAttachmentBitmap(attachment: Attachment): Bitmap? = runCatching {
        val bytes = Base64.getDecoder().decode(attachment.data)
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val longest = max(bounds.outWidth, bounds.outHeight)
        if (longest <= 0) return null
        var sample = 1
        while (longest / (sample * 2) >= 1024) sample *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            inSampleSize = sample
        })
    }.getOrNull()

    private fun decodeSampledFile(file: File, targetPx: Int): ImageBitmap? = runCatching {
        val safeTarget = targetPx.coerceIn(64, REFERENCE_MAX_EDGE)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val shortSide = min(bounds.outWidth, bounds.outHeight)
        if (shortSide <= 0) return@runCatching null
        var sample = 1
        while (shortSide / (sample * 2) >= safeTarget) sample *= 2
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
            inSampleSize = sample
        })?.asImageBitmap()
    }.getOrNull()

    private fun centerCropSquare(source: Bitmap, targetEdge: Int): Bitmap? {
        val side = min(source.width, source.height)
        if (side <= 0) return null
        val left = (source.width - side) / 2
        val top = (source.height - side) / 2
        val cropped = if (left == 0 && top == 0 && source.width == source.height) {
            source
        } else {
            Bitmap.createBitmap(source, left, top, side, side)
        }
        return if (cropped.width == targetEdge && cropped.height == targetEdge) {
            cropped
        } else {
            val scaled = Bitmap.createScaledBitmap(cropped, targetEdge, targetEdge, true)
            if (cropped !== source && scaled !== cropped) cropped.recycle()
            scaled
        }
    }

    private fun writePngAtomically(target: File, bitmap: Bitmap): Boolean =
        writeCharacterFile(target) { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }

    private fun evictPrefix(prefix: String) {
        val snapshot = characterKitBitmapCache.snapshot().keys
        for (key in snapshot) {
            if (key.startsWith(prefix)) characterKitBitmapCache.remove(key)
        }
    }

    companion object {
        private const val DIR_NAME = "character_kit"
        private const val REFERENCE_FILE = "reference.png"
        private const val PREFS_NAME = "simplechat_character_kit"
        private const val KEY_STYLE_PROMPT = "custom_style_prompt"
        private const val SLOT_EDGE_PX = 512
        private const val REFERENCE_MAX_EDGE = 1280

        @Volatile
        private var instance: CharacterKitStore? = null

        fun get(context: Context): CharacterKitStore =
            instance ?: synchronized(this) {
                instance ?: CharacterKitStore(context).also { instance = it }
            }
    }
}
