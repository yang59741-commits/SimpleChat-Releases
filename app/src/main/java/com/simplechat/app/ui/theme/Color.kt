package com.simplechat.app.ui.theme

import androidx.compose.ui.graphics.Color

/*
 * V3 蜡笔手账配色（design/muse-chat-demo/style.css 的 :root 变量，见 design/REDESIGN.md）。
 *
 * 浅色是「白天的纸」：米白纸面 + 墨褐正文 + 蜡笔描边；
 * 深色是「夜间手账」：不是把浅色反相，而是一张暖褐色的夜纸 ——
 * 底色带一点红褐（不是中性灰黑），正文是米色而不是纯白，蜡笔线条改成浅米色。
 */

// ── 主题色（设置页「个性化 → 主题色」，几支蜡笔）────────────────
/*
 * 每支两档：浅色纸面一档、夜间纸面一档。夜间那档提亮并稍降饱和，
 * 在暖褐底上才不发闷、也不刺眼。
 */
val CrayonPersimmonLight = Color(0xFFE07A4F)
val CrayonPersimmonDark = Color(0xFFEE915F)
val CrayonSkyLight = Color(0xFF4F87B0)
val CrayonSkyDark = Color(0xFF7FB0D3)
val CrayonMossLight = Color(0xFF6B9150)
val CrayonMossDark = Color(0xFF92B878)
val CrayonGrapeLight = Color(0xFF7D62A6)
val CrayonGrapeDark = Color(0xFFA68FCB)

// ── 气泡 ──────────────────────────────────────────────────
/** 用户气泡：团扇蓝，固定，不跟主题色走（demo 的 `--user`）。 */
val UserBubbleLight = Color(0xFFD6EAF3)
val UserBubbleDark = Color(0xFF2B3F4B)
val OnUserBubbleLight = Color(0xFF2C3C46)
val OnUserBubbleDark = Color(0xFFDCEBF3)
/** 用户气泡的蜡笔描边：比墨色冷一点的蓝灰，气泡不会被一圈黑线压住。 */
val UserBubbleLineLight = Color(0xFF6F8F9F)
val UserBubbleLineDark = Color(0xFF86A6B6)

/** AI 纸色气泡（demo 的 `--ai`）。 */
val AiBubbleLight = Color(0xFFF1EBE0)
val AiBubbleDark = Color(0xFF2E2620)

// ── 过程面板（思考区）────────────────────────────────────
val ProcessTextLight = Color(0xFF9A8676)
val ProcessTextDark = Color(0xFFA6968A)
val ProcessBarLight = Color(0xFFE6DAC4)
val ProcessBarDark = Color(0xFF4A3F35)

// ── 文本 ─────────────────────────────────────────────────
/** 墨褐（`--ink`）。 */
val TextPrimaryLight = Color(0xFF3A2E2A)
val TextPrimaryDark = Color(0xFFEDE3D3)
/** 分组说明与脚注（V3 设计稿的 `--sub`）。 */
val TextSecondaryLight = Color(0xFF705D50)
val TextSecondaryDark = Color(0xFFB2A294)
val InactiveTabLight = Color(0xFF8C7462)
val InactiveTabDark = Color(0xFFA6968A)
val PlaceholderLight = Color(0xFF8D7B68)
val PlaceholderDark = Color(0xFFAD9D8C)
/** 旁白 / 动作描写（`--act`）。 */
val ActionTextLight = Color(0xFF8C7462)
val ActionTextDark = Color(0xFFB8A390)
/** 默认柿子橙的强调文字，在浅色纸面和选中底色上比按钮用色更深。 */
val SayTextLight = Color(0xFFA34723)
val SayTextDark = Color(0xFFEC9A72)

// ── 表面 ─────────────────────────────────────────────────
/** 纸面（`--bg`）。 */
val PageBgLight = Color(0xFFFBF6EC)
val PageBgDark = Color(0xFF1F1A16)
val SettingsBgLight = Color(0xFFF6EFE2)
val SettingsBgDark = Color(0xFF1B1713)
/** 卡片（`--card`）。 */
val CardLight = Color(0xFFFFFDF8)
val CardDark = Color(0xFF29221D)
/** 细线（`--line`）。 */
val OutlineLight = Color(0xFFE6DAC4)
val OutlineDark = Color(0xFF4A3F35)
val DividerLight = Color(0xFFEFE5D3)
val DividerDark = Color(0xFF362E27)

// ── 浮层（长按菜单等）────────────────────────────────────
/** 菜单浮层比卡片再"抬高"一档：夜间下必须比 CardDark 亮，否则和背景糊在一起。 */
val MenuBgLight = Color(0xFFFFFDF8)
val MenuBgDark = Color(0xFF362D27)

// ── 蜡笔线条与投影 ────────────────────────────────────────
/** 蜡笔描边：浅色下就是墨色；夜间是一支浅米色蜡笔，比正文略暗，免得线条抢字。 */
val CrayonLineLight = TextPrimaryLight
val CrayonLineDark = Color(0xFFCBBBA5)
/** 硬投影（`--shadow`：3×4 偏移、无模糊）。 */
val HardShadowLight = Color(0x1F3A2E2A)
val HardShadowDark = Color(0x59000000)

// ── 功能色 ───────────────────────────────────────────────
/** 蜡笔红：出错 / 删除。 */
val DangerRed = Color(0xFFC8463B)
val DangerRedDark = Color(0xFFEC7A6C)
val DangerTextLight = Color(0xFFA23229)
val DangerTextDark = Color(0xFFFFAB9D)

// ── 状态色 ───────────────────────────────────────────────
/** 上下文接近阈值时的提醒色。不用红色 —— 那是"出错了"，这里是"注意一下"。 */
val WarningAmber = Color(0xFFD08A2E)
val WarningAmberDark = Color(0xFFE5A656)
val WarningTextLight = Color(0xFF854E16)
/** 输入框 / 浅填充（`--field`）。 */
val FieldBgLight = Color(0xFFF3EAD8)
val FieldBgDark = Color(0xFF322A24)
