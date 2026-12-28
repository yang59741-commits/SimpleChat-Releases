package com.simplechat.app.ui.chat

import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.platform.app.InstrumentationRegistry
import com.simplechat.app.BuildConfig
import com.simplechat.app.adventure.AdventureCatalog
import com.simplechat.app.adventure.AdventureStore
import com.simplechat.app.adventure.YiHuiStory
import com.simplechat.app.data.BranchLabelStore
import com.simplechat.app.data.ChatRepository
import com.simplechat.app.data.SettingsStore
import com.simplechat.app.data.StoredSettings
import com.simplechat.app.db.AppDatabase
import com.simplechat.app.media.ImageGenerationController
import com.simplechat.app.media.ImageHistoryStore
import com.simplechat.app.media.MediaApi
import com.simplechat.app.media.MediaConfig
import com.simplechat.app.media.MediaConfigStore
import com.simplechat.app.medication.MedicationStore
import com.simplechat.app.memory.ADVENTURE_MEMORY_TAG
import com.simplechat.app.memory.MemoryEngine
import com.simplechat.app.memory.MemoryStore
import com.simplechat.app.net.ChatApi
import com.simplechat.app.net.SseClient
import com.simplechat.app.net.anthropic.AnthropicApi
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class AdventureFlowTest {
    @Test
    fun naturalEndingOpensReturnAndSavesOneFictionalMemory() = runBlocking {
        assumeTrue(BuildConfig.DEBUG && Build.HARDWARE in setOf("goldfish", "ranchu"))
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val name = "adventure-flow-${UUID.randomUUID()}"
        val root = File(app.cacheDir, name).apply { check(mkdirs()) }
        val prefs = ConcurrentHashMap.newKeySet<String>()
        val sandbox = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir() = root
            override fun getCacheDir() = root
            override fun getSharedPreferences(key: String, mode: Int) =
                app.getSharedPreferences("$name-$key".also(prefs::add), mode)
        }
        val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val db = AppDatabase.build(app, name)
        val labels = BranchLabelStore(sandbox)
        val adventures = AdventureStore(sandbox)
        val repo = ChatRepository(db, sandbox, branchLabelStore = labels, adventureStore = adventures)
        try {
            val settings = SettingsStore(sandbox, PreferenceDataStoreFactory.create(scope = io) {
                File(root, "fixture.preferences_pb")
            })
            val memory = MemoryStore(sandbox.getSharedPreferences("memory", 0), { it }, { it })
            memory.setEnabled(true)
            val opening = "冰淇淋要化了，云桥那头是不是传来了汽笛声？"
            val choice = "牵着我的手，我们从云桥折回去吧。"
            val ending = "我握紧你的手，跟你走回了便利店。"
            val home = "刚才你伸手的时候，我忽然就不怕了。"
            val summary = "在虚构的云桥故事里，我们牵手走回了便利店。"
            val replies = listOf(
                opening, "$ending\n【奇遇结束】", """{"message":"$home","memory":"$summary","quote":"$choice"}""",
                opening, "冰淇淋还没吃完呢。",
                "[小云翻开《回忆》。]\n“要不要跟我一起读？”",
                "旁白：我们在山顶的寺庙前牵着手。\n[荟望着伊。]\n[NODE:entered]",
                "伊，许个愿吧。\n【伊选：我想再认识你。】\n[NODE:wish]",
                "请问，我们见过吗？\n【伊选：我是伊。】\n[NODE:ending_hidden]",
                "旁白：我们在咖啡厅窗边坐下。\n【伊选：我想说说从前。】\n【伊选：我想听现在。】\n[NODE:explore]",
                "“我想听你说。”\n[NODE:branch_b]",
            )
            val requests = CopyOnWriteArrayList<String>()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                check(request.url.host == "adventure.invalid")
                requests.add(Buffer().apply { checkNotNull(request.body).writeTo(this) }.readUtf8())
                val content = JsonPrimitive(replies[requests.lastIndex])
                val data = """{"choices":[{"index":0,"delta":{"content":$content},"finish_reason":"stop"}]}"""
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("data: $data\n\ndata: [DONE]\n\n".toResponseBody("text/event-stream".toMediaType()))
                    .build()
            }.build()
            val json = ChatApi.defaultJson()
            val api = ChatApi(client, SseClient(client, json), AnthropicApi(client, json), json)
            val images = ImageGenerationController(
                ImageHistoryStore(root), io, { MediaConfig() }, { it },
                generate = { _, _, _ -> error("Unexpected image generation") },
            )
            val fixture = StoredSettings(
                providerId = "CUSTOM", baseUrl = "https://adventure.invalid/v1", apiStyleId = "OPENAI",
                apiKey = "fixture", modelId = "fixture", assistantName = "小云", conversationSummaries = false,
            )
            val original = repo.createConversation(
                ConversationMode.CREATIVE, fixture.providerId, fixture.modelId, title = "日常",
            )
            labels.enableImmersiveRoleplay(original, System.currentTimeMillis())
            withContext(Dispatchers.Main) {
                val chat = ChatSession(
                    main, api, settings, repo, "fixture", MediaConfigStore(sandbox, settings),
                    MemoryEngine(memory), images, MedicationStore(sandbox), MediaApi(client.newBuilder()),
                    backgroundTasks = null, branchLabelStore = labels, mcpStore = null, mcpClient = null,
                    tokenLedgerStore = null, visualVaultStore = null, weatherNoteProvider = null,
                    memoryStore = memory, speechCondenser = null, stickyNoteStore = null,
                    stickerLoader = null, characterLoader = null, adventureStore = adventures,
                )
                val trip = chat.adventure
                suspend fun awaitReady(condition: () -> Boolean) = withTimeout(15_000) {
                    while (trip.busy || chat.conversations.switching || chat.isStreaming ||
                        chat.generation.submitting || !condition()
                    ) {
                        check(trip.error == null && chat.failedReply == null) { trip.error ?: chat.banner.orEmpty() }
                        delay(16)
                    }
                }
                chat.conversations.openConversation(original)
                awaitReady { chat.currentConversationId == original && chat.configuration.immersiveRoleplay }
                // 只在当前会话内注入合成连接，不把任何连接写入设置或密钥库。
                ChatSettingsController::class.java.getDeclaredMethod("applyStored", StoredSettings::class.java)
                    .apply { isAccessible = true }.invoke(chat.configuration, fixture)
                val book = AdventureCatalog.legacyCloudStory()
                trip.startStory(book)
                awaitReady { trip.playing }
                val story = checkNotNull(chat.currentConversationId)
                assertTrue(story != original)
                assertEquals(story, adventures.progressFor(book.id).activeConversationId)
                assertEquals(MessageRole.ASSISTANT, chat.messages.single().role)
                assertEquals(opening, chat.messages.single().content)
                assertTrue(requests.single().contains("小云"))

                chat.generation.send(choice)
                awaitReady { trip.endingPageOpen && trip.ended && !trip.actionBlocked }
                assertNull(adventures.progressFor(book.id).activeConversationId)
                assertEquals(1, trip.turnCount)
                assertTrue(requests[1].contains(opening) && requests[1].contains(choice))
                assertTrue(chat.messages.last().content.contains(ending))
                val lastId = chat.messages.last().id
                assertTrue(memory.read().entries.isEmpty())
                assertTrue(trip.memoryAvailable)

                trip.returnToDaily(remember = true)
                awaitReady { trip.home }
                assertTrue(chat.currentConversationId !in setOf(original, story, null))
                assertFalse(trip.isAdventure)
                assertFalse(trip.fictional)
                assertEquals(MessageRole.ASSISTANT, chat.messages.single().role)
                assertEquals(home, chat.messages.single().content)
                assertEquals(3, requests.size)
                assertTrue(requests.last().contains(choice) && requests.last().contains(ending))
                assertEquals("returned", repo.findConversation(story)?.adventureState)
                val saved = memory.read().entries.single()
                assertEquals(ADVENTURE_MEMORY_TAG + summary, saved.content)
                assertEquals(story, saved.sourceConversationId)
                assertEquals(lastId, saved.sourceMessageId)

                // 从原对话再出发，提前结束后可以先留在回顾页，稍后再选择不写入记忆。
                chat.conversations.openConversation(original)
                awaitReady { chat.currentConversationId == original && chat.configuration.immersiveRoleplay }
                trip.startStory(book)
                awaitReady { trip.playing }
                val second = checkNotNull(chat.currentConversationId)
                trip.finish()
                awaitReady { trip.endingPageOpen && trip.readOnly && !trip.returned }
                trip.dismissEndingPage()
                assertFalse(trip.endingPageOpen)
                trip.openEndingPage()
                assertTrue(trip.endingPageOpen)
                trip.returnToDaily(remember = false)
                awaitReady { trip.home }
                assertEquals("冰淇淋还没吃完呢。", chat.messages.single().content)
                assertEquals("returned", repo.findConversation(second)?.adventureState)
                assertEquals(listOf(saved), memory.read().entries)
                assertEquals(5, requests.size)
                assertFalse(requests.last().contains(choice))

                // 开场由模拟模型演出。许愿、咖啡厅选择与回应一起入库，重复点击和过时锚点无效。
                trip.startStory(AdventureCatalog.builtInStories.single())
                awaitReady { trip.playing }
                val reading = checkNotNull(chat.currentConversationId)
                assertTrue(requests.last().contains("小云正在读《回忆》"))
                assertEquals(replies[5], chat.messages.single().content)
                assertNull(trip.currentChoice())
                suspend fun speak(text: String, count: Int) {
                    chat.generation.sendAdventure(text, {}, { error("send failed: $text") })
                    awaitReady { !trip.actionBlocked && trip.turnCount == count }
                }
                speak("翻开吧。", 1)
                speak("我们看星星吧。", 2)
                assertFalse("小云翻开" in requests.last())
                val wish = readYiHui(chat.messages)
                val anchor = chat.messages.last().id
                val option = checkNotNull(wish.pageForInput(checkNotNull(wish.suggestions).lines.single()))
                var accepted = 0
                trip.choose(anchor, option) { accepted++ }
                trip.choose(anchor, option) { accepted++ }
                awaitReady { trip.turnCount == 3 }
                assertEquals(1, accepted)
                val savedPage = repo.loadActivePath(reading).takeLast(2)
                assertEquals(option.text, savedPage.first().content)
                assertTrue(savedPage.last().content.startsWith(YiHuiStory.rewindPage))
                assertNull(repo.appendAdventureChoice(reading, anchor, option.text, savedPage.last().content))
                chat.conversations.openConversation(original)
                awaitReady { chat.currentConversationId == original }
                trip.resumeStory(reading)
                awaitReady { trip.playing && chat.currentConversationId == reading }
                val resumed = readYiHui(chat.messages)
                assertEquals(YiHuiScene.REUNION, resumed.scene)
                assertEquals(listOf("我是伊。"), resumed.suggestions?.lines)
                assertEquals(3, trip.turnCount)
                speak("我们去咖啡厅吧。", 4)
                assertNull(trip.currentChoice())
                speak("我想说说从前。", 5)
                assertEquals("branch_a", trip.activeConversationVisits().last().nodeId)
                assertEquals(11, requests.size)
            }
        } finally {
            main.coroutineContext.job.cancelAndJoin()
            io.coroutineContext.job.cancelAndJoin()
            repo.searchIndexer.awaitPendingRequests()
            db.close()
            app.deleteDatabase(name)
            prefs.forEach { app.deleteSharedPreferences(it) }
            root.deleteRecursively()
        }
    }
}
