package com.simplechat.app.ui.chat

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.ui.common.FoldAnimMs
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.highlightRing
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.markdown.LocalReadingBodyStyle
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.common.PillShape
import androidx.compose.animation.animateContentSize
import com.simplechat.app.ui.common.MotionEasing
import com.simplechat.app.ui.common.MessageBodyLines
import com.simplechat.app.ui.common.rememberMessageLinePart
import androidx.compose.ui.graphics.lerp
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonFill
import com.simplechat.app.ui.common.hardShadow

/**
 * 用户消息：右对齐浅蓝气泡，黑字。最大宽度约屏宽 82%。
 *
 * 附件位于正文上方。附件和正文分别响应长按，空白处不接收点击。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun UserBubble(
    message: UiMessage,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
    onClick: () -> Unit = {},
    onLongClick: () -> Unit = {},
    onOpenImage: (Attachment) -> Unit = {},
    menu: @Composable () -> Unit = {},
    /** 旁听落点用（不消费事件），菜单据此跟手弹出。 */
    pressListener: Modifier = Modifier,
    /** 用户展开 / 收起这条气泡时调用 —— 原样转达给外层（见 `MessageList` 的 `onFoldToggle`）。 */
    onFoldToggle: () -> Unit = {},
    onStickerActions: ((AlieSticker) -> Unit)? = null,
    onStickerPreview: ((AlieSticker) -> Unit)? = null,
    onOpenImageAt: ((Int) -> Unit)? = null,
    anchorHolder: AnchorBoundsHolder? = null,
) {
    val colors = LocalChatColors.current

    val parsed = rememberStickerMessage(message.content)
    var expanded by remember(message.content) { mutableStateOf(false) }
    val foldedText = remember(message.content) { androidx.compose.runtime.mutableStateListOf<String>() }
    fun toggleExpanded() {
        onFoldToggle()
        expanded = !expanded
    }
    Column(modifier = modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        /*
         * ⚠️ 这里**不能用 `clip`** —— 见设计文档 §31。
         *
         * `clip` 会给气泡挂一层**带裁剪的图形层**。超长消息的气泡能有几十万像素高，
         * 一旦超过平台的图形层上限，这层就废了：内容照画，
         * **命中测试却只认到某个高度为止** —— 表现正是"气泡上半能点、下半点不动"，
         * 长按同样没反应。
         *
         * 实测（1 万行刻度消息，13.6 万 px 深处）：
         * `clip` 在 → 点不动；去掉 `clip` → 立刻点得动；只去水波纹 → 仍点不动。
         * 也就是说：**凶手是裁剪层，水波纹是清白的。**
         *
         * 形状改由 `background(color, shape)` 画 —— 画一个圆角矩形，**不产生图形层**，
         * 视觉与 `clip` 完全一致。按压反馈同理：水波纹要靠 `clip` 才能裁成圆角，
         * 于是换成**按下时铺一层同形状的浅色** —— 形状天然正确，也不需要层。
         */
        val interaction = remember { MutableInteractionSource() }
        val pressed by interaction.collectIsPressedAsState()
        val focused = LocalReadingBodyStyle.current != null
        val fill = if (pressed) lerp(colors.userBubble, colors.onUserBubble, 0.07f) else colors.userBubble
        val hasBody = parsed?.pure != true && message.content.isNotBlank()
        if (message.attachments.isNotEmpty()) {
            MessageAttachments(
                attachments = message.attachments,
                onOpenImage = onOpenImage,
                inUserBubble = true,
                onOpenImageAt = onOpenImageAt,
                onLongClick = onLongClick.takeIf { interactive },
                modifier = Modifier.maxBubbleWidth(0.82f)
                    .highlightRing(RoundedCornerShape(10.dp), LocalHighlightedMessageId.current == message.id)
                    .trackBookmarkAnchor(anchorHolder, pressListener, fallbackToLayout = !hasBody)
                    .combinedClickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        enabled = interactive,
                        onClick = onClick,
                        onLongClick = onLongClick,
                    ),
            )
            if (hasBody || parsed?.trailing?.isNotEmpty() == true) Spacer(Modifier.height(6.dp))
        }
        if (hasBody) Box(
            modifier = Modifier
                .maxBubbleWidth(0.82f)
                // demo `.bub.hl`：从引用卡片跳过来时外面闪一圈
                .highlightRing(UserShape, LocalHighlightedMessageId.current == message.id)
                // demo `.u .bub.sk`：右下角收尖的手绘气泡 + 硬投影 + 灰蓝蜡笔描边
                .then(
                    if (focused) Modifier.background(fill, RoundedCornerShape(14.dp))
                    else Modifier.hardShadow(UserShape)
                        .crayonFill(fill, UserShape)
                        .crayonBorder(UserShape, colors.userBubbleLine, seed = bubbleBorderSeed(message.id)),
                )
                .trackBookmarkAnchor(anchorHolder, pressListener, bodyAnchor = true)
                .combinedClickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = interactive,
                    onClick = { if (!expanded && foldedText.isNotEmpty()) toggleExpanded() else onClick() },
                    onLongClick = onLongClick,
                )
                .padding(horizontal = 16.dp, vertical = 9.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MessageStickerBody(message.content, parsed, message.id, interactive, onStickerActions, onStickerPreview) { text ->
                    if (text.isNotBlank()) UserBubbleText(
                        content = text,
                        lines = anchorHolder?.bodyLines,
                        expanded = expanded,
                        folded = text in foldedText,
                        onOverflow = { overflows ->
                            if (overflows && text !in foldedText) foldedText.add(text)
                            if (!overflows && text in foldedText) foldedText.remove(text)
                        },
                        onToggle = ::toggleExpanded,
                    )
                }
            }
        }
        MessageStickerTrail(
            parsed = parsed,
            seed = message.id,
            user = true,
            interactive = interactive,
            onActions = onStickerActions,
            onPreview = onStickerPreview,
            pressListener = pressListener,
            anchorHolder = anchorHolder,
            fallbackAnchor = !hasBody && message.attachments.isEmpty(),
        )
        menu()
    }
}

