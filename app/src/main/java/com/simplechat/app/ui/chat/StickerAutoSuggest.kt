package com.simplechat.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simplechat.app.R
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.theme.LocalChatColors

/**
 * 输入框表情联想入口。
 *
 * 仅针对用户输入的前 [MAX_TRIGGER_CHARS] 个字符进行本地瞬时匹配，直接复用预构建的
 * [StickerCatalogIndex]（首字符倒排桶 + 分组名/精确词哈希表，击键热路径零正则、低分配），
 * 覆盖全部内置贴纸的中英文情绪同义词与 Emoji、用户自制贴纸的 `label`/`englishLabel`/`sceneHint`
 * 以及自定义分组名，并按匹配质量与最近使用顺序排序。
 */
object StickerAutoSuggest {
    const val MAX_TRIGGER_CHARS: Int = StickerCatalogIndex.DEFAULT_MAX_QUERY_CODE_POINTS
    const val SUGGESTION_VISIBLE_MS: Long = 5_000L
    const val CAPSULES_COLLAPSED_MS: Long = 10_000L
    const val MAX_RESULTS: Int = StickerCatalogIndex.DEFAULT_MAX_SUGGESTIONS

    fun countChars(text: String): Int = text.codePointCount(0, text.length)

    /** 击键热路径入口：直接查询预构建的 [StickerCatalogIndex] 与预计算 [recentRank]，避免每次按键重建索引。 */
    fun suggest(
        query: String,
        index: StickerCatalogIndex,
        recentRank: Map<String, Int> = emptyMap(),
        maxResults: Int = MAX_RESULTS,
    ): List<AlieSticker> = index.suggest(
        rawQuery = query,
        recentRank = recentRank,
        maxResults = maxResults,
        maxQueryCodePoints = MAX_TRIGGER_CHARS,
    )

    /** 兼容任意贴纸列表（含单测临时样本）的便捷入口；命中全局快照时零重建直接复用 [AlieStickers.catalogIndex]。 */
    fun suggest(
        query: String,
        stickers: List<AlieSticker>,
        recentIds: List<String> = emptyList(),
        maxResults: Int = MAX_RESULTS,
    ): List<AlieSticker> {
        if (maxResults <= 0 || stickers.isEmpty() || query.isBlank()) return emptyList()
        if (countChars(query) > MAX_TRIGGER_CHARS) return emptyList()
        val index = if (stickers === AlieStickers.all) {
            AlieStickers.catalogIndex
        } else {
            StickerCatalogIndex.build(stickers)
        }
        return suggest(
            query = query,
            index = index,
            recentRank = StickerCatalogIndex.buildRecentRank(recentIds),
            maxResults = maxResults,
        )
    }
}

/**
 * 输入框表情联想的不可变纯状态机：
 * - 前 15 字内命中联想时展示贴纸条（5 秒自动收回），同时收起三个默认胶囊（10 秒后恢复）；
 * - 草稿超过 15 字即立即收回并锁存 [exceededCharLimit]，本条消息后续不再联想，直至清空、发送或切会话；
 * - 两个独立递增代数 [suggestionGeneration] / [capsuleCollapseGeneration] 保证连续触发时刷新倒计时且忽略过期回调。
 */
