package com.simplechat.app.media

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppShadow
import com.simplechat.app.ui.common.ContainerShape
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.VoiceBars
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.hardShadow
import com.simplechat.app.ui.markdown.MarkdownText
import com.simplechat.app.ui.settings.SettingsTopBar
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.ProcessTextStyle
import com.simplechat.app.ui.theme.TabularNumbers

/*
 * 「生成图片」「语音聊天」两个全屏会话页共用的外壳。
 *
 * 它们原先用的是 Material 默认件（IconButton、Surface 气泡、OutlinedTextField、Checkbox），
 * 和主对话页、设置页摆在一起像是两个 App。这里统一换成主界面已有的那一套：
 * - 顶栏 = 设置子页顶栏；
 * - 用户消息 = 主对话页同款气泡；助手消息不套气泡，正文直接铺开；
 * - 输入区 = 可含参考图的生图手账卡，语音备用输入沿用原卡片；
 * - 空态 = 主对话页同款「品牌色线性图标 + 一句话」。
 */

/** 底部操作钮的边长：与主输入栏第二行按钮同高。 */
internal val ActionSize = 40.dp

/** 呼吸一个来回的半程时长。比进度环慢一些 —— 是"还在进行"，不是"在忙"。 */
private const val PulseMs = 900

/** 顶栏：与设置子页是同一个（自带状态栏留白）。[action] 是右端的操作（如「新对话」）。 */
@Composable
internal fun ConversationHeader(title: String, onBack: () -> Unit, action: (@Composable () -> Unit)? = null) {
    SettingsTopBar(title = title, onBack = onBack, action = action)
}

/**
 * 顶栏右端的圆形操作钮：与左边的返回钮同一个 36dp 灰底圆，两头对称。
 * [enabled] 为 false 时图标退成占位色、不响应点击。
 */
@Composable
internal fun ConversationHeaderAction(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val colors = LocalChatColors.current
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(colors.fieldBackground)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) MaterialTheme.colorScheme.onSurface else colors.placeholder,
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * 空态：与主对话页的空态同一个写法 —— 品牌色线性图标 + 一句话，不加说明小字。
 * 怎么用交给输入框的占位文字去说。
 */
@Composable
internal fun ConversationEmpty(icon: ImageVector, text: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(44.dp),
        )
        Spacer(Modifier.size(18.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * 一条消息。
 *
 * - 用户：主对话页同款气泡 —— 最宽 82%、右下角收紧的蜡笔描边、正文字号；
 * - 助手：不套气泡，Markdown 正文铺满整行（与主对话页一致）。
 *
 * [content] 排在正文下面（图片、标签、操作）。
 */
@Composable
internal fun ConversationMessage(
    user: Boolean,
    text: String,
    streaming: Boolean = false,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    if (user) {
        val colors = LocalChatColors.current
        val shape = SketchShapes.UserBubble
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .wrapContentWidth()
                .widthIn(max = Space.ContentMaxWidth)
                .fillMaxWidth(),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = maxWidth * 0.82f)
                    .hardShadow(shape)
                    .background(colors.userBubble, shape)
                    .crayonBorder(shape, colors.userBubbleLine)
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (text.isNotEmpty()) {
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.onUserBubble,
                    )
                }
                content()
            }
        }
    } else {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (text.isNotEmpty()) MarkdownText(content = text, streaming = streaming)
            content()
        }
    }
}

/**
 * 一行安静的过程文字：「正在思考」、失败说明这类**不是回复本身**的东西。
 *
 * 与主对话页思考区同一个字号和颜色，读起来就不会被当成一条助手回复。
 * [pulsing] 时透明度缓慢呼吸，告诉用户"还在进行"。
 */
@Composable
internal fun ConversationNote(
    text: String,
    modifier: Modifier = Modifier,
    color: Color? = null,
    pulsing: Boolean = false,
) {
    val colors = LocalChatColors.current
    val pulse = if (pulsing) rememberPulse() else null
    Text(
        text = text,
        style = ProcessTextStyle,
        color = color ?: colors.processText,
        modifier = modifier.graphicsLayer { alpha = pulse?.value ?: 1f },
    )
}

/**
 * 输入卡片上方的一行状态，居中；出错时换警示色。
 *
 * [live] 时前面跳动一组红色声波条，数字换等宽字形 —— 只给"正在录音"这种
 * 此刻正在发生、秒数一直在跳的状态用；[speaking]（朗读中）是同一组条，换主色。
 */
