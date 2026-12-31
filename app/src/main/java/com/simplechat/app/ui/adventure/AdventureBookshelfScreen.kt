package com.simplechat.app.ui.adventure

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.simplechat.app.R
import com.simplechat.app.adventure.AdventureBlueprint
import com.simplechat.app.adventure.AdventureBookProgress
import com.simplechat.app.adventure.AdventureCatalog
import com.simplechat.app.adventure.AdventureStore
import com.simplechat.app.data.AppText
import com.simplechat.app.data.AppTextException
import com.simplechat.app.data.ImportLimits
import com.simplechat.app.data.limitedImport
import com.simplechat.app.db.ConversationEntity
import com.simplechat.app.ui.chat.AdventureController
import com.simplechat.app.ui.chat.AdventureHoney
import com.simplechat.app.ui.chat.AdventureInk
import com.simplechat.app.ui.common.AppIcons
import com.simplechat.app.ui.common.SketchShapes
import com.simplechat.app.ui.common.Space
import com.simplechat.app.ui.common.TopBarCircleButton
import com.simplechat.app.ui.common.crayonBorder
import com.simplechat.app.ui.common.crayonPressable
import com.simplechat.app.ui.common.paper
import com.simplechat.app.ui.common.softLine
import com.simplechat.app.ui.guide.GuideTarget
import com.simplechat.app.ui.guide.PageGuide
import com.simplechat.app.ui.guide.TourChapter
import com.simplechat.app.ui.guide.guideAnchor
import com.simplechat.app.ui.theme.LocalChatColors
import com.simplechat.app.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 奇遇书架全屏界面：
 * - 未读完的故事置顶为快捷继续卡，点一下回到上次位置；
 * - 主次分明的操作条：随机抽一本为主按钮，写一本与导入收成轻量小字；
 * - 木质书柜逐层陈列双列完整竖排书脊与手账小摆件，点书拉出实体绘本封面弹层。
 */