data class StickerSuggestState(
    val suggestions: List<AlieSticker> = emptyList(),
    val capsulesCollapsed: Boolean = false,
    val exceededCharLimit: Boolean = false,
    val suggestionGeneration: Int = 0,
    val capsuleCollapseGeneration: Int = 0,
    private val suggestedText: String? = null,
) {
    val showSuggestions: Boolean get() = suggestions.isNotEmpty()

    private fun blockedDraft(text: String): StickerSuggestState? = when {
        text.isBlank() -> onDraftCleared()
        exceededCharLimit -> this
        StickerAutoSuggest.countChars(text) > StickerAutoSuggest.MAX_TRIGGER_CHARS ->
            copy(suggestions = emptyList(), suggestedText = null, exceededCharLimit = true)
        else -> null
    }

    /** 分享、语音和恢复草稿绕过输入框回调。同步时只撤回过期联想、更新长度限制，不主动弹出联想。 */
    fun syncDraft(text: String): StickerSuggestState =
        blockedDraft(text) ?: if (text == suggestedText) this else hideSuggestions()

    fun canPick(sticker: AlieSticker, draft: String, generation: Int): Boolean =
        generation == suggestionGeneration && draft == suggestedText && sticker in suggestions

    /** 热路径重载：直接使用预构建 [StickerCatalogIndex] 和预计算 [recentRank]，击键期无全库扫描。 */
    fun onTextEdited(
        text: String,
        canSuggest: Boolean,
        index: StickerCatalogIndex,
        recentRank: Map<String, Int> = emptyMap(),
    ): StickerSuggestState = applyTextEdit(text, canSuggest) {
        StickerAutoSuggest.suggest(text, index, recentRank)
    }

    fun onTextEdited(
        text: String,
        canSuggest: Boolean,
        allStickers: List<AlieSticker>,
        recentIds: List<String> = emptyList(),
    ): StickerSuggestState = applyTextEdit(text, canSuggest) {
        StickerAutoSuggest.suggest(text, allStickers, recentIds)
    }

    private inline fun applyTextEdit(
        text: String,
        canSuggest: Boolean,
        match: () -> List<AlieSticker>,
    ): StickerSuggestState {
        blockedDraft(text)?.let { return it }
        if (!canSuggest) return hideSuggestions()
        val matches = match()
        if (matches.isEmpty()) return hideSuggestions()
        return copy(
            suggestions = matches,
            suggestedText = text,
            capsulesCollapsed = true,
            suggestionGeneration = suggestionGeneration + 1,
            capsuleCollapseGeneration = capsuleCollapseGeneration + 1,
        )
    }

    fun onSuggestionTimeout(generation: Int): StickerSuggestState =
        if (generation != suggestionGeneration || suggestions.isEmpty()) {
            this
        } else {
            hideSuggestions()
        }

    fun onCapsuleRestoreTimeout(generation: Int): StickerSuggestState =
        if (generation != capsuleCollapseGeneration || !capsulesCollapsed) {
            this
        } else {
            copy(capsulesCollapsed = false)
        }

    fun hideSuggestions(): StickerSuggestState =
        if (suggestions.isEmpty()) this else copy(suggestions = emptyList(), suggestedText = null)

    fun onStickerPicked(): StickerSuggestState = hideSuggestions()

    fun onPanelOpened(): StickerSuggestState = hideSuggestions()

    fun onDraftCleared(): StickerSuggestState =
        if (suggestions.isEmpty() && !exceededCharLimit) {
            this
        } else {
            copy(suggestions = emptyList(), suggestedText = null, exceededCharLimit = false)
        }

    fun onMessageSent(): StickerSuggestState = onDraftCleared()

    fun onConversationChanged(): StickerSuggestState = StickerSuggestState()
}

/**
 * 悬浮在输入胶囊上方的手账风表情联想条：展示推荐贴纸缩略图与短名称，点击即挂载到当前草稿。
 */
@Composable
internal fun StickerSuggestionStrip(
    stickers: List<AlieSticker>,
    onPick: (AlieSticker) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (stickers.isEmpty()) return
    val colors = LocalChatColors.current
    val stripA11y = stringResource(R.string.sticker_suggest_a11y)
    val scroll = rememberScrollState()
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, bottom = 6.dp)
            .background(colors.card, SketchShapes.Small)
            .crayonBorder(SketchShapes.Small, color = colors.softLine, width = 1.dp, seed = 31)
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .semantics { contentDescription = stripA11y },
    ) {
        // 横屏键盘挤占空间时，给下方输入框和发送按钮留出高度。
        val artSize = (maxHeight - 80.dp).coerceIn(28.dp, 46.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .preferHorizontalScroll { scroll.canScrollForward || scroll.canScrollBackward }
                .drawWithContent {
                    drawContent()
                    if (scroll.canScrollForward) {
                        val fade = 14.dp.toPx().coerceAtMost(size.width)
                        drawRect(
                            Brush.horizontalGradient(
                                colors = listOf(Color.Transparent, colors.card),
                                startX = size.width - fade,
                                endX = size.width,
                            ),
                        )
                    }
                }
                .horizontalScroll(scroll),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            stickers.forEachIndexed { index, sticker ->
                val label = stickerArtLabel(sticker)
                val pickA11y = stringResource(R.string.sticker_suggest_pick_a11y, label)
                Column(
                    modifier = Modifier
                        .widthIn(min = 64.dp, max = 84.dp)
                        .crayonPressable(
                            shape = SketchShapes.Small,
                            background = colors.pageBackground,
                            onClick = { onPick(sticker) },
                            shadow = false,
                            borderWidth = 1.dp,
                            borderColor = colors.outline,
                            seed = 41 + index,
                            onClickLabel = pickA11y,
                        )
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    StickerArt(
                        sticker = sticker,
                        modifier = Modifier.size(artSize),
                        sizeHint = artSize,
                    )
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp, lineHeight = 15.sp),
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
