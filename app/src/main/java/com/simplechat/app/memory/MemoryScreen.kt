package com.simplechat.app.memory

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.simplechat.app.App
import com.simplechat.app.R
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.AppTextIOException
import com.simplechat.app.data.userMessage
import com.simplechat.app.net.ModelCatalog
import com.simplechat.app.net.ProviderKind
import com.simplechat.app.net.requestPlainText
import com.simplechat.app.ui.common.AppConfirmDialog
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.AppMenu
import com.simplechat.app.ui.common.AppMenuDivider
import com.simplechat.app.ui.common.AppMenuItem
import com.simplechat.app.ui.common.FieldThickness
import com.simplechat.app.ui.common.IconCircleButton
import com.simplechat.app.ui.common.JournalDialog
import com.simplechat.app.ui.common.JournalDialogAction
import com.simplechat.app.ui.common.SketchShape
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.TopBarCircleButton
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.settings.FieldBox
import com.simplechat.app.ui.settings.RowDivider
import com.simplechat.app.ui.settings.SettingsActionRow
import com.simplechat.app.ui.settings.SettingsCard
import com.simplechat.app.ui.settings.SettingsFootnote
import com.simplechat.app.ui.settings.SettingsSectionLabel
import com.simplechat.app.ui.settings.SettingsSwitchRow
import com.simplechat.app.ui.settings.SettingsTopBar
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.SimpleChatTheme
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

private val ChipShape = SketchShape(11.dp to 11.dp, 13.dp to 13.dp, 10.dp to 10.dp, 12.dp to 12.dp)
private val SearchBoxShape = SketchShape(14.dp to 14.dp, 16.dp to 16.dp, 13.dp to 13.dp, 15.dp to 15.dp)