@Composable
internal fun AdventureBookshelfScreen(
    adventure: AdventureController,
    adventureStore: AdventureStore,
    conversations: List<ConversationEntity>,
    companionName: String,
    onOpenAdventurePlay: (conversationId: String) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = LocalChatColors.current
    val dark = LocalIsDarkTheme.current

    val storeState by adventureStore.state.collectAsStateWithLifecycle()
    val allStories = remember(storeState.customStories) {
        AdventureCatalog.builtInStories + storeState.customStories
    }
    val activeConvById = remember(conversations) { conversations.associateBy { it.id } }
    val shelf = remember(storeState.progressByStory, activeConvById, storeState.endingIdByConversation) {
        storeState.progressByStory.mapValues { (_, progress) ->
            progress.forShelf(activeConvById, storeState.endingIdByConversation)
        }
    }

    var selectedBook by remember { mutableStateOf<AdventureBlueprint?>(null) }
    var editorOpen by remember { mutableStateOf(false) }
    var toastMessage by remember { mutableStateOf<AppText?>(null) }
    var exportPayloadJson by remember { mutableStateOf<String?>(null) }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val imported = withContext(Dispatchers.IO) {
                runCatching {
                    val books = context.contentResolver.openInputStream(uri)
                        ?.limitedImport(ImportLimits.STORY)?.bufferedReader()?.use { it.readText() }
                        ?.let(AdventureCatalog::parseImported)
                        .orEmpty()
                    adventureStore.importCustomStories(books).distinctBy { it.id }
                }
            }
            val failure = imported.exceptionOrNull() as? AppTextException
            if (failure != null) {
                toastMessage = failure.text
                return@launch
            }
            val books = imported.getOrDefault(emptyList())
            toastMessage = when (books.size) {
                0 -> AppText(R.string.adventure_import_failed)
                1 -> AppText.of(R.string.adventure_import_success, books.first().title)
                else -> AppText.of(R.string.adventure_import_multi_success, books.size)
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val payload = exportPayloadJson
        exportPayloadJson = null
        if (uri == null || payload == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                writeAdventureExport(payload) { context.contentResolver.openOutputStream(uri) }
            }
            toastMessage = AppText(if (ok) R.string.adventure_export_success else R.string.adventure_export_failed)
        }
    }

    BackHandler(enabled = !adventure.busy && !editorOpen && selectedBook == null) {
        onBack()
    }

    // 找出最近一本正在游玩中的书，置顶展示为快捷续读卡
    val resumeCandidate = remember(allStories, shelf, activeConvById) {
        allStories.mapNotNull { story ->
            val progress = shelf[story.id] ?: return@mapNotNull null
            val activeId = progress.activeConversationId ?: return@mapNotNull null
            val conv = activeConvById[activeId] ?: return@mapNotNull null
            if (conv.adventureState != "active") return@mapNotNull null
            val lastNode = progress.visitsFor(activeId).lastOrNull()?.title?.let(::adventureNodeName)
            Triple(story, conv.updatedAt, lastNode)
        }.maxByOrNull { it.second }
    }

    PageGuide(
        TourChapter.TRAVEL,
        ready = !adventure.isAdventure && !adventure.actionBlocked && !editorOpen &&
            selectedBook == null && exportPayloadJson == null && toastMessage == null,
    )
    val rows = remember(allStories) { allStories.chunked(BooksPerShelf) }
    val ornaments = remember {
        listOf(
            ShelfOrnamentKind.POTTED_PLANT,
            ShelfOrnamentKind.TEACUP,
            ShelfOrnamentKind.SLEEPY_CAT,
            ShelfOrnamentKind.LANTERN,
            ShelfOrnamentKind.HOURGLASS,
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .paper(colors.pageBackground)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = Space.ContentMaxWidth)
                .fillMaxSize(),
        ) {
            // 顶部导航栏
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TopBarCircleButton(
                    icon = AppIcons.ChevronLeft,
                    contentDescription = stringResource(R.string.action_back),
                    onClick = { if (!adventure.busy) onBack() },
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.adventure_shelf_title),
                        style = MaterialTheme.typography.titleLarge.copy(fontSize = 21.sp),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = stringResource(R.string.adventure_shelf_subtitle, companionName),
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.5.sp),
                        color = colors.processText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // 未读完的书置顶快捷续读
            resumeCandidate?.let { (book, _, lastNode) ->
                AdventureResumeCard(
                    book = book,
                    coverFile = adventureStore.coverFile(book.id),
                    lastNode = lastNode,
                    onClick = {
                        if (!adventure.busy) {
                            adventure.resumeStory(shelf[book.id]?.activeConversationId) { convId ->
                                onOpenAdventurePlay(convId)
                            }
                        }
                    },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            // 主次分明的操作条：随机抽一本最显眼，写一本 / 导入收成轻量文字入口
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp).guideAnchor(GuideTarget.TripActions),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.adventure_shelf_random),
                    modifier = Modifier
                        .crayonPressable(
                            shape = SketchShapes.Chip,
                            background = AdventureHoney,
                            borderColor = AdventureInk,
                            borderWidth = 1.6.dp,
                            shadowX = 2.dp,
                            shadowY = 3.dp,
                            onClick = {
                                val pool = allStories.filterNot { it.id == selectedBook?.id }.ifEmpty { allStories }
                                selectedBook = pool.random()
                            },
                        )
                        .padding(horizontal = 18.dp, vertical = 9.dp),
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp),
                    fontWeight = FontWeight.Bold,
                    color = AdventureInk,
                )
                Spacer(Modifier.weight(1f))
                AdventureTextLink(
                    text = stringResource(R.string.adventure_shelf_create),
                    icon = AppIcons.Edit,
                    onClick = { editorOpen = true },
                )
                AdventureTextLink(
                    text = stringResource(R.string.adventure_shelf_import),
                    icon = AppIcons.Download,
                    onClick = {
                        importLauncher.launch(arrayOf("application/json", "text/plain", "text/markdown", "*/*"))
                    },
                )
            }

            toastMessage?.let { msg ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .background(if (dark) Color(0xFF3E3122) else Color(0xFFFFF2D6), SketchShapes.Small)
                        .crayonBorder(SketchShapes.Small, color = colors.softLine, width = 1.dp)
                        .clickable { toastMessage = null }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(msg.resId, *msg.args.toTypedArray()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(AppIcons.Close, null, Modifier.size(14.dp), tint = colors.processText)
                }
            }

            HorizontalDivider(thickness = 1.5.dp, color = colors.softLine)

            // 通栏木质书柜（自带暖色背板与木纹层板）
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(adventureShelfWall(dark)),
                contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
            ) {
                itemsIndexed(rows, key = { idx, list -> "${idx}_${list.firstOrNull()?.id}" }) { rowIndex, shelfBooks ->
                    AdventureShelfTier(
                        books = shelfBooks,
                        firstIndex = rowIndex * BooksPerShelf,
                        ornament = ornaments[rowIndex % ornaments.size],
                        ornamentOnLeft = rowIndex % 2 == 1,
                        progressFor = { id -> shelf[id] ?: AdventureBookProgress(id) },
                        isConversationPlaying = { convId -> activeConvById[convId]?.adventureState == "active" },
                        onBookClick = { selectedBook = it },
                    )
                }
            }
        }

        // 选中书籍后的绘本封面弹层
        selectedBook?.let { book ->
            val progress = shelf[book.id] ?: AdventureBookProgress(book.id)
            val hasPlaying = progress.activeConversationId?.let { activeConvById[it]?.adventureState == "active" } == true
            val status = progress.status(hasPlaying)
            AdventureBookCoverSheet(
                book = book,
                progress = progress,
                status = status,
                adventure = adventure,
                adventureStore = adventureStore,
                companionName = companionName,
                onDismiss = { if (!adventure.busy) selectedBook = null },
                onStartFresh = {
                    adventure.startStory(book) { convId ->
                        selectedBook = null
                        onOpenAdventurePlay(convId)
                    }
                },
                onResumeBookmark = {
                    adventure.resumeStory(progress.activeConversationId) { convId ->
                        selectedBook = null
                        onOpenAdventurePlay(convId)
                    }
                },
                onReview = {
                    adventure.resumeStory(progress.latestConversationId, showEnding = true) { convId ->
                        selectedBook = null
                        onOpenAdventurePlay(convId)
                    }
                },
                onExport = {
                    exportPayloadJson = AdventureCatalog.exportJson(book)
                    exportLauncher.launch("${book.title}.json")
                },
                onDeleteCustom = {
                    adventureStore.deleteCustomStory(book.id)
                    selectedBook = null
                },
            )
        }

        if (editorOpen) {
            AdventureStoryEditorSheet(
                adventure = adventure,
                onSaveStory = { created ->
                    scope.launch {
                        val saved = withContext(Dispatchers.IO) {
                            try {
                                adventureStore.importCustomStories(listOf(created)).singleOrNull()
                            } catch (_: java.io.IOException) {
                                null
                            }
                        }
                        if (saved == null) {
                            toastMessage = AppText(R.string.adventure_import_failed)
                        } else {
                            editorOpen = false
                            selectedBook = saved
                            toastMessage = AppText.of(R.string.adventure_import_success, saved.title)
                        }
                    }
                },
                onExportTemplate = {
                    exportPayloadJson = AdventureCatalog.sampleTemplateJson()
                    exportLauncher.launch("adventure_template.json")
                },
                onDismiss = { editorOpen = false },
            )
        }
    }
}
