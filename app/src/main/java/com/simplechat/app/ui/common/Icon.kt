package com.simplechat.app.ui.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * 图标集。
 *
 * 绝大多数图标取自 **Lucide**（https://lucide.dev，ISC License）的官方 SVG 几何，
 * 在构建期转写为 Compose `ImageVector` 源码 —— 因此**没有任何运行时依赖**，
 * 也不受 `material-icons-extended` 的体积与构建耗时问题影响
 * （Google 已明确不推荐该库）。
 *
 * 三个自定义图标例外：[Menu]（对齐 DeepSeek 的双横线）、[Bubble]（品牌标识）、
 * [Stop]（实心圆角方块，停止生成）。
 *
 * 统一约定：24×24 viewport，黑色描边/填充，由 `Icon(tint = ...)` 着色。
 * 几何按 Lucide 原样写；构建时统一过一遍 [crayonized]：线条抖成蜡笔、线宽略加粗（V3 蜡笔手账）。
 */
object AppIcons {

    val Menu: ImageVector get() = NavigationIcons.Menu
    val Bubble: ImageVector get() = NavigationIcons.Bubble
    val Stop: ImageVector get() = NavigationIcons.Stop
    val TabChat: ImageVector get() = NavigationIcons.TabChat
    val TabMemory: ImageVector get() = NavigationIcons.TabMemory
    val TabMedication: ImageVector get() = NavigationIcons.TabMedication
    val TabImage: ImageVector get() = NavigationIcons.TabImage
    val TabMore: ImageVector get() = NavigationIcons.TabMore
    val PanelLeft: ImageVector get() = NavigationIcons.PanelLeft
    val Add: ImageVector get() = NavigationIcons.Add
    val PlusCircle: ImageVector get() = NavigationIcons.PlusCircle
    val BellOff: ImageVector get() = NavigationIcons.BellOff
    val Pill: ImageVector get() = NavigationIcons.Pill
    val Close: ImageVector get() = NavigationIcons.Close
    val Check: ImageVector get() = NavigationIcons.Check
    val Search: ImageVector get() = NavigationIcons.Search
    val More: ImageVector get() = NavigationIcons.More
    val Settings: ImageVector get() = NavigationIcons.Settings
    val ChevronDown: ImageVector get() = NavigationIcons.ChevronDown
    val ChevronUp: ImageVector get() = NavigationIcons.ChevronUp
    val ChevronLeft: ImageVector get() = NavigationIcons.ChevronLeft
    val ChevronRight: ImageVector get() = NavigationIcons.ChevronRight
    val ArrowUp: ImageVector get() = NavigationIcons.ArrowUp
    val ExternalLink: ImageVector get() = NavigationIcons.ExternalLink
    val ArrowDown: ImageVector get() = NavigationIcons.ArrowDown
    val Sort: ImageVector get() = NavigationIcons.Sort

    val Copy: ImageVector get() = MessageIcons.Copy
    val Refresh: ImageVector get() = MessageIcons.Refresh
    val Edit: ImageVector get() = MessageIcons.Edit
    val Trash: ImageVector get() = MessageIcons.Trash
    val Pin: ImageVector get() = MessageIcons.Pin
    val PinOff: ImageVector get() = MessageIcons.PinOff
    val ListChecks: ImageVector get() = MessageIcons.ListChecks
    val EyeOff: ImageVector get() = MessageIcons.EyeOff
    val Play: ImageVector get() = MessageIcons.Play
    val Pause: ImageVector get() = MessageIcons.Pause
    val Volume: ImageVector get() = MessageIcons.Volume
    val VolumeRefresh: ImageVector get() = MessageIcons.VolumeRefresh
    val Phone: ImageVector get() = MessageIcons.Phone
    val Keyboard: ImageVector get() = MessageIcons.Keyboard
    val Wand: ImageVector get() = MessageIcons.Wand
    val MenuShort: ImageVector get() = MessageIcons.MenuShort
    val Send: ImageVector get() = MessageIcons.Send
    val Mic: ImageVector get() = MessageIcons.Mic
    val MicOff: ImageVector get() = MessageIcons.MicOff