@Composable
internal fun ConversationStatus(
    text: String,
    modifier: Modifier = Modifier,
    error: Boolean = false,
    live: Boolean = false,
    speaking: Boolean = false,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 听 / 说：5 根声波条（录音时用警示红，与"正在录"的语义一致；朗读用主色）
        if (live || speaking) {
            VoiceBars(
                color = if (live) colors.danger else MaterialTheme.colorScheme.primary,
                height = 14.dp,
            )
            Spacer(Modifier.size(10.dp))
        }
        val style = MaterialTheme.typography.bodySmall
        Text(
            text = text,
            style = if (live) style.merge(TabularNumbers) else style,
            color = if (error) colors.danger else colors.processText,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * 发送 / 停止：与主输入栏的发送键同形 —— 40dp 正圆。
 *
 * - 可点且 [prominent]：品牌色实心 + 白色图标，这一屏此刻最该按的那个；
 * - 可点但不突出：灰底 + 正文色图标。录音时「停止」退到这一档，把主色让给「结束并发送」；
 * - 不可点：灰底 + 占位色图标。
 */
@Composable
internal fun ConversationAction(
    icon: ImageVector,
    label: String,
    enabled: Boolean = true,
    prominent: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = LocalChatColors.current
    val filled = enabled && prominent
    IconCircleButton(
        icon = icon,
        contentDescription = label,
        onClick = onClick,
        size = ActionSize,
        // 实心方块比箭头"重"，同尺寸会显得大一号 —— 与主输入栏一样收小一档
        iconSize = if (icon == AppIcons.Stop) 18.dp else 22.dp,
        enabled = enabled,
        background = if (filled) MaterialTheme.colorScheme.primary else colors.fieldBackground,
        tint = when {
            !enabled -> colors.placeholder
            filled -> Color.White
            else -> MaterialTheme.colorScheme.onSurface
        },
    )
}

/**
 * 底部输入卡片：与主输入栏是同一张 —— 上面输入，下面一排按钮（[controls]）。
 *
 * String 版本是语音聊天的备用输入。
 */
@Composable
internal fun ConversationComposer(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    placeholderColor: Color? = null,
    header: (@Composable ColumnScope.() -> Unit)? = null,
    controls: @Composable RowScope.() -> Unit,
) {
    val colors = LocalChatColors.current
    ComposerCard(modifier = modifier, journal = false, header = header, controls = controls) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            modifier = ComposerFieldModifier,
            textStyle = composerTextStyle(),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            maxLines = 6,
            decorationBox = { inner ->
                ComposerDecoration(value.isEmpty(), placeholder, placeholderColor ?: colors.placeholder, inner)
            },
        )
    }
}

/**
 * 生图输入卡保留**光标 / 选区**，供参考图编号插入到描述里的指定位置。
 *
 * 与 String 版不能互相转换着用 —— 每次重组都重新包一遍会把选区冲掉，打字时光标会跳。
 */
@Composable
internal fun ConversationComposer(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    placeholderColor: Color? = null,
    /** 宿主要在弹窗关掉后把焦点（与键盘）还给输入框时传；不传就不管焦点。 */
    focusRequester: FocusRequester? = null,
    header: (@Composable ColumnScope.() -> Unit)? = null,
    controls: @Composable RowScope.() -> Unit,
) {
    val colors = LocalChatColors.current
    ComposerCard(modifier = modifier, journal = true, header = header, controls = controls) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            modifier = if (focusRequester != null) ComposerFieldModifier.focusRequester(focusRequester) else ComposerFieldModifier,
            textStyle = composerTextStyle(),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            maxLines = 6,
            decorationBox = { inner ->
                ComposerDecoration(value.text.isEmpty(), placeholder, placeholderColor ?: colors.placeholder, inner)
            },
        )
    }
}

private val ComposerFieldModifier = Modifier
    .fillMaxWidth()
    .heightIn(min = 26.dp, max = 160.dp)

@Composable
private fun composerTextStyle() = MaterialTheme.typography.bodyLarge.copy(
    color = MaterialTheme.colorScheme.onSurface,
)

@Composable
private fun ComposerDecoration(empty: Boolean, placeholder: String, placeholderColor: Color, inner: @Composable () -> Unit) {
    Box {
        if (empty) {
            Text(
                text = placeholder,
                style = MaterialTheme.typography.bodyLarge,
                color = placeholderColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        inner()
    }
}

/** 输入卡的外壳：[header]（可选，如参考图条）在文本框上方，[controls] 在下方。 */
@Composable
private fun ComposerCard(
    modifier: Modifier,
    journal: Boolean,
    header: (@Composable ColumnScope.() -> Unit)?,
    controls: @Composable RowScope.() -> Unit,
    field: @Composable () -> Unit,
) {
    val colors = LocalChatColors.current
    val card = if (journal) {
        Modifier
            .fillMaxWidth()
            .wrapContentWidth()
            .widthIn(max = Space.ContentMaxWidth)
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .hardShadow(SketchShapes.Card)
            .background(colors.card, SketchShapes.Card)
            .crayonBorder(SketchShapes.Card, seed = 3, wobble = 0.6f)
    } else {
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .shadow(
                elevation = AppShadow.PanelElevation,
                shape = ContainerShape,
                clip = false,
                ambientColor = AppShadow.PanelAmbient,
                spotColor = AppShadow.PanelSpot,
            )
            .clip(ContainerShape)
            .background(colors.card)
            .border(1.dp, colors.outline, ContainerShape)
    }
    Column(
        modifier = modifier.then(card).padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        header?.invoke(this)
        field()

        Spacer(Modifier.size(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = controls,
        )
    }
}

/** 等待中的"呼吸"：透明度在 1 与 0.4 之间缓慢往复。只给**正在进行**的东西用。 */
@Composable
internal fun rememberPulse(): State<Float> =
    rememberInfiniteTransition(label = "pulse").animateFloat(
        initialValue = 1f,
        targetValue = 0.4f,
        animationSpec = infiniteRepeatable(
            animation = tween(PulseMs, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulseAlpha",
    )
