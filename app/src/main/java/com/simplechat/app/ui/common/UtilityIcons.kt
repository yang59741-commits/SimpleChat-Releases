package com.simplechat.app.ui.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path

internal object UtilityIcons {
    /**
     * 模型与密钥（Lucide: key-round）
     *
     * 与「API 配置」的服务器图标分开：设置页每个一级入口各用一个图标，
     * 两个入口共用一枚就分不清哪个是哪个。
     */
    val Key: ImageVector by lazy {
        vector("Key") {
            stroke {
                moveTo(2.586f, 17.414f)
                arcTo(2f, 2f, 0f, false, false, 2f, 18.828f)
                verticalLineTo(21f)
                arcToRelative(1f, 1f, 0f, false, false, 1f, 1f)
                horizontalLineToRelative(3f)
                arcToRelative(1f, 1f, 0f, false, false, 1f, -1f)
                verticalLineToRelative(-1f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, -1f)
                horizontalLineToRelative(1f)
                arcToRelative(1f, 1f, 0f, false, false, 1f, -1f)
                verticalLineToRelative(-1f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, -1f)
                horizontalLineToRelative(0.172f)
                arcToRelative(2f, 2f, 0f, false, false, 1.414f, -0.586f)
                lineToRelative(0.814f, -0.814f)
                arcToRelative(6.5f, 6.5f, 0f, true, false, -4f, -4f)
                close()
                // 钥匙孔：同 Palette 的小孔，描边才看得见
                hueDot(16.5f, 7.5f)
            }
        }
    }

    /** 余额（Lucide: wallet）。设置页「余额」入口专用。 */
    val Wallet: ImageVector by lazy {
        vector("Wallet") {
            stroke {
                moveTo(19f, 7f)
                verticalLineTo(4f)
                arcToRelative(1f, 1f, 0f, false, false, -1f, -1f)
                horizontalLineTo(5f)
                arcToRelative(2f, 2f, 0f, false, false, 0f, 4f)
                horizontalLineToRelative(15f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, 1f)
                verticalLineToRelative(4f)
                horizontalLineToRelative(-3f)
                arcToRelative(2f, 2f, 0f, false, false, 0f, 4f)
                horizontalLineToRelative(3f)
                arcToRelative(1f, 1f, 0f, false, false, 1f, -1f)
                verticalLineToRelative(-2f)
                arcToRelative(1f, 1f, 0f, false, false, -1f, -1f)
            }
            stroke {
                moveTo(3f, 5f)
                verticalLineToRelative(14f)
                arcToRelative(2f, 2f, 0f, false, false, 2f, 2f)
                horizontalLineToRelative(15f)
                arcToRelative(1f, 1f, 0f, false, false, 1f, -1f)
                verticalLineToRelative(-4f)
            }
        }
    }

    /**
     * 网络连接（Lucide: network）
     *
     * 不复用「界面语言」的地球：两者都是一级入口，图标必须各不相同。
     */
    val Network: ImageVector by lazy {
        vector("Network") {
            stroke {
                roundRect(16f, 16f, 6f, 6f, 1f)
                roundRect(2f, 16f, 6f, 6f, 1f)
                roundRect(9f, 2f, 6f, 6f, 1f)
                moveTo(5f, 16f)
                verticalLineToRelative(-3f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, -1f)
                horizontalLineToRelative(12f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, 1f)
                verticalLineToRelative(3f)
                moveTo(12f, 12f)
                verticalLineTo(8f)
            }
        }
    }

    /**
     * 交叉扳手与螺丝刀（设置助手菜单专属图标：双头开口扳手 + 竖纹柄一字螺丝刀交叉）。
     */
    val WrenchScrewdriver: ImageVector by lazy {
        vector("WrenchScrewdriver") {
            // 双头开口扳手（左下 → 右上，在 18dp 菜单尺度保持干练清晰的开口 U 颚）
            stroke(width = 1.95f) {
                // 左下开口 U 颚
                moveTo(2.6f, 16.5f)
                lineTo(4.9f, 15.6f)
                lineTo(6.1f, 17.5f)
                lineTo(4.2f, 19.3f)
                moveTo(2.6f, 16.5f)
                curveTo(3.2f, 14.3f, 5.7f, 13.7f, 7.6f, 14.8f)
                moveTo(4.2f, 19.3f)
                curveTo(6.0f, 20.6f, 8.3f, 19.6f, 8.7f, 17.4f)
                // 中段扳手柄（在螺丝刀后方断开避免杂乱）
                moveTo(7.6f, 14.8f)
                lineTo(9.4f, 13.8f)
                moveTo(8.7f, 17.4f)
                lineTo(10.0f, 16.6f)
                moveTo(13.8f, 11.4f)
                lineTo(15.6f, 10.3f)
                moveTo(14.5f, 13.9f)
                lineTo(16.8f, 12.5f)
                // 右上开口 U 颚
                moveTo(15.6f, 10.3f)
                curveTo(15.4f, 7.9f, 17.2f, 5.8f, 19.6f, 6.0f)
                lineTo(20.8f, 6.6f)
                lineTo(18.7f, 8.4f)
                lineTo(19.7f, 10.3f)
                lineTo(21.8f, 9.2f)
                curveTo(21.6f, 11.7f, 19.3f, 13.2f, 16.8f, 12.5f)
            }
            // 螺丝刀（左上斜竖一字批头 + 圆润防滑手柄，叠在扳手前方）
            stroke(width = 1.95f) {
                // 顶部一字刀头与金属杆
                moveTo(8.5f, 3.0f)
                lineTo(10.5f, 10.6f)
                moveTo(7.4f, 4.4f)
                lineTo(9.8f, 3.8f)
                // 粗圆手柄外廓
                moveTo(8.4f, 11.7f)
                curveTo(8.1f, 10.8f, 12.2f, 9.8f, 12.7f, 10.9f)
                lineTo(15.0f, 18.8f)
                curveTo(15.4f, 20.2f, 11.2f, 21.3f, 10.6f, 19.9f)
                close()
            }
            // 手柄中线防滑刻纹
            stroke(width = 1.4f) {
                moveTo(11.1f, 12.5f)
                lineTo(12.7f, 18.0f)
            }
        }
    }

