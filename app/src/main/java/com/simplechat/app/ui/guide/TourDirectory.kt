package com.simplechat.app.ui.guide

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simplechat.app.R
import com.simplechat.app.medication.LocalMedicationPrivacy
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.CrayonSheet
import com.simplechat.app.ui.common.DashedDivider
import com.simplechat.app.ui.common.SegmentedSwitch
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.rememberAssistantProfile
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.zine.journalPrefs

internal const val TourEditionSeen = "tour.center.seen.2"

@Composable
internal fun TourCenter(onClose: () -> Unit, onPractice: (TourChapter) -> Unit) {
    val context = LocalContext.current
    val firstUpdate = rememberSaveable {
        val prefs = context.journalPrefs()
        prefs.getBoolean("met", false) && !prefs.getBoolean(TourEditionSeen, false)
    }
    LaunchedEffect(Unit) {
        if (firstUpdate) context.journalPrefs().edit().putBoolean(TourEditionSeen, true).apply()
    }
    CrayonSheet(onDismiss = onClose) {
        TourDirectory(Modifier.fillMaxHeight(.86f), onClose, onPractice, firstUpdate)
    }
}

@Composable
internal fun TourDirectory(
    modifier: Modifier,
    onClose: () -> Unit,
    onPractice: ((TourChapter) -> Unit)? = null,
    firstUpdate: Boolean = false,
) {
    val colors = LocalChatColors.current
    val resources = LocalResources.current
    val profile = rememberAssistantProfile()
    val protect = LocalMedicationPrivacy.current
    val focus = LocalFocusManager.current
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(if (firstUpdate) TourFilter.UPDATED else TourFilter.ALL) }
    var preview by rememberSaveable { mutableStateOf<TourChapter?>(null) }
    var position by rememberSaveable { mutableIntStateOf(0) }
    val sections = remember(LocalConfiguration.current, profile.name, protect, query, filter) {
        tourResults(query, filter, protect) { id ->
            if (id == R.string.tour_title_hello) resources.getString(id, profile.name) else resources.getString(id)
        }
    }
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(AppIcons.Chalkboard, null, Modifier.size(24.dp), tint = colors.sayText)
            Text(stringResource(R.string.journal_replay), Modifier.weight(1f).padding(horizontal = 10.dp),
                style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
            IconButton(onClick = onClose) {
                Icon(AppIcons.Close, stringResource(R.string.action_close), tint = colors.sayText)
            }
        }
        DirectorySearch(query, onChange = { query = it })
        SegmentedSwitch(
            options = TourFilter.entries, selected = filter, onSelect = { filter = it },
            label = { resources.getString(it.label) },
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        )
        key(query, filter) {
            LazyColumn(Modifier.weight(1f, fill = false)) {
                if (sections.isEmpty()) item {
                    Text(stringResource(R.string.tour_no_matches), Modifier.padding(vertical = 16.dp),
                        color = colors.processText, style = MaterialTheme.typography.bodyMedium)
                }
                sections.forEach { (section, rows) ->
                    item {
                        Text(stringResource(section.label), Modifier.padding(top = 14.dp, bottom = 3.dp),
                            color = colors.sayText, style = MaterialTheme.typography.titleSmall)
                    }
                    items(rows, key = { "${it.chapter.name}.${it.position}" }) { row ->
                        val practice = onPractice != null && row.chapter in chatTours &&
                            query.isBlank() && filter != TourFilter.GESTURES
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                focus.clearFocus()
                                position = row.position
                                preview = row.chapter
                            }.padding(vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(row.heading, style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface)
                                Text(row.detail, style = MaterialTheme.typography.bodySmall,
                                    color = colors.processText, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            if (practice) {
                                TextButton(onClick = { onPractice(row.chapter) }) {
                                    Text(stringResource(R.string.tour_on_chat), color = colors.sayText)
                                }
                            } else Icon(AppIcons.ChevronRight, null, Modifier.size(18.dp), tint = colors.processText)
                        }
                        DashedDivider()
                    }
                }
            }
        }
    }
    // 预览使用独立位置，不能把原页面标成已读，也不能执行跳转或操作后台页面。
    preview?.let { chapter ->
        fun at(index: Int) = TourPlayback(chapter, replay = true, saved = 0, preview = true).apply { goTo(index) }
        val player = rememberSaveable(chapter, saver = Saver(save = { it: TourPlayback -> it.index }, restore = ::at)) {
            at(position)
        }
        TourWindow(player, host = null) { preview = null }
    }
}

@Composable
private fun DirectorySearch(query: String, onChange: (String) -> Unit) {
    val colors = LocalChatColors.current
    val shape = SketchShapes.Small
    val focus = LocalFocusManager.current
    val hint = stringResource(R.string.tour_search_hint)
    var editing by remember { mutableStateOf(false) }
    val field = remember { FocusRequester() }
    val activate = if (!editing) Modifier.clickable { editing = true } else Modifier
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).background(colors.fieldBackground, shape)
            .crayonBorder(shape).clip(shape).then(activate).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(AppIcons.Search, null, Modifier.size(20.dp), tint = colors.sayText)
        if (!editing) {
            Text(query.ifBlank { hint }, Modifier.weight(1f), color = if (query.isBlank()) colors.placeholder
                else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            return@Row
        }
        LaunchedEffect(field) { field.requestFocus() }
        BasicTextField(
            value = query, onValueChange = onChange, modifier = Modifier.weight(1f).focusRequester(field),
            singleLine = true, textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(colors.sayText),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            decorationBox = { input ->
                Box(Modifier.fillMaxWidth().heightIn(min = 44.dp), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) Text(hint, color = colors.placeholder, style = MaterialTheme.typography.bodyMedium)
                    input()
                }
            },
        )
        if (query.isNotEmpty()) IconButton(onClick = { onChange("") }) {
            Icon(AppIcons.Close, stringResource(R.string.tour_clear_search), tint = colors.processText)
        }
    }
}