@Composable
fun MemoryScreen(
    modifier: Modifier = Modifier,
    onOpenSource: (conversationId: String, messageId: String?) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val colors = LocalChatColors.current
    val container = remember { (context.applicationContext as App).container }
    val store = container.memoryStore
    val scope = rememberCoroutineScope()

    var readError by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var readAttempt by remember { mutableIntStateOf(0) }
    val flow = remember(store, readAttempt) {
        store.flow.onEach { ready = true }.catch { readError = true }
    }
    val state by flow.collectAsState(initial = MemoryState())

    var busy by remember { mutableStateOf(false) }
    var consolidating by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var noticePositive by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var original by remember { mutableStateOf<MemoryEntry?>(null) }
    var deleting by remember { mutableStateOf<MemoryEntry?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var consolidationPlan by remember { mutableStateOf<MemoryConsolidation.Plan?>(null) }

    var searchQuery by remember { mutableStateOf("") }
    var filterKey by remember { mutableStateOf("all") }

    val failedText = stringResource(R.string.memory_op_failed)
    val needKeyText = stringResource(R.string.memory_consolidate_need_key)
    val consolidateFailedText = stringResource(R.string.memory_consolidate_failed)
    val consolidateEmptyText = stringResource(R.string.memory_consolidate_empty)
    val consolidateDoneText = stringResource(R.string.memory_consolidate_done)
    val consolidateConflictText = stringResource(R.string.memory_consolidate_conflict)

    fun execute(action: suspend () -> Unit) {
        if (busy || consolidating) return
        busy = true
        notice = null
        noticePositive = false
        scope.launch {
            try {
                action()
                container.semanticIndexer.request()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                notice = if (error is AppTextException || error is AppTextIOException) error.userMessage() else failedText
            } finally {
                busy = false
            }
        }
    }

    fun runConsolidation(currentEntries: List<MemoryEntry>) {
        if (busy || consolidating || !state.enabled || currentEntries.size < 2) return
        consolidating = true
        notice = null
        noticePositive = false
        scope.launch {
            try {
                val stored = container.settingsStore.flow.first()
                val providerKind = runCatching { ProviderKind.valueOf(stored.providerId) }.getOrDefault(ProviderKind.DEEPSEEK)
                if (!stored.hasKey && providerKind != ProviderKind.OPENCODE_GO) {
                    notice = needKeyText
                    return@launch
                }
                val model = ModelCatalog.find(providerKind, stored.modelId)
                val response = container.chatApi.requestPlainText(
                    stored = stored,
                    model = model,
                    openCodeSessionId = container.openCodeSessionId,
                    systemPrompt = MemoryConsolidation.SYSTEM_PROMPT,
                    userPrompt = MemoryConsolidation.buildPrompt(currentEntries),
                    maxTokens = 2000,
                    temperature = 0.1,
                )
                val plan = response?.let { MemoryConsolidation.parseAndPlan(it, currentEntries) }
                if (plan == null) {
                    notice = consolidateFailedText
                } else if (plan.isEmpty) {
                    notice = consolidateEmptyText
                    noticePositive = true
                } else {
                    consolidationPlan = plan
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                notice = consolidateFailedText
            } finally {
                consolidating = false
            }
        }
    }

    val entries = remember(state.entries) {
        state.entries.sortedWith(compareByDescending<MemoryEntry> { it.pinned }.thenByDescending { it.updatedAt })
    }
    LaunchedEffect(entries) {
        if (filterKey == "pinned" && entries.none { it.pinned }) {
            filterKey = "all"
        }
    }
    val filteredEntries = remember(entries, searchQuery, filterKey) {
        val q = searchQuery.trim()
        entries.filter { entry ->
            val matchFilter = when (filterKey) {
                "all" -> true
                "pinned" -> entry.pinned
                else -> entry.category == filterKey
            }
            val matchQuery = q.isEmpty() ||
                entry.topic.contains(q, ignoreCase = true) ||
                entry.content.contains(q, ignoreCase = true)
            matchFilter && matchQuery
        }
    }
    val full = entries.size >= MemoryRules.MAX_ENTRIES
    val writable = ready && !readError && !busy && !consolidating

    fun edit(entry: MemoryEntry?) {
        original = entry
        notice = null
        noticePositive = false
        editing = true
    }

    MemoryJournalFrame(
        modifier = modifier,
        canAdd = writable && !full,
        onAdd = { edit(null) },
        canClear = writable && (entries.isNotEmpty() || state.undoOperations.isNotEmpty()),
        onClear = {
            notice = null
            confirmClear = true
        },
    ) {
        MemoryPreference(state.enabled, writable) { enabled -> execute { store.setEnabled(enabled) } }
        if (readError) {
            MemoryErrorCard(
                message = stringResource(R.string.memory_read_error),
                action = stringResource(R.string.action_retry),
                onAction = {
                    ready = false
                    readError = false
                    readAttempt++
                },
            )
        }
        if (consolidating) {
            SettingsFootnote(stringResource(R.string.memory_consolidate_running), color = MaterialTheme.colorScheme.primary)
        }
        if (!editing) notice?.let {
            SettingsFootnote(it, color = if (noticePositive) MaterialTheme.colorScheme.primary else colors.dangerText)
        }
        if (!readError && state.lastError.isNotBlank()) {
            SettingsSectionLabel(stringResource(R.string.memory_last_error))
            MemoryErrorCard(
                message = stringResource(MemoryErrors.resource(state.lastError)),
                action = stringResource(R.string.memory_clear_error),
                enabled = writable,
                onAction = { execute { store.recordError("") } },
            )
        }
        if (entries.isNotEmpty()) {
            MemoryFilterBar(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                selectedFilter = filterKey,
                onSelectFilter = { filterKey = it },
                hasPinned = entries.any { it.pinned },
            )
        }
        if (ready || entries.isNotEmpty()) {
            MemoryList(
                totalCount = entries.size,
                entries = filteredEntries,
                filtering = searchQuery.isNotBlank() || filterKey != "all",
                enabled = writable,
                canConsolidate = writable && state.enabled && entries.size >= 2,
                onConsolidate = { runConsolidation(state.entries) },
                onEdit = ::edit,
                onTogglePin = { entry -> execute { store.setPinned(entry.id, !entry.pinned) } },
                onOpenSource = onOpenSource,
                onDelete = { entry ->
                    notice = null
                    deleting = entry
                },
            )
        }
        if (full) {
            SettingsFootnote(stringResource(R.string.memory_full, MemoryRules.MAX_ENTRIES), color = colors.warningText)
        }
    }

    // ── 弹窗 ──

    if (editing) {
        MemoryEditorDialog(
            original = original,
            entries = entries,
            busy = busy,
            error = notice,
            onDismiss = {
                editing = false
                notice = null
            },
            onSave = { content, topic, category ->
                val previous = original
                execute {
                    store.upsert(
                        previous?.copy(
                            content = content,
                            topic = topic,
                            category = category,
                            updatedAt = System.currentTimeMillis(),
                        ) ?: MemoryEntry(
                            content = content,
                            topic = topic,
                            category = category,
                        ),
                    )
                    editing = false
                }
            },
        )
    }

    consolidationPlan?.let { plan ->
        MemoryConsolidationDialog(
            plan = plan,
            originalCount = entries.size,
            busy = busy,
            onDismiss = { consolidationPlan = null },
            onApply = {
                consolidationPlan = null
                execute {
                    val applied = store.applyConsolidation(plan)
                    notice = if (applied) consolidateDoneText else consolidateConflictText
                    noticePositive = applied
                }
            },
        )
    }

    deleting?.let { entry ->
        AppConfirmDialog(
            title = stringResource(R.string.memory_delete_title),
            message = stringResource(R.string.memory_delete_body),
            confirmText = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { deleting = null },
            onConfirm = {
                deleting = null
                execute { store.delete(entry.id) }
            },
        )
    }

    if (confirmClear) {
        AppConfirmDialog(
            title = stringResource(R.string.memory_clear_title),
            message = stringResource(R.string.memory_clear_body),
            confirmText = stringResource(R.string.memory_clear_confirm),
            destructive = true,
            onDismiss = { confirmClear = false },
            onConfirm = {
                confirmClear = false
                execute { store.clear() }
            },
        )
    }
}

@Composable
private fun MemoryFilterBar(
    query: String,
    onQueryChange: (String) -> Unit,
    selectedFilter: String,
    onSelectFilter: (String) -> Unit,
    hasPinned: Boolean,
) {
    val colors = LocalChatColors.current
    var filterMenuOpen by remember { mutableStateOf(false) }
    val filters = buildList {
        add("all" to stringResource(R.string.memory_category_all))
        if (hasPinned || selectedFilter == "pinned") add("pinned" to stringResource(R.string.memory_category_pinned))
        add("preference" to stringResource(R.string.memory_category_preference))
        add("profile" to stringResource(R.string.memory_category_profile))
        add("goal" to stringResource(R.string.memory_category_goal))
        add("agreement" to stringResource(R.string.memory_category_agreement))
    }
    val selectedLabel = filters.firstOrNull { it.first == selectedFilter }?.second
        ?: stringResource(R.string.memory_category_all)
    val filteringCategory = selectedFilter != "all"

    Spacer(Modifier.size(10.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp)
            .background(colors.fieldBackground, SearchBoxShape)
            .crayonBorder(SearchBoxShape, seed = 23)
            .padding(start = 12.dp, end = 6.dp, top = FieldThickness - 5.dp, bottom = FieldThickness - 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(AppIcons.Search, contentDescription = null, tint = colors.placeholder, modifier = Modifier.size(16.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) {
                Text(
                    text = stringResource(R.string.memory_search_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.placeholder,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                singleLine = true,
            )
        }
        if (query.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable { onQueryChange("") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(AppIcons.Close, contentDescription = stringResource(R.string.action_clear), tint = colors.placeholder, modifier = Modifier.size(14.dp))
            }
        }
        Box(
            modifier = Modifier
                .width(1.dp)
                .height(16.dp)
                .background(colors.outline.copy(alpha = 0.6f)),
        )
        Box {
            Row(
                modifier = Modifier
                    .clip(ChipShape)
                    .background(if (filteringCategory) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent)
                    .clickable(role = Role.DropdownList) { filterMenuOpen = true }
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = selectedLabel,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = if (filteringCategory) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                    color = if (filteringCategory) MaterialTheme.colorScheme.primary else colors.processText,
                    maxLines = 1,
                    softWrap = false,
                )
                Icon(
                    imageVector = AppIcons.ChevronDown,
                    contentDescription = stringResource(R.string.memory_category_filter),
                    tint = if (filteringCategory) MaterialTheme.colorScheme.primary else colors.placeholder,
                    modifier = Modifier.size(14.dp),
                )
            }
            AppMenu(
                expanded = filterMenuOpen,
                onDismissRequest = { filterMenuOpen = false },
                alignEnd = true,
            ) {
                filters.forEach { (key, label) ->
                    AppMenuItem(
                        label = label,
                        selected = selectedFilter == key,
                    ) {
                        filterMenuOpen = false
                        onSelectFilter(key)
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoryJournalFrame(
    modifier: Modifier,
    canAdd: Boolean,
    onAdd: () -> Unit,
    canClear: Boolean,
    onClear: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Column(
        modifier = modifier.fillMaxSize().paper().navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SettingsTopBar(
            title = stringResource(R.string.settings_memory),
            action = {
                Box {
                    TopBarCircleButton(
                        icon = AppIcons.Add,
                        contentDescription = stringResource(R.string.memory_actions),
                        onClick = {
                            if (canClear) {
                                menuOpen = true
                            } else if (canAdd) {
                                onAdd()
                            }
                        },
                        enabled = canAdd || canClear,
                    )
                    AppMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        if (canAdd) {
                            AppMenuItem(
                                label = stringResource(R.string.memory_add),
                                icon = AppIcons.Add,
                            ) {
                                menuOpen = false
                                onAdd()
                            }
                        }
                        if (canClear) {
                            if (canAdd) AppMenuDivider()
                            AppMenuItem(
                                label = stringResource(R.string.memory_clear_all),
                                icon = AppIcons.Trash,
                                destructive = true,
                            ) {
                                menuOpen = false
                                onClear()
                            }
                        }
                    }
                }
            },
        )
        Column(
            modifier = Modifier.weight(1f).widthIn(max = Space.ContentMaxWidth).fillMaxWidth()
                .verticalScroll(rememberScrollState()).padding(start = 19.dp, end = 19.dp, bottom = 20.dp),
            content = content,
        )
    }
}

@Composable
private fun MemoryPreference(checked: Boolean, enabled: Boolean, onCheckedChange: (Boolean) -> Unit) {
    SettingsSectionLabel(stringResource(R.string.memory_group_auto))
    SettingsCard {
        SettingsSwitchRow(
            icon = AppIcons.TabMemory,
            label = stringResource(R.string.memory_auto),
            hint = stringResource(R.string.memory_auto_hint),
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
        )
    }
    SettingsFootnote(stringResource(R.string.memory_intro))
}

@Composable
private fun MemoryErrorCard(message: String, action: String, enabled: Boolean = true, onAction: () -> Unit) {
    val colors = LocalChatColors.current
    SettingsCard {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(AppIcons.Info, contentDescription = null, tint = colors.dangerText, modifier = Modifier.size(20.dp))
            Text(message, color = colors.dangerText, style = MaterialTheme.typography.bodyMedium)
        }
        RowDivider(inset = 16.dp)
        SettingsActionRow(action, hint = null, onClick = onAction, enabled = enabled)
    }
}

@Composable
private fun MemoryList(
    totalCount: Int,
    entries: List<MemoryEntry>,
    filtering: Boolean,
    enabled: Boolean,
    canConsolidate: Boolean,
    onConsolidate: () -> Unit,
    onEdit: (MemoryEntry) -> Unit,
    onTogglePin: (MemoryEntry) -> Unit,
    onOpenSource: (conversationId: String, messageId: String?) -> Unit,
    onDelete: (MemoryEntry) -> Unit,
) {
    val colors = LocalChatColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(Modifier.weight(1f)) {
            SettingsSectionLabel(stringResource(R.string.memory_saved_count, totalCount, MemoryRules.MAX_ENTRIES))
        }
        if (totalCount >= 2) {
            Row(
                modifier = Modifier
                    .padding(top = 12.dp)
                    .crayonPressable(
                        shape = ChipShape,
                        background = colors.card,
                        onClick = onConsolidate,
                        enabled = canConsolidate,
                        shadow = false,
                        borderWidth = 1.1.dp,
                        borderColor = colors.crayonLine.copy(alpha = 0.5f),
                        seed = 59,
                    )
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = AppIcons.Sparkles,
                    contentDescription = null,
                    tint = if (canConsolidate) MaterialTheme.colorScheme.primary else colors.placeholder,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = stringResource(R.string.memory_consolidate),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                    color = if (canConsolidate) MaterialTheme.colorScheme.onSurface else colors.placeholder,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
    SettingsCard {
        if (entries.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 25.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    AppIcons.TabMemory, contentDescription = null, modifier = Modifier.size(36.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(if (filtering) R.string.memory_search_empty else R.string.memory_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            entries.forEachIndexed { index, entry ->
                if (index > 0) RowDivider(inset = 16.dp)
                MemoryRow(
                    entry = entry,
                    enabled = enabled,
                    onEdit = { onEdit(entry) },
                    onTogglePin = { onTogglePin(entry) },
                    onOpenSource = {
                        if (entry.sourceConversationId.isNotBlank()) {
                            onOpenSource(entry.sourceConversationId, entry.sourceMessageId.takeIf { it.isNotBlank() })
                        }
                    },
                    onDelete = { onDelete(entry) },
                )
            }
        }
    }
}

@Composable
private fun categoryLabel(category: String): String = when (category) {
    "preference" -> stringResource(R.string.memory_category_preference)
    "profile" -> stringResource(R.string.memory_category_profile)
    "goal" -> stringResource(R.string.memory_category_goal)
    "agreement" -> stringResource(R.string.memory_category_agreement)
    else -> ""
}

/** 一条记忆：话题/分类标签 + 正文（最多三行）+ 更新时间/来源跳转；整行点开编辑，右侧置顶与删除。 */
@Composable
private fun MemoryRow(
    entry: MemoryEntry,
    enabled: Boolean,
    onEdit: () -> Unit,
    onTogglePin: () -> Unit,
    onOpenSource: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = LocalChatColors.current
    val updated = remember(entry.updatedAt) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(entry.updatedAt))
    }
    val catLabel = categoryLabel(entry.category)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onEdit)
            .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (entry.topic.isNotBlank() || catLabel.isNotBlank() || entry.pinned) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (entry.pinned) {
                        Icon(
                            imageVector = AppIcons.Pin,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                    if (entry.topic.isNotBlank()) {
                        Text(
                            text = entry.topic,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    if (catLabel.isNotBlank()) {
                        Text(
                            text = catLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f), ChipShape)
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                }
            }
            Text(
                text = entry.content,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.memory_updated_at, updated),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                )
                if (entry.sourceConversationId.isNotBlank()) {
                    Row(
                        modifier = Modifier
                            .clip(ChipShape)
                            .clickable(enabled = enabled, onClick = onOpenSource)
                            .padding(horizontal = 2.dp, vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.memory_open_source),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Icon(
                            imageVector = AppIcons.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }
            }
        }
        IconCircleButton(
            icon = if (entry.pinned) AppIcons.Pin else AppIcons.PinOff,
            contentDescription = stringResource(if (entry.pinned) R.string.memory_unpin_action else R.string.memory_pin_action),
            onClick = onTogglePin,
            modifier = Modifier.minimumInteractiveComponentSize(),
            size = 32.dp,
            iconSize = 15.dp,
            enabled = enabled,
            tint = when {
                !enabled -> colors.placeholder
                entry.pinned -> MaterialTheme.colorScheme.primary
                else -> colors.processText
            },
        )
        IconCircleButton(
            icon = AppIcons.Trash,
            contentDescription = stringResource(R.string.memory_delete_action),
            onClick = onDelete,
            modifier = Modifier.minimumInteractiveComponentSize(),
            size = 32.dp,
            iconSize = 15.dp,
            enabled = enabled,
            tint = if (enabled) colors.processText else colors.placeholder,
        )
    }
}

/**
 * 新增 / 编辑一条记忆（含话题、分类、正文）。
 *
 * 置顶由列表外侧操作；底部不放取消 / 保存按钮，点击窗外或返回时若有改动再弹小窗询问是否保存。
 */
@Composable
private fun MemoryEditorDialog(
    original: MemoryEntry?,
    entries: List<MemoryEntry>,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSave: (content: String, topic: String, category: String) -> Unit,
) {
    val colors = LocalChatColors.current
    val initialContent = original?.content.orEmpty()
    var field by remember { mutableStateOf(TextFieldValue(initialContent, TextRange(initialContent.length))) }
    var topic by remember { mutableStateOf(original?.topic.orEmpty()) }
    var category by remember { mutableStateOf(original?.category.orEmpty()) }
    var confirmExit by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(original == null) {
        if (original == null) runCatching { focus.requestFocus() }
    }

    val text = field.text
    val trimmed = text.trim()
    val trimmedTopic = topic.trim()
    val duplicate = trimmed.isNotEmpty() && entries.any {
        it.id != original?.id && MemoryRules.key(it.content) == MemoryRules.key(trimmed)
    }
    val changed = if (original == null) {
        trimmed.isNotEmpty() || trimmedTopic.isNotEmpty() || category.isNotEmpty()
    } else {
        trimmed != original.content || trimmedTopic != original.topic || category != original.category
    }
    val canSave = !busy && trimmed.isNotEmpty() && !duplicate && changed

    fun requestClose() {
        if (busy) return
        if (!changed) {
            onDismiss()
        } else {
            confirmExit = true
        }
    }

    JournalDialog(
        onDismissRequest = ::requestClose,
        properties = DialogProperties(decorFitsSystemWindows = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = stringResource(if (original == null) R.string.memory_add else R.string.memory_edit),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.size(12.dp))

            Text(
                text = stringResource(R.string.memory_topic_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.size(4.dp))
            FieldBox {
                BasicTextField(
                    value = topic,
                    onValueChange = { next -> topic = next.take(MemoryRules.MAX_TOPIC_LENGTH) },
                    enabled = !busy,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { inner ->
                        Box {
                            if (topic.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.memory_topic_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            inner()
                        }
                    },
                )
            }

            Spacer(Modifier.size(10.dp))

            Text(
                text = stringResource(R.string.memory_category_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.size(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf("preference", "profile", "goal", "agreement").forEachIndexed { idx, cat ->
                    val selected = category == cat
                    Box(
                        modifier = Modifier
                            .crayonPressable(
                                shape = ChipShape,
                                background = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else colors.fieldBackground,
                                onClick = { category = if (selected) "" else cat },
                                shadow = false,
                                borderWidth = if (selected) 1.4.dp else 1.dp,
                                borderColor = if (selected) MaterialTheme.colorScheme.primary else colors.crayonLine.copy(alpha = 0.4f),
                                seed = 41 + idx,
                            )
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = categoryLabel(cat),
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            ),
                            color = if (selected) MaterialTheme.colorScheme.primary else colors.processText,
                        )
                    }
                }
            }

            Spacer(Modifier.size(10.dp))

            FieldBox {
                BasicTextField(
                    value = field,
                    onValueChange = { next ->
                        field = if (next.text.length <= MemoryRules.MAX_LENGTH) {
                            next
                        } else {
                            val cut = next.text.take(MemoryRules.MAX_LENGTH)
                            TextFieldValue(cut, TextRange(cut.length))
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 96.dp, max = 200.dp)
                        .focusRequester(focus),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { inner ->
                        Box {
                            if (text.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.memory_field_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            inner()
                        }
                    },
                )
            }

            Spacer(Modifier.size(6.dp))

            Text(
                text = if (duplicate) {
                    stringResource(R.string.memory_duplicate)
                } else {
                    stringResource(R.string.memory_char_count, text.length, MemoryRules.MAX_LENGTH)
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (duplicate) colors.dangerText else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                modifier = Modifier.fillMaxWidth(),
            )

            if (error != null) {
                Spacer(Modifier.size(6.dp))
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.dangerText,
                )
            }
        }
    }

    if (confirmExit) {
        JournalDialog(
            onDismissRequest = { if (!busy) confirmExit = false },
            properties = DialogProperties(decorFitsSystemWindows = false),
        ) {
            Text(
                text = stringResource(
                    when {
                        !canSave -> R.string.memory_cannot_save_title
                        original == null -> R.string.memory_save_new_title
                        else -> R.string.memory_save_edit_title
                    },
                ),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (!canSave) {
                Text(
                    text = stringResource(if (duplicate) R.string.memory_duplicate else R.string.memory_content_empty_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                JournalDialogAction(
                    text = stringResource(R.string.memory_discard),
                    enabled = !busy,
                    onClick = {
                        confirmExit = false
                        onDismiss()
                    },
                )
                if (canSave) {
                    JournalDialogAction(
                        text = stringResource(R.string.action_save),
                        primary = true,
                        enabled = !busy,
                        onClick = {
                            confirmExit = false
                            onSave(trimmed, trimmedTopic, category)
                        },
                    )
                } else {
                    JournalDialogAction(
                        text = stringResource(R.string.memory_continue_edit),
                        primary = true,
                        enabled = !busy,
                        onClick = { confirmExit = false },
                    )
                }
            }
        }
    }
}

@Composable
private fun MemoryConsolidationDialog(
    plan: MemoryConsolidation.Plan,
    originalCount: Int,
    busy: Boolean,
    onDismiss: () -> Unit,
    onApply: () -> Unit,
) {
    val colors = LocalChatColors.current
    JournalDialog(onDismissRequest = { if (!busy) onDismiss() }) {
        Text(
            text = stringResource(R.string.memory_consolidate_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.size(6.dp))
        Text(
            text = stringResource(R.string.memory_consolidate_summary, plan.resultingEntries.size, originalCount),
            style = MaterialTheme.typography.bodySmall,
            color = colors.processText,
        )
        Spacer(Modifier.size(10.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 340.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            plan.changes.forEach { change ->
                val badge = when (change.kind) {
                    MemoryConsolidation.Kind.MERGE -> stringResource(R.string.memory_consolidate_merge)
                    MemoryConsolidation.Kind.REFINE -> stringResource(R.string.memory_consolidate_refine)
                    MemoryConsolidation.Kind.DROP -> stringResource(R.string.memory_consolidate_drop)
                }
                val accent = if (change.kind == MemoryConsolidation.Kind.DROP) colors.dangerText else MaterialTheme.colorScheme.primary
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.fieldBackground, ChipShape)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = accent,
                            modifier = Modifier
                                .background(accent.copy(alpha = 0.14f), ChipShape)
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                        Text(
                            text = change.topic,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    change.beforeSummaries.forEach { prev ->
                        Text(
                            text = "- $prev",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.processText,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (change.afterContent.isNotBlank()) {
                        Text(
                            text = "→ ${change.afterContent}",
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    if (change.reason.isNotBlank()) {
                        Text(
                            text = change.reason,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.size(14.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            JournalDialogAction(stringResource(R.string.action_cancel), onDismiss, enabled = !busy)
            JournalDialogAction(
                stringResource(R.string.memory_consolidate_apply),
                onApply,
                primary = true,
                enabled = !busy,
            )
        }
    }
}

@Preview(name = "Memory · day", locale = "zh", widthDp = 386, heightDp = 720)
@Preview(name = "Memory · night", locale = "zh", widthDp = 386, heightDp = 720, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun MemoryJournalPreview() {
    SimpleChatTheme {
        val entries = remember {
            listOf(MemoryEntry(topic = "写作习惯", category = "preference", pinned = true, content = "整理读书笔记时，按摘录、想法和下一步分三段。"))
        }
        MemoryJournalFrame(Modifier, true, {}, true, {}) {
            MemoryPreference(checked = true, enabled = true, onCheckedChange = {})
            MemoryList(1, entries, false, enabled = true, canConsolidate = false, onConsolidate = {}, onEdit = {}, onTogglePin = {}, onOpenSource = { _, _ -> }, onDelete = {})
        }
    }
}