    /** 两颗交叉小钉子（聊天报错 Banner「帮我排查」按钮专属图标）。 */
    val CrossedNails: ImageVector by lazy {
        vector("CrossedNails") {
            // 第一颗钉子（左上平钉帽 → 右下尖钉尾）
            stroke(width = 2.3f) {
                moveTo(3.8f, 8.0f)
                lineTo(8.0f, 3.8f)
            }
            stroke(width = 1.9f) {
                moveTo(5.9f, 5.9f)
                lineTo(19.2f, 19.2f)
            }
            // 第二颗钉子（右上平钉帽 → 左下尖钉尾）
            stroke(width = 2.3f) {
                moveTo(16.0f, 3.8f)
                lineTo(20.2f, 8.0f)
            }
            stroke(width = 1.9f) {
                moveTo(18.1f, 5.9f)
                lineTo(4.8f, 19.2f)
            }
        }
    }

    /** 六角螺帽（设置助手首页快捷提问行左侧标识）。 */
    val HexNut: ImageVector by lazy {
        vector("HexNut") {
            stroke(width = 1.95f) {
                moveTo(12f, 3.4f)
                lineTo(19.4f, 7.7f)
                lineTo(19.4f, 16.3f)
                lineTo(12f, 20.6f)
                lineTo(4.6f, 16.3f)
                lineTo(4.6f, 7.7f)
                close()
            }
            stroke(width = 1.85f) {
                moveTo(12f, 8.6f)
                arcToRelative(3.4f, 3.4f, 0f, true, true, 0f, 6.8f)
                arcToRelative(3.4f, 3.4f, 0f, true, true, 0f, -6.8f)
                close()
            }
        }
    }

    /** 锁定便签（Lucide: lock） */
    val Lock: ImageVector by lazy {
        vector("Lock") {
            stroke {
                roundRect(3f, 11f, 18f, 11f, 2f)
                moveTo(7f, 11f)
                verticalLineTo(7f)
                arcToRelative(5f, 5f, 0f, false, true, 10f, 0f)
                verticalLineTo(11f)
            }
        }
    }

    /** 未锁定便签（Lucide: lock-open） */
    val Unlock: ImageVector by lazy {
        vector("Unlock") {
            stroke {
                roundRect(3f, 11f, 18f, 11f, 2f)
                moveTo(7f, 11f)
                verticalLineTo(7f)
                arcToRelative(5f, 5f, 0f, false, true, 9.9f, -1f)
            }
        }
    }

    /** 撤回 / 恢复（Lucide: undo-2） */
    val Undo: ImageVector by lazy {
        vector("Undo") {
            stroke {
                moveTo(9f, 14f)
                lineTo(4f, 9f)
                lineTo(9f, 4f)
                moveTo(4f, 9f)
                horizontalLineTo(14.5f)
                arcToRelative(5.5f, 5.5f, 0f, false, true, 5.5f, 5.5f)
                arcToRelative(5.5f, 5.5f, 0f, false, true, -5.5f, 5.5f)
                horizontalLineTo(11f)
            }
        }
    }

    /** 分支（手绘 `⑂` 分叉符号：左侧直干向上，中下段分出右上方弧形支路）。 */
    val Branch: ImageVector by lazy {
        vector("Branch") {
            stroke {
                // 主干直线 + 顶部箭头
                moveTo(8f, 20.5f)
                verticalLineTo(4.5f)
                moveTo(5f, 7.5f)
                lineTo(8f, 4.5f)
                lineTo(11f, 7.5f)
                // 右侧分叉弧线 + 右上箭头
                moveTo(8f, 16.5f)
                curveTo(8f, 12f, 14f, 12f, 18.5f, 6.5f)
                moveTo(15f, 6.5f)
                horizontalLineTo(18.5f)
                verticalLineTo(10f)
            }
        }
    }

    /** 五角星收藏（空心描边）。 */
    val Star: ImageVector by lazy {
        vector("Star") {
            stroke {
                starPath()
            }
        }
    }

    /** 五角星收藏（实心填充 + 描边）。 */
    val StarFilled: ImageVector by lazy {
        vector("StarFilled") {
            path(
                fill = SolidColor(Color.Black),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.6f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                starPath()
            }
        }
    }

    private fun PathBuilder.starPath() {
        moveTo(12f, 2.6f)
        lineToRelative(2.9f, 6.1f)
        lineToRelative(6.6f, 0.9f)
        lineToRelative(-4.8f, 4.6f)
        lineToRelative(1.2f, 6.6f)
        lineToRelative(-5.9f, -3.2f)
        lineToRelative(-5.9f, 3.2f)
        lineToRelative(1.2f, -6.6f)
        lineTo(2.5f, 9.6f)
        lineToRelative(6.6f, -0.9f)
        close()
    }
}
