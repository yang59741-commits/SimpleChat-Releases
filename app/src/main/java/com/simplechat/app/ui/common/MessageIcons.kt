package com.simplechat.app.ui.common

import androidx.compose.ui.graphics.vector.ImageVector

internal object MessageIcons {
    // ══════════════════════════════════════════════════════
    //  消息操作
    // ══════════════════════════════════════════════════════

    /** 复制（Lucide: copy） */
    val Copy: ImageVector by lazy {
        vector("Copy") {
            stroke {
                moveTo(4f, 16f)
                curveToRelative(-1.1f, 0f, -2f, -0.9f, -2f, -2f)
                verticalLineTo(4f)
                curveToRelative(0f, -1.1f, 0.9f, -2f, 2f, -2f)
                horizontalLineToRelative(10f)
                curveToRelative(1.1f, 0f, 2f, 0.9f, 2f, 2f)
                moveTo(10f, 8f)
                horizontalLineTo(20f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, 2f)
                verticalLineTo(20f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
                horizontalLineTo(10f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, -2f)
                verticalLineTo(10f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, -2f)
                close()
            }
        }
    }

    /** 重新生成（Lucide: refresh-cw） */
    val Refresh: ImageVector by lazy {
        vector("Refresh") {
            stroke {
                moveTo(3f, 12f)
                arcToRelative(9f, 9f, 0f, false, true, 9f, -9f)
                arcToRelative(9.75f, 9.75f, 0f, false, true, 6.74f, 2.74f)
                lineTo(21f, 8f)
                moveTo(21f, 3f)
                verticalLineToRelative(5f)
                horizontalLineToRelative(-5f)
                moveTo(21f, 12f)
                arcToRelative(9f, 9f, 0f, false, true, -9f, 9f)
                arcToRelative(9.75f, 9.75f, 0f, false, true, -6.74f, -2.74f)
                lineTo(3f, 16f)
                moveTo(8f, 16f)
                horizontalLineTo(3f)
                verticalLineToRelative(5f)
            }
        }
    }

    /** 编辑（Lucide: pencil） */
    val Edit: ImageVector by lazy {
        vector("Edit") {
            stroke {
                moveTo(21.174f, 6.812f)
                arcToRelative(1f, 1f, 0f, false, false, -3.986f, -3.987f)
                lineTo(3.842f, 16.174f)
                arcToRelative(2f, 2f, 0f, false, false, -0.5f, 0.83f)
                lineToRelative(-1.321f, 4.352f)
                arcToRelative(0.5f, 0.5f, 0f, false, false, 0.623f, 0.622f)
                lineToRelative(4.353f, -1.32f)
                arcToRelative(2f, 2f, 0f, false, false, 0.83f, -0.497f)
                close()
                moveTo(15f, 5f)
                lineToRelative(4f, 4f)
            }
        }
    }

    /** 删除（Lucide: trash） */
    val Trash: ImageVector by lazy {
        vector("Trash") {
            stroke {
                moveTo(10f, 11f)
                verticalLineToRelative(6f)
                moveTo(14f, 11f)
                verticalLineToRelative(6f)
                moveTo(19f, 6f)
                verticalLineToRelative(14f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, 2f)
                horizontalLineTo(7f)
                arcToRelative(2f, 2f, 0f, false, true, -2f, -2f)
                verticalLineTo(6f)
                moveTo(3f, 6f)
                horizontalLineToRelative(18f)
                moveTo(8f, 6f)
                verticalLineTo(4f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, -2f)
                horizontalLineToRelative(4f)
                arcToRelative(2f, 2f, 0f, false, true, 2f, 2f)
                verticalLineToRelative(2f)
            }
        }
    }

    /** 置顶（Lucide: pin） */
    val Pin: ImageVector by lazy {
        vector("Pin") {
            stroke {
                moveTo(12f, 17f)
                verticalLineToRelative(5f)
                moveTo(9f, 10.76f)
                arcToRelative(2f, 2f, 0f, false, true, -1.11f, 1.79f)
                lineToRelative(-1.78f, 0.9f)
                arcTo(2f, 2f, 0f, false, false, 5f, 15.24f)
                verticalLineTo(16f)
                arcToRelative(1f, 1f, 0f, false, false, 1f, 1f)
                horizontalLineToRelative(12f)
                arcToRelative(1f, 1f, 0f, false, false, 1f, -1f)
                verticalLineToRelative(-0.76f)
                arcToRelative(2f, 2f, 0f, false, false, -1.11f, -1.79f)
                lineToRelative(-1.78f, -0.9f)
                arcTo(2f, 2f, 0f, false, true, 15f, 10.76f)
                verticalLineTo(7f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, -1f)
                arcToRelative(2f, 2f, 0f, false, false, 0f, -4f)
                horizontalLineTo(8f)
                arcToRelative(2f, 2f, 0f, false, false, 0f, 4f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, 1f)
                close()
            }
        }
    }

    /** 取消置顶（Lucide: pin-off） */
    val PinOff: ImageVector by lazy {
        vector("PinOff") {
            stroke {
                moveTo(12f, 17f)
                verticalLineToRelative(5f)
                moveTo(15f, 9.34f)
                verticalLineTo(7f)
                arcToRelative(1f, 1f, 0f, false, true, 1f, -1f)
                arcToRelative(2f, 2f, 0f, false, false, 0f, -4f)
                horizontalLineTo(7.89f)
                moveTo(2f, 2f)
                lineToRelative(20f, 20f)
                moveTo(9f, 9f)
                verticalLineToRelative(1.76f)
                arcToRelative(2f, 2f, 0f, false, true, -1.11f, 1.79f)
                lineToRelative(-1.78f, 0.9f)
                arcTo(2f, 2f, 0f, false, false, 5f, 15.24f)
                verticalLineTo(16f)
                arcToRelative(1f, 1f, 0f, false, false, 1f, 1f)
                horizontalLineToRelative(11f)
            }
        }
    }

    /** 多选（Lucide: list-checks） */
    val ListChecks: ImageVector by lazy {
        vector("ListChecks") {
            stroke {
                moveTo(13f, 5f)
                horizontalLineToRelative(8f)
                moveTo(13f, 12f)
                horizontalLineToRelative(8f)
                moveTo(13f, 19f)
                horizontalLineToRelative(8f)
                moveTo(3f, 17f)
                lineToRelative(2f, 2f)
                lineToRelative(4f, -4f)
                moveTo(3f, 7f)
                lineToRelative(2f, 2f)
                lineToRelative(4f, -4f)
            }
        }
    }

    /** 不参与上下文（Lucide: eye-off） */
    val EyeOff: ImageVector by lazy {
        vector("EyeOff") {
            stroke {
                moveTo(10.733f, 5.076f)
                arcToRelative(10.744f, 10.744f, 0f, false, true, 11.205f, 6.575f)
                arcToRelative(1f, 1f, 0f, false, true, 0f, 0.696f)
                arcToRelative(10.747f, 10.747f, 0f, false, true, -1.444f, 2.49f)
                moveTo(14.084f, 14.158f)
                arcToRelative(3f, 3f, 0f, false, true, -4.242f, -4.242f)
                moveTo(17.479f, 17.499f)
                arcToRelative(10.75f, 10.75f, 0f, false, true, -15.417f, -5.151f)
                arcToRelative(1f, 1f, 0f, false, true, 0f, -0.696f)
                arcToRelative(10.75f, 10.75f, 0f, false, true, 4.446f, -5.143f)
                moveTo(2f, 2f)
                lineToRelative(20f, 20f)
            }
        }
    }

    /** 继续生成（Lucide: play） */
    val Play: ImageVector by lazy {
        vector("Play") {
            stroke {
                moveTo(7f, 4f)
                lineTo(19f, 12f)
                lineTo(7f, 20f)
                close()
            }
        }
    }

    val Pause: ImageVector by lazy {
        vector("Pause") {
            stroke(width = 3.5f) {
                moveTo(8f, 5.5f)
                verticalLineTo(18.5f)
                moveTo(16f, 5.5f)
                verticalLineTo(18.5f)
            }
        }
    }

    /** 朗读（Lucide: volume-2） */
    val Volume: ImageVector by lazy {
        vector("Volume") {
            stroke {
                // 喇叭
                moveTo(11f, 5f)
                lineTo(6f, 9f)
                horizontalLineTo(2f)
                verticalLineTo(15f)
                horizontalLineTo(6f)
                lineTo(11f, 19f)
                close()
                // 两道声波
                moveTo(15.54f, 8.46f)
                arcToRelative(5f, 5f, 0f, false, true, 0f, 7.07f)
                moveTo(19.07f, 4.93f)
                arcToRelative(10f, 10f, 0f, false, true, 0f, 14.14f)
            }
        }
    }

    /** 重新合成朗读（左侧喇叭 + 右侧循环箭头，与「重新生成」区分）。 */
    val VolumeRefresh: ImageVector by lazy {
        vector("VolumeRefresh") {
            stroke {
                // 左侧紧凑喇叭
                moveTo(10f, 6f)
                lineTo(6f, 9.5f)
                horizontalLineTo(2.5f)
                verticalLineTo(14.5f)
                horizontalLineTo(6f)
                lineTo(10f, 18f)
                close()
                // 右侧刷新弧与箭头
                moveTo(15f, 10f)
                arcToRelative(3.5f, 3.5f, 0f, true, true, 0.5f, 4.7f)
                moveTo(15f, 7.2f)
                verticalLineTo(10.2f)
                horizontalLineTo(18f)
            }
        }
    }

    /** 语音聊天（Lucide: phone，聊天顶栏右侧）。 */
    val Phone: ImageVector by lazy {
        vector("Phone") {
            svgStroke(
                "M22 16.92v3a2 2 0 0 1-2.18 2 19.79 19.79 0 0 1-8.63-3.07 19.5 19.5 0 0 1-6-6 " +
                    "19.79 19.79 0 0 1-3.07-8.67A2 2 0 0 1 4.11 2h3a2 2 0 0 1 2 1.72c.13.96.36 1.9.7 2.81" +
                    "a2 2 0 0 1-.45 2.11L8.09 9.91a16 16 0 0 0 6 6l1.27-1.27a2 2 0 0 1 2.11-.45" +
                    "c.91.34 1.85.57 2.81.7A2 2 0 0 1 22 16.92z",
            )
        }
    }

    /** 打字输入（Lucide: keyboard）—— 语音通话页里切到文字输入。 */
    val Keyboard: ImageVector by lazy {
        vector("Keyboard") {
            svgStroke(
                "M4 5h16a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z" +
                    "M6 9h.01M10 9h.01M14 9h.01M18 9h.01M6 13h.01M18 13h.01M10 13h4M7 16h10",
            )
        }
    }

    /** 生成图片（魔法棒，+ 面板里那格高亮的入口）。 */
    val Wand: ImageVector by lazy {
        vector("Wand") {
            svgStroke("M15 4V2M15 16v-2M8 9h2M20 9h2M17.8 11.8L19 13M17.8 6.2L19 5M12.2 6.2L11 5M3 21l9-9")
        }
    }

    /** 聊天顶栏的菜单键：一长一短两道（demo 的 `menu`）。 */
    val MenuShort: ImageVector by lazy {
        vector("MenuShort") {
            svgStroke("M4 8h16M4 16h11")
        }
    }

    /** 发送：竖直向上的箭头（demo 的 `send`）。 */
    val Send: ImageVector by lazy {
        vector("Send") {
            svgStroke("M12 19V5M5.5 11.5L12 5l6.5 6.5", width = 2.4f)
        }
    }

    /** 语音输入（Lucide: mic） */
    val Mic: ImageVector by lazy {
        vector("Mic") {
            stroke {
                moveTo(12f, 2f)
                arcToRelative(3f, 3f, 0f, false, true, 3f, 3f)
                verticalLineTo(12f)
                arcToRelative(3f, 3f, 0f, false, true, -6f, 0f)
                verticalLineTo(5f)
                arcToRelative(3f, 3f, 0f, false, true, 3f, -3f)
                close()
                moveTo(19f, 10f)
                verticalLineTo(12f)
                arcToRelative(7f, 7f, 0f, false, true, -14f, 0f)
                verticalLineTo(10f)
                moveTo(12f, 19f)
                verticalLineTo(22f)
            }
        }
    }

    /** 静音麦克风（Lucide: mic-off） */
    val MicOff: ImageVector by lazy {
        vector("MicOff") {
            stroke {
                moveTo(2f, 2f)
                lineToRelative(20f, 20f)
                moveTo(18.89f, 13.23f)
                arcTo(7.12f, 7.12f, 0f, false, false, 19f, 12f)
                verticalLineToRelative(-2f)
                moveTo(5f, 10f)
                verticalLineToRelative(2f)
                arcToRelative(7f, 7f, 0f, false, false, 12f, 5f)
                moveTo(15f, 9.34f)
                verticalLineTo(5f)
                arcToRelative(3f, 3f, 0f, false, false, -5.68f, -1.33f)
                moveTo(9f, 9f)
                verticalLineToRelative(3f)
                arcToRelative(3f, 3f, 0f, false, false, 5.12f, 2.12f)
                moveTo(12f, 19f)
                verticalLineToRelative(3f)
            }
        }
    }
}
