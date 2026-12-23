package com.simplechat.app.ui.history

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.data.Attachment
import com.simplechat.app.data.HistorySearchPhase
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.common.dismissKeyboardOnTouch
import java.time.LocalDate
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.db.ConversationSearchHit
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.FieldThickness
import com.simplechat.app.ui.common.PillShape
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.theme.LocalChatColors
import kotlinx.coroutines.delay

/** demo `.search.sk`：输入框底色 + 手绘圆角 + 蜡笔描边。抽成文件级常量，避免重组重复创建。 */
private val SearchFieldShape = SketchShape(16.dp to 16.dp, 18.dp to 18.dp, 15.dp to 15.dp, 19.dp to 19.dp)

internal enum class HistoryScope(val label: Int) {
    ALL(R.string.history_search_all), CHATS(R.string.hist_tab_chats), IMAGES(R.string.hist_tab_image_chats)
}

/**
 * 全屏搜索页。
 *
 * 从抽屉的搜索框进入 —— 抽屉是「浏览」，搜索是「查找」，
 * 全屏让结果有足够空间，也避免在窄抽屉里挤着看。
 */
@Composable
internal fun ConversationSearchPage(
    hits: List<ConversationSearchHit>,
    scope: HistoryScope,
    onScopeChange: (HistoryScope) -> Unit,
    phase: HistorySearchPhase,
    semanticIds: Set<String>,
    covers: Map<String, Attachment>,
    today: LocalDate,
    searchHint: String,
    currentConversationId: String?,
    query: String,
    onQueryChange: (String) -> Unit,
    onBack: () -> Unit,
    onClick: (ConversationSearchHit) -> Unit,
    onRename: (ConversationEntity) -> Unit,
    onTogglePin: (ConversationEntity) -> Unit,
    onDelete: (ConversationEntity) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalChatColors.current
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val visibleHits = remember(hits, scope) {
        hits.filter { scope == HistoryScope.ALL || (it.conversation.imageChat == true) == (scope == HistoryScope.IMAGES) }
    }
    val labels = HistoryScope.entries.map { stringResource(it.label) }

    // 等抽屉向全屏揭开过半后再请求焦点拉起输入法，避免与 300ms 展开转场首帧争抢渲染预算
    LaunchedEffect(Unit) {
        delay(150L)
        runCatching { focusRequester.requestFocus() }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .paper()
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
    ) {
        Spacer(Modifier.statusBarsPadding())

        // ── 顶栏：返回 + 搜索输入 ─────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable {
                        keyboard?.hide()
                        onBack()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = AppIcons.ChevronLeft,
                    contentDescription = stringResource(R.string.action_back),
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp),
                )
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .background(colors.fieldBackground, SearchFieldShape)
                    .crayonBorder(SearchFieldShape, color = colors.outline, width = 1.2.dp, seed = 9)
                    .padding(horizontal = 14.dp, vertical = FieldThickness),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = AppIcons.Search,
                    contentDescription = null,
                    tint = colors.processText,
                    modifier = Modifier.size(17.dp),
                )
                Box(modifier = Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text(
                            text = searchHint,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.placeholder,
                        )
                    }
                    BasicTextField(
                        value = query,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                        onValueChange = onQueryChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        singleLine = true,
                    )
                }
                if (query.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .clickable { onQueryChange("") },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = AppIcons.Close,
                            contentDescription = stringResource(R.string.action_clear),
                            tint = colors.placeholder,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }

        // ── 结果 ─────────────────────────────────────────
        SegmentedSwitch(
            options = HistoryScope.entries.toList(),
            selected = scope,
            onSelect = onScopeChange,
            label = { labels[it.ordinal] },
            modifier = Modifier.padding(horizontal = 16.dp),
            height = 36.dp,
        )
        if (query.isNotBlank()) {
            val status = when (phase) {
                HistorySearchPhase.LEXICAL -> stringResource(R.string.history_searching)
                HistorySearchPhase.SEMANTIC -> stringResource(R.string.history_semantic_searching, visibleHits.size)
                HistorySearchPhase.COMPLETE -> stringResource(R.string.history_match_count, visibleHits.size)
            }
            Text(status, Modifier.padding(horizontal = 18.dp, vertical = 5.dp),
                style = MaterialTheme.typography.labelMedium, color = colors.processText)
        }
        if (visibleHits.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                if (query.isBlank() || phase == HistorySearchPhase.COMPLETE) Text(
                    text = if (query.isBlank()) {
                        stringResource(R.string.search_prompt)
                    } else {
                        stringResource(R.string.search_no_result)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.placeholder,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .dismissKeyboardOnTouch()
                    .weight(1f),
                contentPadding = PaddingValues(top = 4.dp, bottom = 12.dp),
            ) {
                items(items = visibleHits, key = { it.conversation.id }) { hit ->
                    val conversation = hit.conversation
                    val preview = snippetForDisplay(hit.snippet, query)
                    ConversationRow(
                        conversation = conversation,
                        today = today,
                        current = conversation.id == currentConversationId,
                        selectionMode = false,
                        selected = false,
                        onClick = {
                            keyboard?.hide()
                            onClick(hit)
                        },
                        onEnterSelection = {},
                        onRename = { onRename(conversation) },
                        onTogglePin = { onTogglePin(conversation) },
                        onDelete = { onDelete(conversation) },
                        highlightQuery = query,
                        // 命中正文时补一行片段，能一眼看出"是在哪句话里命中的"
                        snippet = if (conversation.id in semanticIds) {
                            listOfNotNull(stringResource(R.string.history_semantic_match), preview).joinToString(" · ")
                        } else preview,
                        leading = if (conversation.imageChat == true) {
                            { ConversationBadge(true, covers[conversation.id], null, false) }
                        } else null,
                        showMultiSelect = false,
                    )
                }
            }
        }

    }
}