@Composable
private fun UserBubbleText(
    content: String,
    lines: MessageBodyLines?,
    expanded: Boolean,
    folded: Boolean,
    onOverflow: (Boolean) -> Unit,
    onToggle: () -> Unit,
) {
    val colors = LocalChatColors.current
    val fadePx = with(LocalDensity.current) { UserBubbleFadeRadius.toPx() }
    val chunks = remember(content) { textChunks(content) }

    Box {
        /*
         * 收起态：正文往**右下角**化开。
         *
         * 正文是按 `maxLines` **硬裁**的，不加这层就能看到一条齐刷刷的断口；
         * 以右下角为圆心做径向渐变，正好把断口那一段"吃掉"，
         * 同时让视线顺着往右读，暗示"还有下文"。
         *
         * ⚠️ **层级是这里唯一要紧的事。** 渐隐必须画在
         * **只包正文的这个 Column** 上 —— 它的下一个兄弟才是右下角那个箭头，
         * 于是箭头天然压在遮罩上方。
         *
         * 早先把它画到外面那层 Column（同时装着正文和箭头）上，就错了：
         * `drawWithContent` 在**所有后代之后**绘制，箭头也被一起盖住。
         * 兄弟先后顺序只在**同一层**里作数，跨层不成立 —— 这正是踩的那一脚。
         */
        Column(
            modifier = Modifier
                /*
                 * 展开 / 缩回的动画。
                 *
                 * 挂在这一层（正文容器）上：外层气泡尺寸跟着它走，
                 * 于是整条气泡平滑地长高 / 收回。
                 *
                 * `animateContentSize` 只是把**量出来的尺寸**做插值并裁剪，
                 * 文字本身不重排 —— 所以 20 万字也是一次"掀开"，
                 * 而不是让眼睛去追一段疯狂滚动的文字。
                 *
                 * ⚠️ **只在可折叠的长消息上挂**：普通消息的高度不需要插值，
                 * 而高度被插值意味着列表在动画期间反复重锚 —— 那是另一种"跳"。
                 */
                .then(
                    if (folded) {
                        Modifier.animateContentSize(
                            animationSpec = tween(
                                durationMillis = FoldAnimMs,
                                easing = MotionEasing,
                            ),
                        )
                    } else {
                        Modifier
                    },
                )
                .then(
                if (folded && !expanded) {
                    val bubbleColor = colors.userBubble
                    Modifier.drawWithCache {
                        val fadeBrush = Brush.radialGradient(
                            colors = listOf(bubbleColor, Color.Transparent),
                            center = Offset(size.width, size.height),
                            radius = fadePx,
                        )
                        onDrawWithContent {
                            drawContent()
                            drawRect(brush = fadeBrush)
                        }
                    }
                } else {
                    Modifier
                },
            ),
        ) {
            if (expanded) {
                /*
                 * 展开态：切成多块。
                 * 外面套一个**无间距**的 Column —— 外层那个
                 * `spacedBy(8.dp)` 是给"附件 ↔ 正文"用的，
                 * 块之间加间距会凭空多出一堆空行。
                 */
                chunks.forEach { chunk ->
                    val part = rememberMessageLinePart(lines)
                    Text(
                        text = chunk,
                        onTextLayout = { part?.update(it.lineCount) },
                        style = LocalReadingBodyStyle.current ?: MaterialTheme.typography.bodyLarge,
                        color = colors.onUserBubble,
                    )
                }
            } else {
                /*
                 * ⚠️ 收起态这个 `Text` **必须始终被组合**。
                 *
                 * 它的 `onTextLayout` 是唯一能判定"是否超行"的
                 * 信号源。先前把它放在 `if (folded)` 里，
                 * 而 `folded` 初始为 false —— 于是这个 Text
                 * 永远不会被组合、`folded` 永远是 false，
                 * 折叠功能**从来没生效过**（一个自锁的死循环）。
                 */
                val part = rememberMessageLinePart(lines)
                Text(
                    text = content,
                    style = LocalReadingBodyStyle.current ?: MaterialTheme.typography.bodyLarge,
                    color = colors.onUserBubble,
                    maxLines = UserBubbleCollapsedLines,
                    overflow = TextOverflow.Clip,
                    onTextLayout = {
                        part?.update(it.lineCount)
                        onOverflow(it.didOverflowHeight)
                    },
                )
            }
        }

        if (folded) {
            /*
             * 右下角折叠按钮：**半透明胶囊**。
             *
             * 用半透明而不是实心底 —— 实心圆贴在气泡角上像一块硬片，太丑；
             * 半透明让下面的气泡与淡出的正文透出来，边缘自然化开。
             *
             * ⚠️ 但它必须有底色（哪怕半透明）：右下角正是渐隐最深的地方，
             * 只剩一根线的话会糊在淡出的文字里，看着像被盖住。
             * 它在渐隐**之后**绘制（是渐隐那一层的下一个兄弟），所以压在遮罩上方。
             */
            Box(modifier = Modifier.align(Alignment.BottomEnd)) {
                IconCircleButton(
                    icon = if (expanded) AppIcons.ChevronUp else AppIcons.ChevronDown,
                    contentDescription = if (expanded) stringResource(R.string.md_collapse) else stringResource(R.string.msg_expand_all),
                    onClick = onToggle,
                    size = UserBubbleFoldButtonSize,
                    width = UserBubbleFoldButtonWidth,
                    shape = PillShape,
                    iconSize = 14.dp,
                    background = colors.card.copy(alpha = 0.72f),
                    tint = colors.processText,
                )
            }
        }
    }
}

/** 用户气泡形状（demo `.u .bub` 的 `22px 20px 8px 22px / 20px 22px 8px 20px`）。 */
private val UserShape = SketchShapes.UserBubble

/** 用户消息收起时显示几行。超过就折叠 —— 参照官方。 */
private val UserBubbleCollapsedLines = 10

/** 折叠时右下角渐隐的半径。要够大才有"化开"的感觉，太小就成了一条硬边。 */
private val UserBubbleFadeRadius = 140.dp

/*
 * 折叠刻度（行数 / 渐隐半径 / 胶囊尺寸）见各自调用点；
 * 折叠**时长**在 `ui/common/Motion.kt` 的 `FoldAnimMs` —— 思考面板用的是同一个。
 */

/** 折叠按钮的高。比操作栏的图标按钮小一档 —— 它是挂在气泡里的，不该抢戏。 */
private val UserBubbleFoldButtonSize = 36.dp

/** 折叠按钮的宽。比高宽出一截 —— 做成**胶囊**，不是圆。 */
private val UserBubbleFoldButtonWidth = 40.dp