    val Cake: ImageVector get() = ComposerIcons.Cake
    val Chalkboard: ImageVector get() = ComposerIcons.Chalkboard
    val NotePen: ImageVector get() = ComposerIcons.NotePen
    val StickyNote: ImageVector get() = ComposerIcons.StickyNote
    val Sticker: ImageVector get() = ComposerIcons.Sticker
    val JournalBook: ImageVector get() = ComposerIcons.JournalBook
    val Brush: ImageVector get() = ComposerIcons.Brush
    val Award: ImageVector get() = ComposerIcons.Award
    val Bell: ImageVector get() = ComposerIcons.Bell
    val CloudChat: ImageVector get() = ComposerIcons.CloudChat
    val Zap: ImageVector get() = ComposerIcons.Zap
    val SwitchArrows: ImageVector get() = ComposerIcons.SwitchArrows
    val Flame: ImageVector get() = ComposerIcons.Flame
    val StackedImages: ImageVector get() = ComposerIcons.StackedImages
    val Image: ImageVector get() = ComposerIcons.Image
    val ImageZoom: ImageVector get() = ComposerIcons.ImageZoom
    val Camera: ImageVector get() = ComposerIcons.Camera
    val FileText: ImageVector get() = ComposerIcons.FileText
    val Brain: ImageVector get() = ComposerIcons.Brain
    val Feather: ImageVector get() = ComposerIcons.Feather
    val Users: ImageVector get() = ComposerIcons.Users
    val Circle: ImageVector get() = ComposerIcons.Circle
    val CircleCheck: ImageVector get() = ComposerIcons.CircleCheck

    val Contrast: ImageVector get() = SettingsIcons.Contrast
    val Sun: ImageVector get() = SettingsIcons.Sun
    val Moon: ImageVector get() = SettingsIcons.Moon
    val Monitor: ImageVector get() = SettingsIcons.Monitor
    val Sliders: ImageVector get() = SettingsIcons.Sliders
    val Download: ImageVector get() = SettingsIcons.Download
    val Database: ImageVector get() = SettingsIcons.Database
    val Server: ImageVector get() = SettingsIcons.Server
    val Palette: ImageVector get() = SettingsIcons.Palette
    val Globe: ImageVector get() = SettingsIcons.Globe
    val FontSize: ImageVector get() = SettingsIcons.FontSize
    val Collapse: ImageVector get() = SettingsIcons.Collapse
    val MessageCircle: ImageVector get() = SettingsIcons.MessageCircle
    val MessageSquare: ImageVector get() = SettingsIcons.MessageSquare
    val MessageSquarePlus: ImageVector get() = SettingsIcons.MessageSquarePlus
    val Prompt: ImageVector get() = SettingsIcons.Prompt
    val Info: ImageVector get() = SettingsIcons.Info
    val Upload: ImageVector get() = SettingsIcons.Upload

    val Key: ImageVector get() = UtilityIcons.Key
    val Wallet: ImageVector get() = UtilityIcons.Wallet
    val Network: ImageVector get() = UtilityIcons.Network
    val WrenchScrewdriver: ImageVector get() = UtilityIcons.WrenchScrewdriver
    val CrossedNails: ImageVector get() = UtilityIcons.CrossedNails
    val HexNut: ImageVector get() = UtilityIcons.HexNut
    val Lock: ImageVector get() = UtilityIcons.Lock
    val Unlock: ImageVector get() = UtilityIcons.Unlock
    val Undo: ImageVector get() = UtilityIcons.Undo
    val Branch: ImageVector get() = UtilityIcons.Branch
    val Star: ImageVector get() = UtilityIcons.Star
    val StarFilled: ImageVector get() = UtilityIcons.StarFilled
}

internal fun vector(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply(block).build().crayonized()

/** 直接用 SVG 的 `d` 写描边路径 —— 从 design/ 的 demo 搬图标时不必手转成 builder 调用。 */
internal fun ImageVector.Builder.svgStroke(d: String, width: Float = 2f) {
    addPath(
        pathData = addPathNodes(d),
        stroke = SolidColor(Color.Black),
        strokeLineWidth = width,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    )
}

/** 实心路径。 */
internal fun ImageVector.Builder.solid(block: PathBuilder.() -> Unit) {
    path(fill = SolidColor(Color.Black), pathBuilder = block)
}

/** 描边路径（Lucide 风格）。 */
internal fun ImageVector.Builder.stroke(
    width: Float = 2f,
    block: PathBuilder.() -> Unit,
) {
    path(
        stroke = SolidColor(Color.Black),
        strokeLineWidth = width,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathBuilder = block,
    )
}

/** 圆角矩形（Lucide 的 `<rect rx>`）。 */
internal fun PathBuilder.roundRect(x: Float, y: Float, w: Float, h: Float, r: Float) {
    moveTo(x + r, y)
    horizontalLineTo(x + w - r)
    arcToRelative(r, r, 0f, false, true, r, r)
    verticalLineTo(y + h - r)
    arcToRelative(r, r, 0f, false, true, -r, r)
    horizontalLineTo(x + r)
    arcToRelative(r, r, 0f, false, true, -r, -r)
    verticalLineTo(y + r)
    arcToRelative(r, r, 0f, false, true, r, -r)
    close()
}

internal fun PathBuilder.hueDot(x: Float, y: Float) {
    moveTo(x - 0.5f, y)
    arcToRelative(0.5f, 0.5f, 0f, true, true, 1f, 0f)
    arcToRelative(0.5f, 0.5f, 0f, true, true, -1f, 0f)
    close()
}
